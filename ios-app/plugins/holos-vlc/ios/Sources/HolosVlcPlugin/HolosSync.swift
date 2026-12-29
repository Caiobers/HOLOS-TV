import Foundation
import Network

/// iPhone ↔ iPad: este aparelho também atende pedidos de sincronização, como a TV. Anuncia
/// `_holossync._tcp` na rede de casa e repassa GET /info e POST /sync* para o JS (src/lib/lansync.js),
/// que confere o código e a assinatura e responde. Só fica no ar com o app aberto na tela.
/// Tipo próprio, separado do `_holostv._tcp`, para o iPhone e o iPad não aparecerem no card de Transmitir.
final class HolosSyncServer {
    static let shared = HolosSyncServer()
    static let service = "_holossync._tcp"
    private static let maxBody = 16 * 1024 * 1024

    /// (path, corpo, responder). Chamado na fila principal.
    var onRequest: ((String, [String: Any], @escaping ([String: Any]) -> Void) -> Void)?

    private var listener: NWListener?
    private var name = ""
    private var retry = 0

    /// Fila principal. Chamar de novo com o servidor no ar não faz nada.
    func start(name: String) {
        self.name = name
        guard listener == nil else { return }
        let params = NWParameters.tcp
        params.includePeerToPeer = false
        guard let l = try? NWListener(using: params) else { return again() }
        l.service = NWListener.Service(name: name, type: Self.service)
        l.newConnectionHandler = { [weak self] c in self?.serve(c) }
        l.stateUpdateHandler = { [weak self, weak l] st in
            guard let self = self, let l = l, self.listener === l else { return }
            switch st {
            case .ready: self.retry = 0
            case .failed:
                self.listener = nil
                l.cancel()
                self.again()
            default: break
            }
        }
        listener = l
        l.start(queue: .main)
    }

    func stop() {
        name = ""
        let l = listener
        listener = nil
        l?.cancel()
    }

    private func again() {
        retry += 1
        guard retry <= 5 else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + Double(retry) * 2) {
            if self.listener == nil, !self.name.isEmpty { self.start(name: self.name) }
        }
    }

    private func serve(_ c: NWConnection) {
        var buffer = Data()
        var answered = false
        let answer: (Int, [String: Any]) -> Void = { code, json in
            if answered { return }
            answered = true
            let body = (try? JSONSerialization.data(withJSONObject: json)) ?? Data("{}".utf8)
            let head = "HTTP/1.1 \(code) \(code == 200 ? "OK" : "Error")\r\nContent-Type: application/json\r\n"
                + "Content-Length: \(body.count)\r\nConnection: close\r\n\r\n"
            c.send(content: Data(head.utf8) + body, contentContext: .finalMessage, isComplete: true,
                   completion: .contentProcessed { _ in
                       DispatchQueue.main.asyncAfter(deadline: .now() + 2) { c.cancel() }
                   })
        }
        func read() {
            c.receive(minimumIncompleteLength: 1, maximumLength: 65536) { data, _, complete, error in
                if let data = data { buffer.append(data) }
                switch Self.parse(buffer) {
                case .bad(let code): return answer(code, ["ok": false, "error": "pedido inválido"])
                case .more:
                    if complete || error != nil { c.cancel() } else { read() }
                case .done(let path, let body):
                    guard let handler = self.onRequest else { return answer(503, ["ok": false, "error": "app ocupado"]) }
                    handler(path, body) { json in DispatchQueue.main.async { answer(200, json) } }
                }
            }
        }
        c.stateUpdateHandler = { st in if case .failed = st { c.cancel() } }
        c.start(queue: .main)
        read()
        // Ninguém segura uma conexão aberta para sempre.
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { if !answered { answered = true; c.cancel() } }
    }

    enum Parsed {
        case more
        case bad(Int)
        case done(String, [String: Any])
    }

    /// Só GET /info e POST /sync*; o resto é recusado sem chegar ao JS.
    static func parse(_ d: Data) -> Parsed {
        guard let end = d.range(of: Data("\r\n\r\n".utf8)) else { return d.count > 16384 ? .bad(431) : .more }
        let lines = String(decoding: d[..<end.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
        let first = lines[0].split(separator: " ")
        guard first.count >= 2 else { return .bad(400) }
        let path = String(first[1])
        if first[0] == "GET" { return path == "/info" ? .done(path, [:]) : .bad(404) }
        guard first[0] == "POST", ["/sync", "/sync/pair", "/sync/pair/start"].contains(path) else { return .bad(404) }
        var length = 0
        for l in lines.dropFirst() where l.lowercased().hasPrefix("content-length:") {
            length = Int(l.dropFirst(15).trimmingCharacters(in: .whitespaces)) ?? -1
        }
        guard length >= 0, length <= maxBody else { return .bad(413) }
        let body = d[end.upperBound...]
        if body.count < length { return .more }
        guard let json = (try? JSONSerialization.jsonObject(with: Data(body.prefix(length)))) as? [String: Any] else { return .bad(400) }
        return .done(path, json)
    }
}
