import Foundation
import Network
import UIKit
import Capacitor

/// Player do Holos TV com o motor do VLC. Toca MKV, AVI e qualquer formato que o AVPlayer não abre,
/// com faixas de áudio e legendas. Chamado do JS por
/// `VlcPlayer.play({ url, title, startAt, live, idleMin, userAgent })`; a promessa só resolve quando
/// o player fecha, com { position, duration, ended }. Erro antes de começar a tocar rejeita a promessa
/// (o JS então tenta o player da Apple).
@objc(HolosVlcPlugin)
public class HolosVlcPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "HolosVlcPlugin"
    public let jsName = "VlcPlayer"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "play", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "stop", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "available", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "proxy", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "playerLog", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "duration", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "cancelDuration", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "network", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "saveFile", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "download", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "cancelDownload", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "removeDownload", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "listDownloads", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "convertDownload", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "subsTest", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "fileUrl", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castBrowse", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castStopBrowse", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castPlay", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castControl", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castState", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castEnd", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castJoin", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "castLeave", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "syncFind", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "syncRequest", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "syncServe", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "syncReply", returnType: CAPPluginReturnPromise)
    ]

    private weak var screen: VlcPlayerViewController?

    @objc func available(_ call: CAPPluginCall) {
        call.resolve(["ok": true])
    }

    // MARK: Transmitir para a TV (Holos TV / Google Cast)

    private func wireCast() {
        if HolosCast.shared.onState != nil { return }
        HolosCast.shared.onDevices = { [weak self] list in self?.notifyListeners("castDevices", data: ["devices": list]) }
        HolosCast.shared.onState = { [weak self] st in
            self?.notifyListeners("castState", data: st)
            HolosCastCard.shared.update(st, image: HolosCast.shared.image)
        }
        // Player ou outra tela por cima do app: o som do aparelho é dela.
        HolosCastCard.shared.localVideo = { [weak self] in self?.bridge?.viewController?.presentedViewController != nil }
    }

    /// Procura TVs na rede; a lista chega no evento "castDevices" (e volta na hora com as já achadas).
    @objc func castBrowse(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.wireCast()
            HolosCast.shared.startBrowsing()
            call.resolve(["devices": HolosCast.shared.deviceList()])
        }
    }

    @objc func castStopBrowse(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            HolosCast.shared.stopBrowsing()
            call.resolve()
        }
    }

    /// { device, url, contentType, title, image, startAt, live, holos: {...} }
    @objc func castPlay(_ call: CAPPluginCall) {
        guard let device = call.getString("device") else { return call.reject("Escolha uma TV") }
        let opts = call.options as? [String: Any] ?? [:]
        DispatchQueue.main.async {
            self.wireCast()
            HolosCast.shared.play(deviceId: device, opts: opts) { err in
                if let err = err { call.reject(err) } else { call.resolve(HolosCast.shared.state()) }
            }
        }
    }

    /// { action: play|pause|seek|stop|volume, value }
    @objc func castControl(_ call: CAPPluginCall) {
        let action = call.getString("action") ?? ""
        let value = call.getDouble("value")
        DispatchQueue.main.async {
            HolosCast.shared.control(action: action, value: value)
            call.resolve()
        }
    }

    @objc func castState(_ call: CAPPluginCall) {
        DispatchQueue.main.async { call.resolve(HolosCast.shared.state()) }
    }

    @objc func castEnd(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            HolosCast.shared.end()
            call.resolve()
        }
    }

    /// Controla o que a TV já está tocando. { device, image } → estado
    @objc func castJoin(_ call: CAPPluginCall) {
        guard let device = call.getString("device") else { return call.reject("Escolha uma TV") }
        let image = call.getString("image") ?? ""
        DispatchQueue.main.async {
            self.wireCast()
            HolosCast.shared.join(deviceId: device, image: image) { err in
                if let err = err { call.reject(err) } else { call.resolve(HolosCast.shared.state()) }
            }
        }
    }

    /// Larga o controle sem parar a TV.
    @objc func castLeave(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            HolosCast.shared.end(silent: true)
            HolosCastCard.shared.update(["active": false], image: "")
            call.resolve()
        }
    }

    // MARK: Sincronizar com a TV (listas e histórico pela rede de casa)

    /// { wait } → { devices: [{id, name, kind:"holos"}] }
    @objc func syncFind(_ call: CAPPluginCall) {
        let wait = call.getDouble("wait") ?? 2.5
        DispatchQueue.main.async {
            HolosCast.shared.findForSync(wait: wait) { list in call.resolve(["devices": list]) }
        }
    }

    /// { device, method, path, body, timeout } → resposta JSON da TV. Erro de rede rejeita.
    @objc func syncRequest(_ call: CAPPluginCall) {
        guard let device = call.getString("device"), let path = call.getString("path") else { return call.reject("faltou a TV") }
        let method = call.getString("method") ?? "POST"
        let body = call.getObject("body") as [String: Any]?
        let timeout = call.getDouble("timeout") ?? 15
        DispatchQueue.main.async {
            HolosCast.shared.request(deviceId: device, method: method, path: path, body: method == "GET" ? nil : (body ?? [:]),
                                     timeout: timeout) { json, err in
                if let json = json, !json.isEmpty { call.resolve(json) } else { call.reject(err ?? "A TV não respondeu") }
            }
        }
    }

    // MARK: Backup

    /// Abre o menu de compartilhar do iOS com um arquivo de texto (Salvar em Arquivos, AirDrop…). { name, text } → { saved }
    @objc func saveFile(_ call: CAPPluginCall) {
        guard let text = call.getString("text") else { return call.reject("Arquivo vazio") }
        let name = ((call.getString("name") ?? "Holos TV.json") as NSString).lastPathComponent
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        do {
            try Data(text.utf8).write(to: file, options: .atomic)
        } catch {
            return call.reject(error.localizedDescription)
        }
        DispatchQueue.main.async {
            guard let host = self.bridge?.viewController else { return call.reject("Tela indisponível") }
            let sheet = UIActivityViewController(activityItems: [file], applicationActivities: nil)
            sheet.completionWithItemsHandler = { _, done, _, error in
                try? FileManager.default.removeItem(at: file)
                if let error = error { call.reject(error.localizedDescription) } else { call.resolve(["saved": done]) }
            }
            // No iPad o menu é um balão e precisa de um ponto de apoio.
            if let pop = sheet.popoverPresentationController {
                pop.sourceView = host.view
                pop.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 1, height: 1)
                pop.permittedArrowDirections = []
            }
            HolosPresent.show(sheet, from: host)
        }
    }

    // MARK: Atender outro iPhone/iPad (sincronizar sem a TV)

    private var syncName = "" // vazio = não atende
    private var syncWaiting: [String: ([String: Any]) -> Void] = [:]
    private var syncWatch: [NSObjectProtocol] = []

    /// { on, name }: atende (ou para de atender) outros iPhones/iPads. Cada pedido chega no evento "syncServe"
    /// { id, path, body, busy } e o JS responde com syncReply. busy: há um vídeo ou outra tela por cima do app.
    @objc func syncServe(_ call: CAPPluginCall) {
        let on = call.getBool("on") ?? false
        let name = call.getString("name") ?? "Holos TV"
        DispatchQueue.main.async {
            self.syncName = on ? name : ""
            self.wireSync()
            if !on {
                HolosSyncServer.shared.stop()
            } else if UIApplication.shared.applicationState != .background {
                HolosSyncServer.shared.start(name: name)
            }
            call.resolve()
        }
    }

    /// { id, body }
    @objc func syncReply(_ call: CAPPluginCall) {
        let id = call.getString("id") ?? ""
        let body = call.getObject("body") as [String: Any]? ?? [:]
        DispatchQueue.main.async {
            self.syncWaiting.removeValue(forKey: id)?(body)
            call.resolve()
        }
    }

    private func wireSync() {
        guard syncWatch.isEmpty else { return }
        HolosSyncServer.shared.onRequest = { [weak self] path, body, reply in
            guard let self = self else { return reply(["ok": false, "error": "app ocupado"]) }
            let id = UUID().uuidString
            self.syncWaiting[id] = reply
            self.notifyListeners("syncServe", data: ["id": id, "path": path, "body": body,
                                                     "busy": self.bridge?.viewController?.presentedViewController != nil])
            DispatchQueue.main.asyncAfter(deadline: .now() + 30) { self.syncWaiting[id] = nil }
        }
        // Suspenso, o iOS derruba o servidor sem avisar: sai da rede ao ir para segundo plano e volta com o app.
        let nc = NotificationCenter.default
        syncWatch = [
            nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
                HolosSyncServer.shared.stop()
            },
            nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
                if let n = self?.syncName, !n.isEmpty { HolosSyncServer.shared.start(name: n) }
            }
        ]
    }

    // MARK: Downloads (ver offline)

    private func wireDownloads() {
        if HolosDownloads.shared.onEvent != nil { return }
        HolosDownloads.shared.onEvent = { [weak self] ev in
            self?.notifyListeners("download", data: ev)
        }
    }

    /// Começa a baixar. { key, file, url, userAgent }; o progresso chega no evento "download".
    @objc func download(_ call: CAPPluginCall) {
        guard let key = call.getString("key"), let file = call.getString("file"),
              let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("Parâmetros inválidos")
            return
        }
        DispatchQueue.main.async {
            self.wireDownloads()
            HolosDownloads.shared.start(key: key, file: file, url: url, userAgent: call.getString("userAgent") ?? "VLC/3.0.20 LibVLC/3.0.20",
                                        compat: call.getBool("compat") ?? false)
            call.resolve()
        }
    }

    /// Confere a chave (e o login) do OpenSubtitles. { key, user, pass } → { ok, error }
    @objc func subsTest(_ call: CAPPluginCall) {
        var cfg = HolosSubsConfig()
        cfg.key = call.getString("key") ?? ""
        cfg.user = call.getString("user") ?? ""
        cfg.pass = call.getString("pass") ?? ""
        DispatchQueue.main.async {
            HolosSubs.test(cfg) { err in
                call.resolve(["ok": err == nil, "error": err ?? ""])
            }
        }
    }

    /// Converte um download já feito para MP4 (compatível com AirPlay/Google Cast). { key, file }
    @objc func convertDownload(_ call: CAPPluginCall) {
        guard let key = call.getString("key"), let file = call.getString("file") else {
            call.reject("Parâmetros inválidos")
            return
        }
        DispatchQueue.main.async {
            self.wireDownloads()
            HolosDownloads.shared.convert(key: key, file: file)
            call.resolve()
        }
    }

    @objc func cancelDownload(_ call: CAPPluginCall) {
        let key = call.getString("key") ?? ""
        DispatchQueue.main.async {
            HolosDownloads.shared.cancel(key: key)
            call.resolve()
        }
    }

    @objc func removeDownload(_ call: CAPPluginCall) {
        HolosDownloads.shared.remove(file: call.getString("file") ?? "")
        call.resolve()
    }

    /// Arquivos que existem de verdade no iPad e os downloads em andamento.
    @objc func listDownloads(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.wireDownloads()
            call.resolve(["files": HolosDownloads.shared.list(), "active": HolosDownloads.shared.active()])
        }
    }

    /// Endereço file:// atual de um arquivo baixado (muda a cada atualização do app).
    @objc func fileUrl(_ call: CAPPluginCall) {
        let u = HolosDownloads.url(for: call.getString("file") ?? "")
        call.resolve(["url": u.absoluteString, "exists": FileManager.default.fileExists(atPath: u.path)])
    }

    /// Endereço local (127.0.0.1) que busca o vídeo pela conexão do app. Resolve { url }.
    @objc func proxy(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("URL inválida")
            return
        }
        let ua = call.getString("userAgent") ?? "VLC/3.0.20 LibVLC/3.0.20"
        HolosProxy.shared.local(for: url, userAgent: ua, lan: call.getBool("lan") ?? false) { local in
            if let local = local {
                call.resolve(["url": local.absoluteString])
            } else {
                call.reject("Proxy local indisponível")
            }
        }
    }

    /// Quedas e trocas de conexão recentes, para o Diagnóstico. { lines: ["25/12 20:10:03|texto"] }
    @objc func playerLog(_ call: CAPPluginCall) {
        call.resolve(["lines": HolosLog.all()])
    }

    // MARK: Tempo dos episódios (sem tocar)

    /// { url, userAgent } → { duration } em segundos. Lê só o cabeçalho do vídeo, em qualquer formato.
    @objc func duration(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else { return call.reject("URL inválida") }
        let ua = call.getString("userAgent") ?? "VLC/3.0.20 LibVLC/3.0.20"
        HolosProxy.shared.local(for: url, userAgent: ua) { local in
            DispatchQueue.main.async {
                guard let local = local else { return call.reject("Proxy local indisponível") }
                HolosDuration.read(local) { sec in
                    if sec > 0 { call.resolve(["duration": sec]) } else { call.reject("Sem duração") }
                }
            }
        }
    }

    @objc func cancelDuration(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            HolosDuration.cancel()
            call.resolve()
        }
    }

    /// { wifi }: há internet por uma rede que não é a do celular nem um roteador pessoal.
    @objc func network(_ call: CAPPluginCall) {
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { path in
            monitor.pathUpdateHandler = nil
            monitor.cancel()
            call.resolve(["wifi": path.status == .satisfied && !path.isExpensive && !path.isConstrained])
        }
        monitor.start(queue: DispatchQueue.global(qos: .utility))
    }

    @objc func play(_ call: CAPPluginCall) {
        guard let raw = call.getString("url"), let url = URL(string: raw) else {
            call.reject("URL inválida")
            return
        }
        var options = VlcPlayerViewController.Options(
            url: url,
            title: call.getString("title") ?? "",
            startAt: call.getDouble("startAt") ?? 0,
            live: call.getBool("live") ?? false,
            idleMin: call.getInt("idleMin") ?? 0,
            userAgent: call.getString("userAgent") ?? "VLC/3.0.20 LibVLC/3.0.20",
            airplayHandoff: call.getBool("airplayHandoff") ?? false
        )
        options.upNext = call.getString("upNext")
        options.upNextSeries = call.getString("upNextSeries") ?? ""
        options.upNextSec = call.getInt("upNextSec") ?? 0
        options.subSize = call.getInt("subSize") ?? 0
        options.subColor = call.getInt("subColor") ?? 0xFFFFFF
        options.audioLang = call.getString("audioLang") ?? ""
        if let subs = call.getObject("subs") {
            options.subs = subs.reduce(into: [String: Any]()) { $0[$1.key] = $1.value }
        }
        DispatchQueue.main.async {
            self.screen?.close(error: nil)
            let vc = VlcPlayerViewController(options: options)
            vc.onProgress = { [weak self] state in
                self?.notifyListeners("progress", data: state)
            }
            vc.onFinish = { result, error in
                if let error = error {
                    call.reject(error)
                } else {
                    call.resolve(result)
                }
            }
            self.screen = vc
            guard let host = self.bridge?.viewController else {
                call.reject("Sem tela para abrir o player")
                return
            }
            // onFinish some quando o player fecha: se fechou durante a espera, não abre mais.
            HolosPresent.show(vc, from: host, still: { vc.onFinish != nil })
        }
    }

    @objc func stop(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.screen?.close(error: nil)
            call.resolve()
        }
    }
}
