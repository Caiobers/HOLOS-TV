package com.lumen.play.util;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import com.lumen.play.data.Media;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Downloads para ver sem internet (só no celular/tablet; na TV não, por escolha do dono).
 * Usa o DownloadManager do sistema: baixa em segundo plano, continua se a conexão cair e mostra a notificação.
 * Os arquivos ficam na pasta do app (Android/data/com.lumen.play/files/Baixados), sem pedir permissão, e são
 * apagados junto com o app. Por aparelho, não por pessoa (como no iPad).
 */
public final class Downloads {
    private Downloads() {}

    public static final int NONE = 0, QUEUED = 1, RUNNING = 2, DONE = 3, FAILED = 4;

    public static final class Info {
        public int status;
        public float progress;
        public long bytes, total;
        public String title, subtitle, poster, kind, parent, seriesTitle, skey, path;
    }

    public static boolean enabled(Context c) { return Device.isMobile(c); }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("downloads", 0); }

    private static DownloadManager dm(Context c) { return (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE); }

    /** Começa a baixar (em segundo plano de rede). onDone recebe null se deu certo, ou a mensagem de erro. */
    public static void start(Context ctx, Media m, Callback onDone) {
        final Context c = ctx.getApplicationContext();
        if (m.url == null || m.url.isEmpty() || m.skey == null) {
            Bg.ui(() -> onDone.done("Este item não tem link de vídeo."));
            return;
        }
        Bg.net(() -> {
            String err = null;
            try {
                String ua = com.lumen.play.data.Store.ua(c);
                // Servidor que o DNS da operadora bloqueia: o mesmo DNS seguro do player.
                Doh.Target t = null;
                try { t = Doh.follow(m.url, ua); } catch (Exception ignored) { /* usa o endereço original */ }
                String url = t != null && t.url != null ? t.url : m.url;
                String ext = ext(m.url);
                String file = safe(m.skey) + "." + ext;
                File dir = c.getExternalFilesDir("Baixados");
                if (dir == null) throw new IllegalStateException("Sem espaço para baixar.");
                File old = new File(dir, file);
                if (old.exists()) old.delete();
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.addRequestHeader("User-Agent", ua);
                if (t != null && t.host != null) r.addRequestHeader("Host", t.host);
                r.setTitle(m.subtitle != null && m.kind == Media.EPISODE ? m.title + " · " + m.subtitle : m.title);
                r.setDescription("Holos TV");
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalFilesDir(c, "Baixados", file);
                r.setAllowedOverMetered(true);
                r.setAllowedOverRoaming(false);
                long id = dm(c).enqueue(r);
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("title", m.title);
                o.put("sub", m.subtitle == null ? "" : m.subtitle);
                o.put("poster", m.poster == null ? "" : m.poster);
                o.put("kind", m.kind == Media.EPISODE ? "episode" : "movie");
                o.put("parent", m.parent == null ? "" : m.parent);
                o.put("stitle", m.seriesTitle == null ? "" : m.seriesTitle);
                o.put("path", new File(dir, file).getAbsolutePath());
                o.put("ts", System.currentTimeMillis());
                sp(c).edit().putString(m.skey, o.toString()).apply();
            } catch (Exception e) {
                err = "Não foi possível baixar: " + (e.getMessage() == null ? "erro" : e.getMessage());
            }
            final String fe = err;
            Bg.ui(() -> onDone.done(fe));
        });
    }

    public interface Callback { void done(String error); }

    /** Estado atual de um item (lê o DownloadManager; rápido o bastante para a interface). */
    public static Info info(Context c, String skey) {
        if (skey == null) return null;
        String raw = sp(c).getString(skey, null);
        if (raw == null) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Info i = new Info();
            i.skey = skey;
            i.title = o.optString("title");
            i.subtitle = o.optString("sub");
            i.poster = o.optString("poster");
            i.kind = o.optString("kind");
            i.parent = o.optString("parent");
            i.seriesTitle = o.optString("stitle");
            i.path = o.optString("path");
            i.status = QUEUED;
            try (Cursor cu = dm(c).query(new DownloadManager.Query().setFilterById(o.getLong("id")))) {
                if (cu != null && cu.moveToFirst()) {
                    int st = cu.getInt(cu.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    i.bytes = cu.getLong(cu.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                    i.total = cu.getLong(cu.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    i.status = st == DownloadManager.STATUS_SUCCESSFUL ? DONE
                            : st == DownloadManager.STATUS_FAILED ? FAILED
                            : st == DownloadManager.STATUS_RUNNING ? RUNNING : QUEUED;
                } else {
                    // O sistema esqueceu o download: vale o arquivo, se ele existir inteiro.
                    i.status = new File(i.path).length() > 0 ? DONE : FAILED;
                }
            } catch (RuntimeException e) {
                i.status = new File(i.path).length() > 0 ? DONE : FAILED;
            }
            if (i.total > 0) i.progress = i.bytes / (float) i.total;
            if (i.status == DONE && !new File(i.path).exists()) i.status = FAILED;
            return i;
        } catch (Exception e) {
            return null;
        }
    }

    /** Arquivo baixado e completo para tocar sem internet (file://), ou null. */
    public static String local(Context c, String skey) {
        if (!enabled(c)) return null;
        Info i = info(c, skey);
        return i != null && i.status == DONE ? Uri.fromFile(new File(i.path)).toString() : null;
    }

    public static void remove(Context c, String skey) {
        String raw = sp(c).getString(skey, null);
        if (raw == null) return;
        try {
            JSONObject o = new JSONObject(raw);
            dm(c).remove(o.getLong("id"));
            new File(o.optString("path")).delete();
        } catch (Exception ignored) {
            // já não existe
        }
        sp(c).edit().remove(skey).apply();
    }

    /** Todos os downloads, mais recentes primeiro. */
    public static List<Info> all(Context c) {
        List<Info> out = new ArrayList<>();
        List<long[]> order = new ArrayList<>();
        java.util.Map<String, ?> m = sp(c).getAll();
        Iterator<String> it = m.keySet().iterator();
        List<String> keys = new ArrayList<>();
        while (it.hasNext()) keys.add(it.next());
        for (String k : keys) {
            Info i = info(c, k);
            if (i == null) continue;
            long ts = 0;
            try { ts = new JSONObject(String.valueOf(m.get(k))).optLong("ts"); } catch (Exception ignored) { }
            order.add(new long[] {ts, out.size()});
            out.add(i);
        }
        java.util.Collections.sort(order, (a, b) -> Long.compare(b[0], a[0]));
        List<Info> sorted = new ArrayList<>();
        for (long[] o : order) sorted.add(out.get((int) o[1]));
        return sorted;
    }

    /** Media para tocar o arquivo baixado (mesmo skey: o progresso e o "já assistido" continuam valendo). */
    public static Media media(Info i) {
        boolean ep = "episode".equals(i.kind);
        Media m = new Media(ep ? Media.EPISODE : Media.MOVIE, 0, ep && i.seriesTitle != null && !i.seriesTitle.isEmpty() ? i.seriesTitle : i.title);
        m.skey = i.skey;
        m.dbKind = ep ? com.lumen.play.data.Db.EPISODE : com.lumen.play.data.Db.VOD;
        m.url = Uri.fromFile(new File(i.path)).toString();
        m.poster = i.poster == null || i.poster.isEmpty() ? null : i.poster;
        m.subtitle = ep ? i.subtitle : (i.status == DONE ? "Baixado" : null);
        m.seed = i.skey.hashCode();
        return m;
    }

    public static String label(Info i) {
        if (i == null) return "Baixar";
        switch (i.status) {
            case DONE: return "Baixado";
            case FAILED: return "Falhou · tentar de novo";
            case RUNNING: return "Baixando " + Math.round(i.progress * 100) + "%";
            default: return "Na fila";
        }
    }

    private static String ext(String url) {
        String p = Uri.parse(url).getLastPathSegment();
        int d = p == null ? -1 : p.lastIndexOf('.');
        String e = d < 0 ? "" : p.substring(d + 1).toLowerCase(java.util.Locale.ROOT);
        return e.matches("[a-z0-9]{2,4}") ? e : "mp4";
    }

    private static String safe(String s) { return s.replaceAll("[^A-Za-z0-9_-]", "_"); }
}
