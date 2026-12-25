import UIKit
import AVFoundation
import MediaPlayer

/// Brilho e volume por gesto: deslizar para cima ou para baixo na lateral esquerda do vídeo muda o brilho;
/// na direita, o volume. Nada fica na tela; uma linha fina translúcida surge durante o gesto e some logo depois.
/// Mexe no brilho e no volume do próprio aparelho, os mesmos da Central de Controle. Quem cria precisa guardar o objeto.
public final class SideGesture: NSObject, UIGestureRecognizerDelegate {
    public enum Kind { case brightness, volume }

    /// Largura de cada lateral. A faixa que sobra no centro fica com o "deslizar para baixo fecha".
    private static let side: CGFloat = 0.4

    /// Chamado quando o gesto começa (o player do VLC esconde os controles para a linha não ficar por cima deles).
    public var onBegin: (() -> Void)?

    private let kind: Kind
    private weak var host: UIView?
    private let line: LevelLine
    private let volume: SystemVolume?
    private var startValue: CGFloat = 0
    private var hideWork: DispatchWorkItem?

    public init(_ kind: Kind, in host: UIView) {
        self.kind = kind
        self.host = host
        line = LevelLine(kind)
        volume = kind == .volume ? SystemVolume(in: host) : nil
        super.init()
        host.addSubview(line)
        let safe = host.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            kind == .brightness
                ? line.leftAnchor.constraint(equalTo: safe.leftAnchor, constant: 20)
                : line.rightAnchor.constraint(equalTo: safe.rightAnchor, constant: -20),
            line.centerYAnchor.constraint(equalTo: host.centerYAnchor),
            line.widthAnchor.constraint(equalToConstant: 24),
            line.heightAnchor.constraint(equalToConstant: 226)
        ])
        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned(_:)))
        pan.maximumNumberOfTouches = 1
        pan.delegate = self
        host.addGestureRecognizer(pan)
    }

    /// O gesto (brilho ou volume) dono deste ponto; nil na faixa do centro.
    public static func owner(of point: CGPoint, in view: UIView) -> Kind? {
        let w = view.bounds.width
        if point.x < w * side { return .brightness }
        if point.x > w * (1 - side) { return .volume }
        return nil
    }

    private var level: CGFloat {
        get { volume?.level ?? screen.brightness }
        set {
            if let volume = volume { volume.level = newValue } else { screen.brightness = newValue }
        }
    }

    private var screen: UIScreen { host?.window?.windowScene?.screen ?? .main }

    @objc private func panned(_ g: UIPanGestureRecognizer) {
        guard let host = host else { return }
        switch g.state {
        case .began:
            volume?.hidesSystemHUD = true
            startValue = level
            g.setTranslation(.zero, in: host)
            host.bringSubviewToFront(line)
            line.value = startValue
            onBegin?()
            show()
        case .changed:
            // Curso do dedo para ir de 0 a 100%: 60% da altura, sem ficar curto deitado nem longo em pé e no iPad.
            let travel = min(320, max(170, host.bounds.height * 0.6))
            let v = min(1, max(0, startValue - g.translation(in: host).y / travel))
            level = v
            line.value = v
        default:
            hideSoon()
        }
    }

    private func show() {
        hideWork?.cancel()
        UIView.animate(withDuration: 0.16, delay: 0, options: [.curveEaseOut, .beginFromCurrentState]) {
            self.line.alpha = 0.55
        }
    }

    private func hideSoon() {
        hideWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.volume?.hidesSystemHUD = false
            UIView.animate(withDuration: 0.28, delay: 0, options: [.curveEaseOut, .beginFromCurrentState]) {
                self?.line.alpha = 0
            }
        }
        hideWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.7, execute: work)
    }

    // MARK: Quando o gesto vale

    public func gestureRecognizer(_ g: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let host = host else { return false }
        let p = touch.location(in: host)
        guard SideGesture.owner(of: p, in: host) == kind else { return false }
        // Bordas de cima e de baixo são do iOS (notificações e voltar ao início).
        guard p.y > 28, p.y < host.bounds.height - 28 else { return false }
        // Botões, barra de tempo, cartões de vidro e listas ficam com o toque deles.
        var v = touch.view
        while let cur = v, cur !== host {
            if cur is UIControl || cur is UIVisualEffectView || cur is UIScrollView { return false }
            v = cur.superview
        }
        return true
    }

    public func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        guard let pan = g as? UIPanGestureRecognizer else { return true }
        let v = pan.velocity(in: host)
        return abs(v.y) > abs(v.x)
    }

    /// O "deslizar para baixo fecha" do player da Apple espera este gesto desistir antes de valer.
    public func gestureRecognizer(_ g: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
        // Brilho e volume não esperam um pelo outro (cada um só recebe toques do seu lado).
        if other.delegate is SideGesture { return false }
        return other is UIPanGestureRecognizer || other is UISwipeGestureRecognizer
    }
}

/// O volume do aparelho. O iOS só deixa mudar pelo controle da própria Apple (MPVolumeView), que fica aqui sem aparecer.
private final class SystemVolume {
    private let view = MPVolumeView(frame: CGRect(x: -1000, y: -1000, width: 100, height: 40))

    init(in host: UIView) {
        view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        view.isHidden = true
        host.addSubview(view)
    }

    var level: CGFloat {
        get { CGFloat(AVAudioSession.sharedInstance().outputVolume) }
        set { view.subviews.lazy.compactMap { $0 as? UISlider }.first?.value = Float(newValue) }
    }

    /// Com o controle "visível" o iOS não mostra o aviso de volume dele. Só durante o gesto:
    /// nos botões físicos do aparelho o aviso normal continua.
    var hidesSystemHUD = false { didSet { view.isHidden = !hidesSystemHUD } }
}

/// O desenho: sol ou alto-falante em cima e um traço fino que enche de baixo para cima.
private final class LevelLine: UIView {
    var value: CGFloat = 0 {
        didSet {
            setNeedsLayout()
            if kind == .volume { icon.image = LevelLine.speaker(value) }
        }
    }
    private let kind: SideGesture.Kind
    private let track = UIView()
    private let fill = UIView()
    private let icon = UIImageView()

    init(_ kind: SideGesture.Kind) {
        self.kind = kind
        super.init(frame: .zero)
        translatesAutoresizingMaskIntoConstraints = false
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        alpha = 0
        // Sombra suave para a linha não sumir em cena clara.
        layer.shadowColor = UIColor.black.cgColor
        layer.shadowOpacity = 0.4
        layer.shadowRadius = 6
        layer.shadowOffset = .zero
        icon.image = kind == .volume ? LevelLine.speaker(0) : GlassKit.image("sun.max.fill", pointSize: 17)
        icon.tintColor = .white
        icon.contentMode = .center
        track.backgroundColor = UIColor(white: 1, alpha: 0.35)
        track.layer.cornerRadius = 2
        track.clipsToBounds = true
        fill.backgroundColor = .white
        track.addSubview(fill)
        addSubview(icon)
        addSubview(track)
    }

    required init?(coder: NSCoder) { fatalError() }

    /// Alto-falante com as ondas conforme o volume; riscado no zero.
    private static func speaker(_ v: CGFloat) -> UIImage? {
        if v <= 0 { return GlassKit.image("speaker.slash.fill", pointSize: 17) }
        return UIImage(systemName: "speaker.wave.3.fill", variableValue: Double(v),
                       configuration: UIImage.SymbolConfiguration(pointSize: 17, weight: .semibold))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        icon.frame = CGRect(x: 0, y: 0, width: bounds.width, height: 24)
        track.frame = CGRect(x: bounds.midX - 2, y: 36, width: 4, height: max(0, bounds.height - 36))
        let h = track.bounds.height * value
        fill.frame = CGRect(x: 0, y: track.bounds.height - h, width: 4, height: h)
    }
}
