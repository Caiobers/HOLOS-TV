package com.lumen.play.util;

import android.content.Context;
import android.os.SystemClock;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * O que a TV controlada por este celular está passando agora. Quem consulta a TV (o controle aberto ou o cartão da
 * tela bloqueada) entrega a resposta aqui; os cards do Continuar Assistindo só escutam. Tudo na thread principal.
 */
public final class CastNow {
    private CastNow() {}

    public interface Listener { void changed(); }

    /** A TV pode demorar a trocar de título: até lá, a resposta ainda é do que tocava antes. */
    private static final long WAIT_MS = 15000, SAVE_MS = 10000;

    private static final Set<Listener> LISTENERS = new HashSet<>();
    private static JSONObject state;
    private static String key = "";
    private static boolean paused;
    /** Chaves que são este mesmo título: as versões do filme ou os episódios da série. */
    private static Set<String> same = Collections.emptySet();

    /** Título mandado por este celular (null = só assumiu o controle: o ponto é de quem está vendo na TV). */
    private static Media sent;
    /** Quem mandou: o ponto é dessa pessoa, mesmo que troquem aqui depois. */
    private static String owner;
    private static long sentAt, savedAt;
    private static boolean seen;

    public static void listen(Listener l) { LISTENERS.add(l); }

    public static void unlisten(Listener l) { LISTENERS.remove(l); }

    /** Última resposta da TV com algo aberto no player, ou null. */
    public static JSONObject state() { return state; }

    /** "x:vod:12", "x:episode:34" ou "x:live:5"; "" se a resposta não diz. */
    public static String keyOf(JSONObject s) {
        String id = s.optString("id"), k = s.optString("kind");
        if (id.isEmpty() || k.isEmpty()) return "";
        return "x:" + ("movie".equals(k) ? "vod" : k) + ":" + id;
    }

    /** Título mandado agora para a TV. */
    public static void sent(Context c, Media m) {
        sent = m;
        owner = com.lumen.play.data.Users.active(c);
        sentAt = savedAt = SystemClock.elapsedRealtime();
        seen = false;
        set(null, "", false);
    }

    /** Assumiu o controle do que já estava passando. */
    public static void joined() {
        sent = null;
        seen = true;
    }

    public static void clear() {
        sent = null;
        set(null, "", false);
    }

    /** Resposta da TV. false = ainda é do que tocava antes do título que acabamos de mandar. */
    public static boolean put(Context c, CastClient.Tv tv, JSONObject s) {
        if (tv != CastClient.current) return false;
        if (!CastNotice.active(s)) {
            if (!s.optBoolean("open")) set(null, "", false);
            return true;
        }
        String k = keyOf(s);
        if (sent != null && !seen) {
            if (k.isEmpty() || k.equals(sent.skey)) seen = true;
            else if (SystemClock.elapsedRealtime() - sentAt < WAIT_MS) return false;
            else seen = true;
        }
        boolean other = !k.equals(key);
        set(s, k, "paused".equals(s.optString("state")));
        if (other && !k.isEmpty()) {
            same = Collections.singleton(k);
            final Context app = c.getApplicationContext();
            Bg.run(() -> {
                Set<String> all = new HashSet<>(Db.get(app).sameTitle(k));
                Bg.ui(() -> {
                    if (!k.equals(key)) return;
                    same = all;
                    tell();
                });
            });
        }
        save(c, k, s);
        return true;
    }

    /** O ponto do que foi mandado daqui entra no Continuar Assistindo deste aparelho, como no iPhone. */
    private static void save(Context c, String k, JSONObject s) {
        final Media m = sent;
        if (m == null || !k.equals(m.skey) || k.startsWith("x:live:")) return;
        long now = SystemClock.elapsedRealtime();
        final long pos = (long) (s.optDouble("position", 0) * 1000), dur = (long) (s.optDouble("duration", 0) * 1000);
        if (dur <= 0 || pos < 5000 || now - savedAt < SAVE_MS) return;
        savedAt = now;
        final Context app = c.getApplicationContext();
        final String url = m.url != null && m.url.startsWith("file:") ? null : m.url;
        Bg.run(com.lumen.play.data.Users.as(owner, () -> Db.get(app).saveHistory(k, k.startsWith("x:episode:") ? Db.EPISODE : Db.VOD, m.title, m.subtitle, m.poster, url, pos, dur)));
    }

    private static void set(JSONObject s, String k, boolean p) {
        boolean change = !k.equals(key) || p != paused;
        state = s;
        key = k;
        paused = p;
        if (k.isEmpty()) same = Collections.emptySet();
        if (change) tell();
    }

    private static void tell() {
        List<Listener> all = new ArrayList<>(LISTENERS);
        for (Listener l : all) l.changed();
    }

    /** O card é do título que está na TV agora. */
    public static boolean is(String skey) { return skey != null && same.contains(skey); }

    public static boolean paused() { return paused; }
}
