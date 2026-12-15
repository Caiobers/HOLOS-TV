import Foundation
import Network

/// Proxy HTTP local (127.0.0.1) entre o player e o provedor.
///
/// O provedor manda cada filme para um servidor sorteado (rok.tjkesportes.xyz, www-fontedecanais…),
/// e a operadora bloqueia esses nomes no DNS: o player recebe "servidor não encontrado" (-1003).
/// Aqui o app descobre o IP por DNS seguro (DNS-over-HTTPS da Cloudflare/Google), conecta direto nesse
/// IP mandando o nome certo no cabeçalho Host, segue os redirecionamentos sozinho e repassa os bytes
/// ao player sem mexer neles (Range, avançar/voltar e tudo mais funcionam). Se o servidor sorteado
/// falhar, pede de novo ao provedor (vem outro).
final class HolosProxy {
    static let shared = HolosProxy()

    private let queue = DispatchQueue(label: "holos.proxy")
    private var listener: NWListener?
    private var port: UInt16 = 0
    private var waiting: [(UInt16?) -> Void] = []
    private var targets: [String: (URL, String)] = [:]

    /// Registra a URL e devolve o endereço que o player deve abrir. lan: endereço do iPad na rede
    /// Wi-Fi (para o AirPlay, em que a Apple TV busca o vídeo no iPad); senão 127.0.0.1.
    func local(for url: URL, userAgent: String, lan: Bool = false, done: @escaping (URL?) -> Void) {
        start { port in
            guard let port = port else { return done(nil) }
            let token = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
            self.queue.async {
                self.targets[token] = (url, userAgent)
                let ext = url.pathExtension.isEmpty ? "mp4" : url.pathExtension
                let host = (lan ? HolosProxy.lanIP() : nil) ?? "127.0.0.1"
                done(URL(string: "http://\(host):\(port)/v/\(token).\(ext)"))
            }
        }
    }

    /// IPv4 do iPad no Wi-Fi (en0).
    static func lanIP() -> String? {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return nil }
        defer { freeifaddrs(list) }
        var fallback: String?
        for ptr in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let ifa = ptr.pointee
            guard let sa = ifa.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET) else { continue }
            let name = String(cString: ifa.ifa_name)
            guard name.hasPrefix("en") else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) != 0 { continue }
            let ip = String(cString: host)
            if name == "en0" { return ip }
            if fallback == nil { fallback = ip }
        }
        return fallback
    }

    func target(for token: String) -> (URL, String)? {
        queue.sync { targets[token] }
    }

    private func start(_ done: @escaping (UInt16?) -> Void) {
        queue.async {
            if self.port != 0 { return done(self.port) }
            self.waiting.append(done)
            if self.listener != nil { return }
            do {
                let params = NWParameters.tcp
                params.allowLocalEndpointReuse = true
                let l = try NWListener(using: params)
                l.newConnectionHandler = { conn in
                    ProxyConnection(client: conn, proxy: self).begin()
                }
                l.stateUpdateHandler = { [weak self] state in
                    guard let self = self else { return }
                    switch state {
                    case .ready:
                        self.port = l.port?.rawValue ?? 0
                        self.flush(self.port == 0 ? nil : self.port)
                    case .failed, .cancelled:
                        self.listener = nil
                        self.port = 0
                        self.flush(nil)
                    default:
                        break
                    }
                }
                self.listener = l
                l.start(queue: self.queue)
            } catch {
                self.flush(nil)
            }
        }
    }

    private func flush(_ port: UInt16?) {
        let w = waiting
        waiting = []
        w.forEach { $0(port) }
    }
}

/// DNS seguro (DNS-over-HTTPS), que a operadora não consegue bloquear. Guarda as respostas por 10 min.
enum SafeDNS {
    private static let lock = NSLock()
    private static var cache: [String: (String, Date)] = [:]

    static func isIP(_ host: String) -> Bool {
        host.contains(":") || host.range(of: "^[0-9.]+$", options: .regularExpression) != nil
    }

    static func resolve(_ host: String, done: @escaping (String?) -> Void) {
        if isIP(host) { return done(host) }
        lock.lock()
        let hit = cache[host]
        lock.unlock()
        if let hit = hit, Date().timeIntervalSince(hit.1) < 600 { return done(hit.0) }
        let enc = host.addingPercentEncoding(withAllowedCharacters: .urlHostAllowed) ?? host
        let servers = [
            "https://1.1.1.1/dns-query?name=\(enc)&type=A",
            "https://8.8.8.8/resolve?name=\(enc)&type=A",
            "https://1.0.0.1/dns-query?name=\(enc)&type=A"
        ]
        query(servers, host: host, done: done)
    }

    private static func query(_ servers: [String], host: String, done: @escaping (String?) -> Void) {
        guard let first = servers.first, let url = URL(string: first) else { return done(nil) }
        var req = URLRequest(url: url)
        req.setValue("application/dns-json", forHTTPHeaderField: "Accept")
        req.timeoutInterval = 6
        URLSession.shared.dataTask(with: req) { data, _, _ in
            var ip: String?
            if let data = data,
               let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let answers = json["Answer"] as? [[String: Any]] {
                ip = answers.first(where: { ($0["type"] as? Int) == 1 })?["data"] as? String
            }
            if let ip = ip {
                lock.lock()
                cache[host] = (ip, Date())
                lock.unlock()
                done(ip)
            } else {
                query(Array(servers.dropFirst()), host: host, done: done)
            }
        }.resume()
    }
}

/// Uma conexão do player: lê o pedido, busca no servidor (seguindo redirecionamentos) e repassa a
/// resposta crua. O próximo pedaço só é lido do servidor quando o player recebeu o anterior, então a
/// memória não cresce.
final class ProxyConnection {
    private let client: NWConnection
    private let proxy: HolosProxy
    private let queue = DispatchQueue(label: "holos.proxy.conn")
    private var upstream: NWConnection?
    private var buffer = Data()
    private var upBuffer = Data()
    private var method = "GET"
    private var rangeHeaders: [String] = []
    private var origin: URL?
    private var userAgent = ""
    private var redirects = 0
    private var attempts = 0
    private var closed = false
    private var keepSelf: ProxyConnection?

    init(client: NWConnection, proxy: HolosProxy) {
        self.client = client
        self.proxy = proxy
    }

    func begin() {
        keepSelf = self
        client.stateUpdateHandler = { [weak self] state in
            switch state {
            case .failed, .cancelled: self?.shutdown()
            default: break
            }
        }
        client.start(queue: queue)
        readHead()
    }

    // MARK: Pedido do player

    private func readHead() {
        client.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, isComplete, error in
            guard let self = self else { return }
            if let d = data { self.buffer.append(d) }
            if let range = self.buffer.range(of: Data("\r\n\r\n".utf8)) {
                let head = String(decoding: self.buffer[..<range.lowerBound], as: UTF8.self)
                self.handle(head: head)
                self.watchClose()
            } else if isComplete || error != nil || self.buffer.count > 65536 {
                self.shutdown()
            } else {
                self.readHead()
            }
        }
    }

    /// O player fechou (avançou para outro ponto ou fechou o vídeo): larga o servidor também.
    private func watchClose() {
        client.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] _, _, isComplete, error in
            guard let self = self else { return }
            if isComplete || error != nil { self.shutdown() } else { self.watchClose() }
        }
    }

    private func handle(head: String) {
        let lines = head.components(separatedBy: "\r\n")
        let parts = (lines.first ?? "").split(separator: " ")
        guard parts.count >= 2 else { return reply(status: 400) }
        method = parts[0].uppercased() == "HEAD" ? "HEAD" : "GET"
        let name = String(parts[1]).split(separator: "/").last.map(String.init) ?? ""
        let token = name.split(separator: ".").first.map(String.init) ?? ""
        guard let target = proxy.target(for: token) else { return reply(status: 404) }
        origin = target.0
        userAgent = target.1
        for line in lines.dropFirst() {
            let l = line.lowercased()
            if l.hasPrefix("range:") || l.hasPrefix("if-range:") { rangeHeaders.append(line) }
        }
        if target.0.isFileURL { return serveFile(target.0) }
        fetch(target.0)
    }

    // MARK: Arquivo baixado no iPad (a TV busca o MP4 convertido daqui, com Range para avançar/voltar)

    private func serveFile(_ url: URL) {
        let fm = FileManager.default
        guard let size = ((try? fm.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.int64Value, size > 0,
              let fh = try? FileHandle(forReadingFrom: url) else { return reply(status: 404) }
        var start: Int64 = 0
        var end: Int64 = size - 1
        var partial = false
        if let r = rangeHeaders.first(where: { $0.lowercased().hasPrefix("range:") }),
           let spec = r.split(separator: "=", maxSplits: 1).last {
            let ab = spec.split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
            if ab.count == 2 {
                if ab[0].isEmpty, let n = Int64(ab[1]) {
                    start = max(0, size - n)
                } else {
                    start = Int64(ab[0]) ?? 0
                    if let e = Int64(ab[1]) { end = min(e, size - 1) }
                }
                partial = true
            }
        }
        guard start <= end, start < size else {
            try? fh.close()
            return reply(status: 416)
        }
        let len = end - start + 1
        let ext = url.pathExtension.lowercased()
        let type = ext == "mkv" ? "video/x-matroska" : ext == "mov" ? "video/quicktime" : "video/mp4"
        var head = partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n"
        head += "Content-Type: \(type)\r\nContent-Length: \(len)\r\nAccept-Ranges: bytes\r\n"
        if partial { head += "Content-Range: bytes \(start)-\(end)/\(size)\r\n" }
        head += "Access-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        client.send(content: Data(head.utf8), completion: .contentProcessed { [weak self] err in
            guard let self = self else { return }
            if err != nil || self.method == "HEAD" {
                try? fh.close()
                return err != nil ? self.shutdown() : self.finish()
            }
            fh.seek(toFileOffset: UInt64(start))
            self.queue.async { self.sendFile(fh, remaining: len) }
        })
    }

    private func sendFile(_ fh: FileHandle, remaining: Int64) {
        if closed {
            try? fh.close()
            return
        }
        if remaining <= 0 {
            try? fh.close()
            return finish()
        }
        let data = fh.readData(ofLength: Int(min(remaining, 512 * 1024)))
        if data.isEmpty {
            try? fh.close()
            return finish()
        }
        client.send(content: data, completion: .contentProcessed { [weak self] err in
            guard let self = self else { return }
            if err != nil {
                try? fh.close()
                return self.shutdown()
            }
            self.queue.async { self.sendFile(fh, remaining: remaining - Int64(data.count)) }
        })
    }

    // MARK: Servidor

    private func fetch(_ url: URL) {
        guard !closed else { return }
        guard let host = url.host, redirects <= 8 else { return retryOrFail() }
        let https = url.scheme?.lowercased() == "https"
        let port = url.port ?? (https ? 443 : 80)
        if https {
            // HTTPS precisa do nome para o certificado: conecta pelo nome mesmo.
            connect(url: url, endpoint: host, port: port, tls: true)
            return
        }
        SafeDNS.resolve(host) { [weak self] ip in
            self?.queue.async {
                self?.connect(url: url, endpoint: ip ?? host, port: port, tls: false)
            }
        }
    }

    private func connect(url: URL, endpoint: String, port: Int, tls: Bool) {
        guard !closed, let nwPort = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return retryOrFail() }
        upstream?.cancel()
        upBuffer = Data()
        let conn = NWConnection(host: NWEndpoint.Host(endpoint), port: nwPort, using: tls ? .tls : .tcp)
        upstream = conn
        var started = false
        conn.stateUpdateHandler = { [weak self] state in
            guard let self = self, self.upstream === conn else { return }
            switch state {
            case .ready:
                if !started {
                    started = true
                    self.sendRequest(url: url, on: conn)
                }
            case .failed, .waiting:
                if !started {
                    started = true
                    conn.cancel()
                    self.retryOrFail()
                }
            default:
                break
            }
        }
        conn.start(queue: queue)
    }

    private func sendRequest(url: URL, on conn: NWConnection) {
        let comps = URLComponents(url: url, resolvingAgainstBaseURL: false)
        var path = comps?.percentEncodedPath ?? "/"
        if path.isEmpty { path = "/" }
        if let q = comps?.percentEncodedQuery, !q.isEmpty { path += "?" + q }
        var hostHeader = url.host ?? ""
        if let p = url.port { hostHeader += ":\(p)" }
        var req = "\(method) \(path) HTTP/1.1\r\n"
        req += "Host: \(hostHeader)\r\n"
        req += "User-Agent: \(userAgent)\r\n"
        req += "Accept: */*\r\n"
        req += "Icy-MetaData: 0\r\n"
        for h in rangeHeaders { req += h + "\r\n" }
        req += "Connection: close\r\n\r\n"
        conn.send(content: Data(req.utf8), completion: .contentProcessed { [weak self] error in
            guard let self = self else { return }
            if error != nil { self.retryOrFail() } else { self.readUpstreamHead(url: url, on: conn) }
        })
        // Servidor que não responde em 20 s: tenta outro.
        queue.asyncAfter(deadline: .now() + 20) { [weak self] in
            guard let self = self, self.upstream === conn, !self.closed, !self.headSent else { return }
            conn.cancel()
            self.retryOrFail()
        }
    }

    private var headSent = false

    private func readUpstreamHead(url: URL, on conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, isComplete, error in
            guard let self = self, self.upstream === conn, !self.closed else { return }
            if let d = data { self.upBuffer.append(d) }
            guard let end = self.upBuffer.range(of: Data("\r\n\r\n".utf8)) else {
                if isComplete || error != nil || self.upBuffer.count > 65536 {
                    conn.cancel()
                    self.retryOrFail()
                } else {
                    self.readUpstreamHead(url: url, on: conn)
                }
                return
            }
            let head = String(decoding: self.upBuffer[..<end.lowerBound], as: UTF8.self)
            let lines = head.components(separatedBy: "\r\n")
            let status = Int((lines.first ?? "").split(separator: " ").dropFirst().first ?? "") ?? 0
            if [301, 302, 303, 307, 308].contains(status),
               let loc = lines.first(where: { $0.lowercased().hasPrefix("location:") }) {
                let value = loc.dropFirst("location:".count).trimmingCharacters(in: .whitespaces)
                conn.cancel()
                if let next = URL(string: value, relativeTo: url)?.absoluteURL {
                    self.redirects += 1
                    self.fetch(next)
                } else {
                    self.retryOrFail()
                }
                return
            }
            if status >= 500 && self.attempts < 3 {
                conn.cancel()
                self.retryOrFail()
                return
            }
            // Repassa a resposta crua ao player (cabeçalho + o que já chegou do corpo).
            self.headSent = true
            let first = self.upBuffer
            self.upBuffer = Data()
            self.client.send(content: first, completion: .contentProcessed { [weak self] error in
                guard let self = self else { return }
                if error != nil { return self.shutdown() }
                if isComplete || self.method == "HEAD" { return self.finish() }
                self.pump(conn)
            })
        }
    }

    /// Quando o pedido ao servidor foi feito e ainda não voltou nada (nil = não está esperando o servidor;
    /// esperando o player ler não conta, que aí é pausa ou buffer cheio).
    private var waitingSince: Date?
    private var idleWatch = false

    /// Servidor que para de mandar no meio do vídeo sem fechar a conexão: o player ficava esperando para
    /// sempre (só fechando o app voltava). Depois de 20 s sem nenhum byte, fecha a conexão do player, que
    /// reconecta sozinho (pedindo do ponto em que parou) e cai em outro servidor.
    private func watchIdle() {
        guard !idleWatch else { return }
        idleWatch = true
        func check() {
            queue.asyncAfter(deadline: .now() + 5) { [weak self] in
                guard let self = self, !self.closed else { return }
                if let w = self.waitingSince, Date().timeIntervalSince(w) > 20 {
                    NSLog("HolosProxy: servidor parado há 20 s, fechando para o player reconectar")
                    return self.shutdown()
                }
                check()
            }
        }
        check()
    }

    private func pump(_ conn: NWConnection) {
        watchIdle()
        waitingSince = Date()
        conn.receive(minimumIncompleteLength: 1, maximumLength: 262144) { [weak self] data, _, isComplete, error in
            guard let self = self, !self.closed else { return }
            self.waitingSince = nil
            if let d = data, !d.isEmpty {
                self.client.send(content: d, completion: .contentProcessed { [weak self] err in
                    guard let self = self else { return }
                    if err != nil { return self.shutdown() }
                    if isComplete || error != nil { return self.finish() }
                    self.pump(conn)
                })
            } else if isComplete || error != nil {
                self.finish()
            } else {
                self.pump(conn)
            }
        }
    }

    /// Falhou antes de responder: pede de novo ao provedor (ele sorteia outro servidor), até 3 vezes.
    private func retryOrFail() {
        guard !closed, !headSent else { return }
        attempts += 1
        if attempts < 4, let o = origin {
            redirects = 0
            fetch(o)
        } else {
            reply(status: 502)
        }
    }

    private func reply(status: Int) {
        let text = "HTTP/1.1 \(status) Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        client.send(content: Data(text.utf8), completion: .contentProcessed { [weak self] _ in self?.shutdown() })
    }

    private func finish() {
        client.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { [weak self] _ in
            self?.shutdown()
        })
    }

    private func shutdown() {
        queue.async {
            guard !self.closed else { return }
            self.closed = true
            self.upstream?.cancel()
            self.upstream = nil
            self.client.cancel()
            self.keepSelf = nil
        }
    }
}
