package com.lumen.play.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import com.lumen.play.data.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Legendas online do OpenSubtitles (api.opensubtitles.com), com a chave pessoal da pessoa (Ajustes › Exibição).
 * Busca por título (e pelo id do TMDB quando há chave do TMDB), em português do Brasil e depois inglês.
 * Cada legenda baixada fica guardada em files/subs, então rever o título não gasta o limite diário de downloads.
 * A escolha (arquivo + ajuste de sincronia) fica guardada por título.
 */
public final class OnlineSubs {
    private OnlineSubs() {}

    private static final String API = "https://api.opensubtitles.com/api/v1";
    private static final String UA = "HolosTV v1.0";
    private static final String TAG = "HolosSubs";
    private static final int MAX_FILES = 60;

    /** Um resultado da busca. */
    public static final class Result {
        public long fileId;
        public String lang, release;
        public int downloads;
        public boolean hearingImpaired, machine;

        /** "Português (BR) · Nome.Do.Release" */
        public String label() {
            String l = langName(lang);
            String r = release == null ? "" : release.trim();
            if (r.length() > 46) r = r.substring(0, 45) + "…";
            return l + (r.isEmpty() ? "" : " · " + r);
        }

        public String detail() {
            StringBuilder sb = new StringBuilder();
            sb.append(downloads).append(downloads == 1 ? " download" : " downloads");
            if (hearingImpaired) sb.append(" · para surdos");
            if (machine) sb.append(" · tradução automática");
            return sb.toString();
        }
    }

    /** Uma fala: início e fim em ms, texto já sem marcações. */
    public static final class Line {
        public final long start, end;
        public final String text;

        Line(long start, long end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    /** A legenda escolhida para um título. */
    public static final class Pick {
        public long fileId;
        public String label;
        public long offsetMs;
    }

    public static String langName(String code) {
        String c = code == null ? "" : code.toLowerCase(Locale.ROOT);
        if (c.equals("pt-br") || c.equals("pb")) return "Português (BR)";
        if (c.equals("pt-pt") || c.equals("pt")) return "Português (PT)";
        if (c.equals("en")) return "Inglês";
        if (c.equals("es")) return "Espanhol";
        return code == null ? "Legenda" : code;
    }

    // ---------- chave e conta (só nesta TV) ----------

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("osubs", Context.MODE_PRIVATE);
    }

    public static String key(Context c) { return sp(c).getString("key", ""); }
    public static boolean ready(Context c) { return !key(c).isEmpty(); }
    public static String user(Context c) { return sp(c).getString("user", ""); }
    public static boolean hasLogin(Context c) { return !user(c).isEmpty() && !sp(c).getString("pass", "").isEmpty(); }

    public static void setKey(Context c, String k) {
        sp(c).edit().putString("key", k == null ? "" : k.trim()).remove("token").remove("base").apply();
    }

    public static void setLogin(Context c, String user, String pass) {
        sp(c).edit().putString("user", user == null ? "" : user.trim()).putString("pass", pass == null ? "" : pass)
                .remove("token").remove("base").apply();
    }

    public static void clearLogin(Context c) {
        sp(c).edit().remove("user").remove("pass").remove("token").remove("base").apply();
    }

    /** Buscar e baixar sozinho quando o vídeo não tem legenda (gasta 1 download por título novo). */
    public static boolean auto(Context c) { return sp(c).getBoolean("auto", false); }
    public static void setAuto(Context c, boolean on) { sp(c).edit().putBoolean("auto", on).apply(); }

    // ---------- escolha por título ----------

    public static Pick pick(Context c, String skey) {
        if (skey == null) return null;
        String v = sp(c).getString("pick:" + skey, null);
        if (v == null) return null;
        String[] p = v.split("\\|", 3);
        if (p.length < 3) return null;
        try {
            Pick k = new Pick();
            k.fileId = Long.parseLong(p[0]);
            k.offsetMs = Long.parseLong(p[1]);
            k.label = p[2];
            return file(c, k.fileId).exists() ? k : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static void savePick(Context c, String skey, Pick k) {
        if (skey == null) return;
        if (k == null) sp(c).edit().remove("pick:" + skey).apply();
        else sp(c).edit().putString("pick:" + skey, k.fileId + "|" + k.offsetMs + "|" + (k.label == null ? "" : k.label)).apply();
    }

    // ---------- identificar o título ----------

    /** Nome, ano, temporada e episódio a partir do que o player sabe ("T1 · E3  Nome" no subtítulo). */
    public static final class Query {
        public String name, year;
        public int season, episode;
        public boolean series;

        @Override public String toString() {
            return name + (year != null ? " (" + year + ")" : "") + (series ? " T" + season + "E" + episode : "");
        }
    }

    private static final Pattern EP = Pattern.compile("T\\s*(\\d+)\\s*·\\s*E\\s*(\\d+)");
    private static final Pattern EP2 = Pattern.compile("(?i)\\bS(\\d{1,2})\\s*E(\\d{1,3})\\b");

    public static Query query(String title, String subtitle, boolean episode) {
        Query q = new Query();
        q.year = ArtSearch.yearOf(title);
        q.name = ArtSearch.clean(title).replaceAll("(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b.*$", "").trim();
        if (episode) {
            Matcher m = EP.matcher(subtitle == null ? "" : subtitle);
            if (!m.find()) m = EP2.matcher((subtitle == null ? "" : subtitle) + " " + title);
            else m.reset();
            if (m.find()) {
                q.series = true;
                q.season = Integer.parseInt(m.group(1));
                q.episode = Integer.parseInt(m.group(2));
            }
        }
        return q;
    }

    // ---------- busca ----------

    /** Idiomas na ordem de preferência: português do Brasil, depois inglês (ou o inverso se Ajustes › Idioma = inglês). */
    private static String[] langs(Context c) {
        return "en".equals(Prefs.subLangCode(c)) ? new String[] {"en", "pt-br"} : new String[] {"pt-br", "en"};
    }

    /** Resultados, os do idioma preferido primeiro e, dentro de cada idioma, os mais baixados. */
    public static List<Result> search(Context c, Query q) throws IOException {
        if (!ready(c)) throw new IOException("Sem chave do OpenSubtitles");
        if (q.name == null || q.name.isEmpty()) return new ArrayList<>();
        final String[] order = langs(c);
        long tmdb = tmdbId(c, q);
        List<String[]> params = new ArrayList<>();
        if (tmdb > 0) {
            if (q.series) {
                params.add(new String[] {"episode_number", String.valueOf(q.episode)});
                params.add(new String[] {"parent_tmdb_id", String.valueOf(tmdb)});
                params.add(new String[] {"season_number", String.valueOf(q.season)});
            } else {
                params.add(new String[] {"tmdb_id", String.valueOf(tmdb)});
            }
        } else {
            params.add(new String[] {"query", q.name.toLowerCase(Locale.ROOT)});
            if (q.series) {
                params.add(new String[] {"episode_number", String.valueOf(q.episode)});
                params.add(new String[] {"season_number", String.valueOf(q.season)});
                params.add(new String[] {"type", "episode"});
            } else {
                params.add(new String[] {"type", "movie"});
                if (q.year != null) params.add(new String[] {"year", q.year});
            }
        }
        params.add(new String[] {"languages", "en,pt-br"});
        List<Result> out = parse(get(c, "/subtitles?" + qs(params)));
        if (out.isEmpty() && tmdb > 0) {
            // O id do TMDB pode não estar cadastrado lá: tenta pelo nome.
            List<String[]> p2 = new ArrayList<>();
            p2.add(new String[] {"languages", "en,pt-br"});
            p2.add(new String[] {"query", q.name.toLowerCase(Locale.ROOT)});
            if (q.series) {
                p2.add(new String[] {"episode_number", String.valueOf(q.episode)});
                p2.add(new String[] {"season_number", String.valueOf(q.season)});
                p2.add(new String[] {"type", "episode"});
            } else {
                p2.add(new String[] {"type", "movie"});
                if (q.year != null) p2.add(new String[] {"year", q.year});
            }
            out = parse(get(c, "/subtitles?" + qs(p2)));
        }
        Collections.sort(out, (a, b) -> {
            int la = rank(order, a.lang), lb = rank(order, b.lang);
            if (la != lb) return la - lb;
            if (a.machine != b.machine) return a.machine ? 1 : -1;
            return b.downloads - a.downloads;
        });
        android.util.Log.i(TAG, "busca " + q + " tmdb=" + tmdb + " → " + out.size());
        return out;
    }

    private static int rank(String[] order, String lang) {
        String l = lang == null ? "" : lang.toLowerCase(Locale.ROOT);
        for (int i = 0; i < order.length; i++) if (order[i].equals(l)) return i;
        return order.length;
    }

    private static List<Result> parse(String json) throws IOException {
        List<Result> out = new ArrayList<>();
        try {
            JSONArray data = new JSONObject(json).optJSONArray("data");
            for (int i = 0; data != null && i < data.length(); i++) {
                JSONObject a = data.getJSONObject(i).optJSONObject("attributes");
                if (a == null) continue;
                JSONArray files = a.optJSONArray("files");
                if (files == null || files.length() == 0) continue;
                // Legendas em vários CDs não servem para um arquivo de vídeo só.
                if (files.length() > 1) continue;
                Result r = new Result();
                r.fileId = files.getJSONObject(0).optLong("file_id");
                if (r.fileId <= 0) continue;
                r.lang = a.optString("language", "");
                r.release = a.optString("release", "");
                if (r.release.isEmpty() || "null".equals(r.release)) r.release = files.getJSONObject(0).optString("file_name", "");
                r.downloads = a.optInt("download_count");
                r.hearingImpaired = a.optBoolean("hearing_impaired");
                r.machine = a.optBoolean("machine_translated") || a.optBoolean("ai_translated");
                out.add(r);
            }
        } catch (org.json.JSONException e) {
            throw new IOException("Resposta inesperada do OpenSubtitles");
        }
        return out;
    }

    /** Id do TMDB pelo nome (só com a chave do TMDB de Ajustes › Capas); 0 se não achar com segurança. */
    private static long tmdbId(Context c, Query q) {
        String key = Prefs.tmdbKey(c);
        if (key.isEmpty()) return 0;
        String cacheKey = "tmdb:" + (q.series ? "tv:" : "mv:") + q.name.toLowerCase(Locale.ROOT) + ":" + (q.year == null ? "" : q.year);
        long cached = sp(c).getLong(cacheKey, -1);
        if (cached >= 0) return cached;
        long id = 0;
        try {
            String url = "https://api.themoviedb.org/3/search/" + (q.series ? "tv" : "movie") + "?language=pt-BR&api_key=" + Uri.encode(key)
                    + "&query=" + Uri.encode(q.name) + (q.year != null ? (q.series ? "&first_air_date_year=" : "&year=") + q.year : "");
            JSONArray r = new JSONObject(plainGet(url)).optJSONArray("results");
            String want = ArtSearch.norm(q.name);
            for (int i = 0; r != null && i < r.length() && i < 5; i++) {
                JSONObject x = r.getJSONObject(i);
                String a = ArtSearch.norm(x.optString(q.series ? "name" : "title", ""));
                String b = ArtSearch.norm(x.optString(q.series ? "original_name" : "original_title", ""));
                if (a.equals(want) || b.equals(want) || (i == 0 && q.year != null)) {
                    id = x.optLong("id");
                    break;
                }
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "tmdb " + e.getMessage());
            return 0; // não guarda: tenta de novo da próxima vez
        }
        sp(c).edit().putLong(cacheKey, id).apply();
        return id;
    }

    // ---------- download ----------

    public static File file(Context c, long fileId) {
        return new File(new File(c.getFilesDir(), "subs"), fileId + ".srt");
    }

    /** Baixa (ou pega do arquivo guardado) a legenda. Mensagem da exceção já vem em português para mostrar na tela. */
    public static File download(Context c, long fileId) throws IOException {
        File f = file(c, fileId);
        if (f.exists() && f.length() > 0) {
            f.setLastModified(System.currentTimeMillis());
            return f;
        }
        String body = "{\"file_id\":" + fileId + ",\"sub_format\":\"srt\"}";
        String json;
        try {
            json = post(c, "/download", body, true);
        } catch (HttpError e) {
            if (e.code == 406 || e.code == 429) throw new IOException("Limite diário de legendas do OpenSubtitles atingido. Tente amanhã"
                    + (hasLogin(c) ? "." : " ou coloque sua conta em Ajustes › Exibição para subir o limite."));
            if (e.code == 401 || e.code == 403) throw new IOException("O OpenSubtitles recusou a chave. Confira em Ajustes › Exibição.");
            throw new IOException("Não deu para baixar a legenda (erro " + e.code + ").");
        }
        String link;
        try {
            JSONObject o = new JSONObject(json);
            link = o.optString("link", "");
            android.util.Log.i(TAG, "download " + fileId + " restam " + o.optInt("remaining", -1));
        } catch (org.json.JSONException e) {
            throw new IOException("Resposta inesperada do OpenSubtitles");
        }
        if (link.isEmpty()) throw new IOException("O OpenSubtitles não mandou o arquivo da legenda.");
        byte[] data = fetch(link, null);
        String text = decode(data);
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        File tmp = new File(dir, fileId + ".part");
        try (OutputStream o = new FileOutputStream(tmp)) {
            o.write(text.getBytes("UTF-8"));
        }
        if (!tmp.renameTo(f)) throw new IOException("Não deu para guardar a legenda.");
        trim(dir);
        return f;
    }

    /** Guarda só as últimas legendas usadas (são pequenas, mas a TV tem pouco espaço). */
    private static void trim(File dir) {
        File[] all = dir == null ? null : dir.listFiles();
        if (all == null || all.length <= MAX_FILES) return;
        Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = MAX_FILES; i < all.length; i++) all[i].delete();
    }

    /** UTF-8 quando válido; se não, Windows-1252 (legendas antigas em português). */
    static String decode(byte[] d) {
        int off = d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF ? 3 : 0;
        java.nio.charset.CharsetDecoder dec = Charset.forName("UTF-8").newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        try {
            return dec.decode(java.nio.ByteBuffer.wrap(d, off, d.length - off)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(d, off, d.length - off, Charset.forName("windows-1252"));
        }
    }

    // ---------- leitura do .srt ----------

    private static final Pattern TIME = Pattern.compile(
            "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})");

    /** Falas em ordem de início. Aceita SRT e o básico de WebVTT. */
    public static List<Line> parse(File f) throws IOException {
        byte[] d;
        try (InputStream in = new java.io.FileInputStream(f)) {
            d = readAll(in);
        }
        return parseText(decode(d));
    }

    static List<Line> parseText(String s) {
        List<Line> out = new ArrayList<>();
        String[] lines = s.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        int i = 0;
        while (i < lines.length) {
            Matcher m = TIME.matcher(lines[i]);
            if (!m.find()) {
                i++;
                continue;
            }
            long a = ms(m, 1), b = ms(m, 5);
            StringBuilder t = new StringBuilder();
            i++;
            while (i < lines.length && !lines[i].trim().isEmpty() && !TIME.matcher(lines[i]).find()) {
                // Um número sozinho logo antes de um tempo é o índice da próxima fala (SRT sem linha em branco).
                if (lines[i].trim().matches("\\d+") && i + 1 < lines.length && TIME.matcher(lines[i + 1]).find()) break;
                String l = clean(lines[i]);
                if (!l.isEmpty()) {
                    if (t.length() > 0) t.append('\n');
                    t.append(l);
                }
                i++;
            }
            if (t.length() > 0 && b > a) out.add(new Line(a, b, t.toString()));
        }
        Collections.sort(out, (x, y) -> Long.compare(x.start, y.start));
        return out;
    }

    private static long ms(Matcher m, int g) {
        String frac = m.group(g + 3);
        while (frac.length() < 3) frac += "0";
        return ((Long.parseLong(m.group(g)) * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000
                + Long.parseLong(frac);
    }

    /** Tira <i>, <font…>, {\an8} e afins. */
    private static String clean(String l) {
        return l.replaceAll("<[^>]*>", "").replaceAll("\\{\\\\[^}]*\\}", "").replace("&nbsp;", " ").replace("&amp;", "&").trim();
    }

    /** A fala que aparece no instante t (ms), ou null. Busca binária pelo início. */
    public static String at(List<Line> l, long t) {
        int lo = 0, hi = l.size() - 1, best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (l.get(mid).start <= t) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (best < 0) return null;
        StringBuilder sb = null;
        // Falas sobrepostas: junta as que ainda estão na tela (olha algumas para trás).
        for (int k = Math.max(0, best - 3); k <= best; k++) {
            Line x = l.get(k);
            if (x.start <= t && t < x.end) {
                if (sb == null) sb = new StringBuilder(x.text);
                else sb.append('\n').append(x.text);
            }
        }
        return sb == null ? null : sb.toString();
    }

    // ---------- HTTP ----------

    static final class HttpError extends IOException {
        final int code;

        HttpError(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    /** Parâmetros em ordem alfabética e espaços como "+" (o OpenSubtitles redireciona se vier diferente). */
    private static String qs(List<String[]> p) {
        Collections.sort(p, (a, b) -> a[0].compareTo(b[0]));
        StringBuilder sb = new StringBuilder();
        for (String[] kv : p) {
            if (sb.length() > 0) sb.append('&');
            sb.append(kv[0]).append('=').append(Uri.encode(kv[1], ",").replace("%20", "+"));
        }
        return sb.toString();
    }

    private static String base(Context c) {
        String b = sp(c).getString("base", "");
        return b.isEmpty() ? API : "https://" + b + "/api/v1";
    }

    private static String get(Context c, String path) throws IOException {
        return new String(fetch(base(c) + path, headers(c, false)), "UTF-8");
    }

    private static String post(Context c, String path, String body, boolean auth) throws IOException {
        String token = auth ? token(c) : null;
        try {
            return send(c, path, body, token);
        } catch (HttpError e) {
            if (e.code == 401 && token != null) {
                // Sessão vencida: entra de novo uma vez.
                sp(c).edit().remove("token").apply();
                return send(c, path, body, token(c));
            }
            throw e;
        }
    }

    private static String send(Context c, String path, String body, String token) throws IOException {
        java.util.Map<String, String> h = headers(c, true);
        if (token != null) h.put("Authorization", "Bearer " + token);
        HttpURLConnection conn = (HttpURLConnection) new URL(base(c) + path).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        for (java.util.Map.Entry<String, String> e : h.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
        try {
            try (OutputStream o = conn.getOutputStream()) {
                o.write(body.getBytes("UTF-8"));
            }
            int code = conn.getResponseCode();
            if (code >= 400) throw new HttpError(code);
            try (InputStream in = conn.getInputStream()) {
                return new String(readAll(in), "UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    /** Token da conta (se a pessoa pôs usuário e senha); null = usar só a chave. */
    private static String token(Context c) {
        if (!hasLogin(c)) return null;
        String t = sp(c).getString("token", "");
        if (!t.isEmpty()) return t;
        try {
            JSONObject b = new JSONObject();
            b.put("username", user(c));
            b.put("password", sp(c).getString("pass", ""));
            JSONObject r = new JSONObject(send(c, "/login", b.toString(), null));
            t = r.optString("token", "");
            String host = r.optString("base_url", "");
            if (!t.isEmpty()) sp(c).edit().putString("token", t).putString("base", host).apply();
            return t.isEmpty() ? null : t;
        } catch (Exception e) {
            android.util.Log.w(TAG, "login " + e.getMessage());
            return null;
        }
    }

    /** Testa a chave (e a conta, se houver). Devolve null se deu certo ou a mensagem do problema. */
    public static String test(Context c) {
        try {
            get(c, "/infos/formats");
        } catch (HttpError e) {
            return e.code == 401 || e.code == 403 ? "O OpenSubtitles recusou a chave." : "O OpenSubtitles respondeu com erro " + e.code + ".";
        } catch (IOException e) {
            return "Sem conexão com o OpenSubtitles.";
        }
        if (hasLogin(c)) {
            sp(c).edit().remove("token").apply();
            if (token(c) == null) return "A chave funciona, mas o usuário ou a senha não entraram.";
        }
        return null;
    }

    private static java.util.Map<String, String> headers(Context c, boolean json) {
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("Api-Key", key(c));
        h.put("User-Agent", UA);
        h.put("Accept", "application/json");
        if (json) h.put("Content-Type", "application/json");
        return h;
    }

    private static String plainGet(String url) throws IOException {
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("User-Agent", UA);
        h.put("Accept", "application/json");
        return new String(fetch(url, h), "UTF-8");
    }

    private static byte[] fetch(String url, java.util.Map<String, String> h) throws IOException {
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(false);
            if (h != null) for (java.util.Map.Entry<String, String> e : h.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
            else conn.setRequestProperty("User-Agent", UA);
            try {
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null) throw new HttpError(code);
                    url = new URL(new URL(url), loc).toString(); // mantém os cabeçalhos (a chave) no redirecionamento
                    continue;
                }
                if (code >= 400) throw new HttpError(code);
                try (InputStream in = conn.getInputStream()) {
                    return readAll(in);
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Redirecionamentos demais");
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int k;
        while ((k = in.read(buf)) > 0) bo.write(buf, 0, k);
        return bo.toByteArray();
    }
}
