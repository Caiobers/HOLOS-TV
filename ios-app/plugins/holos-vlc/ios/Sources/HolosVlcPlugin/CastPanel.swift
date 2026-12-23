import UIKit

/// Card "Transmitir" dentro do player, no visual do card de AirPlay da Apple: vidro escuro arredondado,
/// cabeçalho com o título e uma lista com o iPad (marcado), as TVs com o app Holos TV, as de Google Cast e AirPlay.
final class CastPanel: UIView {
    enum Choice {
        case local
        case airplay
        case device(id: String, name: String, kind: String)
    }

    var onPick: ((Choice) -> Void)?

    private let card: UIVisualEffectView
    private let list = UIStackView()
    private let searching = UILabel()
    private let spinner = UIActivityIndicatorView(style: .medium)
    private var devices: [[String: Any]] = []
    private let airplayActive: Bool

    init(title: String, airplayActive: Bool) {
        self.airplayActive = airplayActive
        card = GlassKit.surface(radius: 30)
        super.init(frame: .zero)
        translatesAutoresizingMaskIntoConstraints = false
        backgroundColor = UIColor(white: 0, alpha: 0.25)

        // Fundo: toque fora fecha (continua no iPad).
        let tap = UITapGestureRecognizer(target: self, action: #selector(outside(_:)))
        tap.cancelsTouchesInView = false
        addGestureRecognizer(tap)

        addSubview(card)
        let content = UIStackView()
        content.translatesAutoresizingMaskIntoConstraints = false
        content.axis = .vertical
        content.spacing = 6
        card.contentView.addSubview(content)
        GlassKit.pin(content, to: card.contentView, inset: 14)

        // Cabeçalho como o "Tocando agora" do AirPlay: ícone, título do vídeo e a linha "Transmitir".
        let head = UIStackView()
        head.axis = .horizontal
        head.spacing = 12
        head.alignment = .center
        head.isLayoutMarginsRelativeArrangement = true
        head.layoutMargins = UIEdgeInsets(top: 6, left: 6, bottom: 10, right: 6)
        let art = UIView()
        art.translatesAutoresizingMaskIntoConstraints = false
        art.backgroundColor = UIColor(white: 1, alpha: 0.12)
        art.layer.cornerRadius = 12
        art.layer.cornerCurve = .continuous
        let artIcon = UIImageView(image: GlassKit.image("play.rectangle.fill", pointSize: 22, weight: .regular))
        artIcon.tintColor = UIColor(white: 1, alpha: 0.85)
        artIcon.translatesAutoresizingMaskIntoConstraints = false
        art.addSubview(artIcon)
        let texts = UIStackView()
        texts.axis = .vertical
        texts.spacing = 2
        let t1 = UILabel()
        t1.text = title
        t1.textColor = .white
        t1.font = .systemFont(ofSize: 16, weight: .semibold)
        t1.lineBreakMode = .byTruncatingTail
        let t2 = UILabel()
        t2.text = "Transmitir para"
        t2.textColor = UIColor(white: 1, alpha: 0.6)
        t2.font = .systemFont(ofSize: 13, weight: .regular)
        texts.addArrangedSubview(t1)
        texts.addArrangedSubview(t2)
        head.addArrangedSubview(art)
        head.addArrangedSubview(texts)
        NSLayoutConstraint.activate([
            art.widthAnchor.constraint(equalToConstant: 48),
            art.heightAnchor.constraint(equalToConstant: 48),
            artIcon.centerXAnchor.constraint(equalTo: art.centerXAnchor),
            artIcon.centerYAnchor.constraint(equalTo: art.centerYAnchor)
        ])
        content.addArrangedSubview(head)

        list.axis = .vertical
        list.spacing = 6
        content.addArrangedSubview(list)

        let searchRow = UIStackView(arrangedSubviews: [spinner, searching])
        searchRow.axis = .horizontal
        searchRow.spacing = 8
        searchRow.alignment = .center
        searchRow.isLayoutMarginsRelativeArrangement = true
        searchRow.layoutMargins = UIEdgeInsets(top: 8, left: 14, bottom: 4, right: 14)
        spinner.color = UIColor(white: 1, alpha: 0.6)
        spinner.startAnimating()
        searching.text = "Procurando TVs no Wi-Fi…"
        searching.textColor = UIColor(white: 1, alpha: 0.55)
        searching.font = .systemFont(ofSize: 13)
        content.addArrangedSubview(searchRow)

        NSLayoutConstraint.activate([
            card.widthAnchor.constraint(equalToConstant: 360),
            card.topAnchor.constraint(equalTo: safeAreaLayoutGuide.topAnchor, constant: 72),
            card.trailingAnchor.constraint(equalTo: safeAreaLayoutGuide.trailingAnchor, constant: -20),
            card.bottomAnchor.constraint(lessThanOrEqualTo: safeAreaLayoutGuide.bottomAnchor, constant: -20)
        ])
        rebuild()
        DispatchQueue.main.asyncAfter(deadline: .now() + 6) { [weak self] in
            guard let self = self else { return }
            self.spinner.stopAnimating()
            self.spinner.isHidden = true
            self.searching.text = self.devices.isEmpty
                ? "Nenhuma Android TV achada. Para o Holos TV aparecer, abra o app na TV."
                : "Para o Holos TV aparecer, o app precisa estar aberto na TV."
            self.searching.numberOfLines = 0
        }
    }

    required init?(coder: NSCoder) { fatalError() }

    func update(devices: [[String: Any]]) {
        self.devices = devices
        rebuild()
    }

    func present(in parent: UIView) {
        parent.addSubview(self)
        GlassKit.pin(self, to: parent)
        alpha = 0
        card.transform = CGAffineTransform(scaleX: 0.92, y: 0.92).translatedBy(x: 40, y: -40)
        UIView.animate(withDuration: 0.32, delay: 0, usingSpringWithDamping: 0.82, initialSpringVelocity: 0, options: [.allowUserInteraction]) {
            self.alpha = 1
            self.card.transform = .identity
        }
    }

    func dismiss() {
        UIView.animate(withDuration: 0.2, animations: {
            self.alpha = 0
            self.card.transform = CGAffineTransform(scaleX: 0.94, y: 0.94)
        }, completion: { _ in self.removeFromSuperview() })
    }

    @objc private func outside(_ g: UITapGestureRecognizer) {
        if !card.frame.contains(g.location(in: self)) { pick(.local) }
    }

    private func pick(_ c: Choice) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        onPick?(c)
    }

    private func rebuild() {
        list.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let phone = UIDevice.current.userInterfaceIdiom == .phone
        list.addArrangedSubview(row(symbol: phone ? "iphone" : "ipad.landscape", title: phone ? "iPhone" : "iPad", sub: nil, checked: !airplayActive) { [weak self] in self?.pick(.local) })
        let holos = devices.filter { ($0["kind"] as? String) == "holos" }
        let cast = devices.filter { ($0["kind"] as? String) == "cast" }
        for d in holos {
            let id = d["id"] as? String ?? "", name = d["name"] as? String ?? "TV"
            list.addArrangedSubview(row(symbol: nil, title: name, sub: "App Holos TV · todos os formatos", checked: false) { [weak self] in
                self?.pick(.device(id: id, name: name, kind: "holos"))
            })
        }
        for d in cast {
            let id = d["id"] as? String ?? "", name = d["name"] as? String ?? "TV"
            list.addArrangedSubview(row(symbol: "tv", title: name, sub: "Google Cast", checked: false) { [weak self] in
                self?.pick(.device(id: id, name: name, kind: "cast"))
            })
        }
        list.addArrangedSubview(row(symbol: "airplayvideo", title: "AirPlay", sub: "Apple TV e TVs com AirPlay", checked: airplayActive) { [weak self] in
            self?.pick(.airplay)
        })
    }

    /// Linha no estilo do AirPlay: ícone, nome (e detalhe), marca à direita; a escolhida fica com fundo claro.
    private func row(symbol: String?, title: String, sub: String?, checked: Bool, action: @escaping () -> Void) -> UIView {
        let b = RowButton(action: action)
        b.translatesAutoresizingMaskIntoConstraints = false
        b.layer.cornerRadius = 22
        b.layer.cornerCurve = .continuous
        b.backgroundColor = checked ? UIColor(white: 1, alpha: 0.9) : UIColor(white: 1, alpha: 0.08)
        let fg: UIColor = checked ? .black : .white

        let icon: UIView
        if let symbol = symbol {
            let iv = UIImageView(image: GlassKit.image(symbol, pointSize: 19, weight: .regular))
            iv.tintColor = fg
            iv.contentMode = .center
            icon = iv
        } else if let img = UIImage(contentsOfFile: Bundle.main.bundlePath + "/public/holos-icon.png") {
            // Ícone atual do app (o mesmo da tela inicial), copiado do pacote web.
            let iv = UIImageView(image: img)
            iv.contentMode = .scaleAspectFill
            iv.layer.cornerRadius = 8
            iv.layer.cornerCurve = .continuous
            iv.clipsToBounds = true
            icon = iv
        } else {
            let l = UILabel()
            l.text = "HOLOS"
            l.font = .systemFont(ofSize: 8.5, weight: .heavy)
            l.textAlignment = .center
            l.textColor = .black
            l.backgroundColor = UIColor(red: 0.96, green: 0.77, blue: 0.26, alpha: 1)
            l.layer.cornerRadius = 8
            l.layer.cornerCurve = .continuous
            l.clipsToBounds = true
            icon = l
        }
        icon.translatesAutoresizingMaskIntoConstraints = false
        let name = UILabel()
        name.text = title
        name.textColor = fg
        name.font = .systemFont(ofSize: 17, weight: .medium)
        let texts = UIStackView(arrangedSubviews: [name])
        texts.axis = .vertical
        texts.spacing = 1
        if let sub = sub {
            let s = UILabel()
            s.text = sub
            s.textColor = fg.withAlphaComponent(0.6)
            s.font = .systemFont(ofSize: 12)
            texts.addArrangedSubview(s)
        }
        let check = UIImageView(image: GlassKit.image("checkmark", pointSize: 16, weight: .semibold))
        check.tintColor = fg
        check.isHidden = !checked
        let h = UIStackView(arrangedSubviews: [icon, texts, check])
        h.axis = .horizontal
        h.spacing = 14
        h.alignment = .center
        h.isUserInteractionEnabled = false
        h.translatesAutoresizingMaskIntoConstraints = false
        b.addSubview(h)
        NSLayoutConstraint.activate([
            b.heightAnchor.constraint(greaterThanOrEqualToConstant: 56),
            h.leadingAnchor.constraint(equalTo: b.leadingAnchor, constant: 16),
            h.trailingAnchor.constraint(equalTo: b.trailingAnchor, constant: -16),
            h.topAnchor.constraint(equalTo: b.topAnchor, constant: 8),
            h.bottomAnchor.constraint(equalTo: b.bottomAnchor, constant: -8),
            icon.widthAnchor.constraint(equalToConstant: 30),
            icon.heightAnchor.constraint(equalToConstant: 30)
        ])
        return b
    }
}

private final class RowButton: UIControl {
    private let action: () -> Void
    init(action: @escaping () -> Void) {
        self.action = action
        super.init(frame: .zero)
        addTarget(self, action: #selector(fire), for: .touchUpInside)
    }
    required init?(coder: NSCoder) { fatalError() }
    @objc private func fire() { action() }
    override var isHighlighted: Bool {
        didSet { UIView.animate(withDuration: 0.15) { self.transform = self.isHighlighted ? CGAffineTransform(scaleX: 0.97, y: 0.97) : .identity } }
    }
}
