import Foundation
import VLCKitSPM

/// Converte um arquivo baixado (MKV/AVI…) para MP4 que o AirPlay e o Google Cast aceitam, usando o
/// próprio motor VLC do app (stream output). Vídeo H.264/HEVC só muda de "embalagem" (rápido, sem perder
/// qualidade); outros codecs de vídeo são recodificados em H.264 pelo VideoToolbox. Áudio que não for AAC
/// (DTS, AC3, E-AC3…) vira AAC estéreo. Legendas embutidas ficam de fora.
final class HolosConvert: NSObject {
    private static var running: [HolosConvert] = []

    private let input: URL
    private let output: URL
    private let progress: (Double) -> Void
    private let done: (Bool, String?) -> Void
    private var probe: VLCMedia?
    private var player: VLCMediaPlayer?
    private var timer: Timer?
    private var started = false
    private var finished = false
    private var lastPos: Float = 0
    private var lastMove = Date()

    private init(input: URL, output: URL, progress: @escaping (Double) -> Void, done: @escaping (Bool, String?) -> Void) {
        self.input = input
        self.output = output
        self.progress = progress
        self.done = done
    }

    /// Roda na fila principal. progress: 0…1; done(ok, erro).
    static func run(input: URL, output: URL, progress: @escaping (Double) -> Void, done: @escaping (Bool, String?) -> Void) {
        let c = HolosConvert(input: input, output: output, progress: progress, done: done)
        running.append(c)
        c.inspect()
    }

    /// Lê os codecs do arquivo para decidir o que copiar e o que converter.
    private func inspect() {
        let m = VLCMedia(url: input)
        probe = m
        _ = m.parse(withOptions: VLCMediaParsingOptions(rawValue: 0), timeout: 8000)
        waitParsed(tries: 0)
    }

    private func waitParsed(tries: Int) {
        guard !finished else { return }
        if let m = probe, m.parsedStatus == .done || m.parsedStatus == .skipped || m.parsedStatus == .failed || m.parsedStatus == .timeout || tries >= 20 {
            begin()
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in self?.waitParsed(tries: tries + 1) }
    }

    private static func fourcc(_ v: Any?) -> String {
        guard let n = (v as? NSNumber)?.uint32Value, n != 0 else { return "" }
        let bytes = [n & 0xff, (n >> 8) & 0xff, (n >> 16) & 0xff, (n >> 24) & 0xff].map { UInt8($0) }
        return String(bytes: bytes, encoding: .ascii)?.trimmingCharacters(in: .whitespaces).lowercased() ?? ""
    }

    private func begin() {
        guard player == nil, !finished else { return }
        var vcodec = "", acodec = ""
        for t in probe?.tracksInformation ?? [] {
            guard let d = t as? [String: Any], let type = d[VLCMediaTracksInformationType] as? String else { continue }
            let c = HolosConvert.fourcc(d[VLCMediaTracksInformationCodec])
            if type == VLCMediaTracksInformationTypeVideo && vcodec.isEmpty { vcodec = c }
            if type == VLCMediaTracksInformationTypeAudio && acodec.isEmpty { acodec = c }
        }
        let copyVideo = vcodec.isEmpty || ["h264", "avc1", "hevc", "hvc1", "hev1"].contains(vcodec)
        let copyAudio = acodec == "mp4a"
        var parts: [String] = []
        if !copyVideo { parts.append("vcodec=h264,venc=avcodec{codec=h264_videotoolbox},vb=6000") }
        if !copyAudio { parts.append("acodec=mp4a,ab=192,channels=2,samplerate=48000") }
        try? FileManager.default.removeItem(at: output)
        let dst = output.path.replacingOccurrences(of: "'", with: "")
        let std = "std{access=file,mux=mp4,dst='\(dst)'}"
        let sout = parts.isEmpty ? "#\(std)" : "#transcode{\(parts.joined(separator: ","))}:\(std)"
        NSLog("[HolosConvert] video=%@ audio=%@ sout=%@", vcodec, acodec, sout)

        let m = VLCMedia(url: input)
        m.addOption(":sout=\(sout)")
        m.addOption(":no-sout-all")
        m.addOption(":no-sout-spu")
        m.addOption(":audio-language=por,pt,pob,bra")
        let p = VLCMediaPlayer()
        p.media = m
        player = p
        p.play()
        lastMove = Date()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in self?.tick() }
    }

    private func tick() {
        guard let p = player, !finished else { return }
        let pos = p.position
        if pos > lastPos + 0.0001 {
            lastPos = pos
            lastMove = Date()
            progress(Double(min(0.99, max(0, pos))))
        }
        switch p.state {
        case .opening, .buffering, .playing, .esAdded:
            started = true
        case .ended:
            return finish(ok: true, nil)
        case .error:
            return finish(ok: false, "O motor de vídeo não conseguiu converter este arquivo.")
        case .stopped:
            if started { return finish(ok: lastPos > 0.95, lastPos > 0.95 ? nil : "A conversão parou no meio.") }
        default:
            break
        }
        if Date().timeIntervalSince(lastMove) > 120 { finish(ok: false, "A conversão travou. Deixe o app aberto e tente de novo.") }
    }

    private func finish(ok: Bool, _ error: String?) {
        guard !finished else { return }
        finished = true
        timer?.invalidate()
        timer = nil
        let p = player
        player = nil
        p?.stop()
        // Dá um instante para o VLC fechar o arquivo (o MP4 é finalizado no stop).
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
            let size = ((try? FileManager.default.attributesOfItem(atPath: self.output.path))?[.size] as? NSNumber)?.int64Value ?? 0
            let good = ok && size > 1_000_000
            if !good { try? FileManager.default.removeItem(at: self.output) }
            self.done(good, good ? nil : (error ?? "O arquivo convertido ficou vazio."))
            HolosConvert.running.removeAll { $0 === self }
        }
    }
}
