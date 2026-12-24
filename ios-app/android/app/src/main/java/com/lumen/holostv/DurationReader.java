package com.lumen.holostv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.NoSampleRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;

/**
 * Descobre a duração de um vídeo sem tocar: abre o arquivo (MP4, MKV, AVI) como o player, mas sem áudio nem
 * imagem, e solta assim que o cabeçalho informa o tempo. Uma leitura por vez, tudo na thread principal.
 */
final class DurationReader implements Player.Listener {
    interface Done { void on(double seconds); }

    private static final long TIMEOUT_MS = 15000;
    private static DurationReader current;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> finish(0);
    private final String url, ua;
    private ExoPlayer player;
    private Done done;
    private boolean dohTried;

    private DurationReader(Context ctx, String url, String ua, Done done) {
        this.url = url;
        this.ua = ua;
        this.done = done;
        player = new ExoPlayer.Builder(ctx, (h, v, a, t, m) -> new Renderer[]{new NoSampleRenderer() {
                    @Override public String getName() { return "DurationReader"; }
                    @Override public void render(long positionUs, long elapsedUs) {}
                }})
                .setLoadControl(new DefaultLoadControl.Builder().setBufferDurationsMs(500, 500, 0, 0).build()).build();
        player.addListener(this);
    }

    /** done(segundos); 0 = o vídeo não informou, demorou demais ou foi cancelado. */
    static void read(Context ctx, String url, String ua, Done done) {
        cancel();
        DurationReader r = new DurationReader(ctx, url, ua, done);
        current = r;
        r.ui.postDelayed(r.timeout, TIMEOUT_MS);
        r.open(url, null);
    }

    static void cancel() {
        if (current != null) current.finish(0);
    }

    private void open(String u, String host) {
        // Sem novas tentativas: a fila (durations.js) decide quando ler de novo.
        player.setMediaSource(new ProgressiveMediaSource.Factory(PlayerActivity.http(ua, host))
                .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(0)).createMediaSource(MediaItem.fromUri(u)));
        player.prepare();
    }

    @Override public void onTimelineChanged(Timeline t, int reason) {
        if (player == null) return;
        long d = player.getDuration();
        if (d != C.TIME_UNSET && d > 0) finish(d / 1000.0);
    }

    @Override public void onPlaybackStateChanged(int st) {
        // O cabeçalho já foi lido e não trouxe o tempo.
        if (st == Player.STATE_READY || st == Player.STATE_ENDED) finish(0);
    }

    @Override public void onPlayerError(PlaybackException e) {
        if (dohTried || !Doh.isDnsError(e)) { finish(0); return; }
        dohTried = true;
        new Thread(() -> {
            Doh.Target t = Doh.follow(url, ua);
            ui.post(() -> {
                if (player == null) return;
                if (t == null) finish(0); else open(t.url, t.host);
            });
        }, "doh").start();
    }

    private void finish(double sec) {
        Done cb = done;
        if (cb == null) return;
        done = null;
        ui.removeCallbacks(timeout);
        if (current == this) current = null;
        ExoPlayer p = player;
        player = null;
        // Fora do aviso do próprio player, que ainda está percorrendo os ouvintes.
        ui.post(p::release);
        cb.on(sec);
    }
}
