import AVFoundation
import MediaPlayer
import UIKit

/// TESTE: controles na tela bloqueada enquanto o iPhone/iPad é o controle remoto da TV.
///
/// O iOS só mostra esse cartão para o app que está tocando som no aparelho. Como quem toca é a TV, o app toca um
/// áudio mudo, e só com a tela bloqueada ou o app fora da tela: com o app aberto nada disso roda. Com a TV
/// pausada o áudio mudo também pausa (o ícone fica certo e o app pode dormir); o toque no cartão acorda o app.
final class HolosCastCard {
    static let shared = HolosCastCard()

    /// Há um vídeo tocando neste aparelho (o cartão é dele, não da TV).
    var localVideo: () -> Bool = { false }

    private var last: [String: Any] = [:]
    private var lastAt = Date()
    private var holdUntil = Date.distantPast
    private var silent: AVAudioPlayer?
    private var showing = false
    private var startedAt = Date.distantPast
    private var art: MPMediaItemArtwork?
    private var artUrl = ""
    private var targets: [(MPRemoteCommand, Any)] = []
    private var watch: [NSObjectProtocol] = []

    private var state: String { last["state"] as? String ?? "" }
    private var paused: Bool { state == "paused" }
    private var duration: Double { number("duration") }
    private var isCast: Bool { (last["device"] as? [String: Any])?["kind"] as? String == "cast" }

    private func number(_ k: String) -> Double { (last[k] as? NSNumber)?.doubleValue ?? 0 }

    private func position() -> Double {
        let p = number("position") + (state == "playing" ? Date().timeIntervalSince(lastAt) : 0)
        return duration > 0 ? min(duration, p) : p
    }

    /// Cada estado da TV (HolosCast) passa por aqui, na thread principal.
    func update(_ st: [String: Any], image: String) {
        wire()
        guard st["active"] as? Bool == true else {
            last = [:]
            hide()
            return
        }
        loadArt(image)
        if Date() < holdUntil { return } // resposta de antes do último toque
        last = st
        lastAt = Date()
        if showing { refresh() }
    }

    private func wire() {
        guard watch.isEmpty else { return }
        let nc = NotificationCenter.default
        watch = [
            // Antes de sair da tela: já em segundo plano o iOS pode recusar o começo do áudio.
            nc.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in self?.show() },
            nc.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in self?.hide() },
            nc.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
                // Ligação ou alarme: volta só se o iOS disser que pode. Música de outro app fica com ela.
                guard let self = self, self.showing,
                      let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                      AVAudioSession.InterruptionType(rawValue: raw) == .ended,
                      let opt = n.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt,
                      AVAudioSession.InterruptionOptions(rawValue: opt).contains(.shouldResume) else { return }
                self.refresh()
            }
        ]
    }

    // MARK: Mostrar e esconder

    private func show() {
        guard !showing, !last.isEmpty, !localVideo() else { return }
        if silent == nil {
            silent = try? AVAudioPlayer(data: HolosCastCard.silence())
            silent?.numberOfLoops = -1
        }
        guard silent != nil else { return }
        showing = true
        HolosCast.shared.slow = true
        addCommands()
        // Começa tocando mesmo com a TV pausada: sem isso o iOS não entrega o cartão a este app.
        startAudio()
        startedAt = Date()
        refresh()
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) { [weak self] in self?.refresh() }
        HolosLog.add("Cartão da TV: áudio mudo \(silent?.isPlaying == true ? "ligado" : "recusado pelo iOS")")
    }

    private func hide() {
        guard showing else { return }
        showing = false
        HolosCast.shared.slow = false
        targets.forEach { $0.0.removeTarget($0.1) }
        targets = []
        silent?.stop()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        if !localVideo() { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
    }

    private func startAudio() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        do {
            try session.setActive(true)
        } catch {
            HolosLog.add("Cartão da TV: \(error.localizedDescription)")
        }
        silent?.play()
    }

    private func refresh() {
        guard showing else { return }
        // Google Cast precisa da conexão aberta, então ali o áudio mudo segue também na pausa.
        if paused && !isCast {
            if silent?.isPlaying == true && Date().timeIntervalSince(startedAt) > 1.5 { silent?.pause() }
        } else if silent?.isPlaying != true {
            startAudio()
        }
        let device = (last["device"] as? [String: Any])?["name"] as? String ?? "TV"
        let sub = last["subtitle"] as? String ?? ""
        let title = last["title"] as? String ?? ""
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: title.isEmpty ? "Holos TV" : title,
            MPMediaItemPropertyArtist: sub.isEmpty ? HolosCastCard.on(device) : "\(sub) · \(HolosCastCard.on(device))",
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.video.rawValue,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0,
            MPNowPlayingInfoPropertyPlaybackRate: state == "playing" ? 1.0 : 0.0
        ]
        let seekable = duration > 0
        if seekable {
            info[MPMediaItemPropertyPlaybackDuration] = duration
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = position()
        } else {
            info[MPNowPlayingInfoPropertyIsLiveStream] = true
        }
        if let a = art { info[MPMediaItemPropertyArtwork] = a }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        let c = MPRemoteCommandCenter.shared()
        c.skipForwardCommand.isEnabled = seekable
        c.skipBackwardCommand.isEnabled = seekable
        c.changePlaybackPositionCommand.isEnabled = seekable
    }

    /// "Na TV Sala", sem repetir quando o nome já começa com TV ("TV Caio e Luana").
    private static func on(_ device: String) -> String {
        let first = device.split(separator: " ").first.map { $0.lowercased() } ?? ""
        return (first == "tv" ? "Na " : "Na TV ") + device
    }

    // MARK: Botões

    private func addCommands() {
        let c = MPRemoteCommandCenter.shared()
        func on(_ cmd: MPRemoteCommand, _ run: @escaping (MPRemoteCommandEvent) -> Void) {
            cmd.isEnabled = true
            targets.append((cmd, cmd.addTarget { [weak self] e in
                guard let self = self, !self.last.isEmpty else { return .noActionableNowPlayingItem }
                DispatchQueue.main.async { run(e) }
                return .success
            }))
        }
        // O iOS decide o ícone pelo áudio do aparelho e pode errar: o botão sempre inverte o que a TV está fazendo.
        for cmd in [c.playCommand, c.pauseCommand, c.togglePlayPauseCommand] {
            on(cmd) { [weak self] _ in self?.toggle() }
        }
        c.skipForwardCommand.preferredIntervals = [10]
        c.skipBackwardCommand.preferredIntervals = [10]
        on(c.skipForwardCommand) { [weak self] _ in self?.seek(by: 10) }
        on(c.skipBackwardCommand) { [weak self] _ in self?.seek(by: -10) }
        on(c.changePlaybackPositionCommand) { [weak self] e in
            if let p = (e as? MPChangePlaybackPositionCommandEvent)?.positionTime { self?.seek(to: p) }
        }
    }

    private func toggle() {
        let p = position()
        let action = paused ? "play" : "pause"
        last["position"] = p
        last["state"] = paused ? "playing" : "paused"
        send(action, nil)
    }

    private func seek(by s: Double) { seek(to: position() + s) }

    private func seek(to p: Double) {
        guard duration > 0 else { return }
        let v = max(0, min(duration - 1, p))
        last["position"] = v
        send("seek", v)
    }

    /// Manda para a TV, já mostra o resultado e segura o app acordado até o comando sair.
    private func send(_ action: String, _ value: Double?) {
        lastAt = Date()
        holdUntil = Date().addingTimeInterval(1.2)
        var task = UIBackgroundTaskIdentifier.invalid
        let finish = {
            if task != .invalid { UIApplication.shared.endBackgroundTask(task) }
            task = .invalid
        }
        task = UIApplication.shared.beginBackgroundTask(withName: "Controle da TV", expirationHandler: finish)
        HolosCast.shared.control(action: action, value: value)
        DispatchQueue.main.asyncAfter(deadline: .now() + 8, execute: finish)
        refresh()
    }

    // MARK: Capa e áudio mudo

    private func loadArt(_ url: String) {
        guard url != artUrl else { return }
        artUrl = url
        art = nil
        guard let u = URL(string: url), u.scheme?.hasPrefix("http") == true else { return }
        URLSession.shared.dataTask(with: u) { [weak self] data, _, _ in
            guard let data = data, let img = UIImage(data: data) else { return }
            DispatchQueue.main.async {
                guard let self = self, self.artUrl == url else { return }
                self.art = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
                if self.showing { self.refresh() }
            }
        }.resume()
    }

    /// WAV de 10 s sem som (8 kHz, mono, 16 bits), feito na memória.
    private static func silence() -> Data {
        let rate = 8000, bytes = rate * 2 * 10
        var d = Data()
        func u32(_ v: Int) { withUnsafeBytes(of: UInt32(v).littleEndian) { d.append(contentsOf: $0) } }
        func u16(_ v: Int) { withUnsafeBytes(of: UInt16(v).littleEndian) { d.append(contentsOf: $0) } }
        d.append(contentsOf: Array("RIFF".utf8)); u32(36 + bytes)
        d.append(contentsOf: Array("WAVEfmt ".utf8)); u32(16); u16(1); u16(1)
        u32(rate); u32(rate * 2); u16(2); u16(16)
        d.append(contentsOf: Array("data".utf8)); u32(bytes)
        d.append(Data(count: bytes))
        return d
    }
}
