import UIKit

// Prova no simulador: fecha um player e pede outro logo em seguida, como faz o "Próximo episódio".
// "antigo" = present direto (como era); "novo" = HolosPresent, o código real do app.
final class Player: UIViewController {
    init() { super.init(nibName: nil, bundle: nil); modalPresentationStyle = .fullScreen; modalTransitionStyle = .crossDissolve }
    required init?(coder: NSCoder) { fatalError() }
}
func out(_ s: String) { print(s); fflush(stdout) }

final class App: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    let host = UIViewController()
    var cases: [(String, Double)] = []
    var bad = 0

    func application(_ a: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = host
        window?.makeKeyAndVisible()
        for mode in ["antigo", "novo"] { for ms in [0.0, 30, 100, 200, 700] { cases.append((mode, ms)) } }
        after(1) { self.next() }
        return true
    }
    func after(_ s: Double, _ f: @escaping () -> Void) { DispatchQueue.main.asyncAfter(deadline: .now() + s, execute: f) }

    func next() {
        guard !cases.isEmpty else { out("FIM falhas_do_novo=\(bad)"); exit(bad == 0 ? 0 : 1) }
        let (mode, ms) = cases.removeFirst()
        let a = Player()
        host.present(a, animated: true) {
            self.after(0.3) {
                self.host.dismiss(animated: true)
                self.after(ms / 1000) {
                    let leaving = a.isBeingDismissed
                    let b = Player()
                    if mode == "novo" { HolosPresent.show(b, from: self.host) } else {
                        var top: UIViewController = self.host
                        while let p = top.presentedViewController { top = p }
                        top.present(b, animated: true)
                    }
                    self.after(2) {
                        let ok = b.viewIfLoaded?.window != nil && b.presentingViewController != nil
                        if mode == "novo" && !ok { self.bad += 1 }
                        out("\(mode) \(Int(ms))ms saindo=\(leaving) abriu=\(ok)")
                        self.host.dismiss(animated: false) { self.after(0.3) { self.next() } }
                    }
                }
            }
        }
    }
}
UIApplicationMain(CommandLine.argc, CommandLine.unsafeArgv, nil, NSStringFromClass(App.self))
