import Foundation
import Network
import UIKit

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
    private var live: [ObjectIdentifier: ProxyConnection] = [:]
    private var checking: [(Bool) -> Void] = []

    private init() {
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            guard let self = self else { return }
            self.queue.async { if self.port != 0 { HolosLog.add("App em segundo plano") } }
        }
        // O iOS pode derrubar a ponte com o app suspenso: confere na volta.
        nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: nil) { [weak self] _ in
            guard let self = self else { return }
            self.queue.async {
                guard self.port != 0 else { return }
                HolosLog.add("App voltou à tela")
                self.ensure { _ in }
            }
        }
    }

    /// Registra a URL e devolve o endereço que o player deve abrir. lan: endereço do iPad na rede
    /// Wi-Fi (para o AirPlay, em que a Apple TV busca o vídeo no iPad); senão 127.0.0.1.
    func local(for url: URL, userAgent: String, lan: Bool = false, done: @escaping (URL?) -> Void) {
        healthy { port, _ in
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

    /// O vídeo parou para carregar no player: troca a conexão com o servidor sem o player perceber.
    /// Só vale para as conexões que estão esperando dados do servidor.
    func renew(_ local: URL) {
        let token = local.deletingPathExtension().lastPathComponent
        queue.async {
            for c in self.live.values { c.renewIfSlow(token: token) }
        }
    }

    /// Fecha as conexões que o player deixou abertas com este vídeo. Uma conexão esquecida ocupa a vaga da conta
    /// no provedor, que aí recusa a próxima.
    func release(_ local: URL) {
        let token = local.deletingPathExtension().lastPathComponent
        queue.async {
            for c in self.live.values { c.release(token: token) }
        }
    }

    /// Confere se a ponte ainda atende e devolve o endereço que vale agora (a porta pode ter mudado).
    /// healed: a ponte estava morta e foi refeita. Endereços que não são da ponte voltam como vieram.
    func refresh(_ local: URL, done: @escaping (_ url: URL, _ healed: Bool) -> Void) {
        guard local.host == "127.0.0.1", local.path.hasPrefix("/v/") else { return done(local, false) }
        healthy { port, healed in
            guard let port = port, var c = URLComponents(url: local, resolvingAgainstBaseURL: false) else { return done(local, false) }
            c.port = Int(port)
            done(c.url ?? local, healed)
        }
    }

    /// Porta da ponte depois de conferir que ela atende (refaz se não).
    private func healthy(_ done: @escaping (UInt16?, Bool) -> Void) {
        start { port in
            guard port != nil else { return done(nil, false) }
            self.queue.async {
                self.ensure { healed in done(self.port == 0 ? nil : self.port, healed) }
            }
        }
    }

    /// Na fila da ponte. Pede "/ping" pela porta, como o player faria; sem resposta em 2 s, refaz a ponte na
    /// mesma porta (o vídeo aberto continua valendo) ou em outra.
    private func ensure(_ done: @escaping (Bool) -> Void) {
        checking.append(done)
        guard checking.count == 1 else { return }
        ping { ok in
            let finish = { (healed: Bool) in
                let list = self.checking
                self.checking = []
                list.forEach { $0(healed) }
            }
            if ok { return finish(false) }
            let old = self.port
            HolosLog.add("Ponte do vídeo não respondeu, refazendo")
            self.listener?.stateUpdateHandler = nil
            self.listener?.cancel()
            self.listener = nil
            self.port = 0
            // Dá tempo de o iOS soltar a porta antiga.
            self.queue.asyncAfter(deadline: .now() + 0.2) {
                self.start(on: old) { port in
                    if port != nil { return finish(true) }
                    self.start { _ in finish(true) }
                }
            }
        }
    }

    private func ping(_ done: @escaping (Bool) -> Void) {
        guard let p = NWEndpoint.Port(rawValue: port), port != 0 else { return done(false) }
        let conn = NWConnection(host: "127.0.0.1", port: p, using: .tcp)
        var finished = false
        let end = { (ok: Bool) in
            guard !finished else { return }
            finished = true
            conn.stateUpdateHandler = nil
            conn.cancel()
            done(ok)
        }
        conn.stateUpdateHandler = { state in
            switch state {
            case .ready:
                conn.send(content: Data("GET /ping HTTP/1.1\r\n\r\n".utf8), completion: .contentProcessed { _ in })
                conn.receive(minimumIncompleteLength: 1, maximumLength: 512) { data, _, _, _ in
                    end(!(data ?? Data()).isEmpty)
                }
            case .failed, .waiting: end(false)
            default: break
            }
        }
        conn.start(queue: queue)
        queue.asyncAfter(deadline: .now() + 2) { end(false) }
    }

    func add(_ c: ProxyConnection) {
        queue.async { self.live[ObjectIdentifier(c)] = c }
    }

    func remove(_ c: ProxyConnection) {
        queue.async { self.live[ObjectIdentifier(c)] = nil }
    }

    func target(for token: String) -> (URL, String)? {
        queue.sync { targets[token] }
    }

    private func start(on wanted: UInt16 = 0, _ done: @escaping (UInt16?) -> Void) {
        queue.async {
            if self.port != 0 { return done(self.port) }
            self.waiting.append(done)
            if self.listener != nil { return }
            do {
                let params = NWParameters.tcp
                params.allowLocalEndpointReuse = true
                let l = try NWListener(using: params, on: NWEndpoint.Port(rawValue: wanted) ?? .any)
                l.newConnectionHandler = { conn in
                    ProxyConnection(client: conn, proxy: self).begin()
                }
                l.stateUpdateHandler = { [weak self, weak l] state in
                    guard let self = self, self.listener === l else { return }
                    switch state {
                    case .ready:
                        self.port = l?.port?.rawValue ?? 0
                        self.flush(self.port == 0 ? nil : self.port)
                    case .waiting(let e):
                        HolosLog.add("Ponte do vídeo em espera: \(e)")
                        // Ainda sem porta: não deixa o player esperando para sempre.
                        guard self.port == 0 else { return }
                        self.listener = nil
                        l?.cancel()
                        self.flush(nil)
                    case .failed(let e):
                        HolosLog.add("Ponte do vídeo caiu: \(e)")
                        self.listener = nil
                        self.port = 0
                        l?.cancel()
                        self.flush(nil)
                    case .cancelled:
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
                HolosLog.add("Ponte do vídeo não abriu: \(error)")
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

/// Últimos acontecimentos do player (quedas, trocas de conexão, reaberturas), sem endereço nem título.
/// Aparecem em Ajustes › Exibição › Diagnóstico do player.
enum HolosLog {
    private static let key = "holos.playerLog"
    private static let lock = NSLock()
    private static let stamp: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "pt_BR")
        f.dateFormat = "dd/MM HH:mm:ss"
        return f
    }()

    static func add(_ text: String) {
        NSLog("HolosPlayer: \(text)")
        lock.lock()
        defer { lock.unlock() }
        let list = UserDefaults.standard.stringArray(forKey: key) ?? []
        UserDefaults.standard.set(Array((list + ["\(stamp.string(from: Date()))|\(text)"]).suffix(80)), forKey: key)
    }

    static func all() -> [String] {
        UserDefaults.standard.stringArray(forKey: key) ?? []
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

    /// O endereço guardado não respondeu: na próxima vez pergunta de novo.
    static func forget(_ host: String) {
        lock.lock()
        cache[host] = nil
        lock.unlock()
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
    private var token = ""

    // Troca de conexão no meio do vídeo: o que falta mandar ao player (posições no arquivo).
    private var next: Int64 = 0
    private var end: Int64 = -1 // -1 = o servidor não informou o tamanho: não dá para continuar de onde parou
    private var total: Int64 = -1
    private var awaitingHead = false
    private var resuming = false
    private var resumeStarted = Date()
    private var resumeFrom: Int64 = -1
    private var refused = false
    private var resumesStuck = 0
    private var bodySince = Date()
    private var lastWait = Date()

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
        if name == "ping" { return reply(status: 200) }
        token = name.split(separator: ".").first.map(String.init) ?? ""
        proxy.add(self)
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
        awaitingHead = true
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
            case .failed(let e), .waiting(let e):
                if !started {
                    started = true
                    HolosLog.add("Servidor não aceitou a conexão: \(e)")
                    SafeDNS.forget(url.host ?? "")
                    self.retryOrFail()
                }
            default:
                break
            }
        }
        conn.start(queue: queue)
        // Endereço que nem aceita a conexão: não espera o limite do iOS (mais de um minuto).
        queue.asyncAfter(deadline: .now() + 10) { [weak self] in
            guard let self = self, self.upstream === conn, !started else { return }
            started = true
            HolosLog.add("Servidor não respondeu à conexão em 10 s")
            SafeDNS.forget(url.host ?? "")
            self.retryOrFail()
        }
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
        if resuming {
            req += "Range: bytes=\(next)-\(end)\r\n"
        } else {
            for h in rangeHeaders { req += h + "\r\n" }
        }
        req += "Connection: close\r\n\r\n"
        conn.send(content: Data(req.utf8), completion: .contentProcessed { [weak self] error in
            guard let self = self, self.upstream === conn else { return }
            if error != nil { self.retryOrFail() } else { self.readUpstreamHead(url: url, on: conn) }
        })
        // Servidor que não responde em 20 s (8 s com o vídeo já tocando): tenta outro.
        queue.asyncAfter(deadline: .now() + (resuming ? 8 : 20)) { [weak self] in
            guard let self = self, self.upstream === conn, !self.closed, self.awaitingHead else { return }
            HolosLog.add("Servidor conectou mas não respondeu ao pedido")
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
                if let target = URL(string: value, relativeTo: url)?.absoluteURL {
                    self.upstream = nil
                    self.redirects += 1
                    self.fetch(target)
                } else {
                    self.retryOrFail()
                }
                return
            }
            let rest = self.upBuffer.subdata(in: end.upperBound..<self.upBuffer.endIndex)
            if self.resuming {
                let part = ProxyConnection.span(status: status, lines: lines)
                // Outro servidor precisa ter o mesmo arquivo e aceitar continuar do ponto pedido.
                guard let p = part, p.start == self.next, self.total < 0 || p.total < 0 || p.total == self.total else {
                    if !self.refused { HolosLog.add("Servidor recusou continuar (HTTP \(status)), tentando de novo") }
                    self.refused = true
                    return self.retryOrFail()
                }
                HolosLog.add(String(format: "Conexão trocada em %.1f s", Date().timeIntervalSince(self.resumeStarted)))
                self.resuming = false
                self.awaitingHead = false
                self.bodySince = Date()
                self.upBuffer = Data()
                self.pass(rest, last: isComplete || error != nil, conn: conn)
                return
            }
            if status >= 500 && self.attempts < 3 {
                self.retryOrFail()
                return
            }
            if status >= 400 { HolosLog.add("Servidor respondeu HTTP \(status) ao abrir") }
            // Repassa a resposta crua ao player (cabeçalho + o que já chegou do corpo).
            self.headSent = true
            self.awaitingHead = false
            self.bodySince = Date()
            if self.method == "GET", let p = ProxyConnection.span(status: status, lines: lines) {
                self.next = p.start + Int64(rest.count)
                self.end = p.end
                self.total = p.total
            }
            let first = self.upBuffer
            self.upBuffer = Data()
            self.client.send(content: first, completion: .contentProcessed { [weak self] error in
                guard let self = self else { return }
                if error != nil { return self.shutdown() }
                if self.method == "HEAD" { return self.finish() }
                guard self.upstream === conn else { return }
                if isComplete { return self.ended() }
                self.pump(conn)
            })
        }
    }

    /// Trecho do arquivo que a resposta traz; nil se o servidor não informou.
    private static func span(status: Int, lines: [String]) -> (start: Int64, end: Int64, total: Int64)? {
        func header(_ name: String) -> String? {
            lines.first(where: { $0.lowercased().hasPrefix(name + ":") })
                .map { $0.dropFirst(name.count + 1).trimmingCharacters(in: .whitespaces) }
        }
        if status == 206, let v = header("content-range")?.lowercased(), v.hasPrefix("bytes") {
            // "bytes 100-999/1000" (o total pode vir como *)
            let n = v.dropFirst(5).split(whereSeparator: { " -/=".contains($0) }).map { Int64($0) }
            guard n.count >= 2, let a = n[0], let b = n[1], a <= b else { return nil }
            return (a, b, n.count > 2 ? n[2] ?? -1 : -1)
        }
        if status == 200, let v = header("content-length"), let len = Int64(v), len > 0 {
            return (0, len - 1, len)
        }
        return nil
    }

    /// Quando o pedido ao servidor foi feito e ainda não voltou nada (nil = não está esperando o servidor;
    /// esperando o player ler não conta, que aí é pausa ou buffer cheio).
    private var waitingSince: Date?
    private var idleWatch = false

    /// Servidor que para de mandar no meio do vídeo sem fechar a conexão: o player ficava esperando para
    /// sempre (só fechando o app voltava). Depois de 8 s sem nenhum byte, troca a conexão e continua do mesmo
    /// ponto. Sem saber o tamanho do arquivo não dá: em 20 s fecha a conexão do player, que reconecta sozinho.
    private func watchIdle() {
        guard !idleWatch else { return }
        idleWatch = true
        func check() {
            queue.asyncAfter(deadline: .now() + 2) { [weak self] in
                guard let self = self, !self.closed else { return }
                if let w = self.waitingSince, !self.resuming {
                    let idle = Date().timeIntervalSince(w)
                    if self.canResume && idle > 8 {
                        self.resume("Servidor parou de mandar o vídeo")
                    } else if idle > 20 {
                        HolosLog.add("Servidor parado há 20 s")
                        return self.shutdown()
                    }
                }
                check()
            }
        }
        check()
    }

    private func pump(_ conn: NWConnection) {
        watchIdle()
        waitingSince = Date()
        lastWait = Date()
        conn.receive(minimumIncompleteLength: 1, maximumLength: 262144) { [weak self] data, _, isComplete, error in
            guard let self = self, !self.closed, self.upstream === conn else { return }
            self.waitingSince = nil
            self.pass(data ?? Data(), last: isComplete || error != nil, conn: conn)
        }
    }

    /// Repassa um pedaço ao player e só então lê o próximo. last: a conexão com o servidor acabou aqui.
    private func pass(_ data: Data, last: Bool, conn: NWConnection) {
        if data.isEmpty { return last ? ended() : pump(conn) }
        // O que já foi entregue conta mesmo se a conexão for trocada antes de o player receber (a ordem é mantida).
        next += Int64(data.count)
        client.send(content: data, completion: .contentProcessed { [weak self] err in
            guard let self = self, !self.closed else { return }
            if err != nil { return self.shutdown() }
            guard self.upstream === conn else { return }
            // Tudo entregue: termina sem esperar o servidor fechar.
            if last || (self.end >= 0 && self.next > self.end) { self.ended() } else { self.pump(conn) }
        })
    }

    /// O servidor fechou a conexão: era o fim do trecho ou caiu no meio?
    private func ended() {
        if canResume { resume("Conexão caiu no meio do vídeo") } else { finish() }
    }

    // MARK: Trocar a conexão sem o player perceber

    private var canResume: Bool { method == "GET" && end >= 0 && next <= end }

    fileprivate func release(token: String) {
        queue.async { if self.token == token { self.shutdown() } }
    }

    /// O player avisou que parou para carregar. Se é o servidor que está lento (o player está esperando
    /// dados dele há pouco e a conexão não é nova), troca.
    fileprivate func renewIfSlow(token: String) {
        queue.async {
            guard self.token == token, !self.closed, !self.resuming, self.headSent, self.canResume,
                  Date().timeIntervalSince(self.lastWait) < 3 || self.waitingSince != nil,
                  Date().timeIntervalSince(self.bodySince) > 10 else { return }
            self.resume("Servidor lento")
        }
    }

    /// Pede de novo ao provedor (ele sorteia outro servidor) só o que falta. O player continua na mesma resposta.
    private func resume(_ reason: String) {
        guard !closed, !resuming else { return }
        // Cinco trocas seguidas sem sair do lugar (menos de 1 MB cada): deixa o player reabrir.
        resumesStuck = resumeFrom >= 0 && next - resumeFrom < 1_000_000 ? resumesStuck + 1 : 0
        resumeFrom = next
        if resumesStuck >= 5 { return shutdown() }
        HolosLog.add(reason)
        dropUpstream()
        resuming = true
        refused = false
        resumeStarted = Date()
        waitingSince = nil
        redirects = 0
        guard let o = origin else { return shutdown() }
        fetch(o)
    }

    private func dropUpstream() {
        let old = upstream
        upstream = nil
        old?.cancel()
    }

    /// Falhou antes de responder: pede de novo ao provedor (ele sorteia outro servidor), até 3 vezes.
    /// No meio do vídeo insiste por 30 s, porque a conta pode demorar a liberar a conexão antiga.
    private func retryOrFail() {
        guard !closed else { return }
        dropUpstream()
        awaitingHead = false
        guard let o = origin else { return shutdown() }
        if resuming {
            if Date().timeIntervalSince(resumeStarted) > 30 {
                HolosLog.add("Servidor não voltou em 30 s")
                return shutdown()
            }
            queue.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self = self, !self.closed, self.resuming, self.upstream == nil else { return }
                self.redirects = 0
                self.fetch(o)
            }
            return
        }
        guard !headSent else { return }
        attempts += 1
        if attempts < 4 {
            redirects = 0
            fetch(o)
        } else {
            HolosLog.add("Desistiu de abrir depois de 4 tentativas")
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
            self.proxy.remove(self)
            self.upstream?.cancel()
            self.upstream = nil
            self.client.cancel()
            self.keepSelf = nil
        }
    }
}
