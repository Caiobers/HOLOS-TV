package com.lumen.holostv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.OptIn;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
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
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Player em tela cheia do Holos TV Pro (Media3/ExoPlayer), no lugar do VLC/AVPlayer do iPad.
 * Abre HLS, MPEG-TS ao vivo, MP4 e MKV. Controle remoto: OK pausa, ←/→ voltam/avançam 10 s,
 * ↑/↓ mostram os controles (áudio e legendas na engrenagem), Voltar fecha e guarda o ponto.
 * Pausado, os controles ficam na tela até o Voltar escondê-los; OK ou ↑/↓ trazem de volta sem dar play.
 * No celular e no tablet os controles são os do iPhone/iPad (TouchControls), sem as teclas do controle.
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
    private static final String LOADING = "Carregando…";

    private ExoPlayer player;
    private PlayerView view;
    private TextView title, spinner, upNext;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String url, ua, upNextText, audioLang;
    private boolean live, dohTried, triedHls, ended, upShown, upDismissed, controls;
    private int retries, upNextSec;
    private double startAt;
    private DefaultHttpDataSource.Factory http;
    /** Controles de toque; null na TV. */
    private TouchControls touch;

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
        spinner.setText(LOADING);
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
        boolean tv = Device.isTv(this);
        Device.applyOrientation(this, tv);
        // Android 16+: o Voltar chega por aqui e não mais como tecla (dispatchKeyEvent).
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }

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
        if (!tv) setupTouch(root, in);
        http = http(ua, null);
        triedHls = looksHls(url);
        player.setMediaSource(source(http, url, triedHls), live ? C.TIME_UNSET : (long) (startAt * 1000));
        player.prepare();
        player.setPlayWhenReady(true);
        ui.postDelayed(tick, 1000);
    }

    private void setupTouch(FrameLayout root, Intent in) {
        view.setUseController(false);
        title.setVisibility(View.GONE);
        spinner.setVisibility(View.GONE);
        // Avisos ("Reconectando…") abaixo do play, que fica no centro.
        spinner.setTranslationY(dp(84));
        // Uma ligação ou outro app com som pausa o vídeo; tirar o fone também, como no iOS.
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setHandleAudioBecomingNoisy(true);

        SubtitleView subs = view.getSubtitleView();
        if (subs != null) {
            int color = 0xFF000000 | in.getIntExtra("subColor", 0xFFFFFF), size = in.getIntExtra("subSize", 0);
            subs.setApplyEmbeddedStyles(color == Color.WHITE);
            subs.setStyle(new CaptionStyleCompat(color, Color.TRANSPARENT, Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
            // No iOS o tamanho é "altura do vídeo / n".
            if (size > 0) subs.setFractionalTextSize(1f / size);
        }

        String series = in.getStringExtra("upNextSeries");
        String next = upNextText == null ? "" : series == null || series.isEmpty() ? upNextText : series + " · " + upNextText;
        touch = new TouchControls(this, player, in.getStringExtra("title"), live, in.getIntExtra("idleMin", 0), next, new TouchControls.Host() {
            @Override public void close() { finishWith(false); }
            @Override public void next() { finishWith(true); }
            @Override public void upNextDismissed() { upDismissed = true; }
        });
        root.addView(touch, new FrameLayout.LayoutParams(-1, -1));
        touch.show();

        Window w = getWindow();
        WindowCompat.setDecorFitsSystemWindows(w, false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(w, root);
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
    }

    /** "Carregando…" e avisos no centro; null esconde. No toque, carregar é o anel em volta do play. */
    private void status(String s) {
        boolean ring = touch != null && LOADING.equals(s);
        if (touch != null) touch.setLoading(s != null);
        if (s != null) spinner.setText(s);
        spinner.setVisibility(s == null || ring ? View.GONE : View.VISIBLE);
    }

    /** O título acompanha os controles; sem eles, só aparece enquanto o vídeo carrega (nunca por estar pausado). */
    private void updateTitle() {
        if (touch != null) return;
        boolean loading = player == null || (player.getPlayWhenReady() && !player.isPlaying());
        title.setVisibility(controls || loading ? View.VISIBLE : View.GONE);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    static DefaultHttpDataSource.Factory http(String ua, String host) {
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
            if (touch != null) {
                double left = dur - pos;
                // Voltou o vídeo para antes disso: o card some.
                upShown = !live && upNextText != null && !upDismissed && dur > 60 && left > 0.5 && left <= upNextSec;
                touch.setUpNext(upShown ? (int) Math.ceil(left) : -1);
            } else if (!live && upNextText != null && !upShown && !upDismissed && dur > 60 && dur - pos <= upNextSec && dur - pos > 0) {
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
                status(LOADING);
            } else if (st == Player.STATE_READY) {
                status(null);
                retries = 0;
            } else if (st == Player.STATE_ENDED) {
                if (live) { reconnect(); return; }
                ended = true;
                // No toque, com o card na tela o próximo episódio abre direto, como no iOS.
                finishWith(touch != null && upShown && !upDismissed);
            }
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            updateTitle();
        }

        @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
            if (touch != null) {
                touch.onPlayingChanged(play);
                return;
            }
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
                status("Conectando por DNS seguro…");
                new Thread(() -> {
                    Doh.Target t = Doh.follow(url, ua);
                    ui.post(() -> {
                        if (player == null) return;
                        if (t == null) { fail(e); return; }
                        http = http(ua, t.host);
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
        status("Reconectando…");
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

    /** Voltar: esconde o card do próximo episódio, depois os controles, e por fim fecha. No toque, fecha direto. */
    private void back() {
        if (touch != null) {
            if (!touch.closeMenu()) finishWith(false);
        } else if (upNext.getVisibility() == View.VISIBLE) {
            upDismissed = true;
            upNext.setVisibility(View.GONE);
        } else if (view.isControllerFullyVisible()) {
            view.hideController();
        } else {
            finishWith(false);
        }
    }

    void close() { ui.post(() -> finishWith(false)); }

    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        int k = ev.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK) {
            if (ev.getAction() == KeyEvent.ACTION_UP) back();
            return true;
        }
        if (touch != null) return super.dispatchKeyEvent(ev);
        if (upNext.getVisibility() == View.VISIBLE && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)) return super.dispatchKeyEvent(ev);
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

    private boolean stoppedPlaying;

    @Override
    protected void onStart() {
        super.onStart();
        // Canal ao vivo: volta para o que está passando agora, e não para onde tinha parado.
        if (touch != null && live && stoppedPlaying && player != null) {
            player.seekToDefaultPosition();
            player.prepare();
            player.setPlayWhenReady(true);
        }
        stoppedPlaying = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (touch != null) {
            // Celular/tablet: bloquear a tela ou trocar de app só pausa e guarda o ponto; a pessoa volta para o vídeo.
            if (isFinishing() || player == null) return;
            stoppedPlaying = player.getPlayWhenReady();
            player.setPlayWhenReady(false);
            Progress p = progress;
            if (!live && p != null) p.on(player.getCurrentPosition() / 1000.0, duration());
            return;
        }
        // Saiu do app (Home): fecha e devolve o ponto, como no iPad.
        if (!isFinishing()) finishWith(false);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (touch != null) touch.release();
        if (player != null) {
            player.removeListener(listener);
            player.release();
            player = null;
        }
        if (current == this) current = null;
        super.onDestroy();
    }
}
