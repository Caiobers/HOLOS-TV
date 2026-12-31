package com.lumen.play;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

import com.lumen.play.data.Db;
import com.lumen.play.data.Prefs;
import com.lumen.play.data.Epg;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Cards;
import com.lumen.play.design.SideLine;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.OnlineSubs;
import com.lumen.play.util.Playback;
import com.lumen.play.util.Images;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Player em tela cheia (Media3/ExoPlayer, decodificação por hardware).
 * Ao vivo: ↑/↓ ou CH+/CH- trocam de canal, ← abre o guia rápido de canais, OK mostra as informações.
 * Filmes/episódios: ←/→ voltam/avançam 10 s (segurar acelera), OK pausa, retoma de onde parou.
 * Menu (ou segurar OK) abre Áudio e Legendas. Os controles somem sozinhos após 3 s.
 */
public final class PlayerActivity extends Activity {
    public static final String EXTRA_MODE = "mode", EXTRA_CID = "cid", EXTRA_ID = "id",
            EXTRA_URL = "url", EXTRA_TITLE = "title", EXTRA_SUB = "sub", EXTRA_KEY = "skey",
            EXTRA_KIND = "kind", EXTRA_POSTER = "poster", EXTRA_RESUME = "resume", EXTRA_SERIES = "series",
            EXTRA_SERIES_TITLE = "series_title", EXTRA_START = "start_ms", EXTRA_CAST_KIND = "cast_kind", EXTRA_CAST_ID = "cast_id", EXTRA_USER = "user";
    private static final long HIDE_MS = 4000; // barra de progresso some em até 4 s
    private static final long PANEL_MS = 5000; // Áudio e legendas fecha sozinho se nada for escolhido

    public static Intent live(Context c, String cid, long itemId) {
        return new Intent(c, PlayerActivity.class).putExtra(EXTRA_MODE, "live").putExtra(EXTRA_CID, cid).putExtra(EXTRA_ID, itemId);
    }

    public static Intent vod(Context c, Media m) {
        return new Intent(c, PlayerActivity.class).putExtra(EXTRA_MODE, "vod").putExtra(EXTRA_URL, m.url)
                .putExtra(EXTRA_TITLE, m.title).putExtra(EXTRA_SUB, m.subtitle).putExtra(EXTRA_KEY, m.skey)
                .putExtra(EXTRA_KIND, m.dbKind == null ? Db.VOD : m.dbKind).putExtra(EXTRA_POSTER, m.poster)
                .putExtra(EXTRA_SERIES, m.parent).putExtra(EXTRA_SERIES_TITLE, m.parent == null ? null : m.title);
    }

    private ExoPlayer player;
    private DefaultHttpDataSource.Factory http;
    private MediaSession session;
    private SurfaceView surface;
    private FrameLayout videoBox;
    private TextView subs;
    private android.widget.ImageView subsImg;
    // sobreposições
    private LinearLayout infoBar, panel;
    private ImageView infoLogo;
    private TextView infoNum, infoTitle, infoSub, infoTime, liveTag, timeLeft, timeRight, spinner;
    private Cards.Bar seekBar;
    private FrameLayout guide;
    private ListView guideList;
    private final List<Media> channels = new ArrayList<>();
    // estado
    private boolean liveMode;
    private int index;
    private Media current;
    private String vodKind, vodPoster;
    private boolean triedHls;
    private int retries;
    private long seekAccel;
    private float videoRatio = 16f / 9f;
    private TextView keysHint;

    /** Só um player por vez (RAM): um novo fecha o que estiver no miniplayer. */
    private static PlayerActivity live;
    private boolean wasPip;

    /** Celular/tablet: mesma interface da TV, com a escala ajustada à tela (na TV não muda nada). */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(com.lumen.play.util.Device.scaled(base));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (live != null && live != this) live.finish();
        live = this;
        Theme.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        load(getIntent());
    }

    /** Transmissão do iPad (ou um novo play) com o player já aberto: troca o que está tocando. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        saveProgress(false);
        hidePanel();
        hideGuide();
        channels.clear();
        guideAdapter.notifyDataSetChanged();
        current = null;
        nextEp = null;
        nextOffered = false;
        load(i);
        if (!liveMode && started) begin();
    }

    /** Posição pedida pelo iPad (ms; -1 = nenhuma): toca dali sem perguntar "Retomar?". */
    private long castStartMs = -1;
    private String castKind, castId;
    /** De quem é o que está tocando: quem abriu na TV ou quem mandou do celular ("" = ninguém daqui: não guarda o ponto). */
    private String owner;
    private boolean started;

    private void load(Intent i) {
        castStartMs = i.getLongExtra(EXTRA_START, -1);
        castKind = i.getStringExtra(EXTRA_CAST_KIND);
        owner = i.getStringExtra(EXTRA_USER);
        if (owner == null) owner = com.lumen.play.data.Users.active(this);
        castId = i.getStringExtra(EXTRA_CAST_ID);
        resumeAsked = castStartMs >= 0;
        liveMode = "live".equals(i.getStringExtra(EXTRA_MODE));
        if (liveMode) {
            String cid = i.getStringExtra(EXTRA_CID);
            long id = i.getLongExtra(EXTRA_ID, -1);
            Bg.run(() -> {
                List<Media> l = new ArrayList<>();
                try (android.database.Cursor cu = Db.get(this).liveItems(cid)) {
                    while (cu.moveToNext()) {
                        Media cm = Db.media(cu);
                        cm.nowTitle = cu.getString(Db.C_NOW);
                        l.add(cm);
                    }
                }
                Bg.ui(() -> {
                    channels.addAll(l);
                    index = 0;
                    for (int k = 0; k < channels.size(); k++) if (channels.get(k).id == id) index = k;
                    if (channels.isEmpty()) {
                        finish();
                        return;
                    }
                    guideAdapter.notifyDataSetChanged();
                    playIndex(index);
                });
            });
        } else {
            Media m = new Media(Media.MOVIE, 0, nz(i.getStringExtra(EXTRA_TITLE)));
            m.url = i.getStringExtra(EXTRA_URL);
            m.subtitle = i.getStringExtra(EXTRA_SUB);
            m.skey = i.getStringExtra(EXTRA_KEY);
            vodKind = i.getStringExtra(EXTRA_KIND);
            vodPoster = i.getStringExtra(EXTRA_POSTER);
            current = m;
            seriesSid = i.getStringExtra(EXTRA_SERIES);
            seriesTitle = i.getStringExtra(EXTRA_SERIES_TITLE);
            if (Db.EPISODE.equals(vodKind)) loadNextEpisode();
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    // ---------- interface ----------

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        videoBox = new FrameLayout(this) {
            @Override
            protected void onMeasure(int w, int h) {
                // Encaixa o vídeo na tela mantendo a proporção (barras pretas quando preciso).
                int W = MeasureSpec.getSize(w), H = MeasureSpec.getSize(h);
                int vw = W, vh = Math.round(W / videoRatio);
                if (vh > H) {
                    vh = H;
                    vw = Math.round(H * videoRatio);
                }
                super.onMeasure(MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(vh, MeasureSpec.EXACTLY));
            }
        };
        surface = new SurfaceView(this);
        videoBox.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        root.addView(videoBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        subs = Theme.text(this, "", Theme.T_TITLE, Theme.TEXT, Theme.SEMI);
        subs.setSingleLine(false);
        subs.setGravity(Gravity.CENTER);
        applySubStyle();
        subs.setPadding(Theme.dp(10), Theme.dp(4), Theme.dp(10), Theme.dp(4));
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sl.bottomMargin = Theme.dp(44);
        root.addView(subs, sl);
        // Legendas em imagem (PGS de Blu-ray, DVB da TV): desenhadas por cima do vídeo.
        subsImg = new android.widget.ImageView(this);
        subsImg.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        subsImg.setVisibility(View.GONE);
        videoBox.addView(subsImg, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));

        spinner = Theme.text(this, "Carregando…", Theme.T_BODY, Theme.TEXT, Theme.MED);
        spinner.setPadding(Theme.dp(20), Theme.dp(12), Theme.dp(20), Theme.dp(12));
        spinner.setBackground(Theme.glass(0xB316161B, Theme.RIM, Theme.R_PILL));
        root.addView(spinner, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Barra inferior de vidro: logo/título/programa + progresso.
        View scrim = new View(this);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[] {0xCC000000, 0x00000000}));
        infoBar = new LinearLayout(this);
        infoBar.setOrientation(LinearLayout.VERTICAL);
        infoBar.setPadding(Theme.dp(Theme.EDGE), Theme.dp(60), Theme.dp(Theme.EDGE), Theme.dp(36));
        infoBar.setBackground(scrim.getBackground());
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout lb = new FrameLayout(this);
        lb.setBackground(Theme.glass(0x33FFFFFF, Theme.RIM, 12));
        infoLogo = new ImageView(this);
        infoLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(-1, -1);
        il.setMargins(Theme.dp(8), Theme.dp(6), Theme.dp(8), Theme.dp(6));
        lb.addView(infoLogo, il);
        top.addView(lb, new LinearLayout.LayoutParams(Theme.dp(96), Theme.dp(58)));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        liveTag = Theme.text(this, "AO VIVO", Theme.T_MICRO, Theme.TEXT, Theme.BOLD);
        liveTag.setLetterSpacing(0.08f);
        liveTag.setPadding(Theme.dp(7), Theme.dp(3), Theme.dp(7), Theme.dp(3));
        liveTag.setBackground(Theme.round(Theme.LIVE, 5));
        r1.addView(liveTag);
        infoNum = Theme.text(this, "", Theme.T_CAPTION, Theme.TEXT2, Theme.SEMI);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.leftMargin = Theme.dp(10);
        r1.addView(infoNum, nl);
        tx.addView(r1);
        infoTitle = Theme.text(this, "", Theme.T_LARGE, Theme.TEXT, Theme.BOLD);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Theme.dp(6);
        tx.addView(infoTitle, tl);
        infoSub = Theme.text(this, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(-2, -2);
        ul.topMargin = Theme.dp(4);
        tx.addView(infoSub, ul);
        LinearLayout.LayoutParams txl = new LinearLayout.LayoutParams(0, -2, 1f);
        txl.leftMargin = Theme.dp(18);
        top.addView(tx, txl);
        infoTime = Theme.text(this, "", Theme.T_HEADLINE, Theme.TEXT, Theme.SEMI);
        infoTime.setVisibility(View.GONE); // sem relógio no player
        infoBar.addView(top);
        LinearLayout prog = new LinearLayout(this);
        prog.setOrientation(LinearLayout.HORIZONTAL);
        prog.setGravity(Gravity.CENTER_VERTICAL);
        timeLeft = Theme.text(this, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        prog.addView(timeLeft);
        seekBar = (Cards.Bar) Cards.progress(this, 0, 4);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(0, Theme.dp(4), 1f);
        pl.leftMargin = Theme.dp(14);
        pl.rightMargin = Theme.dp(14);
        prog.addView(seekBar, pl);
        timeRight = Theme.text(this, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        prog.addView(timeRight);
        LinearLayout.LayoutParams prl = new LinearLayout.LayoutParams(-1, -2);
        prl.topMargin = Theme.dp(20);
        infoBar.addView(prog, prl);
        keysHint = Theme.text(this, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(-2, -2);
        kl.topMargin = Theme.dp(14);
        infoBar.addView(keysHint, kl);
        root.addView(infoBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // Guia rápido de canais (gaveta à esquerda, sem sair do vídeo).
        guide = new FrameLayout(this);
        guide.setBackground(Theme.glass(0xE6141418, 0x24FFFFFF, Theme.R_PANEL));
        guide.setPadding(Theme.dp(10), Theme.dp(16), Theme.dp(10), Theme.dp(16));
        guideList = new ListView(this);
        guideList.setDivider(null);
        guideList.setDividerHeight(Theme.dp(4));
        guideList.setVerticalScrollBarEnabled(false);
        guideList.setSelector(Theme.glass(0x33FFFFFF, 0x99FFFFFF, 12));
        guideList.setCacheColorHint(0);
        guideList.setAdapter(guideAdapter);
        guide.addView(guideList, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams gl = new FrameLayout.LayoutParams(Theme.dp(360), -1, Gravity.START);
        gl.setMargins(Theme.dp(24), Theme.dp(24), 0, Theme.dp(24));
        guide.setVisibility(View.GONE);
        root.addView(guide, gl);
        guideList.setOnItemClickListener((p, v, pos, id) -> {
            guideList.removeCallbacks(guideZap);
            hideGuide();
            if (pos != index) playIndex(pos);
        });
        // Assistir enquanto navega: o canal sob o seletor entra quase na hora, com a lista aberta.
        guideList.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                guideList.removeCallbacks(guideZap);
                if (guide.getVisibility() != View.VISIBLE || pos == index) return;
                guidePos = pos;
                guideList.postDelayed(guideZap, 350);
            }

            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });

        // Próximo episódio (contagem), no canto de baixo à direita.
        nextCard = Theme.text(this, "", Theme.T_BODY, Theme.TEXT, Theme.SEMI);
        nextCard.setSingleLine(false);
        nextCard.setLineSpacing(Theme.dp(4), 1f);
        nextCard.setPadding(Theme.dp(22), Theme.dp(16), Theme.dp(22), Theme.dp(16));
        nextCard.setBackground(Theme.glass(0xE6141418, 0x33FFFFFF, Theme.R_CARD));
        nextCard.setVisibility(View.GONE);
        FrameLayout.LayoutParams ncl = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM);
        ncl.setMargins(0, 0, Theme.dp(48), Theme.dp(48));
        root.addView(nextCard, ncl);
        // "Tem alguém assistindo?" (vídeo pausado por muito tempo).
        idleBox = new LinearLayout(this);
        idleBox.setOrientation(LinearLayout.VERTICAL);
        idleBox.setGravity(Gravity.CENTER_HORIZONTAL);
        idleBox.setPadding(Theme.dp(40), Theme.dp(30), Theme.dp(40), Theme.dp(30));
        idleBox.setBackground(Theme.glass(0xF0141418, 0x33FFFFFF, Theme.R_PANEL));
        idleBox.addView(Theme.text(this, "Tem alguém assistindo?", Theme.T_LARGE - 6, Theme.TEXT, Theme.BOLD));
        idleText = Theme.text(this, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        idleText.setSingleLine(false);
        idleText.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams itl = new LinearLayout.LayoutParams(-2, -2);
        itl.topMargin = Theme.dp(12);
        idleBox.addView(idleText, itl);
        idleBox.setVisibility(View.GONE);
        root.addView(idleBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Painel de Áudio e Legendas (popover à direita).
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Theme.dp(20), Theme.dp(20), Theme.dp(20), Theme.dp(20));
        panel.setBackground(Theme.glass(0xE6141418, 0x24FFFFFF, Theme.R_PANEL));
        panel.setVisibility(View.GONE);
        // Dentro de uma rolagem: com legendas online e sincronia, o painel pode passar da altura da tela.
        android.widget.ScrollView panelScroll = new android.widget.ScrollView(this);
        panelScroll.setVerticalScrollBarEnabled(false);
        panelScroll.setClipToPadding(false);
        panelScroll.setPadding(0, Theme.dp(24), 0, Theme.dp(24));
        panelScroll.addView(panel, new FrameLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams pnl = new FrameLayout.LayoutParams(Theme.dp(360), -2, Gravity.END | Gravity.CENTER_VERTICAL);
        pnl.rightMargin = Theme.dp(32);
        root.addView(panelScroll, pnl);

        if (com.lumen.play.util.Device.isMobile(this)) {
            sides = new SideLine[]{new SideLine(false, this, this::hideInfo), new SideLine(true, this, this::hideInfo)};
            for (int i = 0; i < 2; i++) {
                FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(Theme.dp(48), Theme.dp(330), (i == 0 ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL);
                ll.leftMargin = ll.rightMargin = Theme.dp(68);
                root.addView(sides[i], ll);
            }
        }

        setContentView(root);
        infoBar.setAlpha(0f);
    }

    // ---------- guia ----------

    private final BaseAdapter guideAdapter = new BaseAdapter() {
        @Override public int getCount() { return channels.size(); }
        @Override public Object getItem(int p) { return channels.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            if (v == null) {
                LinearLayout row = new LinearLayout(PlayerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Theme.dp(10), Theme.dp(8), Theme.dp(12), Theme.dp(8));
                TextView n = Theme.text(PlayerActivity.this, "", Theme.T_CAPTION, Theme.TEXT3, Theme.SEMI);
                n.setGravity(Gravity.END);
                row.addView(n, new LinearLayout.LayoutParams(Theme.dp(34), -2));
                ImageView lg = new ImageView(PlayerActivity.this);
                lg.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(Theme.dp(52), Theme.dp(32));
                ll.leftMargin = Theme.dp(10);
                row.addView(lg, ll);
                LinearLayout col = new LinearLayout(PlayerActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView t = Theme.text(PlayerActivity.this, "", Theme.T_BODY, Theme.TEXT, Theme.SEMI);
                col.addView(t);
                TextView w = Theme.text(PlayerActivity.this, "", Theme.T_MICRO + 0.5f, Theme.TEXT3, Theme.MED);
                col.addView(w);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
                tl.leftMargin = Theme.dp(12);
                row.addView(col, tl);
                row.setTag(new View[] {n, lg, t, w});
                v = row;
            }
            View[] h = (View[]) v.getTag();
            Media m = channels.get(pos);
            ((TextView) h[0]).setText(m.number > 0 ? String.valueOf(m.number) : "");
            Images.load((ImageView) h[1], m.poster, Theme.dp(52), Theme.dp(32));
            ((TextView) h[2]).setText(m.title);
            ((TextView) h[2]).setTextColor(pos == index ? Theme.CURRENT : Theme.TEXT);
            ((TextView) h[3]).setText(m.nowTitle == null ? "" : m.nowTitle);
            h[3].setVisibility(m.nowTitle == null ? View.GONE : View.VISIBLE);
            return v;
        }
    };

    private void showGuide() {
        if (!liveMode || channels.isEmpty()) return;
        hidePanel();
        guide.setVisibility(View.VISIBLE);
        guide.setAlpha(0f);
        guide.setTranslationX(-Theme.dp(40));
        guide.animate().alpha(1f).translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        guideAdapter.notifyDataSetChanged();
        guideList.setSelection(index);
        guideList.requestFocus();
        hideInfo();
    }

    private void hideGuide() {
        if (guide.getVisibility() != View.VISIBLE) return;
        guide.animate().alpha(0f).translationX(-Theme.dp(40)).setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT)
                .withEndAction(() -> guide.setVisibility(View.GONE)).start();
    }

    // ---------- player ----------

    private void ensurePlayer() {
        if (player != null) return;
        http = Playback.http(this);
        // Buffer enxuto para TV com pouca RAM: 12–30 s, começa a tocar com 1,5 s.
        player = Playback.create(this, false);
        // Idiomas de Ajustes → Idioma (padrão: português). Legenda só liga sozinha se a pessoa pediu.
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage(Prefs.audioLangCode(this))
                .setPreferredTextLanguage(Prefs.subLangCode(this))
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !Prefs.subsAuto(this)).build());
        player.setVideoSurfaceView(surface);
        player.addListener(listener);
        session = new MediaSession(this, "HolosTV");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (player != null) player.play(); }
            @Override public void onPause() { if (player != null) player.pause(); }
            @Override public void onSkipToNext() { if (liveMode) zap(1); }
            @Override public void onSkipToPrevious() { if (liveMode) zap(-1); }
        });
        session.setActive(true);
    }

    /** Já tentou o DNS seguro para o vídeo atual (uma vez por vídeo). */
    private boolean dohTried;

    private MediaSource source(String url, boolean hls) { return Playback.source(http, url, hls); }

    private static boolean looksHls(String url) { return Playback.looksHls(url); }

    private void start(Media m, long posMs) {
        ensurePlayer();
        current = m;
        dohTried = false;
        triedHls = looksHls(m.url);
        player.setMediaSource(source(m.url, triedHls), posMs);
        player.prepare();
        player.setPlayWhenReady(true);
        spinner.setVisibility(View.VISIBLE);
        subs.setText("");
        showBitmapCue(null);
        updateSession();
        restoreOnline();
    }

    private void playIndex(int i) {
        if (channels.isEmpty()) return;
        int target = (i % channels.size() + channels.size()) % channels.size();
        if (current != null && target != index) prevIndex = index;
        index = target;
        Media m = channels.get(index);
        retries = 0;
        start(m, C.TIME_UNSET);
        bindInfo(m);
        showInfo();
        loadEpg(m);
        // "Vistos recentemente" da TV ao Vivo (e "Limpar histórico · Canais" em Ajustes).
        if (m.skey != null) Bg.run(com.lumen.play.data.Users.as(owner, () -> Db.get(this).saveHistory(m.skey, Db.LIVE, m.title, null, m.poster, m.url, 0, 0)));
    }

    private void zap(int dir) { playIndex(index + dir); }

    private int guidePos = -1;
    private final Runnable guideZap = () -> {
        if (guide.getVisibility() != View.VISIBLE || guidePos < 0 || guidePos == index) return;
        playIndex(guidePos);
        hideInfo(); // a lista já mostra o nome; a barra de baixo fica para quando fechar
        guideAdapter.notifyDataSetChanged();
    };

    private void bindInfo(Media m) {
        keysHint.setText(liveMode ? "OK  Favoritar, áudio e legendas      ↑ ↓  Trocar canal      ←  Lista      →  Canal anterior"
                : vodHint());
        liveTag.setVisibility(liveMode ? View.VISIBLE : View.GONE);
        infoNum.setText(liveMode && m.number > 0 ? "Canal " + m.number : "");
        infoTitle.setText(m.title);
        infoSub.setText(m.subtitle == null ? "" : m.subtitle);
        String logo = liveMode ? m.poster : null; // filmes/episódios: só o título, sem a miniatura
        ((View) infoLogo.getParent()).setVisibility(logo == null ? View.GONE : View.VISIBLE);
        Images.load(infoLogo, logo, Theme.dp(80), Theme.dp(46));
        timeLeft.setText("");
        timeRight.setText("");
        seekBar.set(0);
    }

    private void loadEpg(Media m) {
        if (m.sid == null && m.epg == null) return;
        final long id = m.id;
        Bg.net(() -> {
            String[] e = null;
            try {
                e = Epg.nowNext(this, m);
            } catch (Exception ignored) {
                // sem EPG
            }
            final String[] fe = e;
            Bg.ui(() -> {
                if (current == null || current.id != id || fe == null || fe[0] == null) return;
                SimpleDateFormat f = new SimpleDateFormat("HH:mm", new Locale("pt", "BR"));
                String when = "";
                try {
                    long s = Long.parseLong(fe[2]), en = Long.parseLong(fe[3]);
                    when = f.format(new Date(s)) + " – " + f.format(new Date(en));
                    seekBar.set((System.currentTimeMillis() - s) / (float) Math.max(1, en - s));
                    timeLeft.setText(f.format(new Date(s)));
                    timeRight.setText(f.format(new Date(en)));
                } catch (Exception ignored) {
                    // sem horário
                }
                current.nowTitle = fe[0];
                infoSub.setText(fe[0] + (when.isEmpty() ? "" : "   " + when) + (fe[1] != null ? "   ·   A seguir: " + fe[1] : ""));
                updateSession();
            });
        });
    }

    private void updateSession() {
        if (session == null || current == null) return;
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, current.title);
        String sub = liveMode ? current.nowTitle : current.subtitle;
        if (sub != null) {
            md.putString(MediaMetadata.METADATA_KEY_ARTIST, sub);
            md.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub);
        }
        String art = liveMode ? current.poster : vodPoster;
        if (art != null) md.putString(MediaMetadata.METADATA_KEY_ART_URI, art);
        if (player != null && !liveMode && player.getDuration() > 0) md.putLong(MediaMetadata.METADATA_KEY_DURATION, player.getDuration());
        session.setMetadata(md.build());
        updateSessionState();
    }

    private void updateSessionState() {
        if (session == null || player == null) return;
        int st = player.isPlaying() ? PlaybackState.STATE_PLAYING
                : player.getPlaybackState() == Player.STATE_BUFFERING ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | (liveMode ? PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS : PlaybackState.ACTION_SEEK_TO))
                .setState(st, liveMode ? PlaybackState.PLAYBACK_POSITION_UNKNOWN : player.getCurrentPosition(), 1f)
                .build());
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            spinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
            if (state == Player.STATE_READY) {
                retries = 0;
                updateSession();
            }
            if (state == Player.STATE_ENDED && !liveMode) {
                saveProgress(true);
                if (nextEp != null && Prefs.autoNext(PlayerActivity.this)) {
                    if (!countingDown) startNextCountdown();
                } else if (!countingDown) {
                    finish();
                }
            }
        }

        @Override
        public void onPlayWhenReadyChanged(boolean play, int reason) {
            if (liveMode || isInPictureInPictureMode()) return;
            keysHint.setText(vodHint());
            // Ao pausar, os controles aparecem e ficam até a pessoa esconder; ao continuar, voltam a sumir sozinhos.
            if (!play || infoVisible()) showInfo();
        }

        @Override
        public void onIsPlayingChanged(boolean playing) {
            updateSessionState();
            if (!playing && !liveMode) saveProgress(false);
            armIdle();
        }

        @Override
        public void onVideoSizeChanged(VideoSize vs) {
            if (vs.width <= 0 || vs.height <= 0) return;
            videoRatio = vs.width * vs.pixelWidthHeightRatio / vs.height;
            videoBox.requestLayout();
        }

        @Override
        public void onCues(CueGroup group) {
            if (online != null) return; // legenda online na tela: ela mesma desenha
            StringBuilder sb = new StringBuilder();
            Cue bitmap = null;
            for (Cue cue : group.cues) {
                if (cue.bitmap != null && bitmap == null) bitmap = cue;
                if (cue.text == null) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(cue.text);
            }
            showSubText(sb);
            showBitmapCue(bitmap);
        }

        @Override
        public void onTracksChanged(Tracks tracks) {
            maybeAutoOnline(tracks);
        }

        @Override
        public void onPlayerError(PlaybackException e) {
            if (current == null) return;
            int code = e.errorCode;
            if (code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player.seekToDefaultPosition();
                player.prepare();
                return;
            }
            boolean parse = code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                    || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                    || code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED;
            if (parse && !triedHls) {
                // O servidor entregou HLS num link sem ".m3u8": tenta de novo como HLS.
                triedHls = true;
                player.setMediaSource(source(current.url, true), C.TIME_UNSET);
                player.prepare();
                return;
            }
            // Servidor do filme que o DNS da operadora não acha: tenta uma vez pelo DNS seguro.
            if (!dohTried && com.lumen.play.util.Doh.isDnsError(e)) {
                dohTried = true;
                final Media m = current;
                final boolean hls = triedHls;
                final long pos = liveMode ? C.TIME_UNSET : Math.max(0, player.getCurrentPosition());
                spinner.setText("Conectando por DNS seguro…");
                spinner.setVisibility(View.VISIBLE);
                final String ua = com.lumen.play.data.Store.ua(PlayerActivity.this);
                new Thread(() -> {
                    com.lumen.play.util.Doh.Target t = com.lumen.play.util.Doh.follow(m.url, ua);
                    runOnUiThread(() -> {
                        if (player == null || current != m) return;
                        if (t == null) {
                            spinner.setText(errorText(code));
                            showInfo();
                            return;
                        }
                        androidx.media3.datasource.DefaultHttpDataSource.Factory f = t.host == null ? http
                                : com.lumen.play.util.Playback.httpWithHost(PlayerActivity.this, t.host);
                        player.setMediaSource(com.lumen.play.util.Playback.source(f, t.url, hls), pos);
                        player.prepare();
                        player.setPlayWhenReady(true);
                    });
                }, "doh").start();
                return;
            }
            if (liveMode && retries < 3) {
                retries++;
                spinner.setText("Reconectando…");
                spinner.setVisibility(View.VISIBLE);
                spinner.postDelayed(() -> {
                    if (player == null) return;
                    player.setMediaSource(source(current.url, triedHls), C.TIME_UNSET);
                    player.prepare();
                }, 1500L * retries);
                return;
            }
            spinner.setText(errorText(code));
            spinner.setVisibility(View.VISIBLE);
            showInfo();
        }
    };

    private static String errorText(int code) {
        if (code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return "O servidor recusou este conteúdo (limite de telas ou canal fora do ar).";
        if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return "Sem conexão com o servidor.";
        if (code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) return "A TV não decodifica este formato de vídeo.";
        return "Não foi possível reproduzir (erro " + code + ").";
    }

    // ---------- Áudio e Legendas ----------

    private boolean choosingResume, resumeAsked;

    // ---------- próximo episódio ----------

    private String seriesSid, seriesTitle;
    private Media nextEp;
    private boolean countingDown, nextOffered;
    private int countdown;
    private TextView nextCard;

    /** Acha o episódio seguinte (mesma série, na ordem) em segundo plano. */
    private void loadNextEpisode() {
        final String key = current == null ? null : current.skey;
        if (key == null) return;
        Bg.net(() -> {
            String sid = seriesSid != null ? seriesSid : Db.get(this).seriesOf(key);
            if (sid == null) return;
            Media s = new Media(Media.SERIES, 0, seriesTitle == null ? "" : seriesTitle);
            s.sid = sid;
            List<Media> eps;
            try {
                eps = Sync.seriesInfo(this, s);
            } catch (Exception ex) {
                return;
            }
            Media next = null;
            for (int k = 0; k < eps.size() - 1; k++) if (key.equals(eps.get(k).skey)) next = eps.get(k + 1);
            final Media fn = next;
            final String st = s.title.isEmpty() ? null : s.title;
            Bg.ui(() -> {
                if (current == null || !key.equals(current.skey)) return; // já trocou de vídeo
                nextEp = fn;
                if (fn != null) {
                    fn.parent = sid;
                    fn.seriesTitle = st != null ? st : current.title;
                }
            });
        });
    }

    private void startNextCountdown() {
        if (nextEp == null) return;
        countingDown = true;
        countdown = 10;
        hidePanel();
        nextCard.setVisibility(View.VISIBLE);
        nextCard.setAlpha(0f);
        nextCard.animate().alpha(1f).setDuration(Theme.DUR).start();
        nextCard.removeCallbacks(countTick);
        countTick.run();
    }

    private final Runnable countTick = new Runnable() {
        @Override
        public void run() {
            if (!countingDown) return;
            if (countdown <= 0) {
                playNextEpisode();
                return;
            }
            nextCard.setText("Próximo episódio em " + countdown + " s\n" + (nextEp.subtitle == null ? "" : nextEp.subtitle + "  ")
                    + nextEp.title + "\nOK  Assistir agora      Voltar  Cancelar");
            countdown--;
            nextCard.postDelayed(this, 1000);
        }
    };

    private void cancelNextCountdown() {
        countingDown = false;
        nextCard.removeCallbacks(countTick);
        nextCard.setVisibility(View.GONE);
        if (player != null && player.getPlaybackState() == Player.STATE_ENDED) finish();
    }

    private void playNextEpisode() {
        if (nextEp == null) return;
        countingDown = false;
        nextCard.removeCallbacks(countTick);
        nextCard.setVisibility(View.GONE);
        saveProgress(true);
        Media e = nextEp;
        Media m = new Media(Media.EPISODE, e.id, e.seriesTitle == null ? current.title : e.seriesTitle);
        m.skey = e.skey;
        m.url = e.url;
        m.subtitle = (e.subtitle == null ? "" : e.subtitle + "  ") + e.title;
        if (e.poster != null) vodPoster = e.poster;
        current = m;
        nextEp = null;
        nextOffered = false;
        resumeAsked = true;
        long resume = resumeOf(m.skey);
        start(m, resume > 0 ? resume : 0);
        bindInfo(m);
        showInfo();
        loadNextEpisode();
    }

    // ---------- canal anterior ----------

    private int prevIndex = -1;

    private void previousChannel() {
        if (prevIndex < 0 || prevIndex >= channels.size() || prevIndex == index) {
            showInfo();
            return;
        }
        playIndex(prevIndex);
    }

    // ---------- tem alguém assistindo? ----------

    private boolean idleAsking;
    private int swallowUp = -1;
    private LinearLayout idleBox;
    private TextView idleText;
    private int idleLeft;

    private final Runnable idleCheck = () -> {
        if (player == null || player.isPlaying() || isInPictureInPictureMode()) return;
        askIdle();
    };

    /** Recomeça a contagem: só conta com o vídeo pausado/parado. */
    private void armIdle() {
        if (idleBox == null) return;
        idleBox.removeCallbacks(idleCheck);
        int min = Prefs.idleMinutes(this);
        if (min <= 0 || idleAsking) return;
        if (player == null || !player.isPlaying()) idleBox.postDelayed(idleCheck, min * 60_000L);
    }

    private void askIdle() {
        idleAsking = true;
        hidePanel();
        hideInfo();
        idleLeft = 300;
        idleBox.setVisibility(View.VISIBLE);
        idleBox.setAlpha(0f);
        idleBox.animate().alpha(1f).setDuration(Theme.DUR).start();
        idleTick.run();
    }

    private final Runnable idleTick = new Runnable() {
        @Override
        public void run() {
            if (!idleAsking) return;
            if (idleLeft <= 0) {
                goToRest();
                return;
            }
            // Algarismos de largura igual: a janela não cresce nem encolhe a cada segundo.
            idleText.setText(Theme.evenDigits(String.format(Locale.ROOT, "A TV entra em repouso em %d:%02d se ninguém responder.\nAperte qualquer botão para continuar.",
                    idleLeft / 60, idleLeft % 60)));
            idleLeft--;
            idleBox.postDelayed(this, 1000);
        }
    };

    private void dismissIdle() {
        idleAsking = false;
        idleBox.removeCallbacks(idleTick);
        idleBox.setVisibility(View.GONE);
        armIdle();
    }

    /**
     * Ninguém respondeu: para o vídeo, salva onde parou e deixa a TV dormir. Um app comum não pode desligar a
     * tela sozinho, então solta a trava de tela ligada, escurece e sai para a tela inicial; o próprio descanso
     * da TV (protetor de tela / desligamento automático) assume a partir daí.
     */
    private void goToRest() {
        idleAsking = false;
        idleBox.removeCallbacks(idleTick);
        saveProgress(false);
        if (player != null) player.pause();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 0f;
        getWindow().setAttributes(lp);
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    /** "Retomar 1:02:15" ou "Assistir do começo", no mesmo painel de vidro, antes de o vídeo começar. */
    private void askResume(long resume) {
        choosingResume = true;
        spinner.setVisibility(View.GONE);
        panel.removeAllViews();
        panel.addView(Theme.eyebrow(this, "Continuar assistindo"));
        TextView t = Theme.text(this, current.title, Theme.T_HEADLINE, Theme.TEXT, Theme.BOLD);
        t.setSingleLine(false);
        t.setMaxLines(2);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Theme.dp(6);
        tl.bottomMargin = Theme.dp(10);
        panel.addView(t, tl);
        View first = option("Retomar " + clock(resume), false, () -> {
            choosingResume = false;
            start(current, resume);
            showInfo();
        });
        option("Assistir do começo", false, () -> {
            choosingResume = false;
            start(current, 0);
            showInfo();
        });
        panel.setVisibility(View.VISIBLE);
        panel.setAlpha(0f);
        panel.setTranslationX(Theme.dp(30));
        panel.animate().alpha(1f).translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        first.requestFocus();
    }

    private void showPanel() {
        if (player == null || choosingResume) return;
        hideGuide();
        panel.removeAllViews();
        View favOpt = null;
        if (liveMode && current != null && current.skey != null) {
            // Favoritar o canal sem sair do player.
            panel.addView(Theme.eyebrow(this, "Canal"));
            final Media ch = current;
            boolean fav = Db.get(this).isFav(ch.skey);
            favOpt = option(fav ? "★  Nos favoritos (tirar)" : "☆  Favoritar canal", false, () -> Bg.run(() -> {
                boolean on = Db.get(this).toggleFav(ch.skey, Db.LIVE);
                Bg.ui(() -> android.widget.Toast.makeText(this, on ? "★  " + ch.title + " nos favoritos"
                        : ch.title + " saiu dos favoritos", android.widget.Toast.LENGTH_SHORT).show());
            }));
            TextView at = Theme.eyebrow(this, "Áudio");
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
            al.topMargin = Theme.dp(18);
            panel.addView(at, al);
        } else {
            panel.addView(Theme.eyebrow(this, "Áudio"));
        }
        boolean anyAudio = false, anyText = false, textOn = false;
        Tracks tracks = player.getCurrentTracks();
        View firstBtn = null;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                anyAudio = true;
                View b = option(label(g.getTrackFormat(i), true), g.isTrackSelected(i), selectTrack(g, i, C.TRACK_TYPE_AUDIO));
                if (firstBtn == null || g.isTrackSelected(i)) firstBtn = b;
            }
        }
        if (!anyAudio) panel.addView(note("Só uma faixa de áudio"));
        TextView st = Theme.eyebrow(this, "Legendas");
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = Theme.dp(18);
        panel.addView(st, sl);
        boolean textDisabled = online != null || player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                anyText = true;
                if (g.isTrackSelected(i) && !textDisabled) textOn = true;
                option(label(g.getTrackFormat(i), false), g.isTrackSelected(i) && !textDisabled, selectTrack(g, i, C.TRACK_TYPE_TEXT));
            }
        }
        boolean vod = !liveMode && current != null;
        if (online != null) {
            option("Online · " + onlineLabel, true, () -> {});
        }
        if (anyText || online != null) {
            option("Desligadas", !textOn && online == null, () -> {
                clearOnline(true);
                player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                        .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
            });
        } else {
            panel.addView(note(vod ? "Nenhuma legenda dentro do vídeo" : "Sem legendas neste conteúdo"));
        }
        if (vod) {
            if (OnlineSubs.ready(this)) {
                optionKeep(online != null ? "Trocar legenda online…" : "Buscar legenda online…", this::showOnlinePanel);
            } else {
                panel.addView(note("Legenda online: coloque a chave do OpenSubtitles em Ajustes › Exibição"));
            }
        }
        if (online != null) {
            TextView sy = Theme.eyebrow(this, "Sincronia da legenda");
            LinearLayout.LayoutParams syl = new LinearLayout.LayoutParams(-2, -2);
            syl.topMargin = Theme.dp(18);
            panel.addView(sy, syl);
            syncLabel = note(syncText());
            syncLabel.setSingleLine(false); // a dica explica qual botão usar: não pode aparecer cortada
            panel.addView(syncLabel);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.topMargin = Theme.dp(10);
            panel.addView(row, rl);
            syncButton(row, "Adiantar 0,5 s", -500);
            syncButton(row, "Atrasar 0,5 s", 500);
            if (firstBtn == null) firstBtn = row.getChildAt(0);
            // Fora da fileira: no meio dela, era onde o foco caía ao descer, e o OK não mudava nada.
            optionKeep("Voltar ao tempo original", () -> setSync(0));
        }
        if (pipSupported()) {
            TextView pt = Theme.eyebrow(this, "Tela");
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
            pl.topMargin = Theme.dp(18);
            panel.addView(pt, pl);
            option("Miniplayer (PiP)", false, this::enterPip);
        }
        panel.setVisibility(View.VISIBLE);
        panel.setAlpha(0f);
        panel.setTranslationX(Theme.dp(30));
        panel.animate().alpha(1f).translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        armPanelTimer();
        if (favOpt != null) favOpt.requestFocus();
        else if (firstBtn != null) firstBtn.requestFocus();
        else if (panel.getChildCount() > 0) panel.getChildAt(panel.getChildCount() - 1).requestFocus();
    }

    private Runnable selectTrack(Tracks.Group g, int i, int type) {
        return () -> {
            if (type == C.TRACK_TYPE_TEXT) clearOnline(true);
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i))
                    .build());
        };
    }

    // ---------- legenda online (OpenSubtitles) ----------

    /** Falas da legenda online em uso (null = nenhuma) e o ajuste de sincronia (ms; positivo = atrasar). */
    private List<OnlineSubs.Line> online;
    private OnlineSubs.Pick onlinePick;
    private String onlineLabel, onlineKey;
    private TextView syncLabel;
    private boolean autoTried;
    private int onlineGen;

    private final Runnable onlineTick = new Runnable() {
        @Override
        public void run() {
            if (online == null || player == null) return;
            String t = OnlineSubs.at(online, player.getCurrentPosition() - onlinePick.offsetMs);
            CharSequence now = subs.getText();
            if (t == null ? now.length() > 0 : !t.contentEquals(now)) showSubText(t == null ? "" : t);
            subs.postDelayed(this, 100);
        }
    };

    private void showSubText(CharSequence t) {
        subs.setText(t);
        subs.setBackground(t.length() > 0 && Prefs.subBg(this) == 1 ? Theme.round(0xB3000000, 8) : null);
    }

    /** Legenda em imagem: posição e largura vêm do próprio quadro (frações da área do vídeo). */
    private void showBitmapCue(Cue cue) {
        if (subsImg == null) return;
        if (cue == null || cue.bitmap == null) {
            subsImg.setImageDrawable(null);
            subsImg.setVisibility(View.GONE);
            return;
        }
        int W = videoBox.getWidth(), H = videoBox.getHeight();
        if (W <= 0 || H <= 0) return;
        float size = cue.size == Cue.DIMEN_UNSET ? 0.8f : cue.size;
        int w = Math.round(W * size);
        int h = cue.bitmapHeight == Cue.DIMEN_UNSET ? Math.round(w * cue.bitmap.getHeight() / (float) Math.max(1, cue.bitmap.getWidth()))
                : Math.round(H * cue.bitmapHeight);
        float px = cue.position == Cue.DIMEN_UNSET ? 0.5f : cue.position;
        float ln = cue.line == Cue.DIMEN_UNSET ? 0.9f : cue.line;
        int x = Math.round(W * px - (cue.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE ? w / 2f : cue.positionAnchor == Cue.ANCHOR_TYPE_END ? w : 0));
        int y = Math.round(H * ln - (cue.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE ? h / 2f : cue.lineAnchor == Cue.ANCHOR_TYPE_END ? h : 0));
        FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) subsImg.getLayoutParams();
        l.width = w;
        l.height = h;
        l.leftMargin = Math.max(0, x);
        l.topMargin = Math.max(0, y);
        subsImg.setLayoutParams(l);
        subsImg.setImageBitmap(cue.bitmap);
        subsImg.setVisibility(View.VISIBLE);
    }

    /** Ao abrir um título: volta a legenda online escolhida antes para ele (do arquivo guardado, sem gastar download). */
    private void restoreOnline() {
        if (liveMode || current == null) return;
        if (current.skey != null && current.skey.equals(onlineKey) && online != null) return;
        clearOnline(false);
        autoTried = false;
        OnlineSubs.Pick k = OnlineSubs.pick(this, current.skey);
        if (k != null) loadOnline(k, current.skey, false);
    }

    /** Sem legenda dentro do vídeo e com "Buscar sozinha" ligado: baixa a melhor (português primeiro). */
    private void maybeAutoOnline(Tracks tracks) {
        if (autoTried || liveMode || current == null || online != null || tracks.getGroups().isEmpty()) return;
        if (!OnlineSubs.ready(this) || !OnlineSubs.auto(this)) return;
        if (OnlineSubs.pick(this, current.skey) != null) return;
        boolean hasVideo = false;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() == C.TRACK_TYPE_VIDEO) hasVideo = true;
            if (g.getType() == C.TRACK_TYPE_TEXT && g.length > 0) return; // já tem legenda no vídeo
        }
        if (!hasVideo) return;
        autoTried = true;
        final String key = current.skey;
        final OnlineSubs.Query q = OnlineSubs.query(current.title, current.subtitle, Db.EPISODE.equals(vodKind) || seriesSid != null);
        final int gen = ++onlineGen;
        Bg.net(() -> {
            try {
                List<OnlineSubs.Result> r = OnlineSubs.search(this, q);
                if (r.isEmpty() || r.get(0).machine) return;
                OnlineSubs.Result best = r.get(0);
                OnlineSubs.download(this, best.fileId);
                OnlineSubs.Pick k = new OnlineSubs.Pick();
                k.fileId = best.fileId;
                k.label = OnlineSubs.langName(best.lang);
                Bg.ui(() -> {
                    if (gen != onlineGen || current == null || key == null || !key.equals(current.skey)) return;
                    loadOnline(k, key, true);
                    android.widget.Toast.makeText(this, "Legenda online: " + k.label + "  (↓ para sincronia)", android.widget.Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                android.util.Log.w("HolosSubs", "auto " + e.getMessage());
            }
        });
    }

    /** Lê o arquivo e liga a legenda online (desliga a de dentro do vídeo para não aparecerem duas). */
    private void loadOnline(OnlineSubs.Pick k, String key, boolean save) {
        final int gen = ++onlineGen;
        Bg.run(() -> {
            List<OnlineSubs.Line> lines;
            try {
                lines = OnlineSubs.parse(OnlineSubs.file(this, k.fileId));
            } catch (Exception e) {
                lines = null;
            }
            final List<OnlineSubs.Line> got = lines;
            Bg.ui(() -> {
                if (gen != onlineGen || isFinishing() || current == null || key == null || !key.equals(current.skey)) return;
                if (got == null || got.isEmpty()) {
                    android.widget.Toast.makeText(this, "Essa legenda veio vazia ou com defeito. Escolha outra.", android.widget.Toast.LENGTH_LONG).show();
                    OnlineSubs.savePick(this, key, null);
                    return;
                }
                online = got;
                onlinePick = k;
                onlineKey = key;
                onlineLabel = k.label == null || k.label.isEmpty() ? "Legenda" : k.label;
                if (save) OnlineSubs.savePick(this, key, k);
                if (player != null) player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                        .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                showBitmapCue(null);
                subs.removeCallbacks(onlineTick);
                subs.post(onlineTick);
            });
        });
    }

    /** forget = a pessoa desligou ou trocou pela de dentro do vídeo: esquece a escolha deste título. */
    private void clearOnline(boolean forget) {
        onlineGen++;
        if (forget && onlineKey != null) OnlineSubs.savePick(this, onlineKey, null);
        online = null;
        onlinePick = null;
        onlineKey = null;
        subs.removeCallbacks(onlineTick);
        showSubText("");
    }

    private String syncText() {
        long o = onlinePick == null ? 0 : onlinePick.offsetMs;
        if (o == 0) return "No tempo original. Se a fala vier antes da cena, use Atrasar; se vier depois, use Adiantar.";
        return String.format(new Locale("pt", "BR"), "Legenda %s %.1f s", o > 0 ? "atrasada" : "adiantada", Math.abs(o) / 1000f);
    }

    private void syncButton(LinearLayout row, String label, long step) {
        TextView t = Theme.text(this, label, Theme.T_BODY, Theme.TEXT, Theme.SEMI);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Theme.dp(6), Theme.dp(11), Theme.dp(6), Theme.dp(11));
        t.setFocusable(true);
        t.setClickable(true);
        t.setDefaultFocusHighlightEnabled(false);
        android.graphics.drawable.GradientDrawable bg = Theme.round(0x1FFFFFFF, 12);
        t.setBackground(bg);
        t.setOnFocusChangeListener((v, f) -> {
            bg.setColor(f ? 0xFFFFFFFF : 0x1FFFFFFF);
            t.setTextColor(f ? Theme.ON_LIGHT : Theme.TEXT);
        });
        t.setOnClickListener(v -> {
            if (onlinePick == null) return;
            setSync(Math.max(-120_000, Math.min(120_000, onlinePick.offsetMs + step)));
            armPanelTimer();
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1f);
        if (row.getChildCount() > 0) l.leftMargin = Theme.dp(8);
        row.addView(t, l);
    }

    /** Aplica na hora e guarda para este título. */
    private void setSync(long ms) {
        if (onlinePick == null) return;
        onlinePick.offsetMs = ms;
        OnlineSubs.savePick(this, onlineKey, onlinePick);
        if (syncLabel != null) syncLabel.setText(syncText());
        subs.removeCallbacks(onlineTick);
        subs.post(onlineTick);
    }

    /** Lista de legendas do OpenSubtitles para o título, no mesmo painel. */
    private void showOnlinePanel() {
        if (current == null) return;
        panel.removeCallbacks(panelTimeout);
        panel.removeAllViews();
        panel.addView(Theme.eyebrow(this, "Legenda online"));
        final OnlineSubs.Query q = OnlineSubs.query(current.title, current.subtitle, Db.EPISODE.equals(vodKind) || seriesSid != null);
        TextView status = note("Buscando " + (q.series ? q.name + " T" + q.season + "E" + q.episode : q.name) + "…");
        panel.addView(status);
        View back = optionKeep("Voltar", this::showPanel);
        back.requestFocus();
        final String key = current.skey;
        final int gen = ++onlineGen;
        Bg.net(() -> {
            List<OnlineSubs.Result> res = null;
            String err = null;
            try {
                res = OnlineSubs.search(this, q);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<OnlineSubs.Result> r = res;
            final String error = err;
            Bg.ui(() -> {
                if (gen != onlineGen || panel.getVisibility() != View.VISIBLE || current == null || key == null || !key.equals(current.skey)) return;
                panel.removeAllViews();
                panel.addView(Theme.eyebrow(this, "Legenda online"));
                if (error != null || r == null) {
                    panel.addView(note("Não deu para buscar agora (" + error + ")."));
                } else if (r.isEmpty()) {
                    panel.addView(note("O OpenSubtitles não tem legenda em português nem em inglês para \"" + q.name + "\"."));
                }
                View first = null;
                for (int i = 0; r != null && i < r.size() && i < 8; i++) {
                    OnlineSubs.Result x = r.get(i);
                    View b = optionKeep(x.label() + "\n" + x.detail(), () -> chooseOnline(x, key));
                    if (first == null) first = b;
                }
                View bk = optionKeep("Voltar", this::showPanel);
                (first != null ? first : bk).requestFocus();
                armPanelTimer();
            });
        });
    }

    private void chooseOnline(OnlineSubs.Result x, String key) {
        panel.removeCallbacks(panelTimeout);
        panel.removeAllViews();
        panel.addView(Theme.eyebrow(this, "Legenda online"));
        panel.addView(note("Baixando " + OnlineSubs.langName(x.lang) + "…"));
        View bk = optionKeep("Voltar", this::showPanel);
        bk.requestFocus();
        final int gen = ++onlineGen;
        Bg.net(() -> {
            String err = null;
            try {
                OnlineSubs.download(this, x.fileId);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String error = err;
            Bg.ui(() -> {
                if (gen != onlineGen || current == null || key == null || !key.equals(current.skey)) return;
                if (error != null) {
                    android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
                    if (panel.getVisibility() == View.VISIBLE) showOnlinePanel();
                    return;
                }
                OnlineSubs.Pick k = new OnlineSubs.Pick();
                k.fileId = x.fileId;
                k.label = OnlineSubs.langName(x.lang);
                clearOnline(false);
                loadOnline(k, key, true);
                hidePanel();
            });
        });
    }

    private TextView note(String s) {
        TextView t = Theme.text(this, s, Theme.T_CAPTION + 1, Theme.TEXT3, Theme.MED);
        t.setPadding(Theme.dp(4), Theme.dp(10), 0, 0);
        return t;
    }

    private View option(String label, boolean selected, Runnable action) {
        TextView t = Theme.text(this, (selected ? "✓  " : "     ") + label, Theme.T_BODY, Theme.TEXT, selected ? Theme.SEMI : Theme.MED);
        t.setPadding(Theme.dp(14), Theme.dp(11), Theme.dp(14), Theme.dp(11));
        t.setFocusable(true);
        t.setClickable(true);
        t.setDefaultFocusHighlightEnabled(false);
        android.graphics.drawable.GradientDrawable bg = Theme.round(0x00FFFFFF, 12);
        t.setBackground(bg);
        t.setOnFocusChangeListener((v, f) -> {
            bg.setColor(f ? 0xFFFFFFFF : 0x00FFFFFF);
            t.setTextColor(f ? Theme.ON_LIGHT : Theme.TEXT);
        });
        t.setOnClickListener(v -> {
            action.run();
            hidePanel();
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Theme.dp(4);
        panel.addView(t, l);
        return t;
    }

    /** Como option(), mas não fecha o painel (submenus e listas). Texto com \n vira título + detalhe. */
    private View optionKeep(String label, Runnable action) {
        View v = option(label, false, action);
        v.setOnClickListener(x -> {
            armPanelTimer();
            action.run();
        });
        ((TextView) v).setMaxLines(3);
        ((TextView) v).setSingleLine(false);
        return v;
    }

    private static String label(Format f, boolean audio) {
        String lang = f.language == null || "und".equals(f.language) ? null
                : new Locale(f.language).getDisplayLanguage(new Locale("pt", "BR"));
        if (lang != null && !lang.isEmpty()) lang = Character.toUpperCase(lang.charAt(0)) + lang.substring(1);
        StringBuilder sb = new StringBuilder(f.label != null ? f.label : lang != null ? lang : (audio ? "Faixa de áudio" : "Legenda"));
        if (audio) {
            String codec = f.sampleMimeType == null ? null : f.sampleMimeType.replace("audio/", "").toUpperCase(Locale.ROOT);
            if (f.channelCount >= 6) sb.append(" · 5.1");
            else if (f.channelCount == 2) sb.append(" · Estéreo");
            if (codec != null && !codec.contains("MP4A")) sb.append(" · ").append(codec.replace("EAC3", "Dolby Digital+").replace("E-AC3", "Dolby Digital+").replace("AC3", "Dolby Digital"));
        }
        return sb.toString();
    }

    private final Runnable panelTimeout = () -> {
        if (!choosingResume) hidePanel();
    };

    /** (Re)começa a contagem para fechar o painel sozinho. */
    private void armPanelTimer() {
        panel.removeCallbacks(panelTimeout);
        if (!choosingResume) panel.postDelayed(panelTimeout, PANEL_MS);
    }

    private void hidePanel() {
        panel.removeCallbacks(panelTimeout);
        if (panel.getVisibility() != View.VISIBLE) return;
        panel.animate().alpha(0f).translationX(Theme.dp(30)).setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT)
                .withEndAction(() -> panel.setVisibility(View.GONE)).start();
    }

    // ---------- informações / progresso ----------

    private final Runnable hideInfoTask = this::hideInfo;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (player != null && !liveMode) {
                long pos = player.getCurrentPosition(), dur = player.getDuration();
                // Fim do episódio (créditos): oferece o próximo com contagem de 10 s.
                if (dur > 0 && nextEp != null && !countingDown && !nextOffered && player.isPlaying()
                        && dur - pos <= 20_000 && Prefs.autoNext(PlayerActivity.this)) {
                    nextOffered = true;
                    startNextCountdown();
                }
                if (dur > 0) {
                    seekBar.set(pos / (float) dur);
                    timeLeft.setText(clock(pos));
                    timeRight.setText("-" + clock(dur - pos));
                }
            }
            infoBar.postDelayed(this, 500);
        }
    };

    private static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s / 60) % 60, ss = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, ss) : String.format(Locale.ROOT, "%d:%02d", m, ss);
    }

    /** Barra de progresso fixa (↑ nos filmes/episódios): não some sozinha até apertar ↑ de novo ou Voltar. */
    private boolean infoPinned;

    /** Filme ou episódio pausado: os controles não somem sozinhos; ↑, Voltar ou um toque escondem e ↑ ou outro toque mostram. */
    private boolean vodPaused() { return !liveMode && player != null && !player.getPlayWhenReady(); }

    private String vodHint() {
        return vodPaused() ? "↑  Esconder      ↓  Áudio e legendas      OK  Continuar      ← →  Voltar / avançar"
                : "↑  Progresso      ↓  Áudio e legendas      OK  Pausar      ← →  Voltar / avançar";
    }

    private void toggleProgress() {
        if (vodPaused()) {
            infoPinned = false;
            if (infoVisible()) hideInfo();
            else showInfo();
            return;
        }
        if (infoPinned && infoVisible()) {
            infoPinned = false;
            hideInfo();
        } else {
            infoPinned = true;
            showInfo();
        }
    }

    private void showInfo() {
        infoBar.animate().alpha(1f).translationY(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        infoBar.removeCallbacks(hideInfoTask);
        if (!infoPinned && !vodPaused()) infoBar.postDelayed(hideInfoTask, HIDE_MS);
    }

    private void hideInfo() {
        infoPinned = false;
        infoBar.removeCallbacks(hideInfoTask);
        infoBar.animate().alpha(0f).translationY(Theme.dp(16)).setDuration(Theme.DUR + 80).setInterpolator(Theme.OUT).start();
    }

    private boolean infoVisible() { return infoBar.getAlpha() > 0.5f; }

    /** Onde a dona do que está tocando parou. */
    private long resumeOf(String skey) {
        long[] r = new long[1];
        com.lumen.play.data.Users.as(owner, () -> r[0] = Db.get(this).resumePos(skey)).run();
        return r[0];
    }

    private void saveProgress(boolean ended) {
        if (liveMode || player == null || current == null || current.skey == null) return;
        long dur = player.getDuration(), pos = ended ? dur : player.getCurrentPosition();
        if (dur <= 0) return;
        final Media m = current;
        final String kind = vodKind, poster = vodPoster; // um título novo pode entrar antes de gravar
        Bg.run(com.lumen.play.data.Users.as(owner, () -> {
            Db.get(this).saveHistory(m.skey, kind, m.title, m.subtitle, poster, m.url, pos, dur);
            if (Db.EPISODE.equals(kind)) com.lumen.play.util.EpDur.learned(this, m.skey, dur);
        }));
    }

    // ---------- toque (celular/tablet) ----------
    // Toque: mostra/esconde as informações. Dois toques: à esquerda volta 10 s, à direita avança, no meio pausa.
    // Nas laterais, deslizar para cima/baixo muda o brilho (esquerda) ou o volume (direita): SideLine.
    // Ao vivo: no centro, deslizar para cima/baixo troca de canal; da esquerda para a direita abre o guia.
    // Segurar: Áudio e legendas.

    private android.view.GestureDetector gestures;
    private SideLine[] sides;
    private boolean sideActive;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (idleAsking) {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) dismissIdle();
            return true;
        }
        armIdle();
        boolean overlay = guide.getVisibility() == View.VISIBLE || panel.getVisibility() == View.VISIBLE;
        if (overlay) {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                View o = panel.getVisibility() == View.VISIBLE ? panel : guide;
                int[] at = new int[2];
                o.getLocationOnScreen(at);
                boolean inside = ev.getRawX() >= at[0] && ev.getRawX() <= at[0] + o.getWidth()
                        && ev.getRawY() >= at[1] && ev.getRawY() <= at[1] + o.getHeight();
                if (!inside) {
                    if (panel.getVisibility() == View.VISIBLE) hidePanel();
                    else hideGuide();
                    return true;
                }
                if (panel.getVisibility() == View.VISIBLE) armPanelTimer();
            }
            return super.dispatchTouchEvent(ev);
        }
        if (gestures == null) gestures = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(android.view.MotionEvent e) { return true; }

            @Override
            public boolean onSingleTapConfirmed(android.view.MotionEvent e) {
                if (countingDown) {
                    playNextEpisode();
                    return true;
                }
                if (infoVisible()) hideInfo();
                else showInfo();
                return true;
            }

            @Override
            public boolean onDoubleTap(android.view.MotionEvent e) {
                float w = getWindow().getDecorView().getWidth();
                if (liveMode) {
                    if (e.getX() > w * 2 / 3) previousChannel();
                    else showPanel();
                } else if (e.getX() < w / 3) seek(-1, 0);
                else if (e.getX() > w * 2 / 3) seek(1, 0);
                else togglePause();
                return true;
            }

            @Override
            public void onLongPress(android.view.MotionEvent e) { showPanel(); }

            @Override
            public boolean onFling(android.view.MotionEvent a, android.view.MotionEvent b, float vx, float vy) {
                if (a == null || b == null) return false;
                float dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
                if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > Theme.dp(60)) {
                    if (sides != null && !SideLine.center(a.getX(), getWindow().getDecorView().getWidth())) return false;
                    if (liveMode) zap(dy < 0 ? 1 : -1);
                    else if (dy < 0) showPanel();
                    else hideInfo();
                    return true;
                }
                if (Math.abs(dx) > Theme.dp(80)) {
                    if (liveMode && dx > 0) showGuide();
                    else if (!liveMode) seek(dx > 0 ? 1 : -1, 0);
                    return true;
                }
                return false;
            }
        });
        if (sides != null) {
            View d = getWindow().getDecorView();
            // Os dois veem todo toque (sem atalho no "ou"): cada um só reage ao seu lado.
            if (sides[0].onScreenTouch(ev, d.getWidth(), d.getHeight()) | sides[1].onScreenTouch(ev, d.getWidth(), d.getHeight())) {
                if (!sideActive) {
                    // O toque já tinha começado para os outros gestos: cancela (segurar, trocar de canal).
                    sideActive = true;
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(ev);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    gestures.onTouchEvent(cancel);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
                return true;
            }
            sideActive = false;
        }
        // Botões que aparecem por cima (ex.: contagem do próximo episódio) recebem o toque normalmente.
        if (super.dispatchTouchEvent(ev) && ev.getActionMasked() != android.view.MotionEvent.ACTION_DOWN) return true;
        gestures.onTouchEvent(ev);
        return true;
    }

    // ---------- teclas ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == swallowUp) {
            swallowUp = -1;
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (idleAsking) {
                // Qualquer tecla responde "sim, estou aqui" (e não faz mais nada: o soltar da tecla é ignorado).
                dismissIdle();
                swallowUp = e.getKeyCode();
                return true;
            }
            armIdle();
            if (countingDown && e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                cancelNextCountdown();
                return true;
            }
        }
        boolean overlay = guide.getVisibility() == View.VISIBLE || panel.getVisibility() == View.VISIBLE;
        int code = e.getKeyCode();
        if (overlay && panel.getVisibility() == View.VISIBLE) armPanelTimer(); // mexeu no painel: conta de novo
        if (overlay && code != KeyEvent.KEYCODE_BACK) {
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && guide.getVisibility() == View.VISIBLE && e.getAction() == KeyEvent.ACTION_DOWN) {
                hideGuide();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (onDown(code, e)) return true;
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            if (onUp(code, e)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean onDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (liveMode) {
                    if (e.getRepeatCount() == 0) zap(code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                } else if (e.getRepeatCount() == 0) {
                    // Filmes/episódios: ↑ só mostra o progresso (fica fixo); ↑ de novo esconde.
                    if (code == KeyEvent.KEYCODE_DPAD_UP) toggleProgress();
                    else showInfo();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (liveMode) {
                    if (e.getRepeatCount() == 0) zap(code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
                } else if (e.getRepeatCount() == 0) {
                    // Filmes/episódios: ↓ abre Áudio e legendas.
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) showPanel();
                    else showInfo();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (liveMode) {
                    if (e.getRepeatCount() == 0) showGuide();
                } else seek(-1, e.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (!liveMode) seek(1, e.getRepeatCount());
                else if (e.getRepeatCount() == 0) previousChannel();
                return true;
            case KeyEvent.KEYCODE_LAST_CHANNEL:
                if (liveMode && e.getRepeatCount() == 0) previousChannel();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (e.getRepeatCount() == 0) e.startTracking();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_CAPTIONS:
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
            case KeyEvent.KEYCODE_INFO:
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                togglePause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (player != null) player.play();
                showInfo();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (player != null) player.pause();
                showInfo();
                return true;
            default:
                return false;
        }
    }

    private boolean onUp(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (e.isCanceled()) return true;
                if (countingDown) {
                    playNextEpisode();
                    return true;
                }
                if ((e.getEventTime() - e.getDownTime()) > 600) {
                    showPanel();
                } else if (liveMode) {
                    // Ao vivo: 1º OK mostra as informações; com elas na tela, OK abre Áudio e legendas.
                    if (infoVisible()) showPanel();
                    else showInfo();
                } else {
                    togglePause();
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_CAPTIONS:
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
                showPanel();
                return true;
            case KeyEvent.KEYCODE_INFO:
                if (infoVisible()) hideInfo();
                else showInfo();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                seekAccel = 0;
                return !liveMode;
            default:
                return false;
        }
    }

    private void togglePause() {
        if (player == null) return;
        if (player.isPlaying()) player.pause();
        else player.play();
        showInfo();
    }

    /** Avança/volta 10 s; segurando, o salto cresce (até 2 min). */
    private void seek(int dir, int repeat) {
        if (player == null || player.getDuration() <= 0) return;
        seekAccel = repeat == 0 ? 10_000 : Math.min(120_000, seekAccel + 5_000);
        long target = Math.max(0, Math.min(player.getDuration() - 2000, player.getCurrentPosition() + dir * seekAccel));
        player.seekTo(target);
        showInfo();
    }

    @Override
    public void onBackPressed() {
        if (choosingResume) {
            finish();
            return;
        }
        if (panel.getVisibility() == View.VISIBLE) {
            hidePanel();
            return;
        }
        if (guide.getVisibility() == View.VISIBLE) {
            hideGuide();
            return;
        }
        if (infoVisible()) {
            hideInfo();
            return;
        }
        super.onBackPressed();
    }

    /** Cor, tamanho, fonte e fundo da legenda (Ajustes → Legendas). */
    private void applySubStyle() {
        subs.setTextColor(Prefs.subColorValue(this));
        subs.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Prefs.subSizeSp(this));
        subs.setTypeface(Prefs.subTypeface(this));
        int bg = Prefs.subBg(this);
        if (bg == 0) subs.setShadowLayer(Theme.dp(5), 0, Theme.dp(1.5f), 0xFF000000);
        else subs.setShadowLayer(bg == 2 ? Theme.dp(2) : 0, 0, 0, 0xFF000000);
    }

    // ---------- miniplayer (PiP) ----------

    /** TVs com pouca RAM (low_ram) normalmente não têm PiP: nesse caso a opção nem aparece. */
    private boolean pipSupported() {
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false;
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        return am == null || !am.isLowRamDevice();
    }

    private void enterPip() {
        if (!pipSupported() || player == null || isInPictureInPictureMode()) return;
        float r = Math.max(1f / 2.39f + 0.01f, Math.min(2.38f, videoRatio));
        try {
            enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(new android.util.Rational(Math.round(r * 1000), 1000)).build());
        } catch (IllegalStateException | IllegalArgumentException e) {
            // aparelho recusou: segue em tela cheia
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Botão Home com vídeo tocando: continua num cantinho (se a TV permitir).
        if (player != null && player.isPlaying()) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, android.content.res.Configuration cfg) {
        super.onPictureInPictureModeChanged(inPip, cfg);
        if (inPip) {
            wasPip = true;
            hidePanel();
            hideGuide();
            hideInfo();
        }
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        subs.removeCallbacks(onlineTick);
        super.onDestroy();
    }

    // ---------- ciclo de vida ----------

    @Override
    protected void onStart() {
        super.onStart();
        com.lumen.play.util.EpDur.setPaused(true); // nada de medir episódios enquanto o vídeo usa a conexão
        infoBar.post(tick);
        started = true;
        begin();
    }

    private void begin() {
        if (liveMode) {
            if (!channels.isEmpty()) playIndex(index);
        } else if (current != null && current.url != null) {
            if (castStartMs >= 0) {
                long at = castStartMs;
                castStartMs = -1;
                bindInfo(current);
                start(current, at > 0 ? at : C.TIME_UNSET);
                showInfo();
                return;
            }
            long resume = current.skey == null ? 0 : resumeOf(current.skey);
            if (player != null && player.getCurrentPosition() > 0) resume = player.getCurrentPosition();
            bindInfo(current);
            if (resume > 0 && !resumeAsked) {
                // Já tinha começado: pergunta antes de tocar.
                resumeAsked = true;
                askResume(resume);
            } else {
                resumeAsked = true;
                start(current, resume > 0 ? resume : C.TIME_UNSET);
                showInfo();
                if (resume > 0) spinner.setText("Retomando de " + clock(resume));
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.lumen.play.util.Device.immersive(this);
        com.lumen.play.util.CastServer.onVisible(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        com.lumen.play.util.CastServer.onVisible(false);
    }

    // ---------- transmissão do iPad (CastServer, thread principal) ----------

    /** Estado para o iPad: playing/paused/buffering/idle, posição e duração em segundos. */
    public static org.json.JSONObject castState() throws org.json.JSONException {
        org.json.JSONObject o = new org.json.JSONObject();
        PlayerActivity p = live;
        if (p == null || p.isFinishing() || p.player == null || p.current == null) return o.put("state", "idle").put("open", p != null && !p.isFinishing());
        ExoPlayer x = p.player;
        String st = x.getPlaybackState() == Player.STATE_BUFFERING ? "buffering"
                : x.getPlaybackState() == Player.STATE_ENDED || x.getPlaybackState() == Player.STATE_IDLE ? "idle"
                : x.isPlaying() || x.getPlayWhenReady() ? "playing" : "paused";
        String kind = p.castKind, id = p.castId;
        String k = p.current.skey;
        if (k != null && k.startsWith("x:")) {
            String[] a = k.split(":");
            if (a.length == 3) {
                kind = "vod".equals(a[1]) ? "movie" : a[1];
                id = a[2];
            }
        }
        // open: o player continua na tela (contagem do próximo episódio), então o celular não deve encerrar o controle.
        o.put("state", st).put("open", true).put("kind", kind == null ? (p.liveMode ? "live" : "movie") : kind).put("id", id == null ? "" : id)
                .put("title", p.current.title == null ? "" : p.current.title)
                .put("subtitle", p.liveMode || p.current.subtitle == null ? "" : p.current.subtitle)
                .put("position", Math.max(0, x.getCurrentPosition()) / 1000.0)
                .put("duration", x.getDuration() == C.TIME_UNSET || p.liveMode ? 0 : x.getDuration() / 1000.0);
        return o;
    }

    /** play, pause, seek (segundos), stop. false se não há nada tocando. */
    public static boolean castControl(String action, double value) {
        PlayerActivity p = live;
        if (p == null || p.isFinishing()) return false;
        if ("stop".equals(action)) {
            p.finish();
            return true;
        }
        if (p.player == null) return false;
        if ("play".equals(action)) p.player.setPlayWhenReady(true);
        else if ("pause".equals(action)) p.player.setPlayWhenReady(false);
        else if ("seek".equals(action) && !p.liveMode) p.player.seekTo((long) (Math.max(0, value) * 1000));
        else return false;
        p.showInfo();
        return true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        com.lumen.play.util.EpDur.setPaused(false);
        infoBar.removeCallbacks(tick);
        if (idleBox != null) {
            // Saiu da tela: nada de contagem rodando escondida (próximo episódio ou "tem alguém assistindo?").
            idleBox.removeCallbacks(idleCheck);
            idleBox.removeCallbacks(idleTick);
            idleBox.setVisibility(View.GONE);
            idleAsking = false;
        }
        if (countingDown) {
            countingDown = false;
            nextOffered = false;
            nextCard.removeCallbacks(countTick);
            nextCard.setVisibility(View.GONE);
        }
        saveProgress(false);
        // TV com pouca RAM: libera o decodificador e a rede assim que sai da tela.
        if (player != null) {
            player.removeListener(listener);
            player.release();
            player = null;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        // Miniplayer fechado: não deixa uma tela preta escondida na pilha.
        if (wasPip) finish();
    }
}
