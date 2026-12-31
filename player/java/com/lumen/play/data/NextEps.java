package com.lumen.play.data;

import android.content.Context;

import com.lumen.play.util.Bg;
import com.lumen.play.util.ContinueProvider;
import com.lumen.play.util.EpDur;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Próximo episódio no Continuar Assistindo: a conta é toda do banco ({@link Db#continueWatching}). Aqui só se busca, em
 * segundo plano, a lista de episódios das séries terminadas que ainda não a têm (vistas antes desta versão ou no iPad).
 */
public final class NextEps {
    private NextEps() {}

    private static final long RETRY = 10 * 60_000;
    private static final AtomicBoolean running = new AtomicBoolean();
    /** Consultas que não deram em nada: não repete a cada volta à tela. */
    private static final Map<String, Long> tried = new HashMap<>();

    /** done roda na thread principal, só se alguma lista chegou. */
    public static void refresh(Context ctx, Runnable done) {
        final Context c = ctx.getApplicationContext();
        if (!Store.configured(c) || !Store.XTREAM.equals(Store.type(c)) || EpDur.paused || !running.compareAndSet(false, true)) return;
        final String me = Users.active(c);
        Bg.net(() -> {
            boolean got = false;
            try {
                final Db db = Db.get(c);
                final List<String> need = db.missingEpisodes();
                int fails = 0;
                for (String sid : need) {
                    // Vídeo tocando: a conexão é dele. Lista trocada: recomeça na próxima.
                    if (EpDur.paused || Db.get(c) != db) break;
                    String k = Profiles.active(c) + ":" + sid;
                    Long t = tried.get(k);
                    if (t != null && System.currentTimeMillis() - t < RETRY) continue;
                    try {
                        boolean ok = !Sync.episodes(c, sid).isEmpty();
                        got |= ok;
                        fails = 0;
                        if (!ok) tried.put(k, System.currentTimeMillis());
                    } catch (java.io.IOException e) {
                        tried.put(k, System.currentTimeMillis());
                        if (++fails >= 3) break; // servidor fora do ar
                    }
                }
            } catch (RuntimeException e) {
                // banco fechado no meio (troca de lista): tenta na próxima
                android.util.Log.w("HolosEps", "próximo episódio: " + e);
            } finally {
                running.set(false);
            }
            // Trocaram de pessoa no meio: faltam as séries da nova.
            if (!me.equals(Users.onScreen(c))) Bg.ui(() -> refresh(c, done));
            if (!got) return;
            ContinueProvider.changed(c);
            Bg.ui(done);
        });
    }
}
