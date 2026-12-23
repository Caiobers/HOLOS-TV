import Foundation
import VLCKitSPM

/// Descobre a duração de um vídeo sem tocar, com o motor do VLC (abre MKV e AVI, que o AVPlayer recusa).
/// Uma leitura por vez; tudo na fila principal.
final class HolosDuration {
    private static var current: HolosDuration?

    private let media: VLCMedia
    private var done: ((Double) -> Void)?

    private init(_ url: URL, done: @escaping (Double) -> Void) {
        media = VLCMedia(url: url)
        self.done = done
    }

    /// done(segundos); 0 = o vídeo não informou, demorou demais ou foi cancelado.
    static func read(_ url: URL, done: @escaping (Double) -> Void) {
        cancel()
        let r = HolosDuration(url, done: done)
        current = r
        // 1 = VLCMediaParseNetwork: sem isso o VLC não lê endereços http.
        _ = r.media.parse(options: VLCMediaParsingOptions(rawValue: 1), timeout: 15000)
        r.wait(tries: 0)
    }

    static func cancel() {
        current?.finish(0)
    }

    private func wait(tries: Int) {
        guard done != nil else { return }
        let ms = media.length.intValue
        if ms > 0 { return finish(Double(ms) / 1000) }
        let st = media.parsedStatus
        if st == .done || st == .skipped || st == .failed || st == .timeout || tries >= 70 { return finish(0) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { [weak self] in self?.wait(tries: tries + 1) }
    }

    private func finish(_ sec: Double) {
        guard let cb = done else { return }
        done = nil
        media.parseStop()
        if HolosDuration.current === self { HolosDuration.current = nil }
        cb(sec)
    }
}
