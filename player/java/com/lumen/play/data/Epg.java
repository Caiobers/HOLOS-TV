package com.lumen.play.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * Guia de programação XMLTV (xmltv.php do Xtream, url-tvg da M3U ou link próprio).
 * O arquivo pode ter centenas de MB: é lido em fluxo (XmlPullParser) e só guarda
 * programas dos canais da lista, de 3 h atrás até 36 h à frente.
 */
public final class Epg {
    private Epg() {}

    private static final long BACK = 3L * 3600_000, AHEAD = 36L * 3600_000;
    /** O guia já traz um dia e meio à frente e se renova de madrugada; sozinho no app, só se essa vez falhou. */
    private static final long REFRESH = com.lumen.play.util.Nightly.OLD_MS;

    public static boolean due(Context c) {
        return !Store.epgUrl(c).isEmpty() && System.currentTimeMillis() - Store.lastEpg(c) > REFRESH;
    }

    /** Baixa e grava o guia. Devolve quantos programas foram salvos. */
    public static int download(Context c, Sync.Progress p) throws IOException {
        String url = Store.epgUrl(c);
        if (url.isEmpty()) return 0;
        Db db = Db.get(c);
        Set<String> ids = db.guideIds();
        if (ids.isEmpty()) return 0;
        HttpURLConnection conn = Sync.open(c, url);
        int saved = 0;
        SQLiteDatabase w = db.getWritableDatabase();
        try (InputStream raw = unzip(Sync.body(conn))) {
            XmlPullParser x = Xml.newPullParser();
            x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            x.setInput(raw, null);
            long now = System.currentTimeMillis(), from = now - BACK, to = now + AHEAD;
            // Vai para uma tabela à parte, em blocos curtos: o banco fica livre enquanto o arquivo (grande) chega.
            w.execSQL("DROP TABLE IF EXISTS prog_new");
            w.execSQL("CREATE TABLE prog_new (ch TEXT, start INTEGER, stop INTEGER, title TEXT, descr TEXT)");
            List<Object[]> rows = new java.util.ArrayList<>(BLOCK);
            try {
                String ch = null, title = null, desc = null;
                long start = 0, stop = 0;
                boolean keep = false;
                int seen = 0;
                for (int ev = x.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = x.next()) {
                    if (ev == XmlPullParser.START_TAG) {
                        String tag = x.getName();
                        if ("programme".equals(tag)) {
                            ch = x.getAttributeValue(null, "channel");
                            keep = ch != null && ids.contains(ch); // o horário (caro de ler) só dos canais da lista
                            if (keep) {
                                start = time(x.getAttributeValue(null, "start"));
                                stop = time(x.getAttributeValue(null, "stop"));
                                keep = start > 0 && stop > from && start < to;
                            }
                            title = null;
                            desc = null;
                            if (++seen % 5000 == 0) p.on("Guia: " + saved + " programas…");
                        } else if (keep && "title".equals(tag) && title == null) {
                            title = text(x);
                        } else if (keep && "desc".equals(tag) && desc == null) {
                            desc = text(x);
                            if (desc != null && desc.length() > 400) desc = desc.substring(0, 400);
                        }
                    } else if (ev == XmlPullParser.END_TAG && "programme".equals(x.getName())) {
                        if (keep && title != null) {
                            if (stop <= start) stop = start + 3600_000;
                            rows.add(new Object[] {ch, start, stop, title, desc});
                            if (rows.size() >= BLOCK) flush(w, rows);
                            saved++;
                        }
                        keep = false;
                    }
                }
                flush(w, rows);
                w.beginTransaction();
                try {
                    w.delete("prog", null, null);
                    w.execSQL("INSERT INTO prog (ch, start, stop, title, descr) SELECT ch, start, stop, title, descr FROM prog_new");
                    w.setTransactionSuccessful();
                } finally {
                    w.endTransaction();
                }
            } finally {
                w.execSQL("DROP TABLE IF EXISTS prog_new");
            }
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            throw new IOException("O guia (XMLTV) veio num formato inválido.");
        } finally {
            conn.disconnect();
        }
        Store.setLastEpg(c, System.currentTimeMillis());
        return saved;
    }

    private static final int BLOCK = 400;

    private static void flush(SQLiteDatabase w, List<Object[]> rows) {
        w.beginTransaction();
        try (SQLiteStatement ins = w.compileStatement("INSERT INTO prog_new (ch, start, stop, title, descr) VALUES (?,?,?,?,?)")) {
            for (Object[] r : rows) {
                ins.clearBindings();
                ins.bindString(1, (String) r[0]);
                ins.bindLong(2, (Long) r[1]);
                ins.bindLong(3, (Long) r[2]);
                ins.bindString(4, (String) r[3]);
                if (r[4] != null) ins.bindString(5, (String) r[4]);
                ins.executeInsert();
            }
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
        rows.clear();
    }

    /** Alguns provedores mandam .xml.gz sem avisar no cabeçalho: detecta pelo início do arquivo. */
    private static InputStream unzip(InputStream in) throws IOException {
        BufferedInputStream b = new BufferedInputStream(in, 65536);
        b.mark(2);
        int a = b.read(), z = b.read();
        b.reset();
        return a == 0x1f && z == 0x8b ? new GZIPInputStream(b, 65536) : b;
    }

    private static String text(XmlPullParser x) {
        try {
            String t = x.nextText();
            return t == null ? null : t.trim();
        } catch (Exception e) {
            return null;
        }
    }

    private static final ThreadLocal<SimpleDateFormat> FMT_TZ = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() { return new SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT); }
    };
    private static final ThreadLocal<SimpleDateFormat> FMT_UTC = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f;
        }
    };

    /** "20261210183000 +0000" (ou sem fuso = UTC) → ms. 0 se inválido. */
    static long time(String s) {
        if (s == null) return 0;
        s = s.trim();
        try {
            if (s.length() >= 20) return FMT_TZ.get().parse(s.substring(0, 14) + " " + s.substring(s.length() - 5)).getTime();
            if (s.length() >= 14) return FMT_UTC.get().parse(s.substring(0, 14)).getTime();
        } catch (ParseException | StringIndexOutOfBoundsException ignored) {
            // segue
        }
        return 0;
    }

    /**
     * Agora e a seguir de um canal: primeiro o guia local (XMLTV); sem ele, o get_short_epg do Xtream.
     * {títuloAgora, títuloDepois, inícioMs, fimMs, descriçãoAgora} ou null.
     */
    public static String[] nowNext(Context c, Media m) {
        List<String[]> l = Db.get(c).programs(m.epg, 2);
        if (!l.isEmpty() && Long.parseLong(l.get(0)[1]) <= System.currentTimeMillis()) {
            String[] a = l.get(0);
            return new String[] {a[0], l.size() > 1 ? l.get(1)[0] : null, a[1], a[2], a[3]};
        }
        try {
            String[] e = Sync.shortEpg(c, m.sid);
            if (e == null || e[0] == null) return null;
            String s = e[2] == null ? null : String.valueOf(Long.parseLong(e[2]) * 1000);
            String en = e[3] == null ? null : String.valueOf(Long.parseLong(e[3]) * 1000);
            return new String[] {e[0], e[1], s, en, null};
        } catch (Exception ex) {
            return null;
        }
    }
}
