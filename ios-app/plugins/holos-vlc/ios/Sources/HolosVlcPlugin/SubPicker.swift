import UIKit

/// Lista das legendas online (OpenSubtitles). O nome do arquivo cabe numa linha; segurar o dedo numa legenda
/// expande a moldura para mostrar o nome inteiro (segurar de novo recolhe). Tocar escolhe.
final class SubPickerViewController: UITableViewController {
    private let items: [HolosSubResult]
    private let query: String
    private let onPick: (HolosSubResult) -> Void
    private var expanded = Set<Int>()

    init(items: [HolosSubResult], query: String, onPick: @escaping (HolosSubResult) -> Void) {
        self.items = items
        self.query = query
        self.onPick = onPick
        super.init(style: .insetGrouped)
        title = "Legendas online"
        preferredContentSize = CGSize(width: 440, height: min(560, 110 + CGFloat(items.count) * 64))
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        overrideUserInterfaceStyle = .dark
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "c")
        tableView.estimatedRowHeight = 60
        tableView.rowHeight = UITableView.automaticDimension
        navigationItem.rightBarButtonItem = UIBarButtonItem(systemItem: .close, primaryAction: UIAction { [weak self] _ in
            self?.dismiss(animated: true)
        })
        let lp = UILongPressGestureRecognizer(target: self, action: #selector(longPress(_:)))
        lp.minimumPressDuration = 0.45
        tableView.addGestureRecognizer(lp)
    }

    override func tableView(_ tableView: UITableView, titleForHeaderInSection section: Int) -> String? {
        "OpenSubtitles · \(query)"
    }

    override func tableView(_ tableView: UITableView, titleForFooterInSection section: Int) -> String? {
        "Segure uma legenda para ver o nome completo do arquivo."
    }

    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { items.count }

    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let c = tableView.dequeueReusableCell(withIdentifier: "c", for: indexPath)
        let r = items[indexPath.row]
        var cfg = UIListContentConfiguration.subtitleCell()
        cfg.text = r.name
        cfg.textProperties.font = .systemFont(ofSize: 15, weight: .semibold)
        cfg.textProperties.numberOfLines = expanded.contains(indexPath.row) ? 0 : 1
        cfg.textProperties.lineBreakMode = expanded.contains(indexPath.row) ? .byCharWrapping : .byTruncatingMiddle
        cfg.secondaryText = HolosSubs.langLabel(r.lang) + (r.downloads > 0 ? " · \(r.downloads) downloads" : "")
        cfg.secondaryTextProperties.color = .secondaryLabel
        cfg.image = UIImage(systemName: "captions.bubble")
        c.contentConfiguration = cfg
        return c
    }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        let r = items[indexPath.row]
        dismiss(animated: true) { [onPick] in onPick(r) }
    }

    @objc private func longPress(_ g: UILongPressGestureRecognizer) {
        guard g.state == .began, let ip = tableView.indexPathForRow(at: g.location(in: tableView)) else { return }
        if expanded.contains(ip.row) { expanded.remove(ip.row) } else { expanded.insert(ip.row) }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        UIView.animate(withDuration: 0.25) {
            self.tableView.performBatchUpdates {
                self.tableView.reloadRows(at: [ip], with: .none)
            }
        }
    }
}
