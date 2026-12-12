import SwiftUI
import Capacitor
import AVKit
import AVFoundation

public struct CapacitorView: UIViewControllerRepresentable {
    public func makeUIViewController(context: Context) -> CAPBridgeViewController {
        HolosBridgeViewController()
    }

    public func updateUIViewController(_ vc: CAPBridgeViewController, context: Context) {}
}

/// Ponte do Capacitor com o player nativo registrado (fica neste arquivo para não precisar
/// mexer no project.pbxproj).
class HolosBridgeViewController: CAPBridgeViewController {
    override func capacitorDidLoad() {
        // Barra de status clara no app; os players a escondem (tela cheia de verdade).
        bridge?.statusBarStyle = .lightContent
        super.capacitorDidLoad()
        bridge?.registerPluginInstance(NativePlayerPlugin())
    }

    override func webViewConfiguration(for instanceConfiguration: InstanceConfiguration) -> WKWebViewConfiguration {
        let config = super.webViewConfiguration(for: instanceConfiguration)
        config.allowsInlineMediaPlayback = true
        config.allowsPictureInPictureMediaPlayback = true
        config.allowsAirPlayForMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        return config
    }
}

/// Player em tela cheia com AVPlayerViewController: HLS (.m3u8) e MP4/MOV, Picture-in-Picture,
/// AirPlay e rotação. Chamado do JS por `NativePlayer.play({ url, title, startAt, live })`;
/// a promessa só resolve quando o usuário fecha o player, com { position, duration }.
@objc(NativePlayerPlugin)
public class NativePlayerPlugin: CAPPlugin, CAPBridgedPlugin, AVPlayerViewControllerDelegate {
    public let identifier = "NativePlayerPlugin"
    public let jsName = "NativePlayer"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "play", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "stop", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "probe", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "haptic", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "check", returnType: CAPPluginReturnPromise)
    ]

    /// Mensagem de erro detalhada (para o diagnóstico): erro do AVPlayer, código e o HTTP do servidor.
    static func describe(_ item: AVPlayerItem, url: URL) -> String {
        var parts: [String] = []
        if let e = item.error as NSError? {
            parts.append("\(e.localizedDescription) [\(e.domain) \(e.code)]")
            if let u = e.userInfo[NSUnderlyingErrorKey] as? NSError {
                parts.append("causa: \(u.localizedDescription) [\(u.domain) \(u.code)]")
            }
        }
        if let ev = item.errorLog()?.events.last {
            parts.append("HTTP \(ev.errorStatusCode) \(ev.errorComment ?? "")")
        }
        parts.append("arquivo .\(url.pathExtension.isEmpty ? "?" : url.pathExtension)")
        return parts.joined(separator: " · ")
    }

    /// Diagnóstico: abre a URL com o mesmo User-Agent e devolve só o cabeçalho da resposta
    /// (status HTTP, tipo do conteúdo e endereço final depois de redirecionamentos).
    @objc func check(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("URL inválida")
            return
        }
        HeaderProbe.run(url: url, userAgent: NativePlayerPlugin.agent(call.getString("ua"))) { res in
            call.resolve(res)
        }
    }

    /// Vibração leve do Taptic Engine (favoritar, adicionar à lista, menus).
    @objc func haptic(_ call: CAPPluginCall) {
        let style = call.getString("style") ?? "light"
        DispatchQueue.main.async {
            switch style {
            case "success":
                UINotificationFeedbackGenerator().notificationOccurred(.success)
            case "medium":
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            default:
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
            call.resolve()
        }
    }

    /// Mesmo User-Agent do Holos TV do Android: muitos servidores IPTV só liberam players conhecidos
    /// e recusam o "AppleCoreMedia" padrão do AVPlayer (o vídeo não abria no iPad por isso).
    static let userAgent = "VLC/3.0.20 LibVLC/3.0.20"

    static let safariAgent = "Mozilla/5.0 (iPad; CPU OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    /// ua: "vlc" (padrão), "safari" ou "none" (o AppleCoreMedia do próprio iOS).
    static func agent(_ ua: String?) -> String? {
        switch ua ?? "vlc" {
        case "none": return nil
        case "safari": return safariAgent
        default: return userAgent
        }
    }

    static func asset(_ url: URL, ua: String? = nil) -> AVURLAsset {
        guard let agent = agent(ua) else { return AVURLAsset(url: url) }
        var opts: [String: Any] = ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": agent]]
        if #available(iOS 16.0, *) {
            opts[AVURLAssetHTTPUserAgentKey] = agent
        }
        return AVURLAsset(url: url, options: opts)
    }

    /// Duração de um vídeo sem tocar (para mostrar o tempo dos episódios). Resolve { duration } em segundos.
    @objc func probe(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("URL inválida")
            return
        }
        let asset = NativePlayerPlugin.asset(url, ua: call.getString("ua"))
        asset.loadValuesAsynchronously(forKeys: ["duration"]) {
            var err: NSError?
            if asset.statusOfValue(forKey: "duration", error: &err) == .loaded {
                let d = CMTimeGetSeconds(asset.duration)
                call.resolve(["duration": d.isFinite ? d : 0])
            } else {
                call.reject(err?.localizedDescription ?? "Sem duração")
            }
        }
    }

    private var controller: HolosPlayerViewController?
    private var player: AVPlayer?
    private var pendingCall: CAPPluginCall?
    private var timeObserver: Any?
    private var statusObserver: NSKeyValueObservation?
    private var inPip = false
    private var didSeek = false
    private var ended = false
    private var endObserver: NSObjectProtocol?
    private var rateObserver: NSKeyValueObservation?
    private var idleMinutes = 0
    private var idleTimer: Timer?
    private var idleCloseTimer: Timer?
    private weak var idleAlert: UIAlertController?

    @objc func play(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("URL inválida")
            return
        }
        let startAt = call.getDouble("startAt") ?? 0
        let title = call.getString("title") ?? ""
        let live = call.getBool("live") ?? false
        let idleMin = call.getInt("idleMin") ?? 0
        let ua = call.getString("ua")

        DispatchQueue.main.async {
            // Em Picture-in-Picture: troca o conteúdo da janelinha (outro canal ou título) em vez de abrir outro player.
            if self.inPip, let player = self.player, let old = self.pendingCall {
                self.swapInPip(player: player, old: old, call: call, url: url, title: title, live: live, startAt: startAt, ua: ua)
                return
            }
            self.finish(error: nil)

            let session = AVAudioSession.sharedInstance()
            try? session.setCategory(.playback, mode: .moviePlayback)
            try? session.setActive(true)

            let item = AVPlayerItem(asset: NativePlayerPlugin.asset(url, ua: ua))
            item.preferredForwardBufferDuration = live ? 4 : 0
            let titleItem = AVMutableMetadataItem()
            titleItem.identifier = .commonIdentifierTitle
            titleItem.value = title as NSString
            titleItem.extendedLanguageTag = "und"
            item.externalMetadata = [titleItem]

            let player = AVPlayer(playerItem: item)
            player.allowsExternalPlayback = true
            self.player = player
            self.pendingCall = call
            self.didSeek = startAt < 2 || live
            self.ended = false
            self.idleMinutes = idleMin

            // Fim do vídeo: fecha sozinho e avisa o JS (ended) para oferecer o próximo episódio.
            if !live {
                self.endObserver = NotificationCenter.default.addObserver(
                    forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
                ) { [weak self] _ in
                    guard let self = self else { return }
                    self.ended = true
                    self.finish(error: nil)
                }
            }
            // "Tem alguém assistindo?": pausado por idleMin minutos, pergunta; sem resposta em 5 min, fecha.
            self.rateObserver = player.observe(\.timeControlStatus, options: [.new]) { [weak self] p, _ in
                DispatchQueue.main.async { self?.idleChanged(paused: p.timeControlStatus == .paused) }
            }

            self.statusObserver = item.observe(\.status, options: [.new]) { [weak self] it, _ in
                DispatchQueue.main.async {
                    guard let self = self else { return }
                    if it.status == .failed {
                        self.finish(error: NativePlayerPlugin.describe(it, url: url))
                    } else if it.status == .readyToPlay && !self.didSeek {
                        self.didSeek = true
                        player.seek(to: CMTime(seconds: startAt, preferredTimescale: 600))
                    }
                }
            }
            // Servidor que não responde: em vez de tela preta eterna, fecha com o motivo depois de 30 s.
            DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [weak self] in
                guard let self = self, self.pendingCall === call, item.status != .readyToPlay else { return }
                self.finish(error: "Tempo esgotado: o vídeo não começou em 30 s · " + NativePlayerPlugin.describe(item, url: url))
            }
            self.timeObserver = player.addPeriodicTimeObserver(
                forInterval: CMTime(seconds: 10, preferredTimescale: 1), queue: .main
            ) { [weak self] _ in
                guard let self = self else { return }
                self.notifyListeners("progress", data: self.state())
            }

            let vc = HolosPlayerViewController()
            vc.player = player
            vc.delegate = self
            vc.allowsPictureInPicturePlayback = true
            vc.canStartPictureInPictureAutomaticallyFromInline = true
            vc.updatesNowPlayingInfoCenter = true
            vc.entersFullScreenWhenPlaybackBegins = true
            vc.modalPresentationStyle = .fullScreen
            vc.onClose = { [weak self] in
                guard let self = self, !self.inPip else { return }
                self.finish(error: nil)
            }
            self.controller = vc
            self.bridge?.viewController?.present(vc, animated: true) {
                player.play()
            }
        }
    }

    private func swapInPip(player: AVPlayer, old: CAPPluginCall, call: CAPPluginCall, url: URL, title: String, live: Bool, startAt: Double, ua: String?) {
        let result = state()
        if let o = endObserver { NotificationCenter.default.removeObserver(o) }
        endObserver = nil
        statusObserver?.invalidate()
        statusObserver = nil
        stopIdle()

        let item = AVPlayerItem(asset: NativePlayerPlugin.asset(url, ua: ua))
        item.preferredForwardBufferDuration = live ? 4 : 0
        let titleItem = AVMutableMetadataItem()
        titleItem.identifier = .commonIdentifierTitle
        titleItem.value = title as NSString
        titleItem.extendedLanguageTag = "und"
        item.externalMetadata = [titleItem]

        pendingCall = call
        didSeek = startAt < 2 || live
        ended = false
        if !live {
            endObserver = NotificationCenter.default.addObserver(
                forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
            ) { [weak self] _ in
                guard let self = self else { return }
                self.ended = true
                self.finish(error: nil)
            }
        }
        statusObserver = item.observe(\.status, options: [.new]) { [weak self] it, _ in
            DispatchQueue.main.async {
                guard let self = self, self.pendingCall === call else { return }
                if it.status == .failed {
                    self.finish(error: NativePlayerPlugin.describe(it, url: url))
                } else if it.status == .readyToPlay && !self.didSeek {
                    self.didSeek = true
                    player.seek(to: CMTime(seconds: startAt, preferredTimescale: 600))
                }
            }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [weak self] in
            guard let self = self, self.pendingCall === call, item.status != .readyToPlay else { return }
            self.finish(error: "Tempo esgotado: o vídeo não começou em 30 s · " + NativePlayerPlugin.describe(item, url: url))
        }
        player.replaceCurrentItem(with: item)
        player.play()
        // O título anterior termina aqui (o JS salva o progresso dele); o novo segue na mesma janelinha.
        old.resolve(result.merging(["replaced": true]) { $1 })
    }

    @objc func stop(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.controller?.dismiss(animated: true)
            self.finish(error: nil)
            call.resolve()
        }
    }

    private func state() -> [String: Any] {
        guard let p = player, let item = p.currentItem else { return ["position": 0, "duration": 0, "ended": ended] }
        let pos = CMTimeGetSeconds(p.currentTime())
        let dur = CMTimeGetSeconds(item.duration)
        return [
            "position": pos.isFinite ? pos : 0,
            "duration": dur.isFinite ? dur : 0,
            "ended": ended
        ]
    }

    private func stopIdle() {
        idleTimer?.invalidate()
        idleTimer = nil
        idleCloseTimer?.invalidate()
        idleCloseTimer = nil
        if let a = idleAlert, a.presentingViewController != nil { a.dismiss(animated: true) }
        idleAlert = nil
    }

    private func idleChanged(paused: Bool) {
        guard idleMinutes > 0, pendingCall != nil else { return }
        if !paused {
            stopIdle()
            return
        }
        if idleTimer != nil || idleAlert != nil { return }
        idleTimer = Timer.scheduledTimer(withTimeInterval: TimeInterval(idleMinutes * 60), repeats: false) { [weak self] _ in
            self?.askIdle()
        }
    }

    private func askIdle() {
        idleTimer = nil
        guard let vc = controller, vc.presentingViewController != nil, !inPip else { return }
        let alert = UIAlertController(
            title: "Tem alguém assistindo?",
            message: "Sem resposta em 5 minutos, o vídeo fecha.",
            preferredStyle: .alert
        )
        alert.addAction(UIAlertAction(title: "Continuar assistindo", style: .default) { [weak self] _ in
            self?.idleCloseTimer?.invalidate()
            self?.idleCloseTimer = nil
            self?.idleAlert = nil
            self?.player?.play()
        })
        alert.addAction(UIAlertAction(title: "Fechar", style: .cancel) { [weak self] _ in
            self?.idleAlert = nil
            self?.finish(error: nil)
        })
        idleAlert = alert
        vc.present(alert, animated: true)
        idleCloseTimer = Timer.scheduledTimer(withTimeInterval: 300, repeats: false) { [weak self] _ in
            self?.finish(error: nil)
        }
    }

    /// Fecha tudo e responde a chamada pendente (com o progresso ou com o erro).
    private func finish(error: String?) {
        guard let call = pendingCall else { return }
        let result = state()
        pendingCall = nil
        if let obs = timeObserver { player?.removeTimeObserver(obs) }
        timeObserver = nil
        statusObserver?.invalidate()
        statusObserver = nil
        rateObserver?.invalidate()
        rateObserver = nil
        if let o = endObserver { NotificationCenter.default.removeObserver(o) }
        endObserver = nil
        idleTimer?.invalidate()
        idleTimer = nil
        idleCloseTimer?.invalidate()
        idleCloseTimer = nil
        idleAlert = nil
        player?.pause()
        player = nil
        inPip = false
        if let vc = controller {
            vc.onClose = nil
            // Dispensa pelo VC que apresentou: fecha também o alerta "Tem alguém assistindo?" se estiver aberto.
            if let host = vc.presentingViewController { host.dismiss(animated: true) }
        }
        controller = nil
        if let error = error {
            call.reject(error)
        } else {
            call.resolve(result)
        }
    }

    // MARK: Picture-in-Picture

    public func playerViewControllerWillStartPictureInPicture(_ playerViewController: AVPlayerViewController) {
        inPip = true
    }

    public func playerViewControllerDidStopPictureInPicture(_ playerViewController: AVPlayerViewController) {
        inPip = false
        // Fechou o PiP no "X" sem voltar ao app: encerra e salva o progresso.
        if controller?.presentingViewController == nil {
            finish(error: nil)
        }
    }

    public func playerViewController(
        _ playerViewController: AVPlayerViewController,
        restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void
    ) {
        guard let vc = controller, vc.presentingViewController == nil, let host = bridge?.viewController else {
            completionHandler(true)
            return
        }
        host.present(vc, animated: true) { completionHandler(true) }
    }
}

/// Só para saber quando o usuário fechou o player.
class HolosPlayerViewController: AVPlayerViewController {
    var onClose: (() -> Void)?

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if presentingViewController == nil {
            onClose?()
        }
    }
}

/// Lê só o cabeçalho HTTP de uma URL (cancela assim que a resposta chega; serve para streams infinitos).
final class HeaderProbe: NSObject, URLSessionDataDelegate {
    private var done: (([String: Any]) -> Void)?
    private var session: URLSession?
    private var timer: Timer?
    private var redirects: [String] = []

    static func run(url: URL, userAgent: String?, done: @escaping ([String: Any]) -> Void) {
        let p = HeaderProbe()
        p.done = done
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 15
        let s = URLSession(configuration: cfg, delegate: p, delegateQueue: .main)
        p.session = s
        var req = URLRequest(url: url)
        if let ua = userAgent { req.setValue(ua, forHTTPHeaderField: "User-Agent") }
        s.dataTask(with: req).resume()
        p.timer = Timer.scheduledTimer(withTimeInterval: 20, repeats: false) { _ in p.finish(["ok": false, "error": "Tempo esgotado (20 s)"]) }
    }

    private func finish(_ r: [String: Any]) {
        timer?.invalidate()
        guard let d = done else { return }
        done = nil
        session?.invalidateAndCancel()
        session = nil
        d(r)
    }

    private var pending: [String: Any]?

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let h = response as? HTTPURLResponse
        // Guarda e cancela; responde em didComplete, depois das métricas (IP do servidor final).
        pending = [
            "ok": (h?.statusCode ?? 0) < 400,
            "status": h?.statusCode ?? 0,
            "type": response.mimeType ?? "",
            "final": response.url?.absoluteString ?? ""
        ]
        completionHandler(.cancel)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didFinishCollecting metrics: URLSessionTaskMetrics) {
        if let ip = metrics.transactionMetrics.last(where: { $0.remoteAddress != nil })?.remoteAddress {
            pending?["ip"] = ip
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        if let u = request.url?.absoluteString { redirects.append(u) }
        completionHandler(request)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let r = pending {
            finish(r)
            return
        }
        if let e = error as NSError? {
            var r: [String: Any] = ["ok": false, "error": "\(e.localizedDescription) [\(e.domain) \(e.code)]"]
            if let last = redirects.last { r["final"] = last }
            finish(r)
        }
    }
}
