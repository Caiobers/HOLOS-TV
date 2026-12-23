import Foundation
import UIKit

/// Downloads para ver offline (filmes e episódios). O arquivo vem pelo proxy local do app (o mesmo que
/// resolve os servidores bloqueados no DNS) e fica em Documents/Baixados/<nome>. O caminho absoluto
/// muda a cada atualização do app, então o JS guarda só o nome do arquivo e pede o endereço na hora.
/// Enquanto houver download, a tela não apaga sozinha; com o app fechado, o iOS pausa o download e
/// ele recomeça do zero na próxima vez (o JS mostra "Pausado").
final class HolosDownloads: NSObject, URLSessionDownloadDelegate {
    static let shared = HolosDownloads()

    var onEvent: (([String: Any]) -> Void)?
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 60
        cfg.timeoutIntervalForResource = 60 * 60 * 12
        return URLSession(configuration: cfg, delegate: self, delegateQueue: .main)
    }()
    private var tasks: [Int: (key: String, file: String, compat: Bool)] = [:]
    /// Conversões para formato compatível com transmissão (uma por vez).
    private var converting: String?
    private var convertQueue: [(key: String, file: String)] = []
    private var lastEmit: [String: Date] = [:]
    private var bgTask: UIBackgroundTaskIdentifier = .invalid

    static var dir: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let d = docs.appendingPathComponent("Baixados", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func url(for file: String) -> URL {
        dir.appendingPathComponent((file as NSString).lastPathComponent)
    }

    func start(key: String, file: String, url: URL, userAgent: String, compat: Bool = false) {
        if tasks.values.contains(where: { $0.key == key }) { return }
        HolosProxy.shared.local(for: url, userAgent: userAgent) { local in
            DispatchQueue.main.async {
                guard let local = local else {
                    self.onEvent?(["key": key, "status": "error", "error": "Proxy local indisponível"])
                    return
                }
                let t = self.session.downloadTask(with: local)
                self.tasks[t.taskIdentifier] = (key, file, compat)
                t.resume()
                self.refreshAwake()
                self.onEvent?(["key": key, "status": "downloading", "progress": 0])
            }
        }
    }

    func cancel(key: String) {
        session.getAllTasks { all in
            DispatchQueue.main.async {
                for t in all where self.tasks[t.taskIdentifier]?.key == key {
                    self.tasks[t.taskIdentifier] = nil
                    t.cancel()
                }
                self.refreshAwake()
            }
        }
    }

    func remove(file: String) {
        try? FileManager.default.removeItem(at: HolosDownloads.url(for: file))
    }

    func active() -> [String] {
        tasks.values.map { $0.key } + convertQueue.map { $0.key } + (converting.map { [$0] } ?? [])
    }

    /// Formatos que o AirPlay e o Google Cast recebem sem conversão.
    static func castable(_ file: String) -> Bool {
        ["mp4", "m4v", "mov"].contains((file as NSString).pathExtension.lowercased())
    }

    /// Converte um arquivo já baixado para MP4 (compatível com transmissão). Eventos: "converting" e "done".
    func convert(key: String, file: String) {
        if converting == key || convertQueue.contains(where: { $0.key == key }) { return }
        convertQueue.append((key, file))
        onEvent?(["key": key, "status": "converting", "progress": 0, "queued": converting != nil])
        nextConvert()
    }

    private func nextConvert() {
        guard converting == nil, !convertQueue.isEmpty else { return refreshAwake() }
        let job = convertQueue.removeFirst()
        converting = job.key
        refreshAwake()
        let src = HolosDownloads.url(for: job.file)
        let base = (job.file as NSString).deletingPathExtension
        let outName = base + ".mp4"
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(base + "-conv.mp4")
        guard FileManager.default.fileExists(atPath: src.path) else {
            converting = nil
            onEvent?(["key": job.key, "status": "error", "error": "O arquivo baixado não está mais neste aparelho."])
            return nextConvert()
        }
        var last = Date.distantPast
        HolosConvert.run(input: src, output: tmp, progress: { [weak self] p in
            let now = Date()
            if now.timeIntervalSince(last) < 1 { return }
            last = now
            self?.onEvent?(["key": job.key, "status": "converting", "progress": p])
        }, done: { [weak self] ok, err in
            guard let self = self else { return }
            self.converting = nil
            let fm = FileManager.default
            if ok {
                let dest = HolosDownloads.url(for: outName)
                try? fm.removeItem(at: dest)
                do {
                    try fm.moveItem(at: tmp, to: dest)
                    if dest.path != src.path { try? fm.removeItem(at: src) }
                    var values = URLResourceValues()
                    values.isExcludedFromBackup = true
                    var d = dest
                    try? d.setResourceValues(values)
                    let bytes = ((try? fm.attributesOfItem(atPath: dest.path))?[.size] as? NSNumber)?.int64Value ?? 0
                    self.onEvent?(["key": job.key, "status": "done", "file": outName, "bytes": bytes, "progress": 1, "converted": true])
                } catch {
                    self.onEvent?(["key": job.key, "status": "done", "file": job.file, "progress": 1, "convertError": error.localizedDescription])
                }
            } else {
                try? fm.removeItem(at: tmp)
                self.onEvent?(["key": job.key, "status": "done", "file": job.file, "progress": 1, "convertError": err ?? "Falhou"])
            }
            self.nextConvert()
        })
    }

    func list() -> [[String: Any]] {
        let fm = FileManager.default
        let names = (try? fm.contentsOfDirectory(atPath: HolosDownloads.dir.path)) ?? []
        return names.map { name in
            let attrs = try? fm.attributesOfItem(atPath: HolosDownloads.url(for: name).path)
            return ["file": name, "bytes": (attrs?[.size] as? NSNumber)?.int64Value ?? 0]
        }
    }

    /// Tela acesa e um pouco de tempo extra em segundo plano enquanto houver download.
    private func refreshAwake() {
        let busy = !tasks.isEmpty || converting != nil
        UIApplication.shared.isIdleTimerDisabled = busy
        if busy && bgTask == .invalid {
            bgTask = UIApplication.shared.beginBackgroundTask(withName: "holos.downloads") { [weak self] in
                guard let self = self else { return }
                UIApplication.shared.endBackgroundTask(self.bgTask)
                self.bgTask = .invalid
            }
        } else if !busy && bgTask != .invalid {
            UIApplication.shared.endBackgroundTask(bgTask)
            bgTask = .invalid
        }
    }

    // MARK: URLSessionDownloadDelegate

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64,
                    totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard let info = tasks[downloadTask.taskIdentifier] else { return }
        let now = Date()
        if let last = lastEmit[info.key], now.timeIntervalSince(last) < 0.7 { return }
        lastEmit[info.key] = now
        let total = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : 0
        onEvent?([
            "key": info.key,
            "status": "downloading",
            "written": totalBytesWritten,
            "total": total,
            "progress": total > 0 ? Double(totalBytesWritten) / Double(total) : 0
        ])
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let info = tasks[downloadTask.taskIdentifier] else { return }
        let status = (downloadTask.response as? HTTPURLResponse)?.statusCode ?? 200
        if status >= 400 {
            onEvent?(["key": info.key, "status": "error", "error": "O servidor recusou o download (HTTP \(status))."])
            return
        }
        let dest = HolosDownloads.url(for: info.file)
        let fm = FileManager.default
        try? fm.removeItem(at: dest)
        do {
            try fm.moveItem(at: location, to: dest)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var d = dest
            try? d.setResourceValues(values)
            let bytes = ((try? fm.attributesOfItem(atPath: dest.path))?[.size] as? NSNumber)?.int64Value ?? 0
            if info.compat && !HolosDownloads.castable(info.file) {
                // Pedido "compatível com transmissão": converte agora (o original some quando terminar).
                convert(key: info.key, file: info.file)
            } else {
                onEvent?(["key": info.key, "status": "done", "file": info.file, "bytes": bytes, "progress": 1])
            }
        } catch {
            onEvent?(["key": info.key, "status": "error", "error": "Não deu para salvar o arquivo: \(error.localizedDescription)"])
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let info = tasks.removeValue(forKey: task.taskIdentifier) else { return }
        lastEmit[info.key] = nil
        refreshAwake()
        if let e = error as NSError?, e.code != NSURLErrorCancelled {
            onEvent?(["key": info.key, "status": "error", "error": e.localizedDescription])
        }
    }
}
