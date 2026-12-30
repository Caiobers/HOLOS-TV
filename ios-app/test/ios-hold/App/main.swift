// Uma tela só com o WKWebView, igual à do app: a página vem do servidor da prova.
import UIKit
import WebKit

class VC: UIViewController {
  override func viewDidLoad() {
    let web = WKWebView(frame: view.bounds)
    web.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    web.scrollView.contentInsetAdjustmentBehavior = .never
    view.addSubview(web)
    web.load(URLRequest(url: URL(string: ProcessInfo.processInfo.environment["PAGINA"]!)!))
  }
}

class Delegate: UIResponder, UIApplicationDelegate {
  var window: UIWindow?
  func application(_ a: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
    window = UIWindow(frame: UIScreen.main.bounds)
    window?.rootViewController = VC()
    window?.makeKeyAndVisible()
    return true
  }
}

UIApplicationMain(CommandLine.argc, CommandLine.unsafeArgv, nil, NSStringFromClass(Delegate.self))
