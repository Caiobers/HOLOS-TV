// Dedo de verdade (XCUITest): segura o destaque e uma capa por tempos diferentes, solta e vê se o menu fica.
import XCTest

final class HoldTests: XCTestCase {
  let app = XCUIApplication()

  func hold(_ versao: String, aba: String, em p: CGVector, por s: Double, tremor: CGFloat = 0) -> (ficou: Bool, abriu: Bool) {
    let caso = "\(versao)-\(aba.isEmpty ? "destaque" : aba)-\(s)s\(tremor > 0 ? "-tremor" : "")"
    var c = URLComponents(string: "http://127.0.0.1:8099/\(versao)/")!
    c.queryItems = [.init(name: "aba", value: aba), .init(name: "caso", value: caso)]
    app.launchEnvironment = ["PAGINA": c.url!.absoluteString]
    app.launch()
    sleep(5)
    let a = app.coordinate(withNormalizedOffset: p)
    if tremor > 0 { a.press(forDuration: s, thenDragTo: a.withOffset(CGVector(dx: tremor, dy: tremor)), withVelocity: .slow, thenHoldForDuration: 0.1) } else { a.press(forDuration: s) }
    sleep(1)
    let cancelar = app.webViews.buttons["Cancelar"]
    let ficou = cancelar.exists
    let foto = XCTAttachment(screenshot: app.screenshot())
    foto.name = caso
    foto.lifetime = .keepAlways
    add(foto)
    var abriu = false
    if ficou {
      app.webViews.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Ir para' OR label BEGINSWITH 'Ver detalhes'")).firstMatch.tap()
      sleep(1)
      abriu = !cancelar.exists
    }
    print("RESULTADO \(caso): menu \(ficou ? "ficou" : "FECHOU SOZINHO") opção \(abriu ? "abriu" : "não abriu")")
    return (ficou, abriu)
  }

  func casos(_ versao: String) -> [Bool] {
    var r: [Bool] = []
    for (aba, p) in [("", CGVector(dx: 0.5, dy: 0.2)), ("Filmes", CGVector(dx: 0.2, dy: 0.45)), ("Séries", CGVector(dx: 0.2, dy: 0.45))] {
      for s in [0.7, 1.0, 2.0] { let x = hold(versao, aba: aba, em: p, por: s); r.append(x.ficou && x.abriu) }
      let x = hold(versao, aba: aba, em: p, por: 1.0, tremor: 4)
      r.append(x.ficou && x.abriu)
    }
    // O destaque troca a cada 8 s: troca com o dedo ainda nele.
    let x = hold(versao, aba: "", em: CGVector(dx: 0.5, dy: 0.2), por: 9)
    r.append(x.ficou && x.abriu)
    return r
  }

  func testAntes() { print("ANTES falhas=\(casos("antes").filter { !$0 }.count)") }
  func testNovo() { XCTAssertEqual(casos("novo").filter { !$0 }.count, 0) }
}
