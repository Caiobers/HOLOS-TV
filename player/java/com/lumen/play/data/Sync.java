package com.lumen.play.data;

import android.content.Context;
import android.net.Uri;
import android.util.JsonReader;
import android.util.JsonToken;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Baixa o catálogo da fonte configurada e grava no SQLite.
 * Tudo é lido em fluxo (JsonReader / linha a linha): nem o JSON nem a M3U inteira ficam na memória.
 */
public final class Sync {
    private Sync() {}

    public interface Progress { void on(String msg); }

    public static final class AuthException extends IOException {
        AuthException(String m) { super(m); }
    }

    // ---------- HTTP ----------

    public static HttpURLConnection open(Context c, String url) throws IOException {
        HttpURLConnection conn = null;
        // Segue redirecionamentos manualmente (o HttpURLConnection não troca de http para https sozinho).
        for (int hop = 0; hop < 5; hop++) {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", Store.ua(c));
            conn.setRequestProperty("Accept-Encoding", "gzip");
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                url = new URL(new URL(url), conn.getHeaderField("Location")).toString();
                conn.disconnect();
                continue;
            }
            if (code == 401 || code == 403) throw new AuthException("O servidor recusou o acesso (HTTP " + code + ").");
            if (code >= 520 && code <= 527) {
                // Erros da Cloudflare: o endereço existe, mas o servidor de verdade não respondeu.
                throw new IOException("O servidor não respondeu (HTTP " + code + "). Confira o endereço e a porta "
                        + "(ex.: :8080) ou tente mais tarde.");
            }
            if (code >= 400) throw new IOException("O servidor respondeu HTTP " + code + ".");
            return conn;
        }
        throw new IOException("Redirecionamentos demais.");
    }

    static InputStream body(HttpURLConnection conn) throws IOException {
        InputStream in = conn.getInputStream();
        if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) in = new GZIPInputStream(in, 16384);
        return in;
    }

    // ---------- entrada ----------

    /** Sincroniza tudo. Lança IOException com mensagem amigável em pt-BR. */
    public static void run(Context c, Progress p) throws IOException {
        // Uma sincronização por vez (a da madrugada e a do app podem se cruzar).
        synchronized (RUN_LOCK) {
            runLocked(c, p);
        }
    }

    private static final Object RUN_LOCK = new Object();

    private static void runLocked(Context c, Progress p) throws IOException {
        if (Store.XTREAM.equals(Store.type(c))) {
            p.on("Entrando na conta…");
            login(c);
            p.on("Baixando canais ao vivo…");
            xtream(c, Db.LIVE, p);
            p.on("Baixando filmes…");
            try {
                xtream(c, Db.VOD, p);
            } catch (IOException e) {
                // Alguns planos não têm filmes: segue só com o ao vivo.
            }
            p.on("Baixando séries…");
            try {
                xtream(c, Db.SERIES, p);
            } catch (IOException e) {
                // idem para séries
            }
        } else {
            p.on("Baixando a lista M3U…");
            m3u(c, Store.m3u(c), p);
        }
        Store.setLastSync(c, System.currentTimeMillis());
    }

    /** Guia XMLTV depois do catálogo. Falha aqui não estraga a sincronização (o Xtream ainda tem o "agora"). */
    public static boolean guide(Context c, Progress p) {
        if (Store.epgUrl(c).isEmpty()) return false;
        p.on("Baixando o guia de programação…");
        try {
            return Epg.download(c, p) > 0;
        } catch (Exception e) {
            Store.setLastEpg(c, System.currentTimeMillis() - com.lumen.play.util.Nightly.OLD_MS + 2L * 3600_000); // tenta de novo em ~2 h
            return false;
        }
    }

    // ---------- Xtream Codes ----------

    public static String api(Context c, String action) {
        Uri.Builder b = Uri.parse(Store.server(c) + "/player_api.php").buildUpon()
                .appendQueryParameter("username", Store.user(c))
                .appendQueryParameter("password", Store.pass(c));
        if (action != null) b.appendQueryParameter("action", action);
        return b.build().toString();
    }

    /** player_api.php sem ação: confere usuário/senha e guarda validade e telas da conta. */
    public static void login(Context c) throws IOException {
        HttpURLConnection conn = open(c, api(c, null));
        String auth = null, status = null, exp = null, maxCon = null;
        try (JsonReader r = reader(conn)) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) throw new AuthException("Usuário ou senha incorretos.");
            r.beginObject();
            while (r.hasNext()) {
                if ("user_info".equals(r.nextName()) && r.peek() == JsonToken.BEGIN_OBJECT) {
                    r.beginObject();
                    while (r.hasNext()) {
                        String k = r.nextName();
                        String v = str(r);
                        if ("auth".equals(k)) auth = v;
                        else if ("status".equals(k)) status = v;
                        else if ("exp_date".equals(k)) exp = v;
                        else if ("max_connections".equals(k)) maxCon = v;
                    }
                    r.endObject();
                } else {
                    r.skipValue();
                }
            }
            r.endObject();
        } catch (IllegalStateException | NumberFormatException e) {
            throw new AuthException("Resposta inesperada do servidor. Confira o endereço.");
        } finally {
            conn.disconnect();
        }
        if (!"1".equals(auth)) throw new AuthException("Usuário ou senha incorretos.");
        if (exp != null && exp.matches("\\d{9,}")) Store.setExpiry(c, Long.parseLong(exp) * 1000);
        else Store.setExpiry(c, 0);
        if ("Expired".equalsIgnoreCase(status)) throw new AuthException("A assinatura IPTV venceu. Renove com o seu fornecedor.");
        if (status != null && !"Active".equalsIgnoreCase(status)) throw new AuthException("Conta " + status + ".");
        StringBuilder acc = new StringBuilder("Conta ativa");
        if (exp != null && exp.matches("\\d{9,}")) {
            java.text.DateFormat f = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, new java.util.Locale("pt", "BR"));
            acc.append(" · vence em ").append(f.format(new java.util.Date(Long.parseLong(exp) * 1000)));
        }
        if (maxCon != null && !maxCon.isEmpty()) acc.append(" · ").append(maxCon).append(maxCon.equals("1") ? " tela" : " telas");
        Store.setAccount(c, acc.toString());
    }

    private static void xtream(Context c, String kind, Progress p) throws IOException {
        boolean live = Db.LIVE.equals(kind), series = Db.SERIES.equals(kind);
        String what = live ? "live" : series ? "series" : "vod";
        Map<String, String> cats = new HashMap<>();
        java.util.List<String> catOrder = new java.util.ArrayList<>();
        HttpURLConnection conn = open(c, api(c, "get_" + what + "_categories"));
        try (JsonReader r = reader(conn)) {
            if (r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray();
                while (r.hasNext()) {
                    String id = null, name = null;
                    r.beginObject();
                    while (r.hasNext()) {
                        String k = r.nextName();
                        if ("category_id".equals(k)) id = str(r);
                        else if ("category_name".equals(k)) name = str(r);
                        else r.skipValue();
                    }
                    r.endObject();
                    if (id != null) {
                        cats.put(id, name);
                        catOrder.add(id);
                    }
                }
                r.endArray();
            } else {
                r.skipValue();
            }
        } finally {
            conn.disconnect();
        }

        String base = Store.server(c) + (live ? "/live/" : "/movie/") + Uri.encode(Store.user(c)) + "/" + Uri.encode(Store.pass(c)) + "/";
        String liveExt = Store.liveExt(c);
        Db db = Db.get(c);
        conn = open(c, api(c, series ? "get_series" : "get_" + what + "_streams"));
        int n = 0;
        try (JsonReader r = reader(conn); Db.Writer w = db.new Writer(kind)) {
            for (String id : catOrder) w.cat(kind, id, cats.get(id));
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw new IOException("O servidor não enviou a lista.");
            r.beginArray();
            while (r.hasNext()) {
                String sid = null, name = null, icon = null, cid = null, epg = null, ext = null, rating = null;
                long num = 0, added = 0;
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    switch (k) {
                        case "stream_id": case "series_id": sid = str(r); break;
                        case "name": name = str(r); break;
                        case "stream_icon": case "cover": icon = str(r); break;
                        case "category_id": cid = str(r); break;
                        case "epg_channel_id": epg = str(r); break;
                        case "container_extension": ext = str(r); break;
                        case "rating": rating = str(r); break;
                        case "num": num = parseLong(str(r)); break;
                        case "added": case "last_modified": added = parseLong(str(r)); break;
                        default: r.skipValue();
                    }
                }
                r.endObject();
                if (sid == null || name == null) continue;
                if (cid != null && !cats.containsKey(cid)) {
                    cats.put(cid, "Outros");
                    w.cat(kind, cid, "Outros");
                }
                String url = series ? "" : base + sid + "." + (live ? liveExt : (ext == null || ext.isEmpty() ? "mp4" : ext));
                w.item(kind, cid, "x:" + kind + ":" + sid, name.trim(), num, icon, url, epg, rating, added, sid);
                if (++n % 2000 == 0) p.on((live ? "Canais: " : series ? "Séries: " : "Filmes: ") + n);
            }
            r.endArray();
            w.commit();
        } catch (IllegalStateException | NumberFormatException e) {
            throw new IOException("Lista em formato inesperado.");
        } finally {
            conn.disconnect();
        }
    }

    private static JsonReader reader(HttpURLConnection conn) throws IOException {
        JsonReader r = new JsonReader(new InputStreamReader(body(conn), StandardCharsets.UTF_8));
        r.setLenient(true);
        return r;
    }

    /** Lê qualquer valor simples como texto (o Xtream mistura números, textos e null). */
    private static String str(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.NULL) {
            r.nextNull();
            return null;
        }
        if (t == JsonToken.STRING || t == JsonToken.NUMBER) return r.nextString();
        if (t == JsonToken.BOOLEAN) return r.nextBoolean() ? "1" : "0";
        r.skipValue();
        return null;
    }

    private static long parseLong(String s) {
        if (s == null) return 0;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------- detalhes sob demanda (Xtream) ----------

    private static org.json.JSONObject json(Context c, String url) throws IOException {
        HttpURLConnection conn = open(c, url);
        try (InputStream in = body(conn)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int k;
            while ((k = in.read(buf)) > 0) {
                bo.write(buf, 0, k);
                if (bo.size() > 8 * 1024 * 1024) throw new IOException("Resposta grande demais.");
            }
            String t = new String(bo.toByteArray(), StandardCharsets.UTF_8).trim();
            if (!t.startsWith("{")) return new org.json.JSONObject();
            return new org.json.JSONObject(t);
        } catch (org.json.JSONException e) {
            throw new IOException("Resposta inesperada do servidor.");
        } finally {
            conn.disconnect();
        }
    }

    private static String first(org.json.JSONObject o, String key) {
        if (o == null) return null;
        Object v = o.opt(key);
        if (v instanceof org.json.JSONArray) v = ((org.json.JSONArray) v).optString(0, null);
        if (v == null || v == org.json.JSONObject.NULL) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equals(s) ? null : s;
    }

    /**
     * Capa e fundo em resolução maior para os itens da Minha Lista (poucos por vez).
     * Devolve true se gravou alguma coisa nova.
     */
    public static boolean fillArt(Context c, int max) {
        if (!Store.XTREAM.equals(Store.type(c))) return false;
        Db db = Db.get(c);
        boolean any = false;
        for (String[] it : db.needArt(max)) {
            String poster = null, backdrop = null;
            try {
                boolean series = Db.SERIES.equals(it[2]);
                org.json.JSONObject info = json(c, api(c, series ? "get_series_info" : "get_vod_info")
                        + (series ? "&series_id=" : "&vod_id=") + Uri.encode(it[1])).optJSONObject("info");
                if (info != null) {
                    poster = first(info, "movie_image");
                    if (poster == null) poster = first(info, "cover_big");
                    if (poster == null) poster = first(info, "cover");
                    backdrop = first(info, "backdrop_path");
                    if (com.lumen.play.util.Images.portrait(backdrop)) backdrop = null; // é a capa, não um fundo
                }
            } catch (Exception e) {
                // sem rede agora: tenta de novo numa próxima vez
                continue;
            }
            boolean series = Db.SERIES.equals(it[2]);
            String key = Prefs.tmdbKey(c);
            // Como no iPad: sem capa do provedor (ou sem fundo largo e com chave do TMDB), procura em outras fontes.
            if (poster == null || (backdrop == null && (series || !key.isEmpty()))) {
                String name = db.nameOf(it[0]);
                if (name != null) {
                    String[] pk = com.lumen.play.util.ArtSearch.pick(com.lumen.play.util.ArtSearch.candidates(name, series, null, key));
                    android.util.Log.i("HolosArt", "fontes \"" + name + "\" poster=" + (poster != null ? "provedor" : pk[2])
                            + " fundo=" + (backdrop != null ? "provedor" : pk[3]) + " tmdb=" + !key.isEmpty());
                    if (poster == null) poster = pk[0];
                    if (backdrop == null) backdrop = pk[1];
                }
            }
            db.putArt(it[0], poster, backdrop);
            if (poster != null) any = true;
            // Deixa no disco já no tamanho dos cards (capa e card largo), sem esperar aparecer na tela.
            // Minha Lista usa a capa no maior tamanho do TMDB (hq); a fileira comum, um passo acima do card.
            com.lumen.play.util.Images.prefetch(c, poster, com.lumen.play.design.Theme.dp(com.lumen.play.design.Cards.POSTER_W),
                    com.lumen.play.design.Theme.dp(com.lumen.play.design.Cards.POSTER_H), true);
            com.lumen.play.util.Images.prefetch(c, backdrop, com.lumen.play.design.Theme.dp(com.lumen.play.design.Cards.WIDE_W),
                    com.lumen.play.design.Theme.dp(com.lumen.play.design.Cards.WIDE_H));
        }
        return any;
    }

    /**
     * Rotina "só capas da Minha Lista": busca de novo capa e fundo de todos os itens salvos (de todas as pessoas)
     * e deixa as imagens em alta já baixadas. Devolve {itens, atualizados}.
     */
    public static int[] refreshMyListArt(Context c) {
        if (!Store.XTREAM.equals(Store.type(c))) return new int[] {0, 0};
        Db db = Db.get(c);
        int total = db.staleMyListArt(), done = 0;
        for (int round = 0; round < 20; round++) {
            int before = db.needArt(1000).size();
            if (before == 0) break;
            fillArt(c, 25);
            int after = db.needArt(1000).size();
            done += Math.max(0, before - after);
            if (after >= before) break; // sem rede/servidor: para e tenta na próxima vez
        }
        return new int[] {total, done};
    }

    /** Completa um filme com sinopse, gênero, ano, duração e arte larga (get_vod_info). */
    public static void vodInfo(Context c, Media m) throws IOException {
        if (m.sid == null || !Store.XTREAM.equals(Store.type(c))) return;
        org.json.JSONObject info = null;
        try {
            info = json(c, api(c, "get_vod_info") + "&vod_id=" + Uri.encode(m.sid)).optJSONObject("info");
            fillInfo(m, info);
            m.cast = castOf(info);
        } finally {
            applyManualArt(c, m);
            logInfo("vod", m, info);
            if (m.synopsis == null) m.synopsis = fallbackSynopsis(c, m, false, first(info, "tmdb_id"), first(info, "o_name"));
        }
    }

    /** Capa trocada à mão vale no destaque do Início e na página do título (sem fundo largo: usa a capa). */
    public static void applyManualArt(Context c, Media m) {
        String[] a = Db.get(c).manualArt(m.skey);
        if (a != null && a[0] != null) {
            m.poster = a[0];
            m.backdrop = a[1];
            return;
        }
        if (m.backdrop != null) return;
        // Sem fundo largo do provedor: o que a atualização de capas achou, ou uma busca rápida (TMDB com chave,
        // TVmaze nas séries), guardada por 7 dias. Sem fonte de fundo (filme sem chave), não procura.
        String[] art = Db.get(c).artOf(m.skey);
        if (art != null && art[1] != null) {
            m.backdrop = art[1];
            if (m.poster == null) m.poster = art[0];
            return;
        }
        searchWide(c, m);
    }

    private static boolean hasWide(Media m) { return m.backdrop != null && !com.lumen.play.util.Images.portrait(m.backdrop); }

    /**
     * Destaque do Início: sempre com imagem larga. Sem ela na versão do card (ou com uma capa em pé escolhida à mão),
     * procura nas outras versões do título e depois nas fontes de capa. false = o título não tem.
     */
    public static boolean heroWide(Context c, Media m) throws IOException {
        if (hasWide(m)) return true;
        m.backdrop = null;
        boolean series = m.kind == Media.SERIES || Db.SERIES.equals(m.dbKind);
        if (Store.XTREAM.equals(Store.type(c))) {
            java.util.List<Media> all = Db.get(c).versions(m.skey);
            if (all.isEmpty()) all.add(m); // uma versão só: o fundo que uma capa trocada à mão escondeu
            for (Media v : all) {
                if (v.sid == null) continue;
                org.json.JSONObject o = json(c, api(c, series ? "get_series_info" : "get_vod_info") + (series ? "&series_id=" : "&vod_id=") + Uri.encode(v.sid));
                String back = first(o.optJSONObject("info"), "backdrop_path");
                if (back == null || com.lumen.play.util.Images.portrait(back)) continue;
                m.backdrop = back;
                return true;
            }
        }
        String[] art = Db.get(c).artOf(m.skey);
        if (art != null && art[1] != null) m.backdrop = art[1];
        else searchWide(c, m);
        if (!hasWide(m)) m.backdrop = null;
        return m.backdrop != null;
    }

    private static void searchWide(Context c, Media m) {
        boolean series = m.kind == Media.SERIES || Db.SERIES.equals(m.dbKind);
        String key = Prefs.tmdbKey(c);
        if (!series && key.isEmpty()) return;
        android.content.SharedPreferences sp = c.getSharedPreferences("wide_art", Context.MODE_PRIVATE);
        String cached = sp.getString(m.skey + "|" + !key.isEmpty(), null);
        if (cached != null) {
            if (!cached.startsWith("~")) m.backdrop = cached;
            else if (System.currentTimeMillis() - parseLong(cached.substring(1)) < 7L * 86_400_000L) return;
            if (m.backdrop != null) return;
        }
        String[] pk = com.lumen.play.util.ArtSearch.pick(com.lumen.play.util.ArtSearch.candidates(m.title, series, m.year, key));
        android.util.Log.i("HolosArt", "fundo \"" + m.title + "\" = " + (pk[1] != null ? pk[3] : "nenhum"));
        if (pk[1] != null) m.backdrop = pk[1];
        sp.edit().putString(m.skey + "|" + !key.isEmpty(), pk[1] != null ? pk[1] : "~" + System.currentTimeMillis()).apply();
    }

    /** Diagnóstico sem dados da conta: que campos vieram e o tamanho da sinopse (logcat HolosInfo). */
    private static void logInfo(String what, Media m, org.json.JSONObject info) {
        StringBuilder k = new StringBuilder();
        if (info != null) for (java.util.Iterator<String> it = info.keys(); it.hasNext(); ) k.append(it.next()).append(',');
        android.util.Log.i("HolosInfo", what + " " + m.sid + " info=" + (info == null ? "null" : "{" + k + "}")
                + " plot=" + rawLen(info, "plot") + " desc=" + rawLen(info, "description") + " syn=" + (m.synopsis == null ? 0 : m.synopsis.length()));
    }

    /** Tamanho cru do campo (-1 = ausente/null), para ver se vem vazio ou só com espaços. */
    private static int rawLen(org.json.JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return -1;
        return String.valueOf(o.opt(k)).length();
    }

    /**
     * Sinopse de reserva quando o servidor manda plot/description vazios: o resumo do artigo da
     * Wikipédia em português. Filme com tmdb_id: acha o artigo pelo Wikidata (P4947 = id do TMDB);
     * sem id, ou série, procura o título na Wikipédia. Só o id/título vai na consulta; o resultado
     * fica guardado (e um "não achou" só é tentado de novo depois de 3 dias).
     */
    static String fallbackSynopsis(Context c, Media m, boolean series, String tmdbId) {
        return fallbackSynopsis(c, m, series, tmdbId, null);
    }

    private static final Object WIKI_LOCK = new Object();
    private static long wikiLast;

    static String fallbackSynopsis(Context c, Media m, boolean series, String tmdbId, String origName) {
        if (m.title == null || m.skey == null) return null;
        android.content.SharedPreferences sp = c.getSharedPreferences("synopsis_wiki3", Context.MODE_PRIVATE);
        String cached = sp.getString(m.skey, null);
        long now = System.currentTimeMillis();
        if (cached != null) {
            if (!cached.startsWith("~")) return cached;
            long at = parseLong(cached.substring(1));
            if (now - at < 3L * 24 * 3600 * 1000) return null;
        }
        String found = null;
        String how = "none";
        synchronized (WIKI_LOCK) { // um título por vez, para a Wikipédia não recusar pedidos em rajada
            try {
                if (tmdbId != null && tmdbId.matches("[0-9]+") && !"0".equals(tmdbId)) {
                    String sparql = "SELECT ?a WHERE { ?i wdt:" + (series ? "P4983" : "P4947") + " \"" + tmdbId + "\" . "
                            + "?a schema:about ?i ; schema:isPartOf <https://pt.wikipedia.org/> . } LIMIT 1";
                    org.json.JSONObject r = wjson("https://query.wikidata.org/sparql?format=json&query=" + Uri.encode(sparql));
                    org.json.JSONArray rows = r.optJSONObject("results") == null ? null : r.optJSONObject("results").optJSONArray("bindings");
                    if (rows != null && rows.length() > 0) {
                        String url = rows.getJSONObject(0).getJSONObject("a").optString("value", "");
                        int k = url.indexOf("/wiki/");
                        if (k >= 0) {
                            found = extract(Uri.decode(url.substring(k + 6)), series, false);
                            if (found != null) how = "tmdb";
                        }
                    }
                }
                // Sem artigo pelo id: procura pelo nome (e pelo nome original), conferindo na descrição do
                // artigo que é mesmo um filme ou uma série.
                java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
                names.add(cleanTitle(m.title));
                if (origName != null) names.add(cleanTitle(origName));
                for (String q : names) {
                    if (found != null || q.isEmpty()) continue;
                    String yr = m.year;
                    if (yr == null) {
                        java.util.regex.Matcher ym = java.util.regex.Pattern.compile("\\b(19|20)[0-9]{2}\\b").matcher(m.title);
                        if (ym.find()) yr = ym.group();
                    }
                    found = searchSynopsis(q, series, names, yr);
                    if (found != null) how = "search";
                }
            } catch (Exception e) {
                android.util.Log.w("HolosInfo", "wiki " + m.sid + " tmdb=" + tmdbId + " " + e.getClass().getSimpleName() + " " + e.getMessage());
                return null; // sem rede ou recusado: não marca como "não achou"
            }
        }
        android.util.Log.i("HolosInfo", "wiki " + (series ? "series " : "vod ") + m.sid + " tmdb=" + tmdbId + " found=" + how
                + " title=\"" + m.title + "\"" + (origName != null ? " o_name=\"" + origName + "\"" : ""));
        sp.edit().putString(m.skey, found != null ? found : "~" + now).apply();
        return found;
    }

    private static String cleanTitle(String t) {
        return t.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)", " ")
                .replaceAll("(?i)\\b(dublado|legendado|dual|4k|fhd|hd|uhd|nacional|leg|dub)\\b", " ")
                .replaceAll("^[A-Z]{2,3}\\s*[:|-]\\s*", "").replaceAll("\\s(19|20)[0-9]{2}\\s*$", "")
                .replaceAll("[|:\\-]+\\s*$", "").replaceAll("\\s+", " ").trim();
    }

    /** Resumo do artigo; check = só aceita se a descrição curta disser que é filme/série. */
    private static String extract(String article, boolean series, boolean check) throws IOException {
        org.json.JSONObject sum = wjson("https://pt.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(article.replace(' ', '_')));
        if ("disambiguation".equals(sum.optString("type"))) return null;
        if (check) {
            String d = norm(sum.optString("description", ""));
            boolean ok = series ? d.contains("serie") || d.contains("televis") || d.contains("anime") || d.contains("desenho")
                    || d.contains("programa") || d.contains("animacao") || d.contains("novela") || d.contains("reality")
                    : d.contains("filme") || d.contains("longa") || d.contains("animacao");
            if (!ok) return null;
        }
        String ex = sum.optString("extract", "").trim();
        return ex.length() > 40 ? ex : null;
    }

    /** Procura o nome na Wikipédia e testa os primeiros resultados parecidos (rótulo "(filme…)" primeiro). */
    private static boolean kindOk(String d, boolean series) {
        return series ? d.contains("serie") || d.contains("televis") || d.contains("anime") || d.contains("desenho")
                || d.contains("programa") || d.contains("animacao") || d.contains("novela") || d.contains("reality")
                : d.contains("filme") || d.contains("longa") || d.contains("animacao");
    }

    private static String searchSynopsis(String q, boolean series, java.util.Collection<String> names, String year) throws IOException {
        org.json.JSONObject r = wjson("https://pt.wikipedia.org/w/rest.php/v1/search/title?limit=10&q=" + Uri.encode(q));
        org.json.JSONArray pages = r.optJSONArray("pages");
        if (pages == null) return null;
        String want = norm(q);
        java.util.List<String> tagged = new java.util.ArrayList<>(), plain = new java.util.ArrayList<>();
        for (int i = 0; i < pages.length(); i++) {
            org.json.JSONObject p = pages.optJSONObject(i);
            if (p == null) continue;
            String title = p.optString("title", "");
            int par = title.indexOf('(');
            String base = norm(par > 0 ? title.substring(0, par) : title);
            String tag = par > 0 ? norm(title.substring(par + 1)) : "";
            if (!base.equals(want) && !(base.startsWith(want) && want.length() >= 6)) continue;
            boolean right = series ? tag.contains("serie") || tag.contains("televis") || tag.contains("desenho") || tag.contains("anime")
                    : tag.startsWith("filme");
            if (right) tagged.add(title);
            else if (tag.isEmpty()) plain.add(title);
        }
        int tries = 0;
        for (String t : tagged) { if (tries++ >= 2) break; String ex = extract(t, series, false); if (ex != null) return ex; }
        tries = 0;
        // Série com o nome exato: aceita (como antes); filme com o nome exato: só se a descrição disser filme.
        for (String t : plain) { if (tries++ >= 2) break; String ex = extract(t, series, !series); if (ex != null) return ex; }
        // Busca no texto ("nome filme"/"nome série"): acha o artigo mesmo quando o título em português
        // é outro (ex.: artigo com o nome original). Confere que o nome aparece no começo do resumo.
        org.json.JSONObject f = wjson("https://pt.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=4&srprop=&srsearch="
                + Uri.encode(q + (series ? " série" : " filme")));
        org.json.JSONArray hits = f.optJSONObject("query") == null ? null : f.optJSONObject("query").optJSONArray("search");
        for (int i = 0; hits != null && i < Math.min(3, hits.length()); i++) {
            String title = hits.optJSONObject(i) == null ? null : hits.optJSONObject(i).optString("title", null);
            if (title == null) continue;
            org.json.JSONObject sum = wjson("https://pt.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(title.replace(' ', '_')));
            if ("disambiguation".equals(sum.optString("type"))) continue;
            String d = norm(sum.optString("description", ""));
            if (!kindOk(d, series)) continue;
            String ex = sum.optString("extract", "").trim();
            if (ex.length() <= 40) continue;
            String head = norm(ex.length() > 300 ? ex.substring(0, 300) : ex);
            boolean named = false;
            for (String n : names) { String w = norm(n); if (!w.isEmpty() && (head.contains(w) || norm(title).contains(w))) named = true; }
            // Artigo com o nome original (ex.: "Avengers: Infinity War"): aceita o 1º resultado se o ano bater.
            boolean byYear = i == 0 && year != null && year.length() == 4 && (d.contains(year) || head.contains(year));
            if (named || byYear) return ex;
        }
        return null;
    }

    private static org.json.JSONObject wjson(String url) throws IOException {
        long wait = wikiLast + 1000 - System.currentTimeMillis();
        if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException ignored) { }
        wikiLast = System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "HolosTV/1.0 (Android TV player)");
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            if (code == 404) return new org.json.JSONObject();
            if (code == 429) {
                // Recusou por excesso: espera o que o servidor pedir (até 30 s) antes do próximo pedido.
                long ra = Math.min(30, Math.max(5, parseLong(conn.getHeaderField("Retry-After"))));
                wikiLast = System.currentTimeMillis() + ra * 1000;
            }
            if (code >= 400) throw new IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int k;
                while ((k = in.read(buf)) > 0) bo.write(buf, 0, k);
                String t = new String(bo.toByteArray(), StandardCharsets.UTF_8).trim();
                return t.startsWith("{") ? new org.json.JSONObject(t) : new org.json.JSONObject();
            }
        } catch (org.json.JSONException e) {
            throw new IOException("json");
        } finally {
            conn.disconnect();
        }
    }

    private static String norm(String s) {
        String n = java.text.Normalizer.normalize(s.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Duração em minutos: duration_secs ou, sem ele, duration ("00:42:10"). 0 = o servidor não informa. */
    static int minutes(org.json.JSONObject info) {
        long s = parseLong(first(info, "duration_secs"));
        String d = first(info, "duration");
        if (s <= 0 && d != null && d.matches("\\d{1,3}")) s = Long.parseLong(d) * 60; // só os minutos
        else if (s <= 0 && d != null && d.matches("\\d+(:\\d+){1,2}")) for (String p : d.split(":")) s = s * 60 + Long.parseLong(p);
        return (int) (s <= 0 ? 0 : Math.max(1, Math.round(s / 60.0)));
    }

    /** Os cinco primeiros nomes do elenco: "A, B, C". O servidor manda texto ou lista; null se não vier. */
    static String castOf(org.json.JSONObject info) {
        if (info == null) return null;
        Object v = info.opt("cast");
        if (v == null || v == org.json.JSONObject.NULL || v.toString().trim().isEmpty() || "[]".equals(v.toString())) v = info.opt("actors");
        if (v == null || v == org.json.JSONObject.NULL) return null;
        String all;
        if (v instanceof org.json.JSONArray) {
            StringBuilder j = new StringBuilder();
            org.json.JSONArray a = (org.json.JSONArray) v;
            for (int i = 0; i < a.length(); i++) j.append(a.optString(i, "")).append(',');
            all = j.toString();
        } else {
            all = v.toString();
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String p : all.split("[,;|/]")) {
            String s = p.trim();
            if (s.isEmpty() || "null".equalsIgnoreCase(s) || "n/a".equalsIgnoreCase(s)) continue;
            sb.append(n > 0 ? ", " : "").append(s);
            if (++n == 5) break;
        }
        return n == 0 ? null : sb.toString();
    }

    private static void fillInfo(Media m, org.json.JSONObject info) {
        if (info == null) return;
        m.synopsis = first(info, "plot");
        if (m.synopsis == null) m.synopsis = first(info, "description");
        if (m.synopsis == null) m.synopsis = first(info, "overview");
        m.genre = first(info, "genre");
        String date = first(info, "releasedate");
        if (date == null) date = first(info, "releaseDate");
        if (date != null && date.length() >= 4) m.year = date.substring(0, 4);
        m.durationMin = Math.max(m.durationMin, minutes(info));
        m.backdrop = first(info, "backdrop_path");
        if (com.lumen.play.util.Images.portrait(m.backdrop)) m.backdrop = null; // o servidor mandou a capa como fundo
        if (m.poster == null) m.poster = first(info, "movie_image");
        if (m.poster == null) m.poster = first(info, "cover");
        String r = first(info, "rating");
        if (r != null && !"0".equals(r)) m.rating = r;
        String age = first(info, "age");
        if (age == null) age = first(info, "mpaa_rating");
        if (age != null) m.age = age.replaceAll("[^0-9L]", "");
        if (m.age != null && m.age.isEmpty()) m.age = null;
    }

    /** Episódios de uma série, na ordem (get_series_info). Também completa sinopse/arte da série. */
    public static java.util.List<Media> seriesInfo(Context c, Media s) throws IOException {
        if (s.sid == null) return new java.util.ArrayList<>();
        org.json.JSONObject o;
        try {
            o = json(c, api(c, "get_series_info") + "&series_id=" + Uri.encode(s.sid));
        } catch (IOException e) {
            if (s.synopsis == null) s.synopsis = fallbackSynopsis(c, s, true, null);
            throw e;
        }
        fillInfo(s, o.optJSONObject("info"));
        applyManualArt(c, s);
        logInfo("series", s, o.optJSONObject("info"));
        if (s.synopsis == null) s.synopsis = fallbackSynopsis(c, s, true, first(o.optJSONObject("info"), "tmdb_id"));
        return episodes(c, s.sid, o);
    }

    /** Só os episódios de uma série, sem sinopse nem arte (checagem de novos episódios). */
    public static java.util.List<Media> episodes(Context c, String sid) throws IOException {
        return episodes(c, sid, json(c, api(c, "get_series_info") + "&series_id=" + Uri.encode(sid)));
    }

    static String episodeUrl(Context c, String id, String ext) {
        return Store.server(c) + "/series/" + Uri.encode(Store.user(c)) + "/" + Uri.encode(Store.pass(c)) + "/" + id + "." + (ext == null ? "mp4" : ext);
    }

    private static java.util.List<Media> episodes(Context c, String sid, org.json.JSONObject o) {
        java.util.List<Media> out = new java.util.ArrayList<>();
        org.json.JSONObject eps = o.optJSONObject("episodes");
        if (eps == null) return out;
        java.util.List<String> seasons = new java.util.ArrayList<>();
        java.util.Iterator<String> it = eps.keys();
        while (it.hasNext()) seasons.add(it.next());
        java.util.Collections.sort(seasons, (a, b) -> Long.compare(parseLong(a), parseLong(b)));
        for (String season : seasons) {
            org.json.JSONArray arr = eps.optJSONArray(season);
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                String id = first(e, "id");
                if (id == null) continue;
                String ext = first(e, "container_extension");
                long num = parseLong(first(e, "episode_num"));
                String title = first(e, "title");
                Media m = new Media(Media.EPISODE, parseLong(id), title == null ? "Episódio " + num : title);
                m.sid = id;
                m.skey = "x:episode:" + id;
                m.dbKind = Db.EPISODE;
                m.number = (int) num;
                m.year = season;
                m.subtitle = "T" + season + " · E" + num;
                m.ext = ext;
                m.url = episodeUrl(c, id, ext);
                org.json.JSONObject info = e.optJSONObject("info");
                if (info != null) {
                    m.synopsis = first(info, "plot");
                    m.poster = first(info, "movie_image");
                    m.durationMin = minutes(info);
                }
                out.add(m);
            }
        }
        if (!out.isEmpty()) Db.get(c).putEpisodes(sid, out); // o player acha o próximo episódio por aqui
        return out;
    }

    /** Programa atual e próximo de um canal (get_short_epg). {títuloAgora, títuloDepois, inícioSeg, fimSeg}. */
    public static String[] shortEpg(Context c, String streamId) throws IOException {
        if (streamId == null || !Store.XTREAM.equals(Store.type(c))) return null;
        org.json.JSONObject o = json(c, api(c, "get_short_epg") + "&stream_id=" + Uri.encode(streamId) + "&limit=2");
        org.json.JSONArray a = o.optJSONArray("epg_listings");
        if (a == null || a.length() == 0) return null;
        String[] r = new String[4];
        for (int i = 0; i < Math.min(2, a.length()); i++) {
            org.json.JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            r[i] = b64(first(e, "title"));
            if (i == 0) {
                r[2] = first(e, "start_timestamp");
                r[3] = first(e, "stop_timestamp");
            }
        }
        return r;
    }

    private static String b64(String s) {
        if (s == null) return null;
        try {
            return new String(android.util.Base64.decode(s, android.util.Base64.DEFAULT), StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    // ---------- M3U / M3U8 ----------

    public static void m3u(Context c, String url, Progress p) throws IOException {
        HttpURLConnection conn = null;
        InputStream in;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            conn = open(c, url);
            in = body(conn);
        } else {
            in = c.getContentResolver().openInputStream(Uri.parse(url));
            if (in == null) throw new IOException("Não foi possível abrir a lista.");
        }
        Db db = Db.get(c);
        Map<String, String> liveCats = new HashMap<>(), vodCats = new HashMap<>();
        int n = 0;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 32768);
             Db.Writer wl = db.new Writer(Db.LIVE, Db.VOD, Db.SERIES)) {
            // Filmes e séries da M3U vão para a aba Filmes; o resto é ao vivo. Uma transação só para tudo.
            String line, name = null, logo = null, group = null, epg = null, extGrp = null;
            boolean header = false;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (!header) {
                    if (line.startsWith("﻿")) line = line.substring(1);
                    header = true;
                    if (!line.startsWith("#EXTM3U") && !line.startsWith("#EXTINF")) {
                        throw new IOException("O link não é uma lista M3U.");
                    }
                    if (line.startsWith("#EXTM3U")) {
                        // Guia indicado pela própria lista (url-tvg="a.xml,b.xml"): usa o primeiro.
                        String tvg = attr(line, "url-tvg");
                        if (tvg == null) tvg = attr(line, "x-tvg-url");
                        if (tvg != null) tvg = tvg.split(",")[0].trim();
                        Store.setEpgAuto(c, tvg);
                    }
                }
                if (line.startsWith("#EXTINF")) {
                    name = title(line);
                    logo = attr(line, "tvg-logo");
                    group = attr(line, "group-title");
                    epg = attr(line, "tvg-id");
                    String tvgName = attr(line, "tvg-name");
                    if ((name == null || name.isEmpty()) && tvgName != null) name = tvgName;
                } else if (line.startsWith("#EXTGRP:")) {
                    extGrp = line.substring(8).trim();
                } else if (line.startsWith("#")) {
                    // #EXTVLCOPT e afins: ignorados
                } else if (name != null) {
                    String g = group != null && !group.isEmpty() ? group : (extGrp != null ? extGrp : "Sem categoria");
                    String lower = line.toLowerCase(java.util.Locale.ROOT);
                    boolean vod = lower.contains("/movie/") || lower.contains("/series/")
                            || lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi");
                    String kind = vod ? Db.VOD : Db.LIVE;
                    Map<String, String> cats = vod ? vodCats : liveCats;
                    if (!cats.containsKey(g)) {
                        cats.put(g, g);
                        wl.cat(kind, g, g);
                    }
                    n++;
                    wl.item(kind, g, "u:" + line, name, n, logo, line, epg, null, n, null);
                    if (n % 2000 == 0) p.on("Itens: " + n);
                    name = null;
                    logo = null;
                    group = null;
                    epg = null;
                }
            }
            if (n == 0) throw new IOException("A lista está vazia.");
            wl.commit();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Valor de atributo tipo tvg-logo="...". */
    static String attr(String line, String key) {
        String k = key + "=\"";
        int i = line.indexOf(k);
        if (i < 0) return null;
        int s = i + k.length();
        int e = line.indexOf('"', s);
        if (e < 0) return null;
        String v = line.substring(s, e).trim();
        return v.isEmpty() ? null : v;
    }

    /** Nome do canal: o texto depois da última vírgula fora de aspas. */
    static String title(String line) {
        boolean q = false;
        int comma = -1;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') q = !q;
            else if (ch == ',' && !q) comma = i;
        }
        return comma < 0 ? null : line.substring(comma + 1).trim();
    }
}
