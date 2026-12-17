import Foundation

/// Legendas online pelo OpenSubtitles (API REST). A chave da API (e o login opcional) o usuário digita em
/// Ajustes › Legendas; ficam só no aparelho. Busca por nome + ano (ou série + temporada/episódio), português do
/// Brasil primeiro, depois Portugal e inglês. Os arquivos baixados ficam em Caches/Legendas/<file_id>.srt.
struct HolosSubsConfig {
    var key = ""
    var user = ""
    var pass = ""
    var auto = false
    var query = ""
    var year = ""
    var season = 0
    var episode = 0
    var tmdbId = ""
    /// Escolha guardada deste título: arquivo baixado, faixa embutida (nome) ou "off", e o atraso em ms.
    var file = ""
    var track = ""
    var delayMs = 0

    init() {}

    init(_ d: [String: Any]?) {
        guard let d = d else { return }
        key = (d["key"] as? String) ?? ""
        user = (d["user"] as? String) ?? ""
        pass = (d["pass"] as? String) ?? ""
        auto = (d["auto"] as? Bool) ?? false
        query = (d["query"] as? String) ?? ""
        year = (d["year"] as? String) ?? ""
        season = (d["season"] as? NSNumber)?.intValue ?? 0
        episode = (d["episode"] as? NSNumber)?.intValue ?? 0
        tmdbId = (d["tmdbId"] as? String) ?? ""
        file = (d["file"] as? String) ?? ""
        track = (d["track"] as? String) ?? ""
        delayMs = (d["delay"] as? NSNumber)?.intValue ?? 0
    }
}

struct HolosSubResult {
    let fileId: Int
    let name: String
    let lang: String
    let downloads: Int
}

enum HolosSubs {
    private static let base = "https://api.opensubtitles.com/api/v1"
    private static var token: String?
    /// Depois do login o OpenSubtitles pode indicar outro servidor (base_url, ex.: contas VIP).
    private static var tokenBase = ""
    private static var tokenUser = ""
    private static var tokenAt = Date.distantPast

    static var dir: URL {
        let c = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let d = c.appendingPathComponent("Legendas", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func url(for file: String) -> URL {
        dir.appendingPathComponent((file as NSString).lastPathComponent)
    }

    static func langLabel(_ l: String) -> String {
        switch l.lowercased() {
        case "pt-br", "pb": return "Português (Brasil)"
        case "pt-pt", "pt": return "Português (Portugal)"
        case "en": return "Inglês"
        case "es": return "Espanhol"
        default: return l.uppercased()
        }
    }

    private static func request(_ path: String, method: String = "GET", body: [String: Any]? = nil, cfg: HolosSubsConfig,
                                auth: Bool, done: @escaping ([String: Any]?, String?) -> Void) {
        let host = auth && token != nil && !tokenBase.isEmpty ? "https://\(tokenBase)/api/v1" : base
        guard let u = URL(string: host + path) else { return done(nil, "Endereço inválido") }
        var r = URLRequest(url: u, timeoutInterval: 20)
        r.httpMethod = method
        r.setValue(cfg.key, forHTTPHeaderField: "Api-Key")
        r.setValue("HolosTV v1.0", forHTTPHeaderField: "User-Agent")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body = body {
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = try? JSONSerialization.data(withJSONObject: body)
        }
        if auth, let t = token { r.setValue("Bearer \(t)", forHTTPHeaderField: "Authorization") }
        URLSession.shared.dataTask(with: r) { data, resp, err in
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            let json = data.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
            DispatchQueue.main.async {
                if let err = err { return done(nil, err.localizedDescription) }
                if code == 401 || code == 403 {
                    let m = (json?["message"] as? String) ?? ""
                    if auth { token = nil }
                    return done(json, path == "/login" || path == "/infos/user" ? "Usuário ou senha do OpenSubtitles não entraram." + (m.isEmpty ? "" : " (\(m))") : "O OpenSubtitles recusou a chave da API.")
                }
                if code == 406 || code == 429 {
                    let m = (json?["message"] as? String) ?? "Limite de downloads do OpenSubtitles atingido por hoje."
                    return done(json, m)
                }
                if code >= 400 { return done(json, (json?["message"] as? String) ?? "OpenSubtitles respondeu \(code).") }
                done(json, nil)
            }
        }.resume()
    }

    /// Login opcional (mais downloads por dia). O token vale por um dia; fica só na memória.
    private static func ensureLogin(_ cfg: HolosSubsConfig, done: @escaping (String?) -> Void) {
        guard !cfg.user.isEmpty, !cfg.pass.isEmpty else { return done(nil) }
        if token != nil, tokenUser == cfg.user, Date().timeIntervalSince(tokenAt) < 20 * 3600 { return done(nil) }
        token = nil
        request("/login", method: "POST", body: ["username": cfg.user.trimmingCharacters(in: .whitespaces), "password": cfg.pass], cfg: cfg, auth: false) { j, err in
            if let t = j?["token"] as? String, !t.isEmpty {
                token = t
                var b = (j?["base_url"] as? String) ?? ""
                if let r = b.range(of: "://") { b = String(b[r.upperBound...]) }
                tokenBase = b.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                tokenUser = cfg.user
                tokenAt = Date()
                done(nil)
            } else {
                done(err ?? "Login do OpenSubtitles não funcionou.")
            }
        }
    }

    /// Confere a chave (e o login, se houver) com uma busca pequena.
    static func test(_ cfg: HolosSubsConfig, done: @escaping (String?) -> Void) {
        guard !cfg.key.isEmpty else { return done("Falta a chave da API.") }
        // Primeiro só a chave; depois, se houver, o login (com token novo).
        request("/infos/formats", cfg: cfg, auth: false) { _, err in
            if let err = err { return done(err) }
            guard !cfg.user.isEmpty, !cfg.pass.isEmpty else { return done(nil) }
            token = nil
            ensureLogin(cfg) { err in
                if let err = err { return done("A chave funciona, mas o login não: " + err) }
                request("/infos/user", cfg: cfg, auth: true) { _, err in done(err) }
            }
        }
    }

    static func search(_ cfg: HolosSubsConfig, done: @escaping ([HolosSubResult], String?) -> Void) {
        guard !cfg.key.isEmpty else { return done([], "Adicione a chave do OpenSubtitles em Ajustes › Legendas.") }
        guard !cfg.query.isEmpty || !cfg.tmdbId.isEmpty else { return done([], "Sem nome para procurar.") }
        var q: [URLQueryItem] = [URLQueryItem(name: "languages", value: "en,pt-br,pt-pt")]
        let episode = cfg.season > 0 && cfg.episode > 0
        if !cfg.tmdbId.isEmpty, cfg.tmdbId != "0" {
            q.append(URLQueryItem(name: episode ? "parent_tmdb_id" : "tmdb_id", value: cfg.tmdbId))
        } else {
            q.append(URLQueryItem(name: "query", value: cfg.query.lowercased()))
            if !episode, !cfg.year.isEmpty { q.append(URLQueryItem(name: "year", value: cfg.year)) }
        }
        if episode {
            q.append(URLQueryItem(name: "season_number", value: String(cfg.season)))
            q.append(URLQueryItem(name: "episode_number", value: String(cfg.episode)))
            q.append(URLQueryItem(name: "type", value: "episode"))
        } else {
            q.append(URLQueryItem(name: "type", value: "movie"))
        }
        // A API pede os parâmetros em ordem alfabética.
        q.sort { $0.name < $1.name }
        var c = URLComponents()
        c.queryItems = q
        let path = "/subtitles?" + (c.percentEncodedQuery ?? "")
        ensureLogin(cfg) { _ in
            request(path, cfg: cfg, auth: true) { j, err in
                if let err = err { return done([], err) }
                var out: [HolosSubResult] = []
                for item in (j?["data"] as? [[String: Any]]) ?? [] {
                    guard let a = item["attributes"] as? [String: Any],
                          let f = (a["files"] as? [[String: Any]])?.first,
                          let id = (f["file_id"] as? NSNumber)?.intValue else { continue }
                    let lang = (a["language"] as? String) ?? ""
                    let name = (a["release"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? (f["file_name"] as? String) ?? "Legenda"
                    out.append(HolosSubResult(fileId: id, name: name, lang: lang, downloads: (a["download_count"] as? NSNumber)?.intValue ?? 0))
                }
                let rank: (String) -> Int = { l in
                    switch l.lowercased() { case "pt-br": return 0; case "pt-pt": return 1; case "en": return 2; default: return 3 }
                }
                out.sort { rank($0.lang) != rank($1.lang) ? rank($0.lang) < rank($1.lang) : $0.downloads > $1.downloads }
                done(out, out.isEmpty ? "Nenhuma legenda encontrada para este título." : nil)
            }
        }
    }

    /// Baixa (ou usa a cópia guardada) e devolve o arquivo local.
    static func download(_ fileId: Int, cfg: HolosSubsConfig, done: @escaping (URL?, String?) -> Void) {
        let dest = url(for: "\(fileId).srt")
        if FileManager.default.fileExists(atPath: dest.path) { return done(dest, nil) }
        ensureLogin(cfg) { _ in
            request("/download", method: "POST", body: ["file_id": fileId, "sub_format": "srt"], cfg: cfg, auth: true) { j, err in
                if let err = err { return done(nil, err) }
                guard let link = (j?["link"] as? String).flatMap(URL.init(string:)) else { return done(nil, "O OpenSubtitles não mandou o link da legenda.") }
                URLSession.shared.downloadTask(with: link) { tmp, _, err in
                    // O arquivo temporário some quando este bloco termina: move já, fora da fila principal.
                    var fail: String? = err?.localizedDescription
                    if let tmp = tmp, fail == nil {
                        try? FileManager.default.removeItem(at: dest)
                        do { try FileManager.default.moveItem(at: tmp, to: dest) } catch { fail = error.localizedDescription }
                    } else if fail == nil {
                        fail = "Falhou o download da legenda."
                    }
                    DispatchQueue.main.async { fail == nil ? done(dest, nil) : done(nil, fail) }
                }.resume()
            }
        }
    }
}
