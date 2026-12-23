import UIKit

/// Barra vertical de brilho da tela (como a do player da Netflix no celular): cápsula de vidro com o
/// trilho e um sol embaixo. Arraste para cima ou para baixo; o ajuste é relativo, então tocar não dá salto.
/// Mexe no brilho do próprio aparelho, o mesmo da Central de Controle, e acompanha quando ele muda por fora.
public final class BrightnessBar: UIControl {
    public static let width: CGFloat = 44
    public static let height: CGFloat = 168

    /// true quando o dedo encosta, false quando solta (para o player não esconder os controles no meio do ajuste).
    public var onDrag: ((Bool) -> Void)?
    public private(set) var dragging = false

    private let glass = GlassKit.surface(radius: BrightnessBar.width / 2, capsule: true, interactive: false)
    private let track = UIView()
    private let fill = UIView()
    private let icon = UIImageView()
    private var value: CGFloat = 0.5
    private var startValue: CGFloat = 0
    private var startY: CGFloat = 0
    private var symbol = ""
    private var observer: NSObjectProtocol?

    public override init(frame: CGRect) {
        super.init(frame: frame)
        translatesAutoresizingMaskIntoConstraints = false
        isExclusiveTouch = true

        // Quem recebe o toque é a barra inteira, não o vidro.
        glass.isUserInteractionEnabled = false
        addSubview(glass)
        GlassKit.pin(glass, to: self)

        track.backgroundColor = UIColor(white: 1, alpha: 0.28)
        track.layer.cornerRadius = 3
        track.clipsToBounds = true
        fill.backgroundColor = .white
        track.addSubview(fill)
        icon.tintColor = .white
        icon.contentMode = .center
        [track, icon].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
            glass.contentView.addSubview($0)
        }
        NSLayoutConstraint.activate([
            widthAnchor.constraint(equalToConstant: BrightnessBar.width),
            track.topAnchor.constraint(equalTo: glass.contentView.topAnchor, constant: 18),
            track.centerXAnchor.constraint(equalTo: glass.contentView.centerXAnchor),
            track.widthAnchor.constraint(equalToConstant: 6),
            track.bottomAnchor.constraint(equalTo: icon.topAnchor, constant: -10),
            icon.centerXAnchor.constraint(equalTo: glass.contentView.centerXAnchor),
            icon.bottomAnchor.constraint(equalTo: glass.contentView.bottomAnchor, constant: -12),
            icon.heightAnchor.constraint(equalToConstant: 22),
            icon.widthAnchor.constraint(equalToConstant: 28)
        ])

        isAccessibilityElement = true
        accessibilityLabel = "Brilho da tela"
        accessibilityTraits = .adjustable

        observer = NotificationCenter.default.addObserver(
            forName: UIScreen.brightnessDidChangeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            guard let self = self, !self.dragging else { return }
            self.sync()
        }
        sync()
    }

    required init?(coder: NSCoder) { fatalError() }

    deinit {
        if let o = observer { NotificationCenter.default.removeObserver(o) }
    }

    private var screen: UIScreen { window?.windowScene?.screen ?? UIScreen.main }

    public override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil { sync() }
    }

    public override func layoutSubviews() {
        super.layoutSubviews()
        glass.layoutIfNeeded()
        drawFill()
    }

    private func sync() {
        value = screen.brightness
        drawFill()
    }

    private func drawFill() {
        let h = track.bounds.height * value
        fill.frame = CGRect(x: 0, y: track.bounds.height - h, width: track.bounds.width, height: h)
        let name = value < 0.34 ? "sun.min.fill" : "sun.max.fill"
        if name != symbol {
            symbol = name
            icon.image = GlassKit.image(name, pointSize: 16)
        }
        accessibilityValue = "\(Int((value * 100).rounded()))%"
    }

    private func set(_ v: CGFloat) {
        value = min(1, max(0, v))
        screen.brightness = value
        drawFill()
    }

    // MARK: Toque

    public override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        dragging = true
        startY = touch.location(in: self).y
        startValue = value
        onDrag?(true)
        return true
    }

    public override func continueTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        let dy = startY - touch.location(in: self).y
        set(startValue + dy / max(track.bounds.height, 1))
        return true
    }

    public override func endTracking(_ touch: UITouch?, with event: UIEvent?) {
        super.endTracking(touch, with: event)
        endDrag()
    }

    public override func cancelTracking(with event: UIEvent?) {
        super.cancelTracking(with: event)
        endDrag()
    }

    private func endDrag() {
        guard dragging else { return }
        dragging = false
        onDrag?(false)
    }

    /// Arrastar aqui não pode virar "deslizar para baixo fecha o player" nem outro gesto da tela.
    public override func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        g.view === self
    }

    // MARK: VoiceOver

    public override func accessibilityIncrement() { set(value + 0.1) }
    public override func accessibilityDecrement() { set(value - 0.1) }
}
