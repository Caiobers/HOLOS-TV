package com.lumen.play.screens;

import android.content.Context;
import android.view.TextureView;
import android.view.View;

import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;

import com.lumen.play.util.Playback;

/**
 * Prévia ao vivo no painel da TV ao Vivo: o canal sob o seletor começa a tocar depois de
 * uma pausa curta (para não abrir conexão a cada seta). Um só player, liberado ao sair da aba
 * ou ao abrir a tela cheia (o plano do provedor limita as telas simultâneas).
 */
final class LivePreview {
    /** Pausa curta antes de conectar: troca quase na hora, sem abrir conexão a cada seta segurada. */
    private static final long DWELL_MS = 250;

    private final Context c;
    private final TextureView video;
    private final View cover;
    private ExoPlayer player;
    private DefaultHttpDataSource.Factory http;
    private String url;
    private boolean triedHls;
    private final View noSignal;
    private final Runnable startTask = this::startNow;
    /** Canal novo que não mostrou imagem a tempo: sai o quadro do canal anterior e volta o logo. */
    private final Runnable slowTask = () -> {
        status("Carregando…");
        showCover(true);
    };
    /** Tempo até desistir de manter o quadro anterior na tela enquanto o canal novo conecta. */
    private static final long KEEP_OLD_MS = 900;

    LivePreview(Context c, TextureView video, View cover, View noSignal) {
        this.c = c;
        this.video = video;
        this.cover = cover;
        this.noSignal = noSignal;
    }

    /** Canal novo sob o seletor: some com o vídeo anterior e agenda o novo. */
    void select(String streamUrl) {
        video.removeCallbacks(startTask);
        video.removeCallbacks(slowTask);
        noSignal.setVisibility(View.GONE);
        if (streamUrl != null && streamUrl.equals(url) && player != null && player.isPlaying()) return; // já é este
        url = streamUrl;
        if (url == null || url.isEmpty()) {
            if (player != null) player.stop();
            com.lumen.play.util.EpDur.setPreview(false);
            showCover(true);
            return;
        }
        // O quadro do canal anterior fica na tela até o novo mostrar a primeira imagem (sem piscar preto),
        // mas só por um instante: se o canal novo demorar ou não tiver sinal, volta o logo dele.
        video.postDelayed(startTask, DWELL_MS);
        video.postDelayed(slowTask, DWELL_MS + KEEP_OLD_MS);
    }

    private void startNow() {
        if (url == null) return;
        com.lumen.play.util.EpDur.setPreview(true);
        if (player == null) {
            player = Playback.create(c, true);
            http = Playback.http(c);
            player.setVideoTextureView(video);
            player.addListener(listener);
        }
        triedHls = Playback.looksHls(url);
        player.stop();
        player.setMediaSource(Playback.source(http, url, triedHls));
        player.prepare();
        player.setPlayWhenReady(true);
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onRenderedFirstFrame() {
            video.removeCallbacks(slowTask);
            noSignal.setVisibility(View.GONE);
            showCover(false);
        }

        @Override
        public void onVideoSizeChanged(VideoSize vs) {}

        @Override
        public void onPlayerError(PlaybackException e) {
            // TS que não abriu: tenta uma vez como HLS; senão fica só o logo.
            if (!triedHls && url != null && player != null) {
                triedHls = true;
                player.setMediaSource(Playback.source(http, url, true));
                player.prepare();
                player.setPlayWhenReady(true);
                return;
            }
            if (player != null) player.stop();
            video.removeCallbacks(slowTask);
            status("Prévia indisponível");
            showCover(true);
        }
    };

    private void status(String s) {
        if (noSignal instanceof android.widget.TextView) ((android.widget.TextView) noSignal).setText(s);
        noSignal.setVisibility(View.VISIBLE);
    }

    private void showCover(boolean on) {
        cover.animate().alpha(on ? 1f : 0f).setDuration(on ? 120 : 260).start();
    }

    /** Para e libera o decodificador e a conexão. */
    void release() {
        video.removeCallbacks(startTask);
        video.removeCallbacks(slowTask);
        noSignal.setVisibility(View.GONE);
        url = null;
        if (player != null) {
            player.removeListener(listener);
            // Para, solta a superfície e só então libera: os decodificadores (MediaCodec) saem junto.
            player.stop();
            player.clearVideoTextureView(video);
            player.release();
            player = null;
        }
        com.lumen.play.util.EpDur.setPreview(false);
        showCover(true);
    }
}
