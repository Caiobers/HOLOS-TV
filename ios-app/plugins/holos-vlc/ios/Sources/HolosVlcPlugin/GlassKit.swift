import UIKit

/// Materiais no estilo Liquid Glass: no iOS 26 usa o vidro de verdade (UIGlassEffect); antes dele,
/// o material ultrafino escuro com um fio de luz na borda.
enum GlassKit {
    /// Amarelo suave das ações dos alertas (--accent-soft em styles.css).
    static let action = UIColor(red: 0.95, green: 0.84, blue: 0.54, alpha: 1)

    static func effect(interactive: Bool = true) -> UIVisualEffect {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            let glass = UIGlassEffect()
            glass.isInteractive = interactive
            return glass
        }
        #endif
        return UIBlurEffect(style: .systemUltraThinMaterialDark)
    }

    static var hasRealGlass: Bool {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) { return true }
        #endif
        return false
    }

    /// Superfície de vidro com cantos contínuos (squircle).
    /// capsule: pílula/círculo (pontas sempre redondas, qualquer tamanho).
    /// interactive: o vidro "estica" seguindo o dedo; desligado na barra de tempo (arrastando longe, ela crescia
    /// a ponto de jogar o tempo para fora da tela).
    static func surface(radius: CGFloat, capsule: Bool = false, interactive: Bool = true) -> UIVisualEffectView {
        let v = UIVisualEffectView(effect: effect(interactive: interactive))
        v.translatesAutoresizingMaskIntoConstraints = false
        v.layer.cornerRadius = radius
        v.layer.cornerCurve = .continuous
        v.clipsToBounds = true
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            // O vidro do iOS 26 desenha a própria forma: sem isto ele aparece quadrado até a primeira animação.
            v.cornerConfiguration = capsule ? .capsule() : .corners(radius: .fixed(radius))
        }
        #endif
        if !hasRealGlass {
            v.layer.borderWidth = 0.5
            v.layer.borderColor = UIColor(white: 1, alpha: 0.22).cgColor
            let tint = UIView()
            tint.backgroundColor = UIColor(white: 1, alpha: 0.06)
            tint.isUserInteractionEnabled = false
            tint.translatesAutoresizingMaskIntoConstraints = false
            v.contentView.addSubview(tint)
            pin(tint, to: v.contentView)
        }
        return v
    }

    /// Botão redondo de vidro com um SF Symbol.
    static func circleButton(symbol: String, size: CGFloat, pointSize: CGFloat, weight: UIImage.SymbolWeight = .semibold) -> (UIVisualEffectView, UIButton) {
        let glass = surface(radius: size / 2, capsule: true)
        let button = UIButton(type: .system)
        button.translatesAutoresizingMaskIntoConstraints = false
        button.tintColor = .white
        button.setImage(image(symbol, pointSize: pointSize, weight: weight), for: .normal)
        glass.contentView.addSubview(button)
        pin(button, to: glass.contentView)
        NSLayoutConstraint.activate([
            glass.widthAnchor.constraint(equalToConstant: size),
            glass.heightAnchor.constraint(equalToConstant: size)
        ])
        return (glass, button)
    }

    static func image(_ symbol: String, pointSize: CGFloat, weight: UIImage.SymbolWeight = .semibold) -> UIImage? {
        UIImage(systemName: symbol, withConfiguration: UIImage.SymbolConfiguration(pointSize: pointSize, weight: weight))
    }

    static func pin(_ child: UIView, to parent: UIView, inset: CGFloat = 0) {
        NSLayoutConstraint.activate([
            child.leadingAnchor.constraint(equalTo: parent.leadingAnchor, constant: inset),
            child.trailingAnchor.constraint(equalTo: parent.trailingAnchor, constant: -inset),
            child.topAnchor.constraint(equalTo: parent.topAnchor, constant: inset),
            child.bottomAnchor.constraint(equalTo: parent.bottomAnchor, constant: -inset)
        ])
    }
}

/// Degradê para dar leitura aos controles sobre o vídeo.
final class ShadeView: UIView {
    override class var layerClass: AnyClass { CAGradientLayer.self }

    init(top: Bool) {
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        translatesAutoresizingMaskIntoConstraints = false
        let g = layer as! CAGradientLayer
        let dark = UIColor(white: 0, alpha: 0.6).cgColor
        let clear = UIColor(white: 0, alpha: 0).cgColor
        g.colors = top ? [dark, clear] : [clear, dark]
    }

    required init?(coder: NSCoder) { fatalError() }
}

/// Barra de progresso no estilo do player da Apple: trilho fino que engrossa enquanto você arrasta.
final class ScrubberSlider: UISlider {
    private var thick = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        minimumTrackTintColor = .white
        maximumTrackTintColor = UIColor(white: 1, alpha: 0.28)
        setThumbImage(ScrubberSlider.thumb(diameter: 0.1), for: .normal)
        setThumbImage(ScrubberSlider.thumb(diameter: 16), for: .highlighted)
        addTarget(self, action: #selector(grow), for: .touchDown)
        addTarget(self, action: #selector(shrink), for: [.touchUpInside, .touchUpOutside, .touchCancel])
    }

    required init?(coder: NSCoder) { fatalError() }

    static func thumb(diameter: CGFloat) -> UIImage {
        let side = max(diameter, 1)
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side)).image { ctx in
            guard diameter > 1 else { return }
            UIColor.white.setFill()
            ctx.cgContext.fillEllipse(in: CGRect(x: 0, y: 0, width: side, height: side))
        }
    }

    @objc private func grow() { setThick(true) }
    @objc private func shrink() { setThick(false) }

    private func setThick(_ on: Bool) {
        thick = on
        UIView.animate(withDuration: 0.22, delay: 0, usingSpringWithDamping: 0.8, initialSpringVelocity: 0, options: [.allowUserInteraction], animations: {
            self.setNeedsLayout()
            self.layoutIfNeeded()
        })
    }

    override func trackRect(forBounds bounds: CGRect) -> CGRect {
        let h: CGFloat = thick ? 10 : 6
        return CGRect(x: bounds.minX, y: bounds.midY - h / 2, width: bounds.width, height: h)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // Pontas arredondadas no trilho.
        for v in subviews where v is UIImageView && v.bounds.height <= 12 {
            v.layer.cornerRadius = v.bounds.height / 2
            v.clipsToBounds = true
        }
    }
}
