package com.lumen.play.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaMetadataRetriever;
import android.net.ConnectivityManager;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Sync;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Tempos dos episódios das séries da Minha Lista que o servidor não informa, lidos do próprio vídeo e guardados
 * (como no iPad, ios-app/src/lib/durations.js). Lê um episódio por vez: primeiro os da série aberta na tela, depois os
 * das outras, em segundo plano, com o app aberto ou na atualização da madrugada. Para enquanto algo toca (player, prévia
 * da TV ao Vivo, transmissão ou download), porque muitas contas só aceitam uma conexão.
 */
public final class EpDur {
    private EpDur() {}

    /** Vídeo que não informou o tempo: em segundo plano, tenta de novo em 3 dias; com a série aberta, em 10 min. */
    private static final long RETRY_BACK = 3 * 86_400_000L, RETRY_FRONT = 10 * 60_000L, RESCAN = 86_400_000L;
    private static final long REST = 400;

    /** O player está tocando: nada de abrir outra conexão com o provedor (vale também para as outras checagens). */
    public static volatile boolean paused;
    private static volatile boolean preview, visible, night;

    private static final Object LOCK = new Object();
    private static Context app;
    private static boolean working;
    private static final ArrayDeque<Media> front = new ArrayDeque<>(), back = new ArrayDeque<>();
    /** Séries da Minha Lista ainda não olhadas nesta passada. */
    private static final ArrayDeque<String> sources = new ArrayDeque<>();
    /** Série dos episódios em back: só é dada como olhada quando o último deles for lido. */
    private static String backSid;
    private static Runnable onFound;
    private static volatile VideoHead reading;

    // ---------- tempos guardados ----------

    /** Os números dos episódios são de cada conta: cada uma tem o seu arquivo. */
    private static SharedPreferences sp(Context c) {
        String acc = Integer.toHexString((Store.server(c) + "|" + Store.user(c)).hashCode());
        SharedPreferences s = c.getSharedPreferences("ep_dur_" + acc, Context.MODE_PRIVATE);
        SharedPreferences old = c.getSharedPreferences("ep_dur", Context.MODE_PRIVATE);
        if (!old.getAll().isEmpty()) {
            // Versões até 12/2026 guardavam tudo num arquivo só.
            SharedPreferences.Editor e = s.edit();
            for (java.util.Map.Entry<String, ?> x : old.getAll().entrySet())
                if (x.getValue() instanceof Integer) e.putInt(x.getKey(), (Integer) x.getValue());
            e.apply();
            old.edit().clear().apply();
        }
        return s;
    }

    /** Minutos guardados, ou 0. */
    public static int get(Context c, String skey) { return sp(c).getInt(skey, 0); }

    /** Preenche o tempo dos episódios que vieram sem ele. */
    public static void fill(Context c, List<Media> eps) {
        SharedPreferences s = sp(c);
        for (Media e : eps) if (e.durationMin <= 0) e.durationMin = s.getInt(e.skey, 0);
    }

    /** O player abriu o vídeo e já sabe a duração: não precisa ler depois. */
    public static void learned(Context c, String skey, long ms) {
        if (ms > 0 && get(c, skey) == 0) sp(c).edit().putInt(skey, minutes(ms)).apply();
    }

    private static int minutes(long ms) { return (int) Math.max(1, Math.round(ms / 60000.0)); }

    // ---------- pausas ----------

    /** O player abriu (true) ou fechou. */
    public static void setPaused(boolean p) {
        paused = p;
        changed(p);
    }

    /** A prévia da TV ao Vivo está usando a conexão (ou soltou). */
    public static void setPreview(boolean p) {
        if (p == preview) return;
        preview = p;
        changed(p);
    }

    /** O app está na frente (ou saiu dela). */
    public static void setVisible(Context c, boolean v) {
        app = c.getApplicationContext();
        visible = v;
        changed(!v && !night);
    }

    private static void changed(boolean stop) {
        if (!stop) {
            kick();
            return;
        }
        VideoHead r = reading;
        if (r != null) Bg.net(r::cancel); // fechar a conexão é rede: fora da thread principal
    }

    private static boolean free() {
        return !paused && !preview && (visible || night) && CastClient.current == null;
    }

    /** Em segundo plano no celular: só fora dos dados móveis e sem download andando. */
    private static boolean backAllowed(Context c) {
        if (!Device.isMobile(c)) return true;
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null || cm.isActiveNetworkMetered()) return false;
        for (Downloads.Info i : Downloads.all(c)) if (i.status == Downloads.RUNNING || i.status == Downloads.QUEUED) return false;
        return true;
    }

    // ---------- fila ----------

    /** Série da Minha Lista aberta na tela: passa na frente. found roda na thread principal a cada tempo lido. */
    public static void focus(Context c, List<Media> eps, Runnable found) {
        app = c.getApplicationContext();
        synchronized (LOCK) {
            front.clear();
            for (Media e : eps) if (e.durationMin <= 0 && e.url != null) front.add(e);
            onFound = found;
        }
        kick();
    }

    public static void unfocus() {
        synchronized (LOCK) {
            front.clear();
            onFound = null;
        }
    }

    /** Põe na fila as séries da Minha Lista de quem está assistindo que não foram olhadas nas últimas 24 h. */
    public static void scan(Context ctx) {
        final Context c = ctx.getApplicationContext();
        app = c;
        if (!Store.configured(c) || !Store.XTREAM.equals(Store.type(c))) return;
        Bg.run(() -> {
            fillSources(c);
            kick();
        });
    }

    private static void fillSources(Context c) {
        SharedPreferences s = sp(c);
        long now = System.currentTimeMillis();
        Db db = Db.get(c);
        List<String> todo = new ArrayList<>();
        for (Media m : db.list(db.favorites(Db.SERIES, -1)))
            if (m.sid != null && now - s.getLong("s:" + m.sid, 0) > RESCAN) todo.add(m.sid);
        synchronized (LOCK) {
            back.clear();
            backSid = null;
            sources.clear();
            sources.addAll(todo);
        }
    }

    /** Madrugada (a chamada espera): lê por até maxMs, ou até a thread ser interrompida. */
    static void overnight(Context ctx, long maxMs) throws InterruptedException {
        final Context c = ctx.getApplicationContext();
        app = c;
        if (!Store.configured(c) || !Store.XTREAM.equals(Store.type(c))) return;
        long end = System.currentTimeMillis() + maxMs;
        night = true;
        try {
            fillSources(c);
            kick();
            while (System.currentTimeMillis() < end) {
                synchronized (LOCK) {
                    if (!working) return;
                }
                Thread.sleep(1000);
            }
        } finally {
            night = false;
            if (!visible) {
                VideoHead r = reading;
                if (r != null) r.cancel();
            }
        }
    }

    private static void kick() {
        synchronized (LOCK) {
            if (working || app == null || !free() || front.isEmpty() && back.isEmpty() && sources.isEmpty()) return;
            working = true;
        }
        final Context c = app;
        Bg.thread(() -> {
            try {
                while (step(c)) Thread.sleep(REST);
            } catch (InterruptedException | RuntimeException e) {
                // banco fechado no meio (troca de lista): recomeça na próxima
                android.util.Log.w("HolosEps", "tempos: " + e);
                stop();
            }
        });
    }

    private static void stop() {
        synchronized (LOCK) {
            back.clear();
            backSid = null;
            sources.clear();
            working = false;
        }
    }

    /** Um passo da fila. false = acabou ou parou (quem libera a conexão chama kick de novo). */
    private static boolean step(Context c) {
        Media e;
        String sid = null, done = null;
        boolean isFront;
        boolean canBack = backAllowed(c);
        synchronized (LOCK) {
            if (back.isEmpty()) {
                done = backSid;
                backSid = null;
            }
        }
        SharedPreferences s = sp(c);
        if (done != null) s.edit().putLong("s:" + done, System.currentTimeMillis()).apply();
        synchronized (LOCK) {
            isFront = !front.isEmpty();
            if (!free() || !isFront && (!canBack || back.isEmpty() && sources.isEmpty())) {
                working = false;
                return false;
            }
            e = isFront ? front.poll() : back.poll();
            if (e == null) sid = sources.poll();
        }
        if (e == null) {
            List<Media> eps;
            try {
                eps = Sync.episodes(c, sid);
            } catch (java.io.IOException x) {
                stop(); // servidor fora do ar: tenta na próxima
                return false;
            }
            synchronized (LOCK) {
                backSid = sid;
                for (Media m : eps) if (m.durationMin <= 0 && !s.contains(m.skey)) back.add(m);
            }
            return true;
        }
        int known = s.getInt(e.skey, 0);
        if (known == 0) {
            long f = s.getLong("f:" + e.skey, 0);
            if (System.currentTimeMillis() - f < (isFront ? RETRY_FRONT : RETRY_BACK)) return true;
            int[] st = {0};
            known = probe(c, e.url, st);
            if (known > 0) {
                s.edit().putInt(e.skey, known).remove("f:" + e.skey).apply();
            } else if (!free()) {
                synchronized (LOCK) { // cortada pelo player: não é falha do vídeo
                    (isFront ? front : back).addFirst(e);
                }
                return true;
            } else if (st[0] == 200 || st[0] == 206 || st[0] == 404) {
                s.edit().putLong("f:" + e.skey, System.currentTimeMillis()).apply();
            } else {
                // Sem internet, servidor fora ou conta em uso em outro aparelho: para por aqui e olha de novo depois.
                synchronized (LOCK) {
                    front.clear();
                }
                stop();
                return false;
            }
        }
        if (known > 0) {
            final int min = known;
            final Media m = e;
            Bg.ui(() -> {
                m.durationMin = min;
                if (onFound != null) onFound.run();
            });
        }
        return true;
    }

    /** Duração do vídeo em minutos, ou 0 se não deu. status[0] recebe a resposta do servidor. */
    static int probe(Context c, String url, int[] status) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        VideoHead h = new VideoHead(url, Store.ua(c));
        reading = h;
        try {
            if (!free()) return 0; // o player abriu neste instante
            h.connect();
            r.setDataSource(h);
            String ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long v = ms == null ? 0 : Long.parseLong(ms);
            return v > 0 ? minutes(v) : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            reading = null;
            status[0] = h.status;
            h.close();
            try { r.release(); } catch (Exception ignored) {}
        }
    }
}
