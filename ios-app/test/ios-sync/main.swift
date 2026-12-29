import Foundation
import Network

// Prova de rede do iPhone ↔ iPad: anuncia o servidor, acha pelo Bonjour e troca pedidos de verdade.
// Roda no Mac com o mesmo código do app (HolosSync.swift + HolosCast.swift). Ver run.sh.
var fails = 0
func check(_ ok: Bool, _ what: String) {
    print((ok ? "ok   " : "FALHA ") + what)
    if !ok { fails += 1 }
}
func wait(_ what: String, _ seconds: Double = 12, _ body: (@escaping () -> Void) -> Void) {
    var done = false
    body { done = true }
    let end = Date().addingTimeInterval(seconds)
    while !done && Date() < end { RunLoop.main.run(until: Date().addingTimeInterval(0.02)) }
    if !done { check(false, what + ": não respondeu") }
}
let server = HolosSyncServer.shared
let client = HolosCast.shared
var seen: [String] = []
server.onRequest = { path, body, reply in
    seen.append(path)
    if path == "/info" { return reply(["app": "holos", "id": "b"]) }
    // Responde depois, como o JS faz.
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { reply(["ok": true, "eco": body["payload"] as? String ?? ""]) }
}
var castList = 0
client.onDevices = { castList = max(castList, $0.filter { ($0["name"] as? String)?.contains("Prova") == true }.count) }
func find() -> String? {
    var id: String?
    wait("procurar") { done in
        client.findForSync(wait: 2.5) { list in
            id = list.first { ($0["kind"] as? String) == "peer" && ($0["name"] as? String) == "Holos TV Prova" }?["id"] as? String
            done()
        }
    }
    return id
}
func ask(_ id: String, _ method: String, _ path: String, _ body: [String: Any]? = nil) -> ([String: Any]?, String?) {
    var out: ([String: Any]?, String?) = (nil, nil)
    wait(path) { done in client.request(deviceId: id, method: method, path: path, body: body, timeout: 10) { out = ($0, $1); done() } }
    return out
}

server.start(name: "Holos TV Prova")
guard let id = find() else { check(false, "achou pelo Bonjour"); exit(1) }
check(true, "achou pelo Bonjour")
check(castList == 0, "não aparece no card de Transmitir")
check(ask(id, "GET", "/info").0?["id"] as? String == "b", "GET /info")
let big = String(repeating: "Série çã 🎬 ", count: 250_000) // uns 4 MB, em vários pacotes
check(ask(id, "POST", "/sync", ["payload": big]).0?["eco"] as? String == big, "POST /sync com 4 MB vai e volta inteiro")
seen = []
check(ask(id, "GET", "/outra").1 != nil && ask(id, "POST", "/control", ["a": 1]).1 != nil && seen.isEmpty, "outras rotas não chegam ao app")
server.stop()
check(find() == nil, "sai da rede ao parar")
server.start(name: "Holos TV Prova")
if let again = find() { check(ask(again, "GET", "/info").0?["id"] as? String == "b", "volta depois de parar") } else { check(false, "volta depois de parar") }
print("falhas=\(fails)")
exit(fails == 0 ? 0 : 1)
