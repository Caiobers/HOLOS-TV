package com.lumen.play.util;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Users;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sincroniza Minha Lista, histórico (retomada), assistidos, joinhas, canais favoritos e capas trocadas de cada pessoa com o
 * Holos TV do iPad, pela rede de casa (protocolo em /mnt/project-files/dev/holos-sync-protocolo.md).
 * A TV é o servidor (rotas /sync* do {@link CastServer}); o iPad pede. Só conversa com aparelho pareado por PIN
 * e com a mesma conta: a chave da dupla sai do usuário+senha do Xtream, que nunca trafegam.
 */
public final class LanSync {
    private LanSync() {}

    /** O que a tela da TV mostra: código para parear, pareou, sincronizou. */
    public interface Ui {
        void onPin(String pin, String deviceName);
        void onPaired(String deviceName);
        void onSynced(String deviceName, int changes);
    }

    private static Ui ui;
    private static final Handler main = new Handler(Looper.getMainLooper());

    public static void setUi(Ui u) { ui = u; }

    private static final String[] CATS = {"list", "favs", "hist", "seen", "rate", "art"};
    private static final long KEEP_DEL = 90L * 24 * 3600 * 1000;
    private static final long SKEW = 30L * 60 * 1000;

    // ---------- estado guardado ----------

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("lansync", Context.MODE_PRIVATE);
    }

    /** Id fixo desta TV (o iPad reconhece a TV por ele, mesmo se o nome mudar). */
    public static synchronized String tvId(Context c) {
        String id = sp(c).getString("tv_id", "");
        if (id.isEmpty()) {
            id = randomHex(8);
            sp(c).edit().putString("tv_id", id).apply();
        }
        return id;
    }

    /** Aparelhos pareados: {id: {name, seed, last, changes}}. */
    public static synchronized JSONObject devices(Context c) {
        try {
            return new JSONObject(sp(c).getString("devices", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Ids dos aparelhos pareados, do que sincronizou há menos tempo para o que está parado há mais. */
    public static java.util.List<String> byLast(JSONObject d) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (Iterator<String> it = d.keys(); it.hasNext(); ) {
            String id = it.next();
            if (d.optJSONObject(id) != null) ids.add(id);
        }
        ids.sort((a, b) -> Long.compare(d.optJSONObject(b).optLong("last"), d.optJSONObject(a).optLong("last")));
        return ids;
    }

    /** "agora mesmo", "há 5 min", "há 3 h", "ontem", "há 3 dias": dias do calendário, como no iPhone/iPad (fmtSince). */
    public static String since(long t, long now) {
        long m = Math.floorDiv(now - t, 60_000L);
        if (m < 2) return "agora mesmo";
        if (m < 60) return "há " + m + " min";
        long d = Math.round((midnight(now) - midnight(t)) / 86_400_000d);
        if (d < 1) return "há " + m / 60 + " h";
        return d == 1 ? "ontem" : "há " + d + " dias";
    }

    /** "24/12/2026 às 21:40" */
    public static String stamp(long t) {
        return new java.text.SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale.ROOT).format(new java.util.Date(t));
    }

    private static long midnight(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static synchronized void saveDevices(Context c, JSONObject d) {
        sp(c).edit().putString("devices", d.toString()).apply();
    }

    public static synchronized void forget(Context c, String deviceId) {
        JSONObject d = devices(c);
        d.remove(deviceId);
        saveDevices(c, d);
    }

    // ---------- PIN ----------

    private static String pin, pinDevice;
    private static long pinUntil;
    private static int pinTries;

    // ---------- rotas ----------

    /** Responde as rotas /sync*. Roda numa thread de fundo do CastServer. */
    public static JSONObject handle(Context c, String path, JSONObject r) throws Exception {
        long t0 = System.currentTimeMillis();
        JSONObject out;
        try {
            if (!Store.XTREAM.equals(Store.type(c)) || Store.user(c).isEmpty()) out = err("A TV não tem uma conta Xtream configurada.");
            else if ("/sync/pair/start".equals(path)) out = pairStart(c, r);
            else if ("/sync/pair".equals(path)) out = pair(c, r);
            else if ("/sync".equals(path)) out = sync(c, r);
            else out = err("rota desconhecida");
        } catch (Exception e) {
            android.util.Log.w("HolosSync", path + " falhou", e);
            throw e;
        }
        android.util.Log.i("HolosSync", path + " de " + r.optString("device") + " → " + (out.optBoolean("ok") ? "ok" : out.optString("error"))
                + " (" + (System.currentTimeMillis() - t0) + " ms)");
        return out;
    }

    private static JSONObject pairStart(Context c, JSONObject r) throws Exception {
        String dev = r.optString("device"), name = clean(r.optString("name", "iPad"));
        if (dev.isEmpty()) return err("faltou o aparelho");
        if (ui == null) return err("Abra o Holos TV na TV (fora do vídeo) para parear.");
        synchronized (LanSync.class) {
            SecureRandom rnd = new SecureRandom();
            pin = String.format(Locale.ROOT, "%06d", rnd.nextInt(1_000_000));
            pinDevice = dev;
            pinUntil = System.currentTimeMillis() + 3 * 60_000;
            pinTries = 0;
        }
        final String p = pin;
        main.post(() -> { if (ui != null) ui.onPin(p, name); });
        return ok().put("tv", tvId(c)).put("name", CastServer.deviceName(c));
    }

    private static JSONObject pair(Context c, JSONObject r) throws Exception {
        String dev = r.optString("device"), name = clean(r.optString("name", "iPad"));
        String got = r.optString("pin").replaceAll("\\D", ""), proof = r.optString("proof");
        synchronized (LanSync.class) {
            if (pin == null || System.currentTimeMillis() > pinUntil || !dev.equals(pinDevice)) return err("O código venceu. Peça outro.");
            if (++pinTries > 5) {
                pin = null;
                return err("Muitas tentativas. Peça outro código.");
            }
            if (!pin.equals(got)) return err("Código errado.");
            if (!hmac(acct(c), "pair|" + got).equals(proof)) {
                pin = null;
                main.post(() -> { if (ui != null) ui.onPin(null, null); });
                return err("O " + name + " e a TV estão com contas diferentes.");
            }
            pin = null;
        }
        String seed = randomHex(32);
        JSONObject d = devices(c);
        d.put(dev, new JSONObject().put("name", name).put("seed", seed).put("last", 0));
        saveDevices(c, d);
        main.post(() -> { if (ui != null) ui.onPaired(name); });
        return ok().put("tv", tvId(c)).put("name", CastServer.deviceName(c)).put("seed", seed).put("people", people(c));
    }

    private static JSONObject sync(Context c, JSONObject r) throws Exception {
        String dev = r.optString("device");
        JSONObject info = devices(c).optJSONObject(dev);
        if (info == null) return err("unpaired");
        String key = hmac(acct(c), info.optString("seed"));
        long ts = r.optLong("ts");
        String payload = r.optString("payload");
        if (Math.abs(System.currentTimeMillis() - ts) > SKEW) return err("O relógio do " + info.optString("name", "iPad") + " e o da TV estão muito diferentes.");
        if (!hmac(key, ts + "\n" + payload).equals(r.optString("sig"))) return err("sig");

        JSONObject in = new JSONObject(payload);
        JSONArray ps = in.optJSONArray("people");
        JSONArray outPeople = new JSONArray();
        Set<String> ids = new HashSet<>(Users.all(c));
        int changes = 0;
        Db db = Db.get(c);
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                JSONObject p = ps.optJSONObject(i);
                if (p == null || !ids.contains(p.optString("tv"))) continue;
                String usr = p.optString("tv");
                JSONObject mine = export(c, db, usr);
                JSONObject merged = merge(mine, p.optJSONObject("doc"));
                changes += apply(c, db, usr, mine, merged);
                JSONObject o = new JSONObject().put("tv", usr).put("doc", merged);
                JSONObject ph = p.optJSONObject("photo"); // versão antiga do iPhone/iPad não manda
                if (ph != null) {
                    JSONObject my = photo(c, usr);
                    if (newer(my, ph)) changes += takePhoto(c, usr, ph);
                    else if (newer(ph, my)) o.put("photo", my);
                }
                outPeople.put(o);
            }
        }
        if (changes > 0) ContinueProvider.changed(c);
        // Sem ninguém em comum nada foi trocado: não conta como sincronizado (igual ao iPhone/iPad).
        if (outPeople.length() > 0) info.put("last", System.currentTimeMillis()).put("changes", changes);
        JSONObject d = devices(c);
        if (d.has(dev)) {
            d.put(dev, info);
            saveDevices(c, d);
        }
        final int ch = changes;
        final String name = info.optString("name", "iPad");
        main.post(() -> {
            if (ui != null) ui.onSynced(name, ch);
            else if (ch > 0) com.lumen.play.MainActivity.markLanChanged();
        });
        String outPayload = new JSONObject().put("people", outPeople).put("tvPeople", people(c))
                .put("name", CastServer.deviceName(c)).put("tv", tvId(c)).toString();
        long now = System.currentTimeMillis();
        return ok().put("ts", now).put("payload", outPayload).put("sig", hmac(key, now + "\n" + outPayload));
    }

    // ---------- foto de perfil (mesmas regras de lansync.js) ----------

    private static final String DATA = "data:image/jpeg;base64,";

    /** {at, data}: a que veio do iPhone/iPad; senão a embutida no app (at 1, perde da escolhida à mão); sem foto, at 0. */
    private static JSONObject photo(Context c, String usr) throws Exception {
        long at = Users.photoAt(c, usr);
        String data = "";
        if (at > 0) {
            java.io.File f = Users.photoFile(c, usr);
            if (f.exists()) {
                byte[] b = new byte[(int) f.length()];
                try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) { in.readFully(b); }
                String type = b.length > 1 && (b[0] & 0xFF) == 0x89 ? "png" : b.length > 1 && b[0] == 'R' && b[1] == 'I' ? "webp" : "jpeg";
                data = "data:image/" + type + ";base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
            }
        } else {
            android.graphics.Bitmap b = com.lumen.play.design.Avatar.loadPhoto(c, Users.name(c, usr), 256);
            if (b != null) {
                int s = Math.min(b.getWidth(), b.getHeight());
                android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas cv = new android.graphics.Canvas(sq);
                cv.drawColor(Users.color(c, usr)); // png com fundo transparente
                int x = (b.getWidth() - s) / 2, y = (b.getHeight() - s) / 2;
                cv.drawBitmap(b, new android.graphics.Rect(x, y, x + s, y + s), new android.graphics.Rect(0, 0, 256, 256),
                        new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                sq.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o);
                data = DATA + android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP);
                at = 1;
            }
        }
        return new JSONObject().put("at", at).put("data", data);
    }

    /** b vale mais que a: mudou depois; no empate, a maior na ordem do texto, para os dois lados ficarem iguais. */
    private static boolean newer(JSONObject a, JSONObject b) {
        String da = a.optString("data"), db = b.optString("data");
        long ta = a.optLong("at"), tb = b.optLong("at");
        if (tb <= 0 || da.equals(db) || db.length() > 400_000 || !(db.isEmpty() || db.matches("(?s)data:image/(jpeg|png|webp);base64,.+"))) return false;
        return tb > ta || (tb == ta && db.compareTo(da) > 0);
    }

    private static int takePhoto(Context c, String usr, JSONObject p) {
        try {
            String d = p.optString("data");
            byte[] b = d.isEmpty() ? null : android.util.Base64.decode(d.substring(d.indexOf(',') + 1), android.util.Base64.DEFAULT);
            if (b != null) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
                if (o.outWidth <= 0 || o.outWidth > 1024 || o.outHeight > 1024) return 0;
            }
            Users.setPhoto(c, usr, b, Math.min(p.optLong("at"), System.currentTimeMillis()));
            return 1;
        } catch (Exception e) {
            android.util.Log.w("HolosSync", "foto " + e.getMessage());
            return 0;
        }
    }

    private static JSONArray people(Context c) throws Exception {
        JSONArray a = new JSONArray();
        for (String id : Users.all(c)) a.put(new JSONObject().put("id", id).put("name", Users.name(c, id)));
        return a;
    }

    // ---------- documento de cada pessoa ----------

    /** skey da TV → chave do iPad ("x:vod:1" → "movie:1"); null se não sincroniza. */
    static String wire(String skey) {
        if (skey == null || !skey.startsWith("x:")) return null;
        int k = skey.indexOf(':', 2);
        if (k < 0) return null;
        String kind = skey.substring(2, k), id = skey.substring(k + 1);
        switch (kind) {
            case Db.VOD: return "movie:" + id;
            case Db.SERIES: return "series:" + id;
            case Db.EPISODE: return "ep:" + id;
            case Db.LIVE: return "live:" + id;
            default: return null;
        }
    }

    /** Chave do iPad → skey da TV. */
    static String local(String key) {
        int k = key.indexOf(':');
        if (k < 0) return null;
        String t = key.substring(0, k), id = key.substring(k + 1);
        if (!id.matches("[0-9A-Za-z_.-]+")) return null;
        switch (t) {
            case "movie": return "x:vod:" + id;
            case "series": return "x:series:" + id;
            case "ep": return "x:episode:" + id;
            case "live": return "x:live:" + id;
            default: return null;
        }
    }

    private static final Pattern SUB = Pattern.compile("^\\s*(?:T(\\d+))?\\s*·?\\s*(?:E(\\d+))?\\s*(.*)$");

    static JSONObject export(Context c, Db db, String usr) throws Exception {
        SQLiteDatabase r = db.getReadableDatabase();
        JSONObject list = new JSONObject(), favs = new JSONObject(), hist = new JSONObject(), seen = new JSONObject(),
                rate = new JSONObject(), del = new JSONObject();
        try (Cursor q = r.rawQuery("SELECT skey, kind, ts FROM fav WHERE usr=?", new String[] {usr})) {
            while (q.moveToNext()) {
                String k = wire(q.getString(0));
                if (k == null) continue;
                (k.startsWith("live:") ? favs : list).put(k, Math.max(1, q.getLong(2)));
            }
        }
        try (Cursor q = r.rawQuery("SELECT h.skey, h.kind, h.name, h.sub, h.logo, h.url, h.pos, h.dur, h.ts, e.series "
                + "FROM hist h LEFT JOIN epi e ON e.skey=h.skey WHERE h.usr=?", new String[] {usr})) {
            while (q.moveToNext()) {
                String k = wire(q.getString(0));
                if (k == null) continue;
                JSONObject h = new JSONObject().put("t", q.getLong(8));
                if (q.getString(2) != null) h.put("name", q.getString(2));
                if (q.getString(4) != null) h.put("img", q.getString(4));
                if (!k.startsWith("live:")) {
                    h.put("pos", q.getLong(6) / 1000.0).put("dur", q.getLong(7) / 1000.0);
                    String url = q.getString(5);
                    if (url != null) {
                        int dot = url.lastIndexOf('.'), slash = url.lastIndexOf('/');
                        if (dot > slash && url.length() - dot <= 6) h.put("ext", url.substring(dot + 1));
                    }
                    if (k.startsWith("ep:")) {
                        if (q.getString(9) != null) h.put("series", q.getString(9));
                        Matcher m = SUB.matcher(q.getString(3) == null ? "" : q.getString(3));
                        if (m.matches()) {
                            if (m.group(1) != null) h.put("s", Integer.parseInt(m.group(1)));
                            if (m.group(2) != null) h.put("e", Integer.parseInt(m.group(2)));
                            if (!m.group(3).trim().isEmpty()) h.put("epTitle", m.group(3).trim());
                        }
                    }
                }
                hist.put(k, h);
            }
        }
        try (Cursor q = r.rawQuery("SELECT skey, ts FROM seen WHERE usr=?", new String[] {usr})) {
            while (q.moveToNext()) {
                String k = wire(q.getString(0));
                if (k != null) seen.put(k, Math.max(1, q.getLong(1)));
            }
        }
        try (Cursor q = r.rawQuery("SELECT skey, val, ts FROM rate WHERE usr=?", new String[] {usr})) {
            while (q.moveToNext()) {
                String k = wire(q.getString(0));
                if (k != null) rate.put(k, new JSONArray().put(q.getInt(1)).put(Math.max(1, q.getLong(2))));
            }
        }
        // Capas escolhidas em "Trocar capa": na TV valem para todas as pessoas, então vão no documento de cada uma. wide vai
        // sempre, mesmo vazio: senão a junção completaria a capa nova com o fundo da antiga.
        JSONObject art = new JSONObject();
        try (Cursor q = r.rawQuery("SELECT skey, poster, backdrop, ts FROM art WHERE manual=1 AND poster IS NOT NULL", null)) {
            while (q.moveToNext()) {
                String k = wire(q.getString(0));
                if (k != null && titled(k) && isUrl(q.getString(1))) art.put(k, new JSONObject().put("t", Math.max(1, q.getLong(3)))
                        .put("img", q.getString(1)).put("wide", q.getString(2) == null ? "" : q.getString(2)));
            }
        }
        long old = System.currentTimeMillis() - KEEP_DEL;
        try (Cursor q = r.rawQuery("SELECT what, skey, ts FROM tomb WHERE usr IN (?, '" + Db.ALL + "') AND ts>?", new String[] {usr, String.valueOf(old)})) {
            while (q.moveToNext()) {
                String k = wire(q.getString(1));
                if (k != null) del.put(q.getString(0) + "|" + k, q.getLong(2));
            }
        }
        return new JSONObject().put("list", list).put("favs", favs).put("hist", hist).put("seen", seen).put("rate", rate).put("art", art).put("del", del);
    }

    private static boolean titled(String k) { return k.startsWith("movie:") || k.startsWith("series:"); }

    private static boolean isUrl(String u) { return u != null && u.length() < 2000 && (u.startsWith("https://") || u.startsWith("http://")); }

    /** Quando o item da categoria aconteceu (0 = não tem). */
    private static long when(String cat, Object v) {
        if (v == null) return 0;
        if (v instanceof JSONObject) return ((JSONObject) v).optLong("t");
        if (v instanceof JSONArray) return ((JSONArray) v).optLong(1);
        if (v instanceof Number) return ((Number) v).longValue();
        return 0;
    }

    /**
     * Junta dois documentos: em cada chave vale o evento mais recente (item mais novo, a não ser que uma remoção
     * seja mais nova). O histórico mais novo completa os campos que faltam com os do outro lado.
     */
    public static JSONObject merge(JSONObject a, JSONObject b) throws Exception {
        if (b == null) b = new JSONObject();
        JSONObject out = new JSONObject();
        JSONObject del = new JSONObject();
        long old = System.currentTimeMillis() - KEEP_DEL;
        for (JSONObject src : new JSONObject[] {a.optJSONObject("del"), b.optJSONObject("del")}) {
            if (src == null) continue;
            for (Iterator<String> it = src.keys(); it.hasNext(); ) {
                String k = it.next();
                long t = src.optLong(k);
                if (t > old && t > del.optLong(k)) del.put(k, t);
            }
        }
        for (String cat : CATS) {
            JSONObject x = a.optJSONObject(cat), y = b.optJSONObject(cat), o = new JSONObject();
            if (x == null) x = new JSONObject();
            if (y == null) y = new JSONObject();
            Set<String> keys = new HashSet<>();
            for (Iterator<String> it = x.keys(); it.hasNext(); ) keys.add(it.next());
            for (Iterator<String> it = y.keys(); it.hasNext(); ) keys.add(it.next());
            for (String k : keys) {
                Object vx = x.opt(k), vy = y.opt(k);
                long tx = when(cat, vx), ty = when(cat, vy);
                Object best = ty > tx ? vy : vx;
                Object other = best == vx ? vy : vx;
                long tb = Math.max(tx, ty);
                long td = del.optLong(cat + "|" + k);
                if (best == null || tb <= td) continue;
                if (best instanceof JSONObject && other instanceof JSONObject) {
                    JSONObject m = new JSONObject(best.toString());
                    JSONObject ot = (JSONObject) other;
                    for (Iterator<String> it = ot.keys(); it.hasNext(); ) {
                        String f = it.next();
                        if (!m.has(f)) m.put(f, ot.get(f));
                    }
                    best = m;
                }
                o.put(k, best);
            }
            out.put(cat, o);
        }
        // Remoções que já perderam para um item mais novo não precisam mais circular.
        JSONObject keep = new JSONObject();
        for (Iterator<String> it = del.keys(); it.hasNext(); ) {
            String k = it.next();
            int bar = k.indexOf('|');
            if (bar < 0) continue;
            JSONObject o = out.optJSONObject(k.substring(0, bar));
            if (o != null && o.has(k.substring(bar + 1))) continue;
            keep.put(k, del.optLong(k));
        }
        out.put("del", keep);
        return out;
    }

    /** Grava na TV o documento juntado. Devolve quantas coisas mudaram. */
    static int apply(Context c, Db db, String usr, JSONObject mine, JSONObject doc) throws Exception {
        int changes = 0, arts = 0;
        SQLiteDatabase w = db.getWritableDatabase();
        boolean active = usr.equals(Users.onScreen(c));
        java.util.List<String[]> unpublish = new java.util.ArrayList<>();
        java.util.List<Object[]> publish = new java.util.ArrayList<>();
        w.beginTransaction();
        try {
            // Minha Lista e canais favoritos
            for (String cat : new String[] {"list", "favs"}) {
                JSONObject want = doc.optJSONObject(cat), have = mine.optJSONObject(cat);
                for (Iterator<String> it = have.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if (!want.has(k)) {
                        changes += w.delete("fav", "usr=? AND skey=?", new String[] {usr, local(k)});
                    }
                }
                for (Iterator<String> it = want.keys(); it.hasNext(); ) {
                    String k = it.next(), sk = local(k);
                    if (sk == null || have.has(k)) continue;
                    ContentValues v = new ContentValues();
                    v.put("usr", usr);
                    v.put("skey", sk);
                    v.put("kind", k.startsWith("live:") ? Db.LIVE : k.startsWith("series:") ? Db.SERIES : Db.VOD);
                    v.put("ts", want.optLong(k));
                    w.insertWithOnConflict("fav", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                    changes++;
                }
            }
            // Histórico e retomada
            JSONObject want = doc.optJSONObject("hist"), have = mine.optJSONObject("hist");
            for (Iterator<String> it = have.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!want.has(k) && w.delete("hist", "usr=? AND skey=?", new String[] {usr, local(k)}) > 0) {
                    changes++;
                    unpublish.add(new String[] {local(k)});
                }
            }
            String server = Store.server(c), user = Store.user(c), pass = Store.pass(c);
            for (Iterator<String> it = want.keys(); it.hasNext(); ) {
                String k = it.next(), sk = local(k);
                if (sk == null) continue;
                JSONObject h = want.getJSONObject(k), cur = have.optJSONObject(k);
                if (cur != null && cur.optLong("t") >= h.optLong("t")) continue;
                ContentValues v = new ContentValues();
                v.put("usr", usr);
                v.put("skey", sk);
                v.put("ts", h.optLong("t"));
                if (k.startsWith("live:")) {
                    Media ch = db.itemByKey(sk);
                    if (ch == null && cur == null) continue;
                    v.put("kind", Db.LIVE);
                    if (ch != null) {
                        v.put("name", ch.title);
                        v.put("logo", ch.poster);
                        v.put("url", ch.url);
                    }
                    v.put("pos", 0);
                    v.put("dur", 0);
                    if (cur != null) {
                        w.update("hist", v, "usr=? AND skey=?", new String[] {usr, sk});
                    } else {
                        w.insertWithOnConflict("hist", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                    changes++;
                    continue;
                }
                boolean ep = k.startsWith("ep:");
                String id = k.substring(k.indexOf(':') + 1);
                String name = h.optString("name", "");
                if (name.isEmpty() && cur != null) name = cur.optString("name", "");
                if (name.isEmpty() && !ep) {
                    Media m = db.itemByKey(sk);
                    if (m != null) name = m.title;
                }
                if (ep && name.isEmpty() && h.has("series")) {
                    Media s = db.seriesBySid(h.optString("series"));
                    if (s != null) name = s.title;
                }
                if (name.isEmpty()) continue; // sem nome não dá para mostrar no Continuar
                String ext = h.optString("ext", "");
                if (!ext.matches("[0-9A-Za-z]{1,6}")) ext = "mp4";
                v.put("kind", ep ? Db.EPISODE : Db.VOD);
                v.put("name", name);
                String sub = null;
                if (ep) {
                    int se = h.optInt("s"), en = h.optInt("e");
                    String et = h.optString("epTitle", "");
                    sub = (se > 0 ? "T" + se + " · " : "") + (en > 0 ? "E" + en : "") + (et.isEmpty() ? "" : "  " + et);
                    v.put("sub", sub.trim());
                    if (h.optString("series").matches("[0-9A-Za-z_-]+")) {
                        ContentValues e = new ContentValues();
                        e.put("skey", sk);
                        e.put("series", h.optString("series"));
                        w.insertWithOnConflict("epi", null, e, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                }
                String img = h.optString("img", "");
                if (img.isEmpty() && cur != null) img = cur.optString("img", "");
                if (!img.isEmpty()) v.put("logo", img);
                v.put("url", server + (ep ? "/series/" : "/movie/") + android.net.Uri.encode(user) + "/"
                        + android.net.Uri.encode(pass) + "/" + id + "." + ext);
                long pos = Math.round(h.optDouble("pos", 0) * 1000), dur = Math.round(h.optDouble("dur", 0) * 1000);
                v.put("pos", pos);
                v.put("dur", dur);
                w.insertWithOnConflict("hist", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                changes++;
                if (active) publish.add(new Object[] {sk, ep, name, sub, img.isEmpty() ? null : img, pos, dur});
            }
            // Assistidos
            JSONObject wantSeen = doc.optJSONObject("seen"), haveSeen = mine.optJSONObject("seen");
            for (Iterator<String> it = haveSeen.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!wantSeen.has(k)) changes += w.delete("seen", "usr=? AND skey=?", new String[] {usr, local(k)});
            }
            for (Iterator<String> it = wantSeen.keys(); it.hasNext(); ) {
                String k = it.next(), sk = local(k);
                if (sk == null || haveSeen.has(k)) continue;
                ContentValues v = new ContentValues();
                v.put("usr", usr);
                v.put("skey", sk);
                v.put("ts", wantSeen.optLong(k));
                w.insertWithOnConflict("seen", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                changes++;
                unpublish.add(new String[] {sk});
            }
            // Joinhas
            JSONObject wantRate = doc.optJSONObject("rate"), haveRate = mine.optJSONObject("rate");
            for (Iterator<String> it = haveRate.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!wantRate.has(k)) changes += w.delete("rate", "usr=? AND skey=?", new String[] {usr, local(k)});
            }
            for (Iterator<String> it = wantRate.keys(); it.hasNext(); ) {
                String k = it.next(), sk = local(k);
                JSONArray r = wantRate.getJSONArray(k), cur = haveRate.optJSONArray(k);
                if (sk == null || (cur != null && cur.optInt(0) == r.optInt(0))) continue;
                ContentValues v = new ContentValues();
                v.put("usr", usr);
                v.put("skey", sk);
                v.put("val", r.optInt(0));
                v.put("ts", r.optLong(1));
                w.delete("rate", "usr=? AND skey=?", new String[] {usr, sk});
                w.insert("rate", null, v);
                changes++;
            }
            // Capas trocadas: vale a mais nova; "Capa original" em um aparelho desfaz aqui também.
            JSONObject wantArt = doc.optJSONObject("art"), haveArt = mine.optJSONObject("art");
            for (Iterator<String> it = haveArt.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!wantArt.has(k)) arts += w.delete("art", "skey=? AND manual=1", new String[] {local(k)});
            }
            for (Iterator<String> it = wantArt.keys(); it.hasNext(); ) {
                String k = it.next(), sk = local(k);
                JSONObject a = wantArt.optJSONObject(k), cur = haveArt.optJSONObject(k);
                if (sk == null || !titled(k) || a == null || !isUrl(a.optString("img")) || (cur != null && cur.optLong("t") >= a.optLong("t"))) continue;
                ContentValues v = new ContentValues();
                v.put("skey", sk);
                v.put("poster", a.optString("img"));
                v.put("backdrop", isUrl(a.optString("wide")) ? a.optString("wide") : null);
                v.put("ts", a.optLong("t"));
                v.put("manual", 1);
                w.insertWithOnConflict("art", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                arts++;
            }
            changes += arts;
            // Remoções: a TV passa a lembrar as do iPad também (para repassar a outros aparelhos).
            JSONObject del = doc.optJSONObject("del"), had = mine.optJSONObject("del");
            boolean same = del.length() == had.length();
            for (Iterator<String> it = del.keys(); same && it.hasNext(); ) {
                String k = it.next();
                same = had.optLong(k) == del.optLong(k);
            }
            if (!same) {
                w.delete("tomb", "usr=?", new String[] {usr});
                w.delete("tomb", "usr=?", new String[] {Db.ALL});
            }
            for (Iterator<String> it = del.keys(); !same && it.hasNext(); ) {
                String k = it.next();
                int bar = k.indexOf('|');
                String sk = bar > 0 ? local(k.substring(bar + 1)) : null;
                if (sk == null) continue;
                ContentValues v = new ContentValues();
                v.put("usr", k.startsWith("art|") ? Db.ALL : usr);
                v.put("what", k.substring(0, bar));
                v.put("skey", sk);
                v.put("ts", del.optLong(k));
                w.insertWithOnConflict("tomb", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
        if (arts > 0) Db.artChanged();
        // Watch Next da TV (tela inicial): só da pessoa ativa, como no player.
        if (active) {
            for (String[] u : unpublish) WatchNext.remove(c, u[0]);
            for (Object[] p : publish) {
                WatchNext.publish(c, usr, (String) p[0], (Boolean) p[1], (String) p[2], (String) p[3], (String) p[4],
                        (Long) p[5], (Long) p[6]);
            }
        }
        return changes;
    }

    // ---------- cripto ----------

    /** Conta Xtream em hash (usuário + senha): nunca sai da TV, só serve de chave. */
    static String acct(Context c) {
        return sha256("holos-sync|" + Store.user(c).trim().toLowerCase(Locale.ROOT) + "|" + Store.pass(c).trim());
    }

    static String sha256(String s) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** HMAC-SHA256 em hex; a chave é o texto (UTF-8), igual ao iPad. */
    static String hmac(String key, String msg) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(m.doFinal(msg.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return hex(b);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return sb.toString();
    }

    private static String clean(String s) {
        s = s == null ? "" : s.replaceAll("[\\p{Cntrl}]", "").trim();
        if (s.length() > 40) s = s.substring(0, 40);
        return s.isEmpty() ? "iPad" : s;
    }

    private static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }

    private static JSONObject err(String m) {
        JSONObject o = new JSONObject();
        try { o.put("ok", false).put("error", m); } catch (Exception ignored) { }
        return o;
    }
}
