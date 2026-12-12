package com.lumen.launcher;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import android.net.Uri;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Histórico próprio do "Continue Assistindo": o que estava tocando no YouTube, Spotify, IPTV etc.
 *
 * Nesta TV (low_ram) o Android não permite NotificationListener, e o Watch Next de outros apps é privilegiado.
 * Então, sempre que a tela inicial volta ao primeiro plano, lemos as sessões de mídia com
 * "dumpsys media_session" (exige android.permission.DUMP, concedida via ADB pelos scripts) e guardamos
 * título, subtítulo e posição. Nenhum serviço fica rodando em segundo plano.
 */
final class MediaHistory {
    private MediaHistory() {}

    static final String PERM_DUMP = "android.permission.DUMP";
    private static final int MAX = 12, PER_APP = 2;

    static boolean allowed(Context c) {
        return c.checkSelfPermission(PERM_DUMP) == PackageManager.PERMISSION_GRANTED;
    }

    private static final class Entry {
        String pkg, title, sub, art;
        long pos, when;
        boolean artTried;
        transient int state;
    }

    /** Sessão tocando (ou pausada) na última leitura; null se nada ativo. */
    private static volatile Entry current;
    /** Sessão do Spotify (tocando ou pausada) na última leitura; null se o Spotify não tem sessão. */
    private static volatile Entry spotify;

    /** Chamado (na thread principal) quando chega uma capa/miniatura nova. */
    static volatile Runnable onArt;
    private static volatile boolean fetching;

    /** Lê as sessões de mídia atuais e atualiza o histórico salvo. Rodar fora da thread principal. */
    static synchronized void poll(Context c) {
        if (!allowed(c)) return;
        List<Entry> now = readSessions(c.getPackageName());
        Entry cur = null, sp = null;
        // O Spotify tem o widget fixo dele, ao lado do Dock; o "Tocando agora" de baixo fica para os outros apps.
        for (Entry e : now) if (isSpotify(e.pkg) && (e.state == 3 || e.state == 2) && (sp == null || e.state == 3)) sp = e;
        for (Entry e : now) if (e.state == 3 && !isSpotify(e.pkg)) { cur = e; break; }
        if (cur == null) for (Entry e : now) if (e.state == 2 && !isSpotify(e.pkg)) { cur = e; break; }
        current = cur;
        spotify = sp;
        if (now.isEmpty()) return;
        List<Entry> hist = read(c);
        for (Entry e : now) {
            Entry found = null;
            for (Entry h : hist) if (h.pkg.equals(e.pkg) && h.title.equals(e.title)) found = h;
            if (found != null) {
                hist.remove(found);
                e.art = found.art;
                e.artTried = found.artTried;
            }
            hist.add(0, e);
        }
        List<Entry> keep = trim(hist);
        write(c, keep);
        fetchArtLater(c.getApplicationContext());
    }

    /** Música: só a última faixa ouvida. Vídeo: até PER_APP itens por app. MAX no total. */
    private static List<Entry> trim(List<Entry> hist) {
        Map<String, Integer> count = new HashMap<>();
        List<Entry> keep = new ArrayList<>();
        for (Entry h : hist) {
            int n = count.containsKey(h.pkg) ? count.get(h.pkg) : 0;
            int limit = isMusic(h.pkg) ? 1 : PER_APP;
            if (n >= limit || keep.size() >= MAX) continue;
            count.put(h.pkg, n + 1);
            keep.add(h);
        }
        return keep;
    }

    static boolean isSpotify(String pkg) {
        return pkg != null && pkg.contains("spotify");
    }

    static boolean isMusic(String pkg) {
        return pkg.contains("spotify") || pkg.contains("music") || pkg.contains("deezer");
    }

    static synchronized List<ContinueRepo.Item> load(Context c) {
        List<ContinueRepo.Item> out = new ArrayList<>();
        for (Entry e : trim(read(c))) {
            if (isSpotify(e.pkg)) continue; // o Spotify fica no widget dele, ao lado do Dock
            AppRepo.App a = AppRepo.get(e.pkg);
            if (a == null) continue; // app desinstalado
            ContinueRepo.Item it = new ContinueRepo.Item();
            it.kind = ContinueRepo.MEDIA;
            it.pkg = e.pkg;
            it.title = e.title;
            it.subtitle = e.sub == null || e.sub.isEmpty() ? a.label : a.label + " · " + e.sub;
            it.pos = e.pos;
            it.when = e.when;
            it.image = e.art;
            out.add(it);
        }
        return out;
    }

    /** "Tocando agora": a sessão atual, com a capa do histórico se já tiver sido baixada. */
    static synchronized ContinueRepo.Item nowPlaying(Context c) {
        Entry e = current;
        if (e == null) return null;
        AppRepo.App a = AppRepo.get(e.pkg);
        if (a == null) return null;
        ContinueRepo.Item it = new ContinueRepo.Item();
        it.kind = ContinueRepo.MEDIA;
        it.pkg = e.pkg;
        it.title = e.title;
        it.subtitle = e.sub == null ? a.label : e.sub + " · " + a.label;
        it.playing = e.state == 3;
        for (Entry h : read(c)) if (h.pkg.equals(e.pkg) && h.title.equals(e.title)) it.image = h.art;
        return it;
    }

    /**
     * Widget do Spotify: a sessão atual; sem sessão, a última faixa ouvida (pausada).
     * it.when = 0 marca "sem sessão" (o play então abre o Spotify se a tecla de mídia não acordar o app).
     */
    static synchronized ContinueRepo.Item spotify(Context c, String pkg) {
        Entry e = spotify;
        boolean live = e != null;
        if (!live) {
            for (Entry h : read(c)) if (isSpotify(h.pkg)) { e = h; break; }
        }
        ContinueRepo.Item it = new ContinueRepo.Item();
        it.kind = ContinueRepo.MEDIA;
        it.pkg = e != null ? e.pkg : pkg;
        if (AppRepo.get(it.pkg) == null) it.pkg = pkg;
        if (e != null) {
            it.title = e.title;
            it.subtitle = e.sub;
            it.playing = live && e.state == 3;
            it.when = live ? 1 : 0;
            for (Entry h : read(c)) if (h.pkg.equals(e.pkg) && h.title.equals(e.title)) it.image = h.art;
        }
        return it;
    }

    static synchronized void remove(Context c, String pkg, String title) {
        List<Entry> hist = read(c);
        List<Entry> keep = new ArrayList<>();
        for (Entry h : hist) if (!(h.pkg.equals(pkg) && h.title.equals(title))) keep.add(h);
        write(c, keep);
    }

    // ------------------------------------------------------------------ dumpsys media_session

    private static List<Entry> readSessions(String self) {
        List<Entry> out = new ArrayList<>();
        java.lang.Process p = null;
        try {
            p = new ProcessBuilder("dumpsys", "media_session").redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String pkg = null, title = null, sub = null;
            int state = 0;
            long pos = 0, updated = 0;
            String line;
            int lines = 0;
            while ((line = r.readLine()) != null && lines++ < 4000) {
                String t = line.trim();
                if (t.startsWith("package=")) {
                    add(out, self, pkg, title, sub, state, pos, updated);
                    pkg = t.substring(8).trim();
                    title = sub = null;
                    state = 0;
                    pos = updated = 0;
                } else if (pkg != null && t.startsWith("state=PlaybackState")) {
                    state = (int) num(t, "{state=", 0);
                    pos = num(t, " position=", 0);
                    updated = num(t, "updated=", 0);
                } else if (pkg != null && t.startsWith("metadata:") && t.contains("description=")) {
                    String d = t.substring(t.indexOf("description=") + 12);
                    // MediaDescription.toString() = "título, subtítulo, descrição" (sem escapar vírgulas).
                    // Música: o subtítulo é a lista de artistas (cheia de vírgulas) -> corta na 1ª vírgula.
                    // Vídeo: o título pode ter vírgulas e o canal raramente tem -> corta na penúltima.
                    int last = d.lastIndexOf(", ");
                    String head = last > 0 ? d.substring(0, last) : d;
                    boolean music = pkg.contains("spotify") || pkg.contains("music") || pkg.contains("deezer");
                    int cut = music ? head.indexOf(", ") : head.lastIndexOf(", ");
                    title = cut > 0 ? head.substring(0, cut) : head;
                    sub = cut > 0 ? head.substring(cut + 2) : null;
                } else if (t.startsWith("Sessions Stack") && pkg != null) {
                    add(out, self, pkg, title, sub, state, pos, updated);
                    pkg = null;
                }
            }
            add(out, self, pkg, title, sub, state, pos, updated);
        } catch (Exception ignored) {
            // sem permissão ou dumpsys indisponível
        } finally {
            if (p != null) p.destroy();
        }
        return out;
    }

    private static void add(List<Entry> out, String self, String pkg, String title, String sub,
                            int state, long pos, long updated) {
        if (pkg == null || pkg.equals(self) || ContinueRepo.isLiveTv(pkg)) return;
        if (title == null || title.isEmpty() || "null".equals(title)) return;
        if (sub != null && ("null".equals(sub) || sub.isEmpty())) sub = null;
        for (Entry e : out) if (e.pkg.equals(pkg) && e.title.equals(title)) return;
        Entry e = new Entry();
        e.pkg = pkg;
        e.title = title;
        e.sub = sub;
        // state 3 = tocando: a posição avançou desde a última atualização
        if (state == 3 && updated > 0) pos += Math.max(0, SystemClock.elapsedRealtime() - updated);
        e.pos = pos;
        e.when = System.currentTimeMillis();
        e.state = state;
        out.add(e);
    }

    private static long num(String s, String key, long def) {
        int i = s.indexOf(key);
        if (i < 0) return def;
        i += key.length();
        int j = i;
        while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '-')) j++;
        try {
            return Long.parseLong(s.substring(i, j));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ capas e miniaturas

    private static void fetchArtLater(Context app) {
        if (fetching) return;
        fetching = true;
        Bg.run(() -> {
            boolean got = false;
            try {
                got = fetchArt(app);
            } finally {
                fetching = false;
            }
            Runnable r = onArt;
            if (got && r != null) Bg.ui(r);
        });
    }

    /** Busca até 4 artes que faltam. Cada item é tentado uma vez só. */
    private static boolean fetchArt(Context c) {
        List<Entry> todo = new ArrayList<>();
        synchronized (MediaHistory.class) {
            for (Entry e : read(c)) if (e.art == null && !e.artTried && todo.size() < 4) todo.add(e);
        }
        if (todo.isEmpty()) return false;
        Map<String, String> found = new HashMap<>();
        for (Entry e : todo) {
            String url = null;
            try {
                if (e.pkg.contains("youtube") && !e.pkg.contains("music")) url = youtubeThumb(e.title, e.sub);
                else if (e.pkg.contains("spotify") || e.pkg.contains("music") || e.pkg.contains("deezer")) url = albumCover(e.title, e.sub);
                else url = videoArt(e.title, e.sub); // Netflix, Apple TV, Disney+, Max, Globoplay, IPTV...
                if (url != null) {
                    File f = artFile(c, e.pkg + "|" + e.title);
                    if (download(url, f) || download(url.replace("maxresdefault", "mqdefault"), f)) found.put(key(e), Uri.fromFile(f).toString());
                }
            } catch (Exception ignored) {
                // sem rede ou formato mudou: fica com a arte do app
            }
            found.putIfAbsent(key(e), null);
        }
        synchronized (MediaHistory.class) {
            List<Entry> hist = read(c);
            for (Entry h : hist) {
                if (!found.containsKey(key(h))) continue;
                h.artTried = true;
                String art = found.get(key(h));
                if (art != null) h.art = art;
            }
            write(c, hist);
        }
        for (String v : found.values()) if (v != null) return true;
        return false;
    }

    private static String key(Entry e) { return e.pkg + "|" + e.title; }

    /** 1º resultado da busca do YouTube (título + canal) -> miniatura em alta. */
    private static String youtubeThumb(String title, String channel) throws Exception {
        String q = title + (channel == null ? "" : " " + channel);
        String html = get("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8") + "&hl=pt-BR",
                1_500_000);
        if (html == null) return null;
        int i = html.indexOf("\"videoId\":\"");
        if (i < 0) return null;
        i += 11;
        String id = html.substring(i, Math.min(html.length(), i + 11));
        if (!id.matches("[A-Za-z0-9_-]{11}")) return null;
        return "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg";
    }

    /** Capa do álbum pela busca pública do iTunes (sem chave), em 600x600. */
    private static String albumCover(String title, String artists) throws Exception {
        String artist = artists == null ? "" : artists.split(",")[0].trim();
        String q = URLEncoder.encode((title + " " + artist).trim(), "UTF-8");
        String json = get("https://itunes.apple.com/search?entity=song&limit=1&country=BR&term=" + q, 200_000);
        if (json == null) return null;
        JSONArray r = new JSONObject(json).optJSONArray("results");
        if (r == null || r.length() == 0) return null;
        String art = r.getJSONObject(0).optString("artworkUrl100", null);
        return art == null ? null : art.replace("100x100bb", "600x600bb");
    }

    /** Filme ou série pelo catálogo público do iTunes (tenta título e subtítulo; série e depois filme). */
    private static String videoArt(String title, String sub) throws Exception {
        for (String term : new String[]{title, sub}) {
            if (term == null || term.trim().length() < 2) continue;
            for (String entity : new String[]{"tvSeason", "movie"}) {
                String json = get("https://itunes.apple.com/search?media=" + ("movie".equals(entity) ? "movie" : "tvShow")
                        + "&entity=" + entity + "&limit=1&country=BR&term=" + URLEncoder.encode(term.trim(), "UTF-8"), 200_000);
                if (json == null) continue;
                JSONArray r = new JSONObject(json).optJSONArray("results");
                if (r == null || r.length() == 0) continue;
                String art = r.getJSONObject(0).optString("artworkUrl100", null);
                if (art != null) return art.replace("100x100bb", "600x600bb");
            }
        }
        return null;
    }

    private static String get(String url, int max) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(6000);
        h.setReadTimeout(8000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36");
        h.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9");
        try {
            if (h.getResponseCode() != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < max) bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            h.disconnect();
        }
    }

    private static boolean download(String url, File f) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(6000);
            h.setReadTimeout(10000);
            try {
                if (h.getResponseCode() != 200) return false;
                f.getParentFile().mkdirs();
                File tmp = new File(f.getPath() + ".tmp");
                try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        total += n;
                        if (total > 3 * 1024 * 1024) return false;
                    }
                }
                return tmp.renameTo(f);
            } finally {
                h.disconnect();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static File artFile(Context c, String key) {
        return new File(new File(c.getFilesDir(), "art"), Integer.toHexString(key.hashCode()) + ".jpg");
    }

    /** Apaga artes de itens que saíram do histórico. */
    private static void cleanArt(Context c, List<Entry> l) {
        File dir = new File(c.getFilesDir(), "art");
        File[] fs = dir.listFiles();
        if (fs == null) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Entry e : l) keep.add(artFile(c, key(e)).getName());
        for (File f : fs) if (!keep.contains(f.getName())) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    // ------------------------------------------------------------------ arquivo

    private static File file(Context c) { return new File(c.getFilesDir(), "media_history.json"); }

    private static List<Entry> read(Context c) {
        List<Entry> l = new ArrayList<>();
        File f = file(c);
        if (!f.isFile()) return l;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 256 * 1024)];
            int n = 0, k;
            while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
            JSONArray a = new JSONArray(new String(b, 0, n, StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.pkg = o.getString("pkg");
                e.title = o.getString("title");
                e.sub = o.optString("sub", null);
                e.pos = o.optLong("pos");
                e.when = o.optLong("when");
                e.art = o.optString("art", null);
                e.artTried = o.optBoolean("tried");
                l.add(e);
            }
        } catch (Exception ignored) {
            // arquivo corrompido: começa do zero
        }
        return l;
    }

    private static void write(Context c, List<Entry> l) {
        try {
            JSONArray a = new JSONArray();
            for (Entry e : l) {
                JSONObject o = new JSONObject();
                o.put("pkg", e.pkg);
                o.put("title", e.title);
                if (e.sub != null) o.put("sub", e.sub);
                o.put("pos", e.pos);
                o.put("when", e.when);
                if (e.art != null) o.put("art", e.art);
                if (e.artTried) o.put("tried", true);
                a.put(o);
            }
            File tmp = new File(c.getFilesDir(), "media_history.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(a.toString().getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file(c));
            cleanArt(c, l);
        } catch (Exception ignored) {
            // sem espaço: tenta de novo na próxima vez
        }
    }
}
