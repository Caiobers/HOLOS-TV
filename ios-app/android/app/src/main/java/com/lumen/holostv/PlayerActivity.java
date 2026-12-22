package com.lumen.holostv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.ui.PlayerView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Player em tela cheia do Holos TV Pro (Media3/ExoPlayer), no lugar do VLC/AVPlayer do iPad.
 * Abre HLS, MPEG-TS ao vivo, MP4 e MKV. Controle remoto: OK pausa, ←/→ voltam/avançam 10 s,
 * ↑/↓ mostram os controles (áudio e legendas na engrenagem), Voltar fecha e guarda o ponto.
 * Pausado, os controles ficam na tela até o Voltar escondê-los; OK ou ↑/↓ trazem de volta sem dar play.
 * O resultado (position/duration em segundos, ended, noNext) volta para o JS como no iPad.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity {
    public interface Progress { void on(double position, double duration); }

    /** Quem recebe o progresso (a cada 5 s) enquanto o player está aberto: o plugin que o abriu. */
    static volatile Progress progress;
    /** Fecha o player aberto (VlcPlayer.stop). */
    static volatile PlayerActivity current;

    /** Tocando, os controles somem sozinhos depois disto; pausado, só quando a pessoa esconde (como no iPad). */
    private static final int HIDE_MS = 4000;

    private ExoPlayer player;
    private PlayerView view;
    private TextView title, spinner, upNext;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String url, ua, upNextText, audioLang;
    private boolean live, dohTried, triedHls, ended, upShown, upDismissed, controls;
    private int retries, upNextSec;
    private double startAt;
    private DefaultHttpDataSource.Factory http;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Intent in = getIntent();
        url = in.getStringExtra("url");
        ua = in.getStringExtra("ua");
        if (ua == null || ua.isEmpty()) ua = "VLC/3.0.20 LibVLC/3.0.20";
        live = in.getBooleanExtra("live", false);
        startAt = in.getDoubleExtra("startAt", 0);
        upNextText = in.getStringExtra("upNext");
        upNextSec = in.getIntExtra("upNextSec", 10);
        audioLang = in.getStringExtra("audioLang");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new PlayerView(this);
        view.setKeepScreenOn(true);
        view.setShowNextButton(false);
        view.setShowPreviousButton(false);
        view.setShowFastForwardButton(!live);
        view.setShowRewindButton(!live);
        view.setControllerShowTimeoutMs(HIDE_MS);
        view.setControllerAutoShow(false);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        title = new TextView(this);
        title.setText(in.getStringExtra("title"));
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setShadowLayer(12, 0, 2, 0xCC000000);
        title.setPadding(dp(48), dp(32), dp(48), 0);
        root.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        spinner = new TextView(this);
        spinner.setText("Carregando…");
        spinner.setTextColor(0xDDFFFFFF);
        spinner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        spinner.setGravity(Gravity.CENTER);
        spinner.setPadding(dp(48), 0, dp(48), 0);
        root.addView(spinner, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        upNext = new TextView(this);
        upNext.setTextColor(Color.BLACK);
        upNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        upNext.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        upNext.setPadding(dp(22), dp(14), dp(22), dp(14));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.WHITE);
        pill.setCornerRadius(dp(16));
        upNext.setBackground(pill);
        upNext.setVisibility(View.GONE);
        upNext.setFocusable(true);
        upNext.setOnClickListener(v -> finishWith(true));
        FrameLayout.LayoutParams ulp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        ulp.setMargins(0, 0, dp(48), dp(56));
        root.addView(upNext, ulp);
        setContentView(root);

        view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) vis -> {
            controls = vis == View.VISIBLE;
            updateTitle();
        });

        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(12000, 30000, 1500, 3000).build();
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        player = new ExoPlayer.Builder(this, rf).setLoadControl(load).setReleaseTimeoutMs(1500).build();
        if (audioLang != null && !audioLang.isEmpty()) {
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setPreferredAudioLanguage(audioLang).build());
        }
        player.addListener(listener);
        view.setPlayer(player);
        http = http(null);
        triedHls = looksHls(url);
        player.setMediaSource(source(http, url, triedHls), live ? C.TIME_UNSET : (long) (startAt * 1000));
        player.prepare();
        player.setPlayWhenReady(true);
        ui.postDelayed(tick, 1000);
    }

    /** O título acompanha os controles; sem eles, só aparece enquanto o vídeo carrega (nunca por estar pausado). */
    private void updateTitle() {
        boolean loading = player == null || (player.getPlayWhenReady() && !player.isPlaying());
        title.setVisibility(controls || loading ? View.VISIBLE : View.GONE);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private DefaultHttpDataSource.Factory http(String host) {
        DefaultHttpDataSource.Factory f = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(20000);
        if (host != null) {
            Map<String, String> h = new HashMap<>();
            h.put("Host", host);
            f.setDefaultRequestProperties(h);
        }
        return f;
    }

    private static boolean looksHls(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains(".m3u8") || u.contains("/hls/");
    }

    private static MediaSource source(DefaultHttpDataSource.Factory http, String url, boolean hls) {
        MediaItem item = new MediaItem.Builder().setUri(Uri.parse(url))
                .setMimeType(hls ? MimeTypes.APPLICATION_M3U8 : null).build();
        if (hls) return new HlsMediaSource.Factory(http).setAllowChunklessPreparation(true).createMediaSource(item);
        DefaultExtractorsFactory ex = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                        | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
                .setConstantBitrateSeekingEnabled(true);
        return new ProgressiveMediaSource.Factory(http, ex).createMediaSource(item);
    }

    private int tickN;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player == null) return;
            double pos = player.getCurrentPosition() / 1000.0, dur = duration();
            if (!live && ++tickN % 5 == 0 && pos > 5) {
                Progress p = progress;
                if (p != null) p.on(pos, dur);
            }
            // "Próximo episódio" nos últimos N segundos.
            if (!live && upNextText != null && !upShown && !upDismissed && dur > 60 && dur - pos <= upNextSec && dur - pos > 0) {
                upShown = true;
                upNext.setText("Próximo episódio  ▶  " + upNextText);
                upNext.setVisibility(View.VISIBLE);
                view.hideController();
                upNext.requestFocus();
            }
            ui.postDelayed(this, 1000);
        }
    };

    private double duration() {
        long d = player == null ? C.TIME_UNSET : player.getDuration();
        return d == C.TIME_UNSET || d < 0 ? 0 : d / 1000.0;
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int st) {
            if (st == Player.STATE_BUFFERING) {
                spinner.setText("Carregando…");
                spinner.setVisibility(View.VISIBLE);
            } else if (st == Player.STATE_READY) {
                spinner.setVisibility(View.GONE);
                retries = 0;
            } else if (st == Player.STATE_ENDED) {
                if (live) { reconnect(); return; }
                ended = true;
                finishWith(false);
            }
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            updateTitle();
        }

        @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
            view.setControllerShowTimeoutMs(play ? HIDE_MS : 0);
            if (!play && upNext.getVisibility() != View.VISIBLE) view.showController();
            updateTitle();
        }

        @Override public void onPlayerError(PlaybackException e) {
            if (player == null) return;
            int code = e.errorCode;
            if (!triedHls && (code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                    || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)) {
                // O servidor entregou HLS num link sem ".m3u8".
                triedHls = true;
                player.setMediaSource(source(http, url, true), live ? C.TIME_UNSET : player.getCurrentPosition());
                player.prepare();
                return;
            }
            if (!dohTried && Doh.isDnsError(e)) {
                // Servidor que o DNS da operadora bloqueia: tenta pelo DNS seguro (1.1.1.1 / 8.8.8.8).
                dohTried = true;
                final long pos = live ? C.TIME_UNSET : Math.max(0, player.getCurrentPosition());
                final boolean hls = triedHls;
                spinner.setText("Conectando por DNS seguro…");
                spinner.setVisibility(View.VISIBLE);
                new Thread(() -> {
                    Doh.Target t = Doh.follow(url, ua);
                    ui.post(() -> {
                        if (player == null) return;
                        if (t == null) { fail(e); return; }
                        http = http(t.host);
                        player.setMediaSource(source(http, t.url, hls), pos);
                        player.prepare();
                        player.setPlayWhenReady(true);
                    });
                }, "doh").start();
                return;
            }
            if (retries < (live ? 4 : 2)) { reconnect(); return; }
            fail(e);
        }
    };

    private void reconnect() {
        retries++;
        spinner.setText("Reconectando…");
        spinner.setVisibility(View.VISIBLE);
        final long pos = live ? C.TIME_UNSET : player.getCurrentPosition();
        ui.postDelayed(() -> {
            if (player == null) return;
            player.setMediaSource(source(http, url, triedHls), pos);
            player.prepare();
            player.setPlayWhenReady(true);
        }, 1500L * retries);
    }

    private void fail(PlaybackException e) {
        String msg = e.getErrorCodeName() + (e.getCause() != null ? " · " + e.getCause().getMessage() : "");
        Intent r = new Intent().putExtra("error", msg);
        put(r);
        setResult(RESULT_CANCELED, r);
        finish();
    }

    private void put(Intent r) {
        double pos = player == null ? 0 : player.getCurrentPosition() / 1000.0;
        r.putExtra("position", live ? 0 : pos);
        r.putExtra("duration", duration());
    }

    private void finishWith(boolean next) {
        if (isFinishing()) return;
        Intent r = new Intent();
        put(r);
        if (next) ended = true;
        r.putExtra("ended", ended);
        r.putExtra("next", next);
        r.putExtra("noNext", upDismissed);
        setResult(RESULT_OK, r);
        finish();
    }

    void close() { ui.post(() -> finishWith(false)); }

    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        int k = ev.getKeyCode();
        if (upNext.getVisibility() == View.VISIBLE) {
            if (k == KeyEvent.KEYCODE_BACK) {
                if (ev.getAction() == KeyEvent.ACTION_UP) {
                    upDismissed = true;
                    upNext.setVisibility(View.GONE);
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) return super.dispatchKeyEvent(ev);
        }
        if (k == KeyEvent.KEYCODE_BACK) {
            if (ev.getAction() == KeyEvent.ACTION_UP) {
                if (view.isControllerFullyVisible()) view.hideController();
                else finishWith(false);
            }
            return true;
        }
        if (player != null && !view.isControllerFullyVisible() && ev.getAction() == KeyEvent.ACTION_DOWN) {
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    // Pausado e com a tela limpa: o OK só traz os controles; com eles na tela, dá play.
                    if (player.getPlayWhenReady()) player.setPlayWhenReady(false);
                    view.showController();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    player.setPlayWhenReady(!player.getPlayWhenReady());
                    view.showController();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    if (!live) { player.seekTo(Math.max(0, player.getCurrentPosition() - 10000)); view.showController(); }
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    if (!live) { player.seekTo(player.getCurrentPosition() + 10000); view.showController(); }
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    view.showController();
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(ev);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Saiu do app (Home): fecha e devolve o ponto, como no iPad.
        if (!isFinishing()) finishWith(false);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (player != null) {
            player.removeListener(listener);
            player.release();
            player = null;
        }
        if (current == this) current = null;
        super.onDestroy();
    }
}
