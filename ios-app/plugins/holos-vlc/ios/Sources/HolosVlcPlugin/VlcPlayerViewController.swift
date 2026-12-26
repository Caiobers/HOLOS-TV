import UIKit
import AVFoundation
import AVKit
import VLCKitSPM

/// Tela do player com o motor do VLC e controles no visual do player da Apple (Liquid Glass):
/// fechar e AirPlay no alto, retroceder/play/avançar no centro, título e barra de progresso de vidro
/// embaixo, menu nativo de Áudio e Legendas e de Velocidade. Toque mostra/esconde; toque duplo nas
/// laterais pula 10 s; deslizar na metade esquerda muda o brilho e, na direita, para baixo fecha.
final class VlcPlayerViewController: UIViewController, UIGestureRecognizerDelegate, AVRoutePickerViewDelegate {
    struct Options {
        let url: URL
        let title: String
        let startAt: Double
        let live: Bool
        let idleMin: Int
        let userAgent: String
        let airplayHandoff: Bool
        /// Próximo episódio ("T1E3 · Título"): card por cima do vídeo nos últimos upNextSec segundos.
        var upNext: String? = nil
        var upNextSeries: String = ""
        var upNextSec: Int = 0
        /// Legendas: chave do OpenSubtitles, nome/ano/episódio para buscar e a escolha guardada deste título.
        var subs: [String: Any]? = nil
        /// Aparência da legenda (Ajustes › Exibição): tamanho relativo do VLC (altura do vídeo / n; 0 = padrão) e cor RGB.
        var subSize: Int = 0
        var subColor: Int = 0xFFFFFF
        /// Áudio preferido: "por" (dublado quando houver), "eng" ou "" (original do arquivo).
        var audioLang: String = ""
    }

    var onProgress: (([String: Any]) -> Void)?
    var onFinish: (([String: Any], String?) -> Void)?

    private let opts: Options
    // Fonte das legendas: o padrão do VLC aponta para um arquivo que não existe mais no iOS
    // (/System/Library/Fonts/HelveticaNeue.dfont) e as legendas de texto não apareciam.
    private lazy var player: VLCMediaPlayer = {
        var o = ["--freetype-font=HelveticaNeue", "--freetype-color=\(opts.subColor)"]
        if opts.subSize > 0 { o.append("--freetype-rel-fontsize=\(opts.subSize)") }
        return VLCMediaPlayer(options: o)
    }()
    private lazy var subCfg = HolosSubsConfig(opts.subs)
    private var subApplied = false
    private var subTouched = false
    private var subFile = ""
    /// Legenda e sincronia na hora da queda: ao reabrir, o VLC volta sem legenda e com atraso zero.
    private var subKeep: (off: Bool, name: String, delay: Int)?
    private weak var tracksButton: UIButton?
    private var flashWork: DispatchWorkItem?
    private var media: VLCMedia?
    private let videoView = UIView()
    private let catcher = UIView()
    private let controls = UIView()
    private let spinner = UIActivityIndicatorView(style: .large)

    private var playGlass: UIVisualEffectView!
    private var playButton: UIButton!
    private var backGlass: UIVisualEffectView!
    private var fwdGlass: UIVisualEffectView!
    private let slider = ScrubberSlider()
    private let elapsedLabel = UILabel()
    private let remainLabel = UILabel()
    private let titleLabel = UILabel()
    private let liveBadge = UILabel()
    private let skipFlash = UILabel()
    private var sideGestures: [SideGesture] = []
    private weak var closeSwipe: UISwipeGestureRecognizer?

    private var tick: Timer?
    private var hideWork: DispatchWorkItem?
    private var scrubbing = false
    private var everPlayed = false
    /// Endereço que o player abre agora (a ponte local pode ter mudado de porta).
    private lazy var url: URL = opts.url
    private var ended = false
    private var airplay = false
    private var castRequested = false
    private var castDevice: [String: Any]?
    private let castButton = UIButton(type: .system)
    private let routePicker = AVRoutePickerView()
    private weak var castPanel: CastPanel?
    private var playingBeforeCast = false
    private var finished = false
    private var lastTimeMs: Int32 = -1
    private var stalledTicks = 0
    // Vigia de travamento: parado "carregando" ou caiu no meio, reabre sozinho no mesmo ponto
    // (antes só fechando e abrindo o app). O provedor manda para outro servidor na reabertura.
    private var frozenTicks = 0
    private var reopening = false
    private var reopenStarted = Date()
    private var reopens = 0
    private var lastReopen = Date.distantPast
    private var resumePos: Double = 0
    private var knownLength: Int32 = 0
    // Card "Próximo episódio"
    private let upCard = GlassKit.surface(radius: 22)
    private let upEyebrow = UILabel()
    private let upTitle = UILabel()
    private var upShown = false
    private var upDismissed = false
    private var upGo = false
    private var lastProgress = Date()
    private let openedAt = Date()
    private var rate: Float = 1
    private var idleTimer: Timer?
    private var idleCloseTimer: Timer?
    private weak var idleAlert: UIAlertController?
    private var observers: [NSObjectProtocol] = []

    init(options: Options) {
        opts = options
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        modalTransitionStyle = .crossDissolve
    }

    required init?(coder: NSCoder) { fatalError() }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .all }
    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }

    // MARK: Ciclo de vida

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        overrideUserInterfaceStyle = .dark

        videoView.translatesAutoresizingMaskIntoConstraints = false
        videoView.backgroundColor = .black
        videoView.isUserInteractionEnabled = false
        view.addSubview(videoView)
        GlassKit.pin(videoView, to: view)

        // Camada transparente sobre o vídeo que recebe os toques (a saída de vídeo do VLC não deve
        // ficar com eles: antes os controles sumiam e não voltavam mais).
        catcher.translatesAutoresizingMaskIntoConstraints = false
        catcher.backgroundColor = UIColor(white: 0, alpha: 0.001)
        view.addSubview(catcher)
        GlassKit.pin(catcher, to: view)

        spinner.translatesAutoresizingMaskIntoConstraints = false
        spinner.color = .white
        spinner.hidesWhenStopped = true
        view.addSubview(spinner)
        NSLayoutConstraint.activate([
            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: view.centerYAnchor)
        ])
        spinner.startAnimating()

        buildControls()
        buildGestures()
        buildUpNext()

        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .moviePlayback)
        try? session.setActive(true)

        let media = makeMedia(startAt: opts.startAt)
        self.media = media
        player.media = media
        player.drawable = videoView

        let nc = NotificationCenter.default
        // AirPlay: o VLC não manda vídeo para a Apple TV (o vídeo travava e só o áudio seguia). Ao escolher
        // um aparelho AirPlay, fecha e o JS reabre no player da Apple, que transmite o vídeo.
        observers.append(nc.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.checkAirPlay()
        })
        // Janela do AirPlay, Central de Controle ou um aviso por cima deixam o app "inativo" (não em segundo plano).
        // O VLC para de desenhar o vídeo nesse estado (o som segue). Como o app continua na tela, avisa o VLC que
        // está ativo de novo para a imagem seguir rodando; se for mesmo para o segundo plano, ele pausa normalmente.
        observers.append(nc.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, !self.finished, self.view.window != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in
                guard let self = self, !self.finished, UIApplication.shared.applicationState == .inactive else { return }
                NotificationCenter.default.post(name: UIApplication.didBecomeActiveNotification, object: UIApplication.shared)
            }
        })
        observers.append(nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, !self.finished else { return }
            if self.player.isPlaying { self.player.pause() }
            self.onProgress?(self.state())
        })
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !finished, tick == nil else { return }
        if checkAirPlay() { return }
        player.play()
        tick = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in self?.update() }
        showControls()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // Fechado por fora (ex.: outro player abriu): encerra e responde.
        if presentingViewController == nil && !finished {
            close(error: nil)
        }
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    @discardableResult
    private func checkAirPlay() -> Bool {
        guard opts.airplayHandoff, !opts.live, !finished else { return false }
        let onAir = AVAudioSession.sharedInstance().currentRoute.outputs.contains { $0.portType == .airPlay }
        guard onAir else { return false }
        airplay = true
        close(error: nil)
        return true
    }

    // MARK: Controles

    private func label(_ l: UILabel, size: CGFloat, weight: UIFont.Weight, mono: Bool = false) {
        l.translatesAutoresizingMaskIntoConstraints = false
        l.textColor = .white
        l.font = mono ? UIFont.monospacedDigitSystemFont(ofSize: size, weight: weight) : UIFont.systemFont(ofSize: size, weight: weight)
    }

    private func buildControls() {
        controls.translatesAutoresizingMaskIntoConstraints = false
        controls.alpha = 0
        view.addSubview(controls)
        GlassKit.pin(controls, to: view)

        let topShade = ShadeView(top: true)
        let bottomShade = ShadeView(top: false)
        controls.addSubview(topShade)
        controls.addSubview(bottomShade)
        NSLayoutConstraint.activate([
            topShade.leadingAnchor.constraint(equalTo: controls.leadingAnchor),
            topShade.trailingAnchor.constraint(equalTo: controls.trailingAnchor),
            topShade.topAnchor.constraint(equalTo: controls.topAnchor),
            topShade.heightAnchor.constraint(equalToConstant: 150),
            bottomShade.leadingAnchor.constraint(equalTo: controls.leadingAnchor),
            bottomShade.trailingAnchor.constraint(equalTo: controls.trailingAnchor),
            bottomShade.bottomAnchor.constraint(equalTo: controls.bottomAnchor),
            bottomShade.heightAnchor.constraint(equalToConstant: 220)
        ])

        let guide = controls.safeAreaLayoutGuide

        // Alto à esquerda: fechar.
        let (closeGlass, closeButton) = GlassKit.circleButton(symbol: "xmark", size: 44, pointSize: 16, weight: .bold)
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        closeButton.accessibilityLabel = "Fechar"
        controls.addSubview(closeGlass)

        // Alto à direita: cápsula com Velocidade, Áudio e Legendas e AirPlay.
        let pill = GlassKit.surface(radius: 22, capsule: true)
        controls.addSubview(pill)
        let stack = UIStackView()
        stack.translatesAutoresizingMaskIntoConstraints = false
        stack.axis = .horizontal
        stack.spacing = 2
        stack.alignment = .center
        pill.contentView.addSubview(stack)
        GlassKit.pin(stack, to: pill.contentView, inset: 0)

        if !opts.live {
            let speed = menuButton(symbol: "gauge.with.dots.needle.67percent", label: "Velocidade") { [weak self] in
                self?.speedMenu() ?? []
            }
            stack.addArrangedSubview(speed)
        }
        let tracks = menuButton(symbol: "text.bubble", label: "Áudio e legendas") { [weak self] in
            self?.trackMenu() ?? []
        }
        stack.addArrangedSubview(tracks)
        tracksButton = tracks

        // Um só botão de Transmitir: abre o card (iPad, Holos TV, Google Cast e AirPlay) dentro do player.
        castButton.translatesAutoresizingMaskIntoConstraints = false
        castButton.tintColor = .white
        castButton.setImage(GlassKit.image("airplayvideo", pointSize: 17), for: .normal)
        castButton.accessibilityLabel = "Transmitir"
        castButton.addTarget(self, action: #selector(castTapped), for: .touchUpInside)
        stack.addArrangedSubview(castButton)
        NSLayoutConstraint.activate([
            castButton.widthAnchor.constraint(equalToConstant: 46),
            castButton.heightAnchor.constraint(equalToConstant: 44)
        ])

        // Seletor de AirPlay do sistema, escondido: o card o abre pela linha "AirPlay".
        routePicker.translatesAutoresizingMaskIntoConstraints = false
        routePicker.prioritizesVideoDevices = true
        routePicker.alpha = 0.02
        routePicker.delegate = self
        controls.addSubview(routePicker)
        NSLayoutConstraint.activate([
            routePicker.widthAnchor.constraint(equalToConstant: 2),
            routePicker.heightAnchor.constraint(equalToConstant: 2),
            routePicker.centerXAnchor.constraint(equalTo: castButton.centerXAnchor),
            routePicker.centerYAnchor.constraint(equalTo: castButton.centerYAnchor)
        ])

        // Centro: retroceder 10 s, play/pausa, avançar 10 s.
        let (pg, pb) = GlassKit.circleButton(symbol: "pause.fill", size: 84, pointSize: 34, weight: .bold)
        playGlass = pg
        playButton = pb
        pb.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        pb.accessibilityLabel = "Reproduzir ou pausar"
        let (bg, bb) = GlassKit.circleButton(symbol: "gobackward.10", size: 60, pointSize: 24)
        backGlass = bg
        bb.addTarget(self, action: #selector(back10), for: .touchUpInside)
        bb.accessibilityLabel = "Voltar 10 segundos"
        let (fg, fb) = GlassKit.circleButton(symbol: "goforward.10", size: 60, pointSize: 24)
        fwdGlass = fg
        fb.addTarget(self, action: #selector(fwd10), for: .touchUpInside)
        fb.accessibilityLabel = "Avançar 10 segundos"
        [pg, bg, fg].forEach { controls.addSubview($0) }
        bg.isHidden = opts.live
        fg.isHidden = opts.live

        // Embaixo: título e barra de vidro com tempo decorrido, progresso e tempo restante.
        label(titleLabel, size: 22, weight: .bold)
        titleLabel.text = opts.title
        titleLabel.numberOfLines = 1
        titleLabel.lineBreakMode = .byTruncatingTail
        titleLabel.layer.shadowColor = UIColor.black.cgColor
        titleLabel.layer.shadowOpacity = 0.35
        titleLabel.layer.shadowRadius = 6
        titleLabel.layer.shadowOffset = .zero
        controls.addSubview(titleLabel)

        let bar = GlassKit.surface(radius: 24, interactive: false)
        controls.addSubview(bar)
        label(elapsedLabel, size: 13, weight: .semibold, mono: true)
        label(remainLabel, size: 13, weight: .semibold, mono: true)
        elapsedLabel.textColor = UIColor(white: 1, alpha: 0.85)
        remainLabel.textColor = UIColor(white: 1, alpha: 0.85)
        elapsedLabel.text = "0:00"
        remainLabel.text = "--:--"
        remainLabel.textAlignment = .right
        slider.translatesAutoresizingMaskIntoConstraints = false
        slider.minimumValue = 0
        slider.maximumValue = 1
        slider.addTarget(self, action: #selector(scrubStart), for: .touchDown)
        slider.addTarget(self, action: #selector(scrubMove), for: .valueChanged)
        slider.addTarget(self, action: #selector(scrubEnd), for: [.touchUpInside, .touchUpOutside, .touchCancel])

        liveBadge.translatesAutoresizingMaskIntoConstraints = false
        liveBadge.text = "  AO VIVO  "
        liveBadge.font = UIFont.systemFont(ofSize: 13, weight: .bold)
        liveBadge.textColor = .white
        liveBadge.backgroundColor = UIColor.systemRed.withAlphaComponent(0.85)
        liveBadge.layer.cornerRadius = 11
        liveBadge.layer.cornerCurve = .continuous
        liveBadge.clipsToBounds = true

        if opts.live {
            bar.contentView.addSubview(liveBadge)
            NSLayoutConstraint.activate([
                liveBadge.leadingAnchor.constraint(equalTo: bar.contentView.leadingAnchor, constant: 14),
                liveBadge.centerYAnchor.constraint(equalTo: bar.contentView.centerYAnchor),
                liveBadge.heightAnchor.constraint(equalToConstant: 22),
                liveBadge.trailingAnchor.constraint(lessThanOrEqualTo: bar.contentView.trailingAnchor, constant: -14)
            ])
        } else {
            [elapsedLabel, slider, remainLabel].forEach { bar.contentView.addSubview($0) }
            NSLayoutConstraint.activate([
                elapsedLabel.leadingAnchor.constraint(equalTo: bar.contentView.leadingAnchor, constant: 18),
                elapsedLabel.centerYAnchor.constraint(equalTo: bar.contentView.centerYAnchor),
                elapsedLabel.widthAnchor.constraint(greaterThanOrEqualToConstant: 44),
                slider.leadingAnchor.constraint(equalTo: elapsedLabel.trailingAnchor, constant: 12),
                slider.centerYAnchor.constraint(equalTo: bar.contentView.centerYAnchor),
                remainLabel.leadingAnchor.constraint(equalTo: slider.trailingAnchor, constant: 12),
                remainLabel.trailingAnchor.constraint(equalTo: bar.contentView.trailingAnchor, constant: -18),
                remainLabel.centerYAnchor.constraint(equalTo: bar.contentView.centerYAnchor),
                remainLabel.widthAnchor.constraint(greaterThanOrEqualToConstant: 52)
            ])
        }

        // Aviso "−10 s / +10 s" do toque duplo.
        skipFlash.translatesAutoresizingMaskIntoConstraints = false
        skipFlash.font = UIFont.systemFont(ofSize: 17, weight: .semibold)
        skipFlash.textColor = .white
        skipFlash.alpha = 0
        view.addSubview(skipFlash)

        NSLayoutConstraint.activate([
            closeGlass.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            closeGlass.topAnchor.constraint(equalTo: guide.topAnchor, constant: 16),

            pill.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            pill.centerYAnchor.constraint(equalTo: closeGlass.centerYAnchor),
            pill.heightAnchor.constraint(equalToConstant: 44),

            pg.centerXAnchor.constraint(equalTo: controls.centerXAnchor),
            pg.centerYAnchor.constraint(equalTo: controls.centerYAnchor),
            bg.centerYAnchor.constraint(equalTo: pg.centerYAnchor),
            bg.trailingAnchor.constraint(equalTo: pg.leadingAnchor, constant: -48),
            fg.centerYAnchor.constraint(equalTo: pg.centerYAnchor),
            fg.leadingAnchor.constraint(equalTo: pg.trailingAnchor, constant: 48),

            bar.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            bar.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            bar.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -14),
            bar.heightAnchor.constraint(equalToConstant: 48),

            titleLabel.leadingAnchor.constraint(equalTo: bar.leadingAnchor, constant: 6),
            titleLabel.trailingAnchor.constraint(lessThanOrEqualTo: bar.trailingAnchor, constant: -6),
            titleLabel.bottomAnchor.constraint(equalTo: bar.topAnchor, constant: -12),

            skipFlash.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            skipFlash.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 24)
        ])
    }

    /// Botão da cápsula que abre um menu nativo do iOS montado na hora do toque.
    private func menuButton(symbol: String, label: String, items: @escaping () -> [UIMenuElement]) -> UIButton {
        let b = UIButton(type: .system)
        b.translatesAutoresizingMaskIntoConstraints = false
        b.tintColor = .white
        b.setImage(GlassKit.image(symbol, pointSize: 17), for: .normal)
        b.accessibilityLabel = label
        b.showsMenuAsPrimaryAction = true
        b.menu = UIMenu(title: "", children: [
            UIDeferredMenuElement.uncached { [weak self] done in
                self?.keepControls()
                done(items())
            }
        ])
        NSLayoutConstraint.activate([
            b.widthAnchor.constraint(equalToConstant: 46),
            b.heightAnchor.constraint(equalToConstant: 44)
        ])
        return b
    }

    private func pairs(_ names: [Any]?, _ indexes: [Any]?) -> [(Int32, String)] {
        let n = names ?? []
        let i = indexes ?? []
        var out: [(Int32, String)] = []
        for k in 0..<min(n.count, i.count) {
            let id = (i[k] as? NSNumber)?.int32Value ?? -1
            let name = (n[k] as? String) ?? "Faixa \(k + 1)"
            out.append((id, name))
        }
        return out
    }

    private func trackMenu() -> [UIMenuElement] {
        let audioCurrent = player.currentAudioTrackIndex
        let audio: [UIMenuElement] = pairs(player.audioTrackNames, player.audioTrackIndexes)
            .filter { $0.0 >= 0 }
            .map { id, name in
                UIAction(title: name, state: id == audioCurrent ? .on : .off) { [weak self] _ in
                    self?.player.currentAudioTrackIndex = id
                }
            }
        let subCurrent = player.currentVideoSubTitleIndex
        var subs: [UIMenuElement] = [
            UIAction(title: "Desligadas", state: subCurrent < 0 ? .on : .off) { [weak self] _ in
                self?.player.currentVideoSubTitleIndex = -1
                self?.subTouched = true
                self?.subFile = ""
            }
        ]
        subs += pairs(player.videoSubTitlesNames, player.videoSubTitlesIndexes)
            .filter { $0.0 >= 0 }
            .map { id, name in
                UIAction(title: name, state: id == subCurrent ? .on : .off) { [weak self] _ in
                    self?.player.currentVideoSubTitleIndex = id
                    self?.subTouched = true
                    if self?.subFile.isEmpty == false, !name.lowercased().contains(".srt") { self?.subFile = "" }
                }
            }
        if !opts.live {
            subs.append(UIAction(title: "Buscar legenda online…", image: UIImage(systemName: "magnifyingglass")) { [weak self] _ in
                self?.searchOnline()
            })
        }
        let audioMenu = UIMenu(title: "Áudio", image: UIImage(systemName: "waveform"), options: .displayInline,
                               children: audio.isEmpty ? [UIAction(title: "Padrão", attributes: .disabled) { _ in }] : audio)
        let subMenu = UIMenu(title: "Legendas", image: UIImage(systemName: "captions.bubble"), options: .displayInline, children: subs)
        guard subCurrent >= 0 else { return [audioMenu, subMenu] }
        // Sincronia da legenda (fica guardada para este título).
        let d = player.currentVideoSubTitleDelay / 1000
        let label = d == 0 ? "em dia" : String(format: "%@%.1f s", d > 0 ? "+" : "−", abs(Double(d)) / 1000).replacingOccurrences(of: ".", with: ",")
        let sync = UIMenu(title: "Sincronia da legenda (\(label))", image: UIImage(systemName: "clock.arrow.2.circlepath"), options: .displayInline, children: [
            UIAction(title: "Adiantar 0,5 s", image: UIImage(systemName: "backward")) { [weak self] _ in self?.shiftSub(-500) },
            UIAction(title: "Atrasar 0,5 s", image: UIImage(systemName: "forward")) { [weak self] _ in self?.shiftSub(500) },
            UIAction(title: "Zerar", attributes: d == 0 ? .disabled : []) { [weak self] _ in self?.shiftSub(nil) }
        ])
        return [audioMenu, subMenu, sync]
    }

    // MARK: Legendas (guardadas por título, online pelo OpenSubtitles)

    private func flash(_ text: String, seconds: Double = 2.2) {
        flashWork?.cancel()
        skipFlash.text = text
        skipFlash.alpha = 1
        let w = DispatchWorkItem { [weak self] in
            UIView.animate(withDuration: 0.4) { self?.skipFlash.alpha = 0 }
        }
        flashWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: w)
    }

    private func shiftSub(_ ms: Int?) {
        let now = player.currentVideoSubTitleDelay / 1000
        let next = ms.map { now + $0 } ?? 0
        player.currentVideoSubTitleDelay = next * 1000
        subTouched = true
        let s = Double(next) / 1000
        flash(next == 0 ? "Legenda em dia" : String(format: "Legenda %@%.1f s", next > 0 ? "+" : "−", abs(s)).replacingOccurrences(of: ".", with: ","))
        keepControls()
    }

    private func subPairs() -> [(Int32, String)] {
        pairs(player.videoSubTitlesNames, player.videoSubTitlesIndexes).filter { $0.0 >= 0 }
    }

    private func addSub(_ url: URL, file: String) {
        player.addPlaybackSlave(url, type: .subtitle, enforce: true)
        subFile = file
        subTouched = true
    }

    private static func isPortuguese(_ s: String) -> Bool {
        let l = s.lowercased()
        return l.contains("portug") || l.contains("brazil") || l.contains("brasil") || l.contains("pt-br") || l.contains("[pt") || l.contains("[por") || l.hasPrefix("por") || l.contains("(pt")
    }

    /// Aplica a escolha guardada deste título (ou procura sozinha), uma vez, quando as faixas já existem.
    private static let langCodes = ["por": "por,pt,pob,bra,pt-br,pt-pt", "eng": "eng,en"]

    private static func isEnglish(_ s: String) -> Bool {
        let l = s.lowercased()
        return l.contains("english") || l.contains("ingl") || l.contains("[en") || l.hasPrefix("eng") || l.contains("(en")
    }

    /// Áudio preferido: quando a faixa atual não é do idioma escolhido, troca pela primeira que for (pelo nome da faixa).
    private func applyAudioPref() {
        let match: ((String) -> Bool)? = opts.audioLang == "por" ? VlcPlayerViewController.isPortuguese
            : opts.audioLang == "eng" ? VlcPlayerViewController.isEnglish : nil
        guard let match = match else { return }
        let list = pairs(player.audioTrackNames, player.audioTrackIndexes).filter { $0.0 >= 0 }
        if let cur = list.first(where: { $0.0 == player.currentAudioTrackIndex }), match(cur.1) { return }
        if let want = list.first(where: { match($0.1) }) { player.currentAudioTrackIndex = want.0 }
    }

    private func applySavedSubs() {
        subApplied = true
        applyAudioPref()
        if subCfg.delayMs != 0 { player.currentVideoSubTitleDelay = subCfg.delayMs * 1000 }
        if !subCfg.file.isEmpty {
            let u = HolosSubs.url(for: subCfg.file)
            if FileManager.default.fileExists(atPath: u.path) { return addSub(u, file: subCfg.file) }
        }
        if subCfg.track == "off" {
            player.currentVideoSubTitleIndex = -1
            subTouched = true
            return
        }
        if !subCfg.track.isEmpty, let id = subPairs().first(where: { $0.1 == subCfg.track })?.0 {
            player.currentVideoSubTitleIndex = id
            subTouched = true
            return
        }
        guard subCfg.auto, !subCfg.key.isEmpty, !opts.live else { return }
        let audio = pairs(player.audioTrackNames, player.audioTrackIndexes).filter { $0.0 >= 0 }.map { $0.1 }
        // Áudio em português ou legenda em português já no arquivo: não precisa buscar.
        if audio.contains(where: VlcPlayerViewController.isPortuguese) || subPairs().contains(where: { VlcPlayerViewController.isPortuguese($0.1) }) { return }
        HolosSubs.search(subCfg) { [weak self] list, _ in
            guard let self = self, !self.finished, let best = list.first(where: { $0.lang.lowercased().hasPrefix("pt") }) else { return }
            HolosSubs.download(best.fileId, cfg: self.subCfg) { [weak self] url, _ in
                guard let self = self, !self.finished, let url = url, self.player.currentVideoSubTitleIndex < 0 else { return }
                self.addSub(url, file: url.lastPathComponent)
                self.flash("Legenda em português aplicada")
            }
        }
    }

    /// Depois de reabrir: devolve a legenda e a sincronia que estavam em uso.
    private func restoreSubs() {
        guard let k = subKeep else { return }
        subKeep = nil
        if k.off {
            player.currentVideoSubTitleIndex = -1
        } else if !subFile.isEmpty {
            player.addPlaybackSlave(HolosSubs.url(for: subFile), type: .subtitle, enforce: true)
        } else if let id = subPairs().first(where: { $0.1 == k.name })?.0 {
            player.currentVideoSubTitleIndex = id
        }
        player.currentVideoSubTitleDelay = k.delay
    }

    private func searchOnline() {
        guard !subCfg.key.isEmpty else {
            let a = UIAlertController(title: "Legendas online", message: "Adicione a chave do OpenSubtitles em Ajustes › Legendas (é grátis em opensubtitles.com).", preferredStyle: .alert)
            a.addAction(UIAlertAction(title: "OK", style: .default))
            a.view.tintColor = GlassKit.action
            present(a, animated: true)
            return
        }
        flash("Procurando legendas…", seconds: 20)
        HolosSubs.search(subCfg) { [weak self] list, err in
            guard let self = self, !self.finished else { return }
            self.flashWork?.cancel()
            self.skipFlash.alpha = 0
            if list.isEmpty {
                let a = UIAlertController(title: "Legendas online", message: err ?? "Nenhuma legenda encontrada.", preferredStyle: .alert)
                a.addAction(UIAlertAction(title: "OK", style: .default))
                a.view.tintColor = GlassKit.action
                self.present(a, animated: true)
                return
            }
            let picker = SubPickerViewController(items: Array(list.prefix(20)), query: self.subCfg.query) { [weak self] r in
                guard let self = self else { return }
                let lang = HolosSubs.langLabel(r.lang)
                self.flash("Baixando legenda…", seconds: 20)
                HolosSubs.download(r.fileId, cfg: self.subCfg) { [weak self] url, err in
                    guard let self = self, !self.finished else { return }
                    if let url = url {
                        self.addSub(url, file: url.lastPathComponent)
                        self.flash("Legenda aplicada: \(lang)")
                    } else {
                        self.flash(err ?? "Não deu para baixar a legenda", seconds: 4)
                    }
                }
            }
            let sheet = UINavigationController(rootViewController: picker)
            sheet.modalPresentationStyle = .popover
            sheet.overrideUserInterfaceStyle = .dark
            if let pop = sheet.popoverPresentationController {
                pop.sourceView = self.tracksButton ?? self.view
                pop.sourceRect = (self.tracksButton ?? self.view).bounds
            }
            self.present(sheet, animated: true)
            self.keepControls()
        }
    }

    private func speedMenu() -> [UIMenuElement] {
        let speeds: [Float] = [0.5, 0.75, 1, 1.25, 1.5, 2]
        return speeds.map { s in
            let title = s == 1 ? "Normal" : String(format: "%gx", s).replacingOccurrences(of: ".", with: ",")
            return UIAction(title: title, state: abs(s - rate) < 0.01 ? .on : .off) { [weak self] _ in
                self?.rate = s
                self?.player.rate = s
            }
        }
    }

    private func buildGestures() {
        let single = UITapGestureRecognizer(target: self, action: #selector(tapped))
        let double = UITapGestureRecognizer(target: self, action: #selector(doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        single.require(toFail: double)
        let down = UISwipeGestureRecognizer(target: self, action: #selector(closeTapped))
        down.direction = .down
        down.delegate = self
        closeSwipe = down
        [single, double, down].forEach { catcher.addGestureRecognizer($0) }
        // Toque em área vazia com os controles à mostra também esconde.
        let hideTap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        hideTap.delegate = self
        controls.addGestureRecognizer(hideTap)
        sideGestures = [SideGesture(.brightness, in: view), SideGesture(.volume, in: view)]
        sideGestures.forEach { $0.onBegin = { [weak self] in self?.hideControls() } }
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        if g === closeSwipe { return SideGesture.owner(of: touch.location(in: view), in: view) == nil }
        var v = touch.view
        while let cur = v {
            if cur is UIControl || cur is UIVisualEffectView || cur is AVRoutePickerView { return false }
            if cur === controls { break }
            v = cur.superview
        }
        return true
    }

    // MARK: Ações

    private var wasPaused = false

    @objc private func tapped() {
        if controls.alpha > 0.5 { hideControls() } else { showControls() }
    }

    @objc private func doubleTapped(_ g: UITapGestureRecognizer) {
        guard !opts.live else { return }
        let x = g.location(in: view).x
        if x < view.bounds.width / 2 { back10() } else { fwd10() }
    }

    @objc private func togglePlay() {
        if player.isPlaying {
            player.pause()
        } else {
            player.play()
            if rate != 1 { player.rate = rate }
        }
        setPlayIcon(playing: !player.isPlaying)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        keepControls()
    }

    @objc private func back10() { jump(-10) }
    @objc private func fwd10() { jump(10) }

    private func jump(_ seconds: Int32) {
        guard !opts.live else { return }
        if seconds < 0 { player.jumpBackward(-seconds) } else { player.jumpForward(seconds) }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        skipFlash.text = seconds < 0 ? "−10 s" : "+10 s"
        skipFlash.alpha = 1
        UIView.animate(withDuration: 0.4, delay: 0.5, options: [.curveEaseOut]) { self.skipFlash.alpha = 0 }
        keepControls()
    }

    @objc private func castTapped() {
        guard castPanel == nil else { return }
        playingBeforeCast = player.isPlaying
        if player.isPlaying { player.pause(); setPlayIcon(playing: false) }
        hideWork?.cancel()
        let onAir = AVAudioSession.sharedInstance().currentRoute.outputs.contains { $0.portType == .airPlay }
        let panel = CastPanel(title: opts.title, airplayActive: onAir)
        panel.onPick = { [weak self] choice in self?.castPicked(choice) }
        panel.update(devices: HolosCast.shared.deviceList())
        HolosCast.shared.onLocalDevices = { [weak panel] list in panel?.update(devices: list) }
        HolosCast.shared.startBrowsing()
        panel.present(in: view)
        castPanel = panel
    }

    private func castPicked(_ choice: CastPanel.Choice) {
        castPanel?.dismiss()
        castPanel = nil
        HolosCast.shared.onLocalDevices = nil
        switch choice {
        case .local:
            if playingBeforeCast { resumeAfterCast() }
            keepControls()
        case .airplay:
            // Abre o seletor de AirPlay do sistema; se escolher uma TV, o player passa para o da Apple (handoff).
            for case let b as UIButton in routePicker.subviews { b.sendActions(for: .touchUpInside) }
        case let .device(id, name, kind):
            castRequested = true
            castDevice = ["id": id, "name": name, "kind": kind]
            close(error: nil)
        }
    }

    func routePickerViewDidEndPresentingRoutes(_ routePickerView: AVRoutePickerView) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
            guard let self = self, !self.finished else { return }
            if !self.checkAirPlay(), self.playingBeforeCast, !self.player.isPlaying { self.resumeAfterCast() }
        }
    }

    private func resumeAfterCast() {
        player.play()
        if rate != 1 { player.rate = rate }
        setPlayIcon(playing: true)
    }

    @objc private func closeTapped() {
        close(error: nil)
    }

    @objc private func scrubStart() {
        scrubbing = true
        hideWork?.cancel()
    }

    @objc private func scrubMove() {
        let len = Double(lengthMs()) / 1000
        guard len > 0 else { return }
        let t = Double(slider.value) * len
        elapsedLabel.text = fmt(t)
        remainLabel.text = "−" + fmt(len - t)
    }

    @objc private func scrubEnd() {
        if player.isSeekable {
            player.position = slider.value
        }
        scrubbing = false
        keepControls()
    }

    private func setPlayIcon(playing: Bool) {
        playButton.setImage(GlassKit.image(playing ? "pause.fill" : "play.fill", pointSize: 34, weight: .bold), for: .normal)
    }

    private func showControls() {
        UIView.animate(withDuration: 0.25, delay: 0, options: [.curveEaseOut, .allowUserInteraction]) {
            self.controls.alpha = 1
        }
        keepControls()
    }

    private func hideControls() {
        hideWork?.cancel()
        UIView.animate(withDuration: 0.3, delay: 0, options: [.curveEaseOut, .allowUserInteraction]) {
            self.controls.alpha = 0
        }
    }

    /// Reinicia a contagem para esconder os controles (4 s tocando; pausado fica visível).
    private func keepControls() {
        hideWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.player.isPlaying, self.everPlayed, !self.scrubbing else { return }
            self.hideControls()
        }
        hideWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 4, execute: work)
    }

    // MARK: Estado

    private func fmt(_ seconds: Double) -> String {
        let s = max(0, Int(seconds.rounded()))
        let h = s / 3600, m = (s % 3600) / 60, sec = s % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%d:%02d", m, sec)
    }

    // MARK: Próximo episódio

    private func buildUpNext() {
        guard opts.upNext != nil, !opts.live else { return }
        upCard.alpha = 0
        upCard.isHidden = true
        view.addSubview(upCard)

        upEyebrow.font = .systemFont(ofSize: 12, weight: .semibold)
        upEyebrow.textColor = UIColor(white: 1, alpha: 0.65)
        upTitle.font = .systemFont(ofSize: 17, weight: .bold)
        upTitle.textColor = .white
        upTitle.numberOfLines = 2
        upTitle.text = [opts.upNextSeries, opts.upNext ?? ""].filter { !$0.isEmpty }.joined(separator: " · ")

        let go = UIButton(type: .system)
        var cfg = UIButton.Configuration.filled()
        cfg.baseBackgroundColor = .white
        cfg.baseForegroundColor = .black
        cfg.cornerStyle = .capsule
        cfg.image = UIImage(systemName: "play.fill", withConfiguration: UIImage.SymbolConfiguration(pointSize: 13, weight: .bold))
        cfg.imagePadding = 6
        var at = AttributeContainer()
        at.font = UIFont.systemFont(ofSize: 15, weight: .semibold)
        cfg.attributedTitle = AttributedString("Assistir agora", attributes: at)
        cfg.contentInsets = NSDirectionalEdgeInsets(top: 9, leading: 16, bottom: 9, trailing: 18)
        go.configuration = cfg
        go.addTarget(self, action: #selector(upNextNow), for: .touchUpInside)

        let closeBtn = UIButton(type: .system)
        closeBtn.tintColor = UIColor(white: 1, alpha: 0.8)
        closeBtn.setImage(UIImage(systemName: "xmark", withConfiguration: UIImage.SymbolConfiguration(pointSize: 14, weight: .bold)), for: .normal)
        closeBtn.addTarget(self, action: #selector(upNextDismiss), for: .touchUpInside)
        closeBtn.accessibilityLabel = "Fechar"

        let text = UIStackView(arrangedSubviews: [upEyebrow, upTitle])
        text.axis = .vertical
        text.spacing = 3
        let buttons = UIStackView(arrangedSubviews: [go, UIView(), closeBtn])
        buttons.axis = .horizontal
        buttons.alignment = .center
        let stack = UIStackView(arrangedSubviews: [text, buttons])
        stack.axis = .vertical
        stack.spacing = 12
        stack.translatesAutoresizingMaskIntoConstraints = false
        upCard.contentView.addSubview(stack)
        GlassKit.pin(stack, to: upCard.contentView, inset: 16)
        NSLayoutConstraint.activate([
            upCard.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -24),
            upCard.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -96),
            upCard.widthAnchor.constraint(equalToConstant: 320),
            closeBtn.widthAnchor.constraint(equalToConstant: 36),
            closeBtn.heightAnchor.constraint(equalToConstant: 36)
        ])
    }

    /// Mostra o card nos últimos upNextSec segundos; some se o usuário voltar o vídeo para antes disso.
    private func updateUpNext(timeMs: Int32, lenMs: Int32) {
        guard opts.upNext != nil, opts.upNextSec > 0, !opts.live, !upDismissed, !reopening, everPlayed, lenMs > 0 else { return }
        let remain = Double(lenMs - timeMs) / 1000
        let inWindow = remain > 0.5 && remain <= Double(opts.upNextSec)
        if inWindow {
            let s = Int(remain.rounded(.up))
            upEyebrow.text = "PRÓXIMO EPISÓDIO EM \(s) S"
            if !upShown { setUpNext(visible: true) }
        } else if upShown && remain > Double(opts.upNextSec) {
            setUpNext(visible: false)
        }
    }

    private func setUpNext(visible: Bool) {
        upShown = visible
        upGo = visible
        if visible { upCard.isHidden = false }
        UIView.animate(withDuration: 0.25, delay: 0, options: [.curveEaseOut, .allowUserInteraction]) {
            self.upCard.alpha = visible ? 1 : 0
            self.upCard.transform = visible ? .identity : CGAffineTransform(translationX: 0, y: 12)
        } completion: { _ in
            if !self.upShown { self.upCard.isHidden = true }
        }
    }

    @objc private func upNextNow() {
        upGo = true
        ended = true
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        close(error: nil)
    }

    @objc private func upNextDismiss() {
        upDismissed = true
        upGo = false
        setUpNext(visible: false)
    }

    private func makeMedia(startAt: Double) -> VLCMedia {
        let media = VLCMedia(url: url)
        media.addOption(":http-user-agent=\(opts.userAgent)")
        media.addOption(":network-caching=\(opts.live ? 2000 : 3000)")
        media.addOption(":http-reconnect")
        if let codes = VlcPlayerViewController.langCodes[opts.audioLang] {
            media.addOption(":audio-language=\(codes)")
        }
        if !opts.live && startAt >= 2 {
            media.addOption(":start-time=\(Int(startAt))")
        }
        return media
    }

    /// Reabre o mesmo vídeo no ponto em que estava (ao vivo: volta para o "agora"). Até 5 vezes seguidas.
    @discardableResult
    private func reopen(_ reason: String) -> Bool {
        guard !finished, reopens < 5 else { return false }
        if !reopening {
            let t = Double(player.time.intValue) / 1000
            if t > 2 { resumePos = t }
            if subApplied && !opts.live {
                let idx = player.currentVideoSubTitleIndex
                subKeep = (idx < 0, subPairs().first(where: { $0.0 == idx })?.1 ?? "", player.currentVideoSubTitleDelay)
            }
        }
        reopens += 1
        lastReopen = Date()
        reopening = true
        reopenStarted = Date()
        frozenTicks = 0
        stalledTicks = 0
        lastTimeMs = -1
        HolosLog.add("Vídeo reaberto em \(fmt(resumePos)): \(reason), tentativa \(reopens)")
        if !spinner.isAnimating { spinner.startAnimating() }
        player.stop()
        // Solta a conexão antiga e confere a ponte local antes de abrir de novo.
        HolosProxy.shared.release(url)
        let turn = reopens
        HolosProxy.shared.refresh(url) { [weak self] fresh, _ in
            DispatchQueue.main.async {
                guard let self = self, !self.finished, self.reopening, self.reopens == turn else { return }
                self.url = fresh
                let m = self.makeMedia(startAt: self.opts.live ? 0 : self.resumePos)
                self.media = m
                self.player.media = m
                self.player.play()
            }
        }
        return true
    }

    /// Parou para carregar: confere a ponte local. Se ela caiu, reabre já; se está boa, troca a conexão com o servidor.
    private func checkStall() {
        HolosProxy.shared.refresh(url) { [weak self] fresh, healed in
            DispatchQueue.main.async {
                guard let self = self, !self.finished, !self.reopening, self.frozenTicks > 0 else { return }
                self.url = fresh
                if healed { self.reopen("ponte refeita") } else { HolosProxy.shared.renew(fresh) }
            }
        }
    }

    /// Duração do vídeo. Ao reabrir, o VLC volta a zero até ler o arquivo de novo: vale a última conhecida, senão
    /// quem sai durante o travamento salva o progresso sem duração e a barrinha do Continuar Assistindo fica vazia.
    private func lengthMs() -> Int32 {
        let now = media?.length.intValue ?? 0
        if now > 0 { knownLength = now }
        return knownLength
    }

    private func state() -> [String: Any] {
        if reopening && everPlayed {
            let dur = Double(lengthMs()) / 1000
            return ["position": opts.live ? 0 : resumePos, "duration": max(0, dur), "ended": ended, "engine": "vlc", "airplay": airplay, "cast": castRequested, "castDevice": castDevice ?? NSNull(),
                    // "Assistir agora" com o vídeo travado no fim também vai para o próximo episódio.
                    "next": upGo && ended, "noNext": upDismissed]
        }
        let pos = Double(player.time.intValue) / 1000
        let dur = Double(lengthMs()) / 1000
        let start = everPlayed ? max(0, pos) : opts.startAt
        return ["position": start, "duration": max(0, dur), "ended": ended, "engine": "vlc", "airplay": airplay, "cast": castRequested, "castDevice": castDevice ?? NSNull(),
                "next": upGo && ended, "noNext": upDismissed, "subs": subState()]
    }

    /// Escolha de legenda para o JS guardar por título (só quando o usuário mexeu ou algo foi aplicado).
    private func subState() -> Any {
        guard subTouched else { return NSNull() }
        let idx = player.currentVideoSubTitleIndex
        let name = subPairs().first(where: { $0.0 == idx })?.1 ?? ""
        return [
            "file": idx >= 0 ? subFile : "",
            "track": idx < 0 ? "off" : (subFile.isEmpty ? name : ""),
            "delay": player.currentVideoSubTitleDelay / 1000
        ] as [String: Any]
    }

    private func update() {
        guard !finished else { return }
        let st = player.state
        let timeMs = player.time.intValue
        let lenMs = lengthMs()
        let playing = player.isPlaying

        if playing && timeMs > 0 { everPlayed = true }
        if everPlayed && !subApplied && !reopening && timeMs > 1500 { applySavedSubs() }

        // Reabrindo: espera o tempo voltar a andar (ou tenta de novo se não vier em 25 s).
        if reopening {
            if playing && timeMs > 0 && lastTimeMs >= 0 && timeMs != lastTimeMs {
                reopening = false
                spinner.stopAnimating()
                restoreSubs()
            } else {
                lastTimeMs = timeMs
                let waited = Date().timeIntervalSince(reopenStarted)
                if (st == .error && waited > 6) || waited > 25 {
                    if !reopen(st == .error ? "erro ao reabrir" : "reabertura sem resposta") { close(error: nil) }
                }
                return
            }
        }
        // Tocou bem por 2 min depois da última reabertura: zera a conta.
        if reopens > 0 && playing && Date().timeIntervalSince(lastReopen) > 120 { reopens = 0 }

        // Travado: o usuário não pausou, mas o tempo não anda há 15 s (servidor parou de mandar).
        if everPlayed && st != .paused && !scrubbing && timeMs == lastTimeMs {
            frozenTicks += 1
            // 3 s carregando: troca só a conexão com o servidor e o vídeo segue. Um servidor lento, que manda
            // aos poucos, fazia o tempo andar um pouquinho e a reabertura dos 15 s nunca chegava.
            if frozenTicks == 6 || frozenTicks == 18 { checkStall() }
            if frozenTicks >= 30 && reopen("parado carregando") { return }
        } else {
            frozenTicks = 0
        }

        // Carregando: girando até o tempo andar.
        if playing && timeMs != lastTimeMs {
            stalledTicks = 0
            if spinner.isAnimating { spinner.stopAnimating() }
        } else if playing {
            stalledTicks += 1
            if stalledTicks >= 2 && !spinner.isAnimating { spinner.startAnimating() }
        } else if st == .paused && spinner.isAnimating {
            spinner.stopAnimating()
        }
        lastTimeMs = timeMs

        switch st {
        case .error:
            if everPlayed {
                if reopen("erro no meio") { return }
                close(error: nil)
            } else {
                close(error: "O motor VLC não conseguiu abrir este vídeo (servidor recusou ou formato inválido).")
            }
            return
        case .ended:
            // Conexão recusada chega aqui sem nada ter tocado: é erro, não fim do vídeo.
            if !everPlayed { return close(error: "O vídeo não abriu: a conexão foi recusada.") }
            // Acabou antes da hora (a conexão caiu no meio do filme) ou o ao vivo parou: reabre.
            let early = opts.live || (lenMs > 0 && timeMs < lenMs - 60000)
            if everPlayed && early && reopen("terminou antes da hora") { return }
            ended = !opts.live
            close(error: nil)
            return
        case .stopped:
            if everPlayed {
                let early = opts.live || (lenMs > 0 && timeMs < lenMs - 60000)
                if early && reopen("parou sozinho") { return }
                ended = !opts.live && lenMs > 0 && timeMs >= lenMs - 5000
                close(error: nil)
                return
            }
        default:
            break
        }

        if !everPlayed && Date().timeIntervalSince(openedAt) > 30 {
            close(error: "Tempo esgotado: o vídeo não começou em 30 s.")
            return
        }

        setPlayIcon(playing: playing)

        if !opts.live && !scrubbing && lenMs > 0 {
            let len = Double(lenMs) / 1000
            let t = Double(timeMs) / 1000
            slider.value = Float(min(1, max(0, t / len)))
            elapsedLabel.text = fmt(t)
            remainLabel.text = "−" + fmt(len - t)
        }

        updateUpNext(timeMs: timeMs, lenMs: lenMs)

        if Date().timeIntervalSince(lastProgress) >= 10 && everPlayed {
            lastProgress = Date()
            onProgress?(state())
        }

        idleChanged(paused: st == .paused)
        // Mostra os controles só no momento em que pausa; depois disso o toque na tela esconde e mostra
        // (antes o update, que roda o tempo todo, reabria os controles sempre que estavam escondidos).
        let paused = st == .paused
        if paused && !wasPaused && controls.alpha < 0.5 { showControls() }
        wasPaused = paused
    }

    // MARK: "Tem alguém assistindo?"

    private func stopIdle() {
        idleTimer?.invalidate()
        idleTimer = nil
        idleCloseTimer?.invalidate()
        idleCloseTimer = nil
        if let a = idleAlert, a.presentingViewController != nil { a.dismiss(animated: true) }
        idleAlert = nil
    }

    private func idleChanged(paused: Bool) {
        guard opts.idleMin > 0 else { return }
        if !paused {
            if idleTimer != nil || idleAlert != nil { stopIdle() }
            return
        }
        if idleTimer != nil || idleAlert != nil { return }
        idleTimer = Timer.scheduledTimer(withTimeInterval: TimeInterval(opts.idleMin * 60), repeats: false) { [weak self] _ in
            self?.askIdle()
        }
    }

    private func askIdle() {
        idleTimer = nil
        guard !finished else { return }
        let alert = UIAlertController(
            title: "Tem alguém assistindo?",
            message: "Sem resposta em 5 minutos, o vídeo fecha.",
            preferredStyle: .alert
        )
        alert.view.tintColor = GlassKit.action
        alert.addAction(UIAlertAction(title: "Continuar assistindo", style: .default) { [weak self] _ in
            guard let self = self else { return }
            self.idleCloseTimer?.invalidate()
            self.idleCloseTimer = nil
            self.idleAlert = nil
            self.player.play()
        })
        alert.addAction(UIAlertAction(title: "Fechar", style: .cancel) { [weak self] _ in
            self?.idleAlert = nil
            self?.close(error: nil)
        })
        idleAlert = alert
        present(alert, animated: true)
        idleCloseTimer = Timer.scheduledTimer(withTimeInterval: 300, repeats: false) { [weak self] _ in
            self?.close(error: nil)
        }
    }

    // MARK: Fechar

    /// Para o vídeo, fecha a tela e responde o JS (com o progresso ou com o erro).
    func close(error: String?) {
        guard !finished else { return }
        finished = true
        tick?.invalidate()
        tick = nil
        hideWork?.cancel()
        idleTimer?.invalidate()
        idleCloseTimer?.invalidate()
        let result = state()
        let done = onFinish
        onFinish = nil
        onProgress = nil
        if let e = error { HolosLog.add("Player fechou: \(e)") }
        let p = player
        DispatchQueue.global(qos: .userInitiated).async { p.stop() }
        HolosProxy.shared.release(url)
        if let host = presentingViewController {
            host.dismiss(animated: true)
        }
        done?(result, error)
    }
}
