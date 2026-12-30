import Foundation
import Network

/// Transmitir para a TV:
/// - "Holos TV" (`_holostv._tcp`): o app da TV toca o título com o player e a conta dele; o iPad só manda
///   comandos HTTP (/play, /state, /control). Protocolo em /mnt/project-files/dev/holos-cast-protocolo.md.
/// - Google Cast (`_googlecast._tcp`): abre o receptor padrão da TV (Default Media Receiver) e manda o
///   endereço do vídeo (pelo proxy do app na rede local). Protocolo CASTV2 (TLS na porta 8009, protobuf).
final class HolosCast {
    static let shared = HolosCast()

    struct Device {
        let id: String
        let name: String
        let kind: String // "holos" | "cast"
        let model: String
        let endpoint: NWEndpoint
    }

    var onDevices: (([[String: Any]]) -> Void)?
    var onState: (([String: Any]) -> Void)?
    /// Card de Transmitir dentro do player (além do evento para o JS).
    var onLocalDevices: (([[String: Any]]) -> Void)?

    private var browsers: [NWBrowser] = []
    private(set) var devices: [String: Device] = [:]
    private var current: Device?
    private var cast: CastV2Session?
    private var pollTimer: Timer?
    private var holosState: [String: Any] = [:]
    private var title = ""
    /// Capa do título na TV (cartão da tela bloqueada).
    private(set) var image = ""
    /// Fora da tela: consulta a TV a cada 5 s em vez de 1 s.
    var slow = false

    // MARK: Descoberta

    func startBrowsing() {
        guard browsers.isEmpty else { emitDevices(); return }
        for type in ["_holostv._tcp", "_googlecast._tcp"] {
            let params = NWParameters()
            params.includePeerToPeer = false
            let b = NWBrowser(for: .bonjourWithTXTRecord(type: type, domain: nil), using: params)
            b.browseResultsChangedHandler = { [weak self] results, _ in
                DispatchQueue.main.async { self?.update(type: type, results: results) }
            }
            b.start(queue: .main)
            browsers.append(b)
        }
    }

    func stopBrowsing() {
        // A sincronização (iPad ↔ TV) pode estar procurando TVs ao mesmo tempo: só para quando ninguém mais precisa.
        if syncBrowsing > 0 { return }
        browsers.forEach { $0.cancel() }
        browsers = []
    }

    private var syncBrowsing = 0
    /// Endereços de iPhones e iPads já vistos (`_holossync._tcp`). Ficam fora de `devices`: não recebem transmissão.
    private var peers: [String: Device] = [:]
    private var peerBrowser: NWBrowser?

    private func browsePeers() {
        guard peerBrowser == nil else { return }
        let params = NWParameters()
        params.includePeerToPeer = false
        let b = NWBrowser(for: .bonjour(type: HolosSyncServer.service, domain: nil), using: params)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            guard let self = self else { return }
            for r in results {
                guard case let .service(name, _, _, _) = r.endpoint else { continue }
                self.peers["peer:" + name] = Device(id: "peer:" + name, name: name, kind: "peer", model: "", endpoint: r.endpoint)
            }
        }
        b.start(queue: .main)
        peerBrowser = b
    }

    /// Sincronizar: procura por `wait` segundos e devolve os Holos TV achados, na TV e em outros iPhones/iPads
    /// (sem atrapalhar o card de Transmitir).
    func findForSync(wait: Double, done: @escaping ([[String: Any]]) -> Void) {
        let wasBrowsing = !browsers.isEmpty
        syncBrowsing += 1
        startBrowsing()
        browsePeers()
        // Espera sempre: a TV pode já estar achada e o outro iPhone/iPad ainda não.
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) {
            self.syncBrowsing -= 1
            var list = self.deviceList().filter { ($0["kind"] as? String) == "holos" }
            // Só os que estão na rede agora; "peers" guarda também os endereços de antes.
            for r in self.peerBrowser?.browseResults ?? [] {
                if case let .service(name, _, _, _) = r.endpoint { list.append(["id": "peer:" + name, "name": name, "kind": "peer"]) }
            }
            if self.syncBrowsing == 0 {
                if !wasBrowsing { self.stopBrowsing() }
                self.peerBrowser?.cancel() // os endereços achados continuam valendo para os pedidos
                self.peerBrowser = nil
            }
            done(list)
        }
    }

    /// Pedido HTTP para um Holos TV achado, na TV ou em outro iPhone/iPad (rotas /info e /sync*).
    func request(deviceId: String, method: String, path: String, body: [String: Any]?, timeout: Double,
                 done: @escaping ([String: Any]?, String?) -> Void) {
        guard let d = devices[deviceId] ?? peers[deviceId], d.kind != "cast" else { return done(nil, "A TV não está na rede") }
        HolosHTTP.request(d.endpoint, method: method, path: path, body: body, timeout: timeout, done: done)
    }

    private func update(type: String, results: Set<NWBrowser.Result>) {
        let kind = type == "_holostv._tcp" ? "holos" : "cast"
        devices = devices.filter { $0.value.kind != kind }
        for r in results {
            guard case let .service(name, _, _, _) = r.endpoint else { continue }
            var txt: [String: String] = [:]
            if case let .bonjour(record) = r.metadata { txt = record.dictionary }
            var shown = name
            if kind == "cast" {
                // Só aparelhos com vídeo (o bit 1 de "ca"); caixas de som e grupos ficam de fora.
                if let ca = Int(txt["ca"] ?? ""), ca & 1 == 0 { continue }
                if let fn = txt["fn"], !fn.isEmpty { shown = fn }
            }
            let id = kind + ":" + name
            devices[id] = Device(id: id, name: shown, kind: kind, model: txt["md"] ?? "", endpoint: r.endpoint)
        }
        emitDevices()
    }

    func deviceList() -> [[String: Any]] {
        devices.values.sorted { ($0.kind, $0.name) < ($1.kind, $1.name) }.map {
            ["id": $0.id, "name": $0.name, "kind": $0.kind, "model": $0.model]
        }
    }

    private func emitDevices() {
        let list = deviceList()
        onDevices?(list)
        onLocalDevices?(list)
    }

    // MARK: Transmitir

    /// opts: url, contentType, title, image, startAt, live (Cast) e holos (corpo do /play para o app da TV).
    func play(deviceId: String, opts: [String: Any], done: @escaping (String?) -> Void) {
        guard let d = devices[deviceId] else { return done("A TV não está mais na rede") }
        end(silent: true)
        current = d
        title = opts["title"] as? String ?? ""
        image = opts["image"] as? String ?? ""
        if d.kind == "holos" {
            let body = opts["holos"] as? [String: Any] ?? [:]
            HolosHTTP.request(d.endpoint, method: "POST", path: "/play", body: body) { [weak self] json, err in
                guard let self = self else { return }
                if let err = err { self.current = nil; return done(err) }
                if let ok = json?["ok"] as? Bool, !ok {
                    self.current = nil
                    return done(json?["error"] as? String ?? "A TV recusou")
                }
                self.holosState = ["state": "buffering", "position": opts["startAt"] ?? 0]
                self.sentId = body["id"] as? String ?? ""
                self.startPolling()
                done(nil)
            }
        } else {
            let s = CastV2Session(endpoint: d.endpoint)
            cast = s
            var answered = false
            s.onStatus = { [weak self] st in
                guard let self = self, self.cast === s else { return }
                if !answered, st["error"] == nil, (st["state"] as? String) != "idle" || st["mediaSessionId"] != nil {
                    answered = true
                    done(nil)
                }
                if let e = st["error"] as? String, !answered {
                    answered = true
                    self.cast = nil
                    self.current = nil
                    done(e)
                    return
                }
                self.emit(st)
                if st["closed"] as? Bool == true { self.finishLocal() }
            }
            s.load(url: opts["url"] as? String ?? "", contentType: opts["contentType"] as? String ?? "video/mp4",
                   title: title, image: opts["image"] as? String ?? "",
                   startAt: opts["startAt"] as? Double ?? 0, live: opts["live"] as? Bool ?? false)
            DispatchQueue.main.asyncAfter(deadline: .now() + 25) {
                if !answered { answered = true; s.close(); if self.cast === s { self.cast = nil; self.current = nil }; done("A TV não respondeu") }
            }
        }
    }

    /// Assume o controle do que o Holos TV da TV já está tocando, aberto na própria TV ou por outro aparelho.
    func join(deviceId: String, image: String, done: @escaping (String?) -> Void) {
        guard let d = devices[deviceId], d.kind == "holos" else { return done("A TV não está mais na rede") }
        HolosHTTP.request(d.endpoint, method: "GET", path: "/state", body: nil) { [weak self] json, err in
            guard let self = self else { return }
            guard let json = json, err == nil, let st = json["state"] as? String else { return done(err ?? "A TV não respondeu") }
            if st == "idle" { return done("A TV não está passando nada agora") }
            self.end(silent: true)
            self.current = d
            self.title = json["title"] as? String ?? ""
            self.image = image
            self.sentId = json["id"] as? String ?? ""
            self.holosState = json
            self.startPolling()
            done(nil)
        }
    }

    func control(action: String, value: Double?) {
        guard let d = current else { return }
        if d.kind == "holos" {
            asked += 1
            if action == "volume" { return setVolume(value ?? 0.5, d) }
            var body: [String: Any] = ["action": action]
            if let v = value { body["value"] = v }
            HolosHTTP.request(d.endpoint, method: "POST", path: "/control", body: body) { _, _ in }
            if action == "stop" { finishLocal() }
        } else {
            cast?.control(action, value: value)
            if action == "stop" { finishLocal() }
        }
    }

    func state() -> [String: Any] {
        guard let d = current else { return ["active": false] }
        var st: [String: Any] = d.kind == "holos" ? holosState : (cast?.lastStatus ?? [:])
        st["active"] = true
        st["device"] = ["id": d.id, "name": d.name, "kind": d.kind]
        if st["title"] == nil { st["title"] = title }
        return st
    }

    func end(silent: Bool = false) {
        if current != nil && !silent { control(action: "stop", value: nil) }
        finishLocal(emitEnd: !silent)
    }

    private func finishLocal(emitEnd: Bool = true) {
        pollTimer?.invalidate()
        pollTimer = nil
        let had = current != nil
        let last = state()
        cast?.close()
        cast = nil
        current = nil
        if had && emitEnd {
            var st = last
            st["active"] = false
            st["ended"] = true
            onState?(st)
        }
    }

    private func emit(_ st: [String: Any]) {
        guard current != nil else { return }
        var s = state()
        s.merge(st) { $1 }
        s["active"] = true
        onState?(s)
    }

    // MARK: Holos TV (consulta e comandos)

    /// Muda a cada comando: a resposta de uma consulta feita antes dele não vale mais.
    private var asked = 0
    private var sentId = ""
    private var volumeWanted: Double?
    private var volumeBusy = false
    private var volumeHold = Date.distantPast
    /// Segundos sem resposta da TV até desistir (só contam com o app acordado). Ela pode ficar ocupada por um minuto.
    private static let giveUp = 300

    private func startPolling() {
        pollTimer?.invalidate()
        volumeWanted = nil
        volumeHold = .distantPast
        var busy = false
        var quiet = 0 // segundos sem resposta
        var idle = 0 // segundos sem nada tocando
        var seenPlaying = false
        var ticks = 0
        var ours = "" // nome que a TV dá ao título mandado daqui
        pollTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] mine in
            guard let self = self, let d = self.current, d.kind == "holos" else { return }
            ticks += 1
            quiet += 1
            if quiet >= HolosCast.giveUp {
                HolosLog.add("TV sem resposta por \(quiet) s: controle encerrado")
                return self.finishLocal()
            }
            if quiet == 8 { self.emit(["waiting": true]) } // o controle continua na tela, tentando
            if idle > 0 { idle += 1 }
            // Uma consulta por vez: com a TV ocupada, pedidos empilhados só atrasariam a volta.
            if busy || (self.slow && ticks % 5 != 0) { return }
            busy = true
            let n = self.asked
            HolosHTTP.request(d.endpoint, method: "GET", path: "/state", body: nil) { [weak self] json, err in
                busy = false
                guard let self = self, self.pollTimer === mine else { return }
                guard var json = json, err == nil, let st = json["state"] as? String else { return }
                quiet = 0
                if st == "idle" {
                    if !seenPlaying { return self.emit(["waiting": false]) }
                    // Troca de episódio: o player continua aberto na TV. A versão antiga do app da TV não diz isso.
                    if idle == 0 { idle = 1 }
                    let open = json["open"] as? Bool
                    if idle > (open == true ? 180 : open == false ? 4 : 30) { return self.finishLocal() }
                    return self.emit(["waiting": false, "state": "buffering"])
                }
                idle = 0
                if st == "playing" || st == "paused" { seenPlaying = true }
                if n != self.asked { return }
                // Outro título começou na própria TV: a capa que temos não é a dele.
                let name = json["title"] as? String ?? ""
                if json["id"] as? String == self.sentId { ours = name } else if !ours.isEmpty && name != ours { self.image = "" }
                if let v = self.volumeWanted ?? (Date() < self.volumeHold ? self.holosState["volume"] as? Double : nil) { json["volume"] = v }
                json["waiting"] = false
                self.holosState = json
                self.emit(json)
            }
        }
    }

    /// Arrastar o volume gera dezenas de valores: vai um pedido por vez, sempre com o mais novo.
    private func setVolume(_ v: Double, _ d: Device) {
        volumeWanted = v
        holosState["volume"] = v
        if volumeBusy { return }
        volumeBusy = true
        HolosHTTP.request(d.endpoint, method: "POST", path: "/control", body: ["action": "volume", "value": v]) { [weak self] _, _ in
            guard let self = self else { return }
            self.volumeBusy = false
            guard let next = self.volumeWanted, let now = self.current, now.kind == "holos" else { return }
            if next != v { return self.setVolume(next, now) }
            self.volumeWanted = nil
            self.volumeHold = Date().addingTimeInterval(1.5)
        }
    }
}

// MARK: - HTTP simples para o app Holos TV da TV

enum HolosHTTP {
    static func request(_ endpoint: NWEndpoint, method: String, path: String, body: [String: Any]?,
                        timeout: TimeInterval = 6, done: @escaping ([String: Any]?, String?) -> Void) {
        let conn = NWConnection(to: endpoint, using: .tcp)
        var buffer = Data()
        var finished = false
        let finish: ([String: Any]?, String?) -> Void = { j, e in
            DispatchQueue.main.async {
                if finished { return }
                finished = true
                conn.cancel()
                done(j, e)
            }
        }
        let payload = body.flatMap { try? JSONSerialization.data(withJSONObject: $0) } ?? Data()
        var head = "\(method) \(path) HTTP/1.1\r\nHost: holos\r\nConnection: close\r\nAccept: application/json\r\n"
        if body != nil { head += "Content-Type: application/json\r\nContent-Length: \(payload.count)\r\n" }
        head += "\r\n"
        func receive() {
            conn.receive(minimumIncompleteLength: 1, maximumLength: 65536) { data, _, complete, error in
                if let data = data { buffer.append(data) }
                if complete || error != nil {
                    guard let r = buffer.range(of: Data("\r\n\r\n".utf8)) else { return finish(nil, "Resposta inválida da TV") }
                    let headText = String(decoding: buffer[..<r.lowerBound], as: UTF8.self)
                    var bodyData = Data(buffer[r.upperBound...])
                    if headText.lowercased().contains("transfer-encoding: chunked") { bodyData = dechunk(bodyData) }
                    let json = (try? JSONSerialization.jsonObject(with: bodyData)) as? [String: Any]
                    let ok = headText.hasPrefix("HTTP/1.1 2") || headText.hasPrefix("HTTP/1.0 2")
                    finish(json ?? [:], ok ? nil : (json?["error"] as? String ?? "A TV respondeu com erro"))
                } else {
                    receive()
                }
            }
        }
        conn.stateUpdateHandler = { st in
            switch st {
            case .ready:
                conn.send(content: Data(head.utf8) + payload, completion: .contentProcessed { _ in receive() })
            case .failed(let e):
                finish(nil, "Não conectou na TV (\(e.localizedDescription))")
            default: break
            }
        }
        conn.start(queue: .global(qos: .userInitiated))
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout) { finish(nil, "A TV não respondeu") }
    }

    private static func dechunk(_ d: Data) -> Data {
        var out = Data()
        var i = d.startIndex
        while i < d.endIndex {
            guard let lineEnd = d[i...].range(of: Data("\r\n".utf8)) else { break }
            let sizeStr = String(decoding: d[i..<lineEnd.lowerBound], as: UTF8.self).split(separator: ";").first ?? ""
            guard let size = Int(sizeStr.trimmingCharacters(in: .whitespaces), radix: 16), size > 0 else { break }
            let start = lineEnd.upperBound
            let end = d.index(start, offsetBy: size, limitedBy: d.endIndex) ?? d.endIndex
            out.append(d[start..<end])
            i = d.index(end, offsetBy: 2, limitedBy: d.endIndex) ?? d.endIndex
        }
        return out
    }
}

// MARK: - Google Cast (CASTV2)

final class CastV2Session {
    private static let appId = "CC1AD845" // Default Media Receiver
    private let conn: NWConnection
    private var buffer = Data()
    private var requestId = 1
    private var transportId: String?
    private var sessionId: String?
    private var mediaSessionId: Int?
    private var pending: (() -> Void)?
    private var heartbeat: Timer?
    private var statusTimer: Timer?
    private var closed = false
    private(set) var lastStatus: [String: Any] = [:]
    var onStatus: (([String: Any]) -> Void)?

    private let nsConn = "urn:x-cast:com.google.cast.tp.connection"
    private let nsBeat = "urn:x-cast:com.google.cast.tp.heartbeat"
    private let nsRecv = "urn:x-cast:com.google.cast.receiver"
    private let nsMedia = "urn:x-cast:com.google.cast.media"

    init(endpoint: NWEndpoint) {
        let tls = NWProtocolTLS.Options()
        // A TV usa um certificado próprio (não de uma autoridade): aceita, como fazem os apps de Cast.
        sec_protocol_options_set_verify_block(tls.securityProtocolOptions, { _, _, complete in complete(true) }, .main)
        let params = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
        conn = NWConnection(to: endpoint, using: params)
    }

    func load(url: String, contentType: String, title: String, image: String, startAt: Double, live: Bool) {
        pending = { [weak self] in
            guard let self = self, let t = self.transportId else { return }
            var meta: [String: Any] = ["metadataType": 0, "title": title]
            if !image.isEmpty { meta["images"] = [["url": image]] }
            self.send(self.nsMedia, to: t, [
                "type": "LOAD", "requestId": self.nextId(), "autoplay": true, "currentTime": live ? 0 : startAt,
                "media": ["contentId": url, "contentType": contentType, "streamType": live ? "LIVE" : "BUFFERED", "metadata": meta]
            ])
        }
        conn.stateUpdateHandler = { [weak self] st in
            DispatchQueue.main.async {
                guard let self = self else { return }
                switch st {
                case .ready:
                    self.send(self.nsConn, to: "receiver-0", ["type": "CONNECT"])
                    self.send(self.nsRecv, to: "receiver-0", ["type": "LAUNCH", "appId": CastV2Session.appId, "requestId": self.nextId()])
                    self.heartbeat = Timer.scheduledTimer(withTimeInterval: 5, repeats: true) { [weak self] _ in
                        guard let self = self else { return }
                        self.send(self.nsBeat, to: "receiver-0", ["type": "PING"])
                    }
                    self.readLoop()
                case .failed(let e):
                    self.report(["error": "Não conectou na TV (\(e.localizedDescription))"])
                    self.close()
                default: break
                }
            }
        }
        conn.start(queue: .global(qos: .userInitiated))
    }

    func control(_ action: String, value: Double?) {
        guard let t = transportId else { return }
        switch action {
        case "volume":
            send(nsRecv, to: "receiver-0", ["type": "SET_VOLUME", "requestId": nextId(), "volume": ["level": max(0, min(1, value ?? 0.5))]])
        case "stop":
            if let m = mediaSessionId { send(nsMedia, to: t, ["type": "STOP", "requestId": nextId(), "mediaSessionId": m]) }
            if let s = sessionId { send(nsRecv, to: "receiver-0", ["type": "STOP", "requestId": nextId(), "sessionId": s]) }
        default:
            guard let m = mediaSessionId else { return }
            var msg: [String: Any] = ["requestId": nextId(), "mediaSessionId": m]
            switch action {
            case "play": msg["type"] = "PLAY"
            case "pause": msg["type"] = "PAUSE"
            case "seek": msg["type"] = "SEEK"; msg["currentTime"] = value ?? 0
            default: return
            }
            send(nsMedia, to: t, msg)
        }
    }

    func close() {
        if closed { return }
        closed = true
        heartbeat?.invalidate()
        statusTimer?.invalidate()
        conn.cancel()
    }

    // MARK: Mensagens

    private func nextId() -> Int { requestId += 1; return requestId }

    private func report(_ st: [String: Any]) {
        lastStatus.merge(st) { $1 }
        onStatus?(lastStatus.merging(st) { $1 })
    }

    private func handle(ns: String, source: String, json: [String: Any]) {
        let type = json["type"] as? String ?? ""
        switch (ns, type) {
        case (nsBeat, "PING"):
            send(nsBeat, to: source, ["type": "PONG"])
        case (nsConn, "CLOSE"):
            report(["state": "idle", "closed": true])
            close()
        case (nsRecv, "RECEIVER_STATUS"):
            let status = json["status"] as? [String: Any] ?? [:]
            if let vol = status["volume"] as? [String: Any], let level = vol["level"] as? Double {
                lastStatus["volume"] = level
            }
            let apps = status["applications"] as? [[String: Any]] ?? []
            if let app = apps.first(where: { ($0["appId"] as? String) == CastV2Session.appId }),
               let t = app["transportId"] as? String {
                sessionId = app["sessionId"] as? String
                if transportId != t {
                    transportId = t
                    send(nsConn, to: t, ["type": "CONNECT"])
                    pending?()
                    pending = nil
                    statusTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
                        guard let self = self, let t = self.transportId else { return }
                        self.send(self.nsMedia, to: t, ["type": "GET_STATUS", "requestId": self.nextId()])
                    }
                }
            } else if transportId != nil {
                // O receptor foi fechado na TV (outro app abriu, ou desligaram).
                report(["state": "idle", "closed": true])
                close()
            }
        case (nsMedia, "MEDIA_STATUS"):
            guard let st = (json["status"] as? [[String: Any]])?.first else { return }
            if let m = st["mediaSessionId"] as? Int { mediaSessionId = m }
            var out: [String: Any] = ["mediaSessionId": mediaSessionId ?? 0]
            if let t = st["currentTime"] as? Double { out["position"] = t }
            if let media = st["media"] as? [String: Any], let d = media["duration"] as? Double { out["duration"] = d }
            let ps = (st["playerState"] as? String ?? "").uppercased()
            out["state"] = ps == "PLAYING" ? "playing" : ps == "PAUSED" ? "paused" : ps == "BUFFERING" ? "buffering" : "idle"
            if ps == "IDLE", let reason = st["idleReason"] as? String {
                if reason == "ERROR" { out["error"] = "A TV não conseguiu abrir este vídeo (formato não suportado pelo Google Cast)" }
                if reason == "FINISHED" || reason == "CANCELLED" || reason == "INTERRUPTED" { out["closed"] = true; out["ended"] = reason == "FINISHED" }
            }
            report(out)
            if out["closed"] as? Bool == true { close() }
        case (nsMedia, "LOAD_FAILED"), (nsMedia, "INVALID_REQUEST"), (nsRecv, "LAUNCH_ERROR"):
            report(["error": "A TV não conseguiu abrir este vídeo (\(json["reason"] as? String ?? type))"])
        default:
            break
        }
    }

    private func send(_ ns: String, to dest: String, _ obj: [String: Any]) {
        guard !closed, let data = try? JSONSerialization.data(withJSONObject: obj),
              let text = String(data: data, encoding: .utf8) else { return }
        var msg = Data()
        msg.append(0x08); msg.append(0x00) // protocol_version = CASTV2_1_0
        msg.append(field: 2, string: "sender-0")
        msg.append(field: 3, string: dest)
        msg.append(field: 4, string: ns)
        msg.append(0x28); msg.append(0x00) // payload_type = STRING
        msg.append(field: 6, string: text)
        var len = UInt32(msg.count).bigEndian
        let frame = Data(bytes: &len, count: 4) + msg
        conn.send(content: frame, completion: .contentProcessed { _ in })
    }

    private func readLoop() {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, complete, error in
            DispatchQueue.main.async {
                guard let self = self, !self.closed else { return }
                if let data = data { self.buffer.append(data) }
                while self.buffer.count >= 4 {
                    let b = [UInt8](self.buffer.prefix(4))
                    let len = Int(b[0]) << 24 | Int(b[1]) << 16 | Int(b[2]) << 8 | Int(b[3])
                    guard self.buffer.count >= 4 + len else { break }
                    let body = self.buffer.subdata(in: self.buffer.startIndex + 4 ..< self.buffer.startIndex + 4 + len)
                    self.buffer.removeSubrange(self.buffer.startIndex ..< self.buffer.startIndex + 4 + len)
                    if let m = CastV2Session.decode(body),
                       let json = (try? JSONSerialization.jsonObject(with: Data(m.payload.utf8))) as? [String: Any] {
                        self.handle(ns: m.ns, source: m.source, json: json)
                    }
                }
                if complete || error != nil {
                    self.report(["state": "idle", "closed": true])
                    self.close()
                } else {
                    self.readLoop()
                }
            }
        }
    }

    /// Lê os campos de texto do CastMessage (2 = origem, 4 = namespace, 6 = conteúdo).
    private static func decode(_ d: Data) -> (source: String, ns: String, payload: String)? {
        let bytes = [UInt8](d)
        var i = 0
        var fields: [Int: String] = [:]
        func varint() -> Int? {
            var result = 0, shift = 0
            while i < bytes.count {
                let b = Int(bytes[i]); i += 1
                result |= (b & 0x7f) << shift
                if b & 0x80 == 0 { return result }
                shift += 7
                if shift > 63 { return nil }
            }
            return nil
        }
        while i < bytes.count {
            guard let key = varint() else { return nil }
            let field = key >> 3, wire = key & 7
            switch wire {
            case 0: guard varint() != nil else { return nil }
            case 2:
                guard let n = varint(), i + n <= bytes.count else { return nil }
                fields[field] = String(decoding: bytes[i ..< i + n], as: UTF8.self)
                i += n
            default: return nil
            }
        }
        guard let ns = fields[4], let payload = fields[6] else { return nil }
        return (fields[2] ?? "", ns, payload)
    }
}

private extension Data {
    mutating func append(field: Int, string: String) {
        let bytes = Array(string.utf8)
        appendVarint(field << 3 | 2)
        appendVarint(bytes.count)
        append(contentsOf: bytes)
    }

    mutating func appendVarint(_ value: Int) {
        var v = UInt64(value)
        repeat {
            var b = UInt8(v & 0x7f)
            v >>= 7
            if v != 0 { b |= 0x80 }
            append(b)
        } while v != 0
    }
}
