import UIKit
import VLCKitSPM

/// Miniaturas para a prévia ao arrastar a barra do player VLC (qualquer formato que o VLC lê).
/// Gera por trás, uma de cada vez: a cada 30 s perto de onde a pessoa está (±10 min) e a cada 2 min no resto;
/// num arquivo baixado no iPad, a cada 10 s no vídeo todo. Ficam guardadas por título em Caches/Miniaturas/<chave>/,
/// então na próxima vez a prévia já está pronta.
final class HolosThumbs: NSObject, VLCMediaThumbnailerDelegate {
    private let url: URL
    private let userAgent: String
    private let local: Bool
    private let dir: URL?
    private var lenSec = 0
    private var center = 0
    private var images: [Int: UIImage] = [:]
    private var failed = Set<Int>()
    private var busy: Int?
    private var thumbnailer: VLCMediaThumbnailer?
    private var stopped = false
    private var paused = false
    private var timeouts = 0

    init(url: URL, userAgent: String, key: String) {
        self.url = url
        self.userAgent = userAgent
        self.local = url.isFileURL
        if key.isEmpty {
            dir = nil
        } else {
            let safe = key.replacingOccurrences(of: "[^A-Za-z0-9_.-]", with: "_", options: .regularExpression)
            let c = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            HolosThumbs.prune(c.appendingPathComponent("Miniaturas", isDirectory: true))
            let d = c.appendingPathComponent("Miniaturas/" + safe, isDirectory: true)
            try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
            dir = d
        }
        super.init()
        loadSaved()
    }

    /// Guarda as miniaturas dos 40 títulos vistos por último; apaga as mais antigas.
    private static func prune(_ root: URL) {
        let fm = FileManager.default
        guard let dirs = try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: [.contentModificationDateKey]), dirs.count > 40 else { return }
        let sorted = dirs.sorted {
            let a = (try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            let b = (try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            return a < b
        }
        for d in sorted.prefix(dirs.count - 40) { try? fm.removeItem(at: d) }
    }

    /// Passo da grade principal (perto da posição) e do resto do vídeo.
    private var nearStep: Int { local ? 10 : 30 }
    private var farStep: Int { local ? 10 : 120 }

    private func loadSaved() {
        guard let dir = dir, let files = try? FileManager.default.contentsOfDirectory(atPath: dir.path) else { return }
        for f in files where f.hasSuffix(".jpg") {
            if let s = Int(f.dropLast(4)), let img = UIImage(contentsOfFile: dir.appendingPathComponent(f).path) {
                images[s] = img
            }
        }
    }

    /// Chamado pelo player a cada atualização: duração, posição e se está tocando.
    func update(lenSec: Int, posSec: Int, playing: Bool) {
        guard lenSec > 0 else { return }
        self.lenSec = lenSec
        center = posSec
        // Na internet só gera com o vídeo tocando, para não disputar a conexão quando ele está carregando.
        paused = !local && !playing
        next()
    }

    /// Arrastando a barra: prioriza a região onde o dedo está.
    func focus(_ sec: Int) {
        center = sec
        next()
    }

    /// Miniatura mais próxima do segundo pedido (até um passo de distância).
    func image(near sec: Int) -> UIImage? {
        if let i = images[sec] { return i }
        let maxDist = max(nearStep, 45)
        var best: (Int, UIImage)?
        for (s, img) in images {
            let d = abs(s - sec)
            if d <= maxDist, best == nil || d < abs(best!.0 - sec) { best = (s, img) }
        }
        return best?.1
    }

    func stop() {
        stopped = true
        thumbnailer?.delegate = nil
        thumbnailer = nil
    }

    private func wanted() -> Int? {
        guard lenSec > 0 else { return nil }
        let last = max(0, lenSec - 5)
        var slots: [Int] = []
        let lo = max(0, center - 600), hi = min(last, center + 600)
        var s = (lo / nearStep) * nearStep
        while s <= hi { slots.append(s); s += nearStep }
        s = 0
        while s <= last { slots.append(s); s += farStep }
        return slots
            .filter { images[$0] == nil && !failed.contains($0) }
            .min { abs($0 - center) < abs($1 - center) }
    }

    private func next() {
        guard !stopped, !paused, busy == nil, timeouts < 6, let sec = wanted() else { return }
        busy = sec
        let m = VLCMedia(url: url)
        if !local {
            m.addOption(":http-user-agent=\(userAgent)")
            m.addOption(":network-caching=1500")
        }
        m.addOption(":no-audio")
        let t = VLCMediaThumbnailer(media: m, andDelegate: self)
        t.thumbnailWidth = 320
        t.thumbnailHeight = 180
        t.snapshotPosition = Float(sec) / Float(max(lenSec, 1))
        thumbnailer = t
        t.fetchThumbnail()
    }

    private func done(_ img: CGImage?) {
        guard let sec = busy else { return }
        busy = nil
        thumbnailer = nil
        if let img = img {
            timeouts = 0
            let ui = UIImage(cgImage: img)
            images[sec] = ui
            if let dir = dir, let data = ui.jpegData(compressionQuality: 0.7) {
                try? data.write(to: dir.appendingPathComponent("\(sec).jpg"))
            }
        } else {
            timeouts += 1
            failed.insert(sec)
        }
        guard !stopped else { return }
        // Na internet, um respiro entre uma e outra para não pesar na reprodução.
        DispatchQueue.main.asyncAfter(deadline: .now() + (local ? 0.05 : 1.2)) { [weak self] in self?.next() }
    }

    func mediaThumbnailerDidTimeOut(_ mediaThumbnailer: VLCMediaThumbnailer) {
        DispatchQueue.main.async { self.done(nil) }
    }

    func mediaThumbnailer(_ mediaThumbnailer: VLCMediaThumbnailer, didFinishThumbnail thumbnail: CGImage) {
        DispatchQueue.main.async { self.done(thumbnail) }
    }
}
