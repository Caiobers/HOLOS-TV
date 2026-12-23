import UIKit

/// Brilho da tela por gesto: deslizar para cima ou para baixo na metade esquerda do vídeo clareia ou escurece.
/// Nada fica na tela; uma linha fina translúcida com um sol surge durante o gesto e some logo depois.
/// Mexe no brilho do próprio aparelho, o mesmo da Central de Controle. Quem cria precisa guardar o objeto.
public final class BrightnessGesture: NSObject, UIGestureRecognizerDelegate {
    /// Chamado quando o gesto começa (o player do VLC esconde os controles para a linha não ficar por cima deles).
    public var onBegin: (() -> Void)?

    private weak var host: UIView?
    private let line = BrightnessLine()
    private var startValue: CGFloat = 0
    private var hideWork: DispatchWorkItem?

    public init(in host: UIView) {
        self.host = host
        super.init()
        host.addSubview(line)
        NSLayoutConstraint.activate([
            line.leadingAnchor.constraint(equalTo: host.safeAreaLayoutGuide.leadingAnchor, constant: 20),
            line.centerYAnchor.constraint(equalTo: host.centerYAnchor),
            line.widthAnchor.constraint(equalToConstant: 24),
            line.heightAnchor.constraint(equalToConstant: 226)
        ])
        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned(_:)))
        pan.maximumNumberOfTouches = 1
        pan.delegate = self
        host.addGestureRecognizer(pan)
    }

    /// Metade esquerda da tela: ali o deslizar é do brilho.
    public static func owns(_ point: CGPoint, in view: UIView) -> Bool {
        point.x < view.bounds.midX
    }

    @objc private func panned(_ g: UIPanGestureRecognizer) {
        guard let host = host else { return }
        let screen = host.window?.windowScene?.screen ?? UIScreen.main
        switch g.state {
        case .began:
            startValue = screen.brightness
            g.setTranslation(.zero, in: host)
            host.bringSubviewToFront(line)
            line.value = startValue
            onBegin?()
            show()
        case .changed:
            // Curso do dedo para ir de 0 a 100%: 60% da altura, sem ficar curto deitado nem longo em pé e no iPad.
            let travel = min(320, max(170, host.bounds.height * 0.6))
            let v = min(1, max(0, startValue - g.translation(in: host).y / travel))
            screen.brightness = v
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
        guard BrightnessGesture.owns(p, in: host) else { return false }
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
        other is UIPanGestureRecognizer || other is UISwipeGestureRecognizer
    }
}

/// O desenho: sol em cima e um traço fino que enche de baixo para cima.
private final class BrightnessLine: UIView {
    var value: CGFloat = 0 { didSet { setNeedsLayout() } }
    private let track = UIView()
    private let fill = UIView()
    private let icon = UIImageView(image: GlassKit.image("sun.max.fill", pointSize: 17))

    init() {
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

    override func layoutSubviews() {
        super.layoutSubviews()
        icon.frame = CGRect(x: 0, y: 0, width: bounds.width, height: 24)
        track.frame = CGRect(x: bounds.midX - 2, y: 36, width: 4, height: max(0, bounds.height - 36))
        let h = track.bounds.height * value
        fill.frame = CGRect(x: 0, y: track.bounds.height - h, width: 4, height: h)
    }
}
