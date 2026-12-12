package com.lumen.launcher;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

public class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final int MARGIN = 56;
    private static final int GAP = 26;
    private static final int CW = 224, CH = 126;   // Continue Assistindo (16:9)
    private static final int DW = 184, DH = 110;   // Prateleira de apps (5:3, como no tvOS)
    private static final int SHELF_IN = 20;        // recuo interno da prateleira
    private static final int AW = 150, AH = 90;    // Gaveta (5:3, mesma proporção da prateleira)
    private static final int COLS = 5;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final String[] POPULAR = {
        "com.netflix.ninja", "com.google.android.youtube.tv", "com.amazon.amazonvideo.livingroom",
        "com.disney.disneyplus", "com.wbd.stream", "com.hbo.hbomax", "com.globo.globotv",
        "com.spotify.tv.android", "com.apple.atve.androidtv.appletv",
    };

    private static final String[] DOCK_DEFAULT = {
        "com.google.android.youtube.tv", "com.spotify.tv.android",
    };

    private Prefs prefs;
    private AuroraView aurora;
    private FrameLayout root, drawer, sheet;
    private LinearLayout home, drawerList;
    private TextView contTitle;
    private Rows.Rail contRail, dockRail;
    private Rows.FocusRow contRow, dockRow;
    private LinearLayout heroText, contSection, nowSection;
    private ImageView nowArt;
    private TextView nowTitle, nowSub;
    private Glyph nowPlayGlyph;
    private FocusCard nowPlayBtn;
    private ContinueRepo.Item nowItem;
    /** Widget fixo do Spotify, rente ao Dock (acima da prateleira). */
    private LinearLayout spWidget;
    private FocusCard spInfo, spPlay, spNext;
    private ImageView spArt;
    private TextView spTitle, spSub;
    private Glyph spPlayGlyph;
    private ContinueRepo.Item spItem;
    private String spArtKey;
    private View lastDock;
    private static final String SPOTIFY_PKG = "com.spotify.tv.android";
    private TextView heroTitle;
    private List<ContinueRepo.Item> contItems = new ArrayList<>();
    private TopBar bar;
    private View focusBeforeDrawer, focusBeforeSheet;
    private boolean drawerOpen;
    /** Proteção de tela (Aerial): só existe enquanto está visível. */
    private AerialScreensaver saver;
    private boolean resumed;
    private int swallowUpKey = -1;
    static final long IDLE_MS = 180000;
    private final Runnable idle = this::startSaver;
    private long lastContinueLoad;
    private String contSignature = "";
    private int wallToken;
    private Drawable currentWall;

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            AppRepo.refresh(MainActivity.this, () -> {
                buildDock(null);
                if (drawerOpen) populateDrawer(null);
                loadContinue(true);
            });
        }
    };

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        prefs = new Prefs(this);

        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        aurora = new AuroraView(this);
        aurora.setVisibility(View.GONE);
        root.addView(aurora, new FrameLayout.LayoutParams(MATCH, MATCH));
        buildHome();
        bar = new TopBar(this);
        root.addView(bar, TopBar.params(prefs.barPos()));
        setContentView(root);
        applyWallpaper();

        prefs.sp.registerOnSharedPreferenceChangeListener(this);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        Ui.register(this, pkgReceiver, f);

        Context app = getApplicationContext();
        Bg.run(() -> app.getExternalFilesDir(null)); // cria a pasta usada por scripts\set-wallpaper.ps1

        MediaHistory.onArt = () -> {
            if (!isDestroyed()) loadContinue(true);
        };
        AppRepo.refresh(this, () -> {
            ensureDefaults();
            buildDock(null);
            loadContinue(true);
            initialFocus();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        bar.start();
        if (!drawerOpen) aurora.start();
        loadContinue(false);
        Bg.UI.removeCallbacks(spTick);
        Bg.UI.postDelayed(spTick, 5000);
        armIdle(); // reinicia a contagem de 3 min
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        Bg.UI.removeCallbacks(idle); // outro app ou tela desligando: nada de proteção em segundo plano
        if (saver != null) saver.close(false);
        bar.stop();
        Bg.UI.removeCallbacks(spTick);
        aurora.stop(); // outro app em primeiro plano: a animação para (zero GPU)
    }

    @Override
    protected void onDestroy() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this);
        try {
            unregisterReceiver(pkgReceiver);
        } catch (RuntimeException ignored) {
            // já removido
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (saver != null) saver.close(false);
        armIdle();
        // Teste/diagnóstico: am start -n com.lumen.launcher/.MainActivity --ez saver true
        if (intent.getBooleanExtra("saver", false)) Bg.UI.postDelayed(this::startSaver, 1500);
        boolean alreadyHome = hasWindowFocus()
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0;
        closeSheet();
        if (drawerOpen) closeDrawer();
        // Botão Home: a tela inicial volta a mostrar só a prateleira.
        hideContinue(!alreadyHome);
        if (alreadyHome) {
            contRail.smoothScrollTo(0, 0);
            dockRail.smoothScrollTo(0, 0);
            if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
        }
    }

    // ------------------------------------------------------------------ proteção de tela (Aerial)

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (saver != null) {
            // Qualquer botão fecha a proteção e o evento é consumido (não abre nada por baixo).
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                swallowUpKey = e.getKeyCode();
                saver.close(true);
            } else if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == swallowUpKey) {
                swallowUpKey = -1;
            }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == swallowUpKey) {
            swallowUpKey = -1; // o "soltar" do botão que fechou a proteção também não vaza
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) swallowUpKey = -1;
        armIdle();
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (saver == null) armIdle();
    }

    private void armIdle() {
        Bg.UI.removeCallbacks(idle);
        if (resumed && saver == null && prefs.screensaver()) Bg.UI.postDelayed(idle, IDLE_MS);
    }

    private void startSaver() {
        if (!resumed || saver != null || !prefs.screensaver()) return;
        if (drawerOpen || sheet != null) {
            armIdle(); // só na tela inicial; com gaveta ou menu aberto, espera mais um ciclo
            return;
        }
        aurora.stop();
        saver = new AerialScreensaver(this, prefs.screensaver4k(), () -> {
            saver = null;
            if (resumed && !drawerOpen && prefs.wallpaper() == Prefs.WALL_AURORA) aurora.start();
            armIdle();
        });
        saver.show(root);
    }

    @Override
    public void onBackPressed() {
        if (sheet != null) closeSheet();
        else if (drawerOpen) closeDrawer();
        // Na tela inicial o Voltar não faz nada (é o launcher).
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            Images.clear();
            if (!drawerOpen) AppRepo.trim(dockPackages());
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (key == null) return;
        switch (key) {
            case Prefs.K_BAR:
                bar.moveTo(prefs.barPos());
                break;
            case Prefs.K_WALL_STAMP:
                applyWallpaper();
                break;
            case Prefs.K_FAV:
            case Prefs.K_HDMI:
            case Prefs.K_HIDDEN:
                buildDock(null);
                break;
            case Prefs.K_SPOTIFY:
                bindSpotify(spItem);
                refreshMedia();
                break;
            case Prefs.K_CONT:
            case Prefs.K_IPTV:
                loadContinue(true);
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ tela inicial

    private void buildHome() {
        // Sombra leve no alto para o nome do app em destaque e o relógio.
        View topShade = new View(this);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x80000000, 0x00000000}));
        int sh = getResources().getDisplayMetrics().heightPixels;
        root.addView(topShade, new FrameLayout.LayoutParams(MATCH, (int) (sh * 0.30f), Gravity.TOP));

        heroText = new LinearLayout(this);
        heroText.setOrientation(LinearLayout.VERTICAL);
        heroTitle = Ui.text(this, "", 34, Ui.WHITE, Ui.BOLD);
        heroTitle.setShadowLayer(Ui.dp(12), 0, Ui.dp(2), 0x99000000);
        heroText.addView(heroTitle);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(Ui.dp(560), WRAP, Gravity.TOP | Gravity.START);
        hp.setMargins(Ui.dp(MARGIN), Ui.dp(56), 0, 0);
        root.addView(heroText, hp);

        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        home.setGravity(Gravity.BOTTOM);
        home.setClipChildren(false);
        home.setClipToPadding(false);
        home.setPadding(0, 0, 0, Ui.dp(40));

        // Widget "Tocando agora" do Spotify, fixo logo acima da prateleira.
        buildSpotify();
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(WRAP, WRAP);
        wp.gravity = Gravity.START;
        wp.setMargins(Ui.dp(MARGIN - SHELF_IN), 0, 0, Ui.dp(14));
        home.addView(spWidget, wp);

        // Prateleira translúcida com os apps favoritos (Dock).
        FrameLayout shelf = new FrameLayout(this);
        shelf.setClipChildren(false);
        shelf.setClipToPadding(false);
        shelf.setBackground(Ui.glass(0x4D1C1C22, 0x1FFFFFFF, 30));
        dockRow = new Rows.FocusRow(this, SHELF_IN);
        dockRow.setGravity(Gravity.CENTER_HORIZONTAL);
        // Mesmo respiro em cima e embaixo; o nome do app em foco aparece no respiro de baixo.
        dockRow.setPadding(Ui.dp(SHELF_IN), Ui.dp(30), Ui.dp(SHELF_IN), Ui.dp(30));
        dockRail = new Rows.Rail(this);
        dockRail.setFillViewport(true);
        dockRail.addView(dockRow);
        shelf.addView(dockRail, new FrameLayout.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sp.setMargins(Ui.dp(MARGIN - SHELF_IN), 0, Ui.dp(MARGIN - SHELF_IN), 0);
        home.addView(shelf, sp);

        // Continue Assistindo: escondido abaixo da tela; ↓ na prateleira revela, ↑ esconde, ↓ de novo abre a gaveta.
        contSection = new LinearLayout(this);
        contSection.setOrientation(LinearLayout.VERTICAL);
        contSection.setClipChildren(false);
        contSection.setClipToPadding(false);
        buildNowPlaying();
        contTitle = Ui.text(this, "Continue Assistindo", 15, Ui.TEXT2, Ui.SEMI);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tp.setMarginStart(Ui.dp(MARGIN));
        tp.topMargin = Ui.dp(22);
        contSection.addView(contTitle, tp);
        contRow = new Rows.FocusRow(this, MARGIN);
        contRow.setPadding(Ui.dp(MARGIN), Ui.dp(14), Ui.dp(MARGIN), Ui.dp(14));
        contRail = new Rows.Rail(this);
        contRail.addView(contRow);
        contSection.addView(contRail, new LinearLayout.LayoutParams(MATCH, WRAP));
        home.addView(contSection, new LinearLayout.LayoutParams(MATCH, WRAP));
        contSection.setAlpha(0f);
        contSection.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        contSection.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (!contShown && b - t != ob - ot) home.setTranslationY(b - t);
        });

        root.addView(home, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    // ------------------------------------------------------------------ Continue Assistindo (abaixo da prateleira)

    private boolean contShown;

    private boolean hasContinue() {
        return nowItem != null || prefs.showContinue() && contRow.getChildCount() > 0;
    }

    private void showContinue() {
        if (!hasContinue()) {
            openDrawer();
            return;
        }
        contShown = true;
        contSection.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        home.animate().translationY(0f).setDuration(280).setInterpolator(Ui.OUT).start();
        contSection.animate().alpha(1f).setDuration(260).setInterpolator(Ui.OUT).start();
        setHero(null);
        if (nowItem != null) {
            nowPlayBtn.requestFocus();
            return;
        }
        ArrayList<View> fs = contRow.getFocusables(View.FOCUS_DOWN);
        if (!fs.isEmpty()) fs.get(0).requestFocus();
    }

    private void hideContinue(boolean focusDock) {
        if (contShown) {
            contShown = false;
            home.animate().translationY(contSection.getHeight()).setDuration(260).setInterpolator(Ui.OUT).start();
            contSection.animate().alpha(0f).setDuration(200).setInterpolator(Ui.OUT).start();
        }
        if (focusDock) {
            ArrayList<View> fs = new ArrayList<>();
            dockRow.addFocusables(fs, View.FOCUS_UP);
            if (!fs.isEmpty()) fs.get(0).requestFocus();
        }
        contSection.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
    }

    // ------------------------------------------------------------------ destaque no alto (nome do app)

    private void setHero(String title) {
        String t = title == null ? "" : title;
        if (t.contentEquals(heroTitle.getText())) return;
        heroText.animate().cancel();
        heroText.animate().alpha(0f).setDuration(90).setInterpolator(Ui.OUT).withEndAction(() -> {
            heroTitle.setText(t);
            heroText.animate().alpha(1f).setDuration(Ui.DUR).setInterpolator(Ui.OUT).start();
        }).start();
    }

    private void heroForToken(String token) {
        if (Prefs.PS_TOKEN.equals(token)) {
            setHero("PlayStation");
            return;
        }
        AppRepo.App a = AppRepo.get(token);
        setHero(a == null ? null : a.label);
    }

    private void initialFocus() {
        if (root.findFocus() != null) return;
        // A tela inicial começa na prateleira; o Continue Assistindo fica logo abaixo.
        if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
        else if (contRail.getVisibility() == View.VISIBLE && contRow.getChildCount() > 0) contRow.getChildAt(0).requestFocus();
    }

    /** Porta HDMI do PlayStation usada como palpite até o usuário escolher outra nos Ajustes. */
    private static final int PS_DEFAULT_PORT = 1;

    private void ensureDefaults() {
        if (prefs.initialized()) return;
        if (prefs.hdmiInput() == null) {
            String ps = TvInputs.guess(this, PS_DEFAULT_PORT);
            if (ps != null) prefs.setHdmiInput(ps);
        }
        // Dock padrão: IPTV, YouTube, Spotify e PlayStation (a Gaveta e os Ajustes são atalhos fixos).
        List<String> favs = new ArrayList<>();
        String iptv = ContinueRepo.detectIptv();
        if (iptv != null) favs.add(iptv);
        for (String p : DOCK_DEFAULT) if (AppRepo.get(p) != null && !favs.contains(p)) favs.add(p);
        boolean found = !favs.isEmpty();
        favs.add(Prefs.PS_TOKEN);
        if (!found) {
            // Nenhum dos apps esperados: completa com populares e depois com o que houver.
            for (String p : POPULAR) if (favs.size() < 7 && AppRepo.get(p) != null && !favs.contains(p)) favs.add(p);
            for (AppRepo.App a : AppRepo.all()) {
                if (favs.size() >= 5) break;
                if (!favs.contains(a.pkg) && !a.pkg.contains("settings")) favs.add(a.pkg);
            }
        }
        prefs.setFavorites(favs);
    }

    // ------------------------------------------------------------------ Continue Assistindo

    private void loadContinue(boolean force) {
        if (!prefs.showContinue()) {
            contTitle.setVisibility(View.GONE);
            contRail.setVisibility(View.GONE);
            contRow.removeAllViews();
            contSignature = "";
            refreshMedia();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastContinueLoad < 4000) return;
        lastContinueLoad = now;
        Context app = getApplicationContext();
        String iptv = prefs.iptv();
        Bg.run(() -> {
            List<ContinueRepo.Item> items = ContinueRepo.load(app, iptv);
            ContinueRepo.Item playing = MediaHistory.nowPlaying(app);
            ContinueRepo.Item sp = MediaHistory.spotify(app, SPOTIFY_PKG);
            // O app que está em "Tocando agora" só vai para o Continue Assistindo quando a sessão dele terminar.
            if (playing != null) {
                List<ContinueRepo.Item> rest = new ArrayList<>();
                for (ContinueRepo.Item it : items) if (!playing.pkg.equals(it.pkg)) rest.add(it);
                items = rest;
            }
            final List<ContinueRepo.Item> shown = items;
            Bg.ui(() -> {
                if (isDestroyed()) return;
                bindNowPlaying(playing);
                bindSpotify(sp);
                bindContinue(shown);
            });
        });
    }

    private void bindContinue(List<ContinueRepo.Item> items) {
        if (isDestroyed() || !prefs.showContinue()) return;
        StringBuilder sig = new StringBuilder();
        for (ContinueRepo.Item it : items) sig.append(it.key()).append('\n');
        contItems = items;
        boolean empty = items.isEmpty();
        contTitle.setVisibility(empty ? View.GONE : View.VISIBLE);
        contRail.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (sig.toString().equals(contSignature)) return; // nada mudou: evita piscar
        contSignature = sig.toString();

        View focused = contRow.getFocusedChild();
        String focusKey = focused == null ? null : (String) focused.getTag();
        boolean had = contRow.hasFocus();
        contRow.removeAllViews();
        View target = null;
        for (ContinueRepo.Item it : items) {
            View v = continueCard(it);
            contRow.addView(v);
            if (it.key().equals(focusKey)) target = v;
        }
        if (had) {
            if (target == null && contRow.getChildCount() > 0) target = contRow.getChildAt(0);
            if (target != null) target.requestFocus();
            else hideContinue(true);
        }
        initialFocus();
    }

    private View continueCard(ContinueRepo.Item it) {
        FocusCard card = new FocusCard(this, 18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(CW), Ui.dp(CH));
        lp.setMarginEnd(Ui.dp(GAP));
        card.setLayoutParams(lp);
        card.setTag(it.key());
        AppRepo.App app = AppRepo.get(it.pkg);

        if (it.kind == ContinueRepo.IPTV) {
            View g = new View(this);
            g.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF22304F, 0xFF0C1020}));
            card.addView(g, new FrameLayout.LayoutParams(MATCH, MATCH));
            ImageView logo = new ImageView(this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(Ui.dp(132), Ui.dp(74), Gravity.CENTER);
            ll.bottomMargin = Ui.dp(24);
            card.addView(logo, ll);
            Drawable own = app == null ? null : customLogo(app);
            if (own != null) {
                // Arte própria do IPTV ocupa o card inteiro.
                logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
                logo.setImageDrawable(own);
                logo.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
            } else if (app != null) {
                AppRepo.visual(this, app, () ->
                        logo.setImageDrawable(AppRepo.copy(app.banner != null ? app.banner : app.icon)));
            }
            TextView badge = Ui.text(this, "IPTV", 11, Ui.WHITE, Ui.BOLD);
            badge.setLetterSpacing(0.08f);
            badge.setBackground(Ui.round(0x33FFFFFF, 8));
            badge.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(8), Ui.dp(4));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.START);
            bp.setMargins(Ui.dp(12), Ui.dp(12), 0, 0);
            card.addView(badge, bp);
        } else {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(img, new FrameLayout.LayoutParams(MATCH, MATCH));
            Drawable own = it.image == null && app != null ? customLogo(app) : null;
            if (it.image != null) {
                Images.load(this, it.image, img, Ui.dp(CW), Ui.dp(CH));
            } else if (own != null) {
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setImageDrawable(own);
            } else if (app != null) {
                AppRepo.visual(this, app, () -> setAppArt(img, app, CH));
            }
        }

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x99000000, 0xE6000000}));
        card.addView(shade, new FrameLayout.LayoutParams(MATCH, Ui.dp(CH * 0.62f), Gravity.BOTTOM));

        boolean prog = it.dur > 0 && it.pos > 0;
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.addView(Ui.text(this, it.title, 16, Ui.WHITE, Ui.SEMI));
        if (it.subtitle != null && !it.subtitle.isEmpty()) {
            TextView s = Ui.text(this, it.subtitle, 12.5f, Ui.TEXT2, Ui.REG);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(WRAP, WRAP);
            sp.topMargin = Ui.dp(3);
            txt.addView(s, sp);
        }
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        tl.setMargins(Ui.dp(14), 0, Ui.dp(14), Ui.dp(prog ? 22 : 13));
        card.addView(txt, tl);

        if (prog) {
            Rows.ProgressLine pl = new Rows.ProgressLine(this, it.pos / (float) it.dur);
            FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(MATCH, Ui.dp(3), Gravity.BOTTOM);
            pp.setMargins(Ui.dp(14), 0, Ui.dp(14), Ui.dp(11));
            card.addView(pl, pp);
        }

        card.setOnClickListener(v -> openItem(it, v));
        card.setOnKeyListener(contKeys);
        // Segurar OK: remover o card do Continue Assistindo (e abrir o app / informações).
        card.setOnLongClickListener(v -> {
            String[] opts = app == null ? new String[]{"Remover do Continue Assistindo"}
                    : new String[]{"Remover do Continue Assistindo", "Abrir " + app.label, "Informações do app"};
            showSheet(it.title, opts, i -> {
                if (i == 0) {
                    Context ctx = getApplicationContext();
                    Bg.run(() -> {
                        ContinueRepo.remove(ctx, it);
                        Bg.ui(() -> {
                            if (isDestroyed()) return;
                            toast("Removido do Continue Assistindo");
                            loadContinue(true);
                        });
                    });
                } else if (i == 1) launch(app, null);
                else appInfo(app.pkg);
            });
            return true;
        });
        return card;
    }

    private void setAppArt(ImageView img, AppRepo.App app, int heightDp) {
        if (app.banner != null) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setPadding(0, 0, 0, 0);
            img.setImageDrawable(AppRepo.copy(app.banner));
        } else {
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = Ui.dp(heightDp * 0.22f);
            img.setPadding(pad, pad, pad, pad);
            img.setImageDrawable(AppRepo.copy(app.icon));
        }
    }

    private void openItem(ContinueRepo.Item it, View v) {
        if (it.intentUri != null) {
            try {
                Intent i = Intent.parseUri(it.intentUri, Intent.URI_INTENT_SCHEME);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i, scaleUp(v));
                return;
            } catch (Exception ignored) {
                // cai para abrir o app
            }
        }
        AppRepo.App a = AppRepo.get(it.pkg);
        if (a != null) launch(a, v);
        else toast("App não encontrado");
    }

    // ------------------------------------------------------------------ Dock

    private void buildDock(String focusToken) {
        View focusedChild = dockRow.getFocusedChild();
        if (focusToken == null && focusedChild != null) focusToken = (String) focusedChild.getTag();
        boolean had = dockRow.hasFocus();
        dockRow.removeAllViews();
        for (String tok : prefs.favorites()) {
            if (Prefs.PS_TOKEN.equals(tok)) {
                String in = prefs.hdmiInput();
                String lab = in == null ? "PlayStation" : "PlayStation · " + TvInputs.label(this, in);
                dockRow.addView(tile(psCard(in), lab, tok, true));
            } else {
                AppRepo.App a = AppRepo.get(tok);
                if (a != null) dockRow.addView(tile(appCard(a, DW, DH), a.label, tok, true));
            }
        }
        // Gaveta (↓) e Ajustes (1º item da gaveta) não ficam mais na prateleira.

        if (had || focusToken != null && root.findFocus() == null) {
            View target = null;
            for (int i = 0; i < dockRow.getChildCount(); i++) {
                View c = dockRow.getChildAt(i);
                if (focusToken != null && focusToken.equals(c.getTag())) target = c;
            }
            if (target == null && dockRow.getChildCount() > 0) target = dockRow.getChildAt(0);
            if (target != null) target.requestFocus();
        }
    }

    private final View.OnKeyListener dockKeys = (v, code, e) -> {
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN) {
            showContinue(); // 1ª descida: Continue Assistindo (ou a gaveta, se ele estiver vazio)
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN
                && spWidget.getVisibility() == View.VISIBLE) {
            spPlay.requestFocus(); // ↑ na prateleira: widget do Spotify, já no play/pausa
            return true;
        }
        return false;
    };

    private final View.OnKeyListener contKeys = (v, code, e) -> {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            openDrawer(); // 2ª descida: gaveta de apps
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (nowItem != null) nowPlayBtn.requestFocus();
            else hideContinue(true);
            return true;
        }
        return false;
    };

    private final View.OnKeyListener nowKeys = (v, code, e) -> {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            hideContinue(true);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            ArrayList<View> fs = new ArrayList<>();
            if (contRail.getVisibility() == View.VISIBLE) contRow.addFocusables(fs, View.FOCUS_DOWN);
            if (!fs.isEmpty()) fs.get(0).requestFocus();
            else openDrawer();
            return true;
        }
        return false;
    };

    // ------------------------------------------------------------------ Tocando agora

    private void buildNowPlaying() {
        nowSection = new LinearLayout(this);
        nowSection.setOrientation(LinearLayout.VERTICAL);
        nowSection.setClipChildren(false);
        nowSection.setClipToPadding(false);
        nowSection.setVisibility(View.GONE);
        TextView label = Ui.text(this, "Tocando agora", 15, Ui.TEXT2, Ui.SEMI);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(Ui.dp(MARGIN));
        lp.topMargin = Ui.dp(22);
        nowSection.addView(label, lp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(Ui.dp(MARGIN), Ui.dp(14), Ui.dp(MARGIN), 0);

        // Capa + título: abre o app que está tocando.
        FocusCard info = new FocusCard(this, 18);
        info.focusScale = 1.04f;
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(20), Ui.dp(10));
        nowArt = new ImageView(this);
        nowArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        nowArt.setBackground(Ui.round(0x33FFFFFF, 12));
        nowArt.setClipToOutline(true);
        inner.addView(nowArt, new LinearLayout.LayoutParams(Ui.dp(60), Ui.dp(60)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        nowTitle = Ui.text(this, "", 17, Ui.WHITE, Ui.SEMI);
        nowSub = Ui.text(this, "", 13, Ui.TEXT2, Ui.REG);
        txt.addView(nowTitle);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(WRAP, WRAP);
        sp.topMargin = Ui.dp(4);
        txt.addView(nowSub, sp);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Ui.dp(340), WRAP);
        tl.setMarginStart(Ui.dp(14));
        inner.addView(txt, tl);
        info.addView(inner, new FrameLayout.LayoutParams(WRAP, WRAP));
        info.setOnClickListener(v -> {
            AppRepo.App a = nowItem == null ? null : AppRepo.get(nowItem.pkg);
            if (a != null) launch(a, v);
        });
        info.setOnKeyListener(nowKeys);
        row.addView(info, new LinearLayout.LayoutParams(WRAP, WRAP));

        row.addView(mediaButton(Glyph.PREV, KeyEvent.KEYCODE_MEDIA_PREVIOUS), mediaLp(28));
        nowPlayBtn = mediaButton(Glyph.PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        nowPlayGlyph = (Glyph) ((ImageView) nowPlayBtn.getChildAt(0)).getDrawable();
        row.addView(nowPlayBtn, mediaLp(18));
        row.addView(mediaButton(Glyph.NEXT, KeyEvent.KEYCODE_MEDIA_NEXT), mediaLp(18));
        nowSection.addView(row);
        contSection.addView(nowSection, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private LinearLayout.LayoutParams mediaLp(int startDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(56));
        lp.setMarginStart(Ui.dp(startDp));
        return lp;
    }

    private FocusCard mediaButton(int glyph, int keyCode) {
        FocusCard b = new FocusCard(this, 28);
        b.focusScale = 1.12f;
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Glyph(glyph, Ui.WHITE));
        b.addView(iv, new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER));
        b.setOnClickListener(v -> {
            sendMediaKey(keyCode);
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && nowItem != null) {
                nowItem.playing = !nowItem.playing; // resposta imediata; a leitura seguinte confirma
                nowPlayGlyph.setType(nowItem.playing ? Glyph.PAUSE : Glyph.PLAY, 3);
            }
            Bg.UI.postDelayed(() -> {
                if (!isDestroyed()) loadContinue(true);
            }, 900);
        });
        b.setOnKeyListener(nowKeys);
        return b;
    }

    /** Envia a tecla de mídia para a sessão ativa (Spotify, YouTube...): API pública, sem permissão extra. */
    private void sendMediaKey(int code) {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    private void bindNowPlaying(ContinueRepo.Item it) {
        boolean had = nowSection.hasFocus();
        nowItem = it;
        if (it == null) {
            nowSection.setVisibility(View.GONE);
            if (had) {
                ArrayList<View> fs = new ArrayList<>();
                if (contRail.getVisibility() == View.VISIBLE) contRow.addFocusables(fs, View.FOCUS_DOWN);
                if (!fs.isEmpty()) fs.get(0).requestFocus();
                else hideContinue(true);
            }
            return;
        }
        nowSection.setVisibility(View.VISIBLE);
        nowTitle.setText(it.title);
        nowSub.setText(it.subtitle);
        nowPlayGlyph.setType(it.playing ? Glyph.PAUSE : Glyph.PLAY, 3);
        AppRepo.App a = AppRepo.get(it.pkg);
        if (it.image != null) {
            Images.load(this, it.image, nowArt, Ui.dp(60), Ui.dp(60));
        } else {
            nowArt.setTag(null);
            Drawable own = a == null ? null : customLogo(a);
            if (own != null) nowArt.setImageDrawable(own);
            else if (a != null) AppRepo.visual(this, a, () -> nowArt.setImageDrawable(AppRepo.copy(a.icon)));
        }
    }

    // ------------------------------------------------------------------ Widget do Spotify (acima do Dock)

    private void buildSpotify() {
        spWidget = new LinearLayout(this);
        spWidget.setOrientation(LinearLayout.HORIZONTAL);
        spWidget.setGravity(Gravity.CENTER_VERTICAL);
        spWidget.setClipChildren(false);
        spWidget.setClipToPadding(false);
        // Preto translúcido, borda fina de 1px e cantos bem arredondados (pílula).
        spWidget.setBackground(Ui.glass(0xA60A0A0C, 0x1FFFFFFF, 34));
        spWidget.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(22), Ui.dp(12));
        spWidget.setVisibility(View.GONE);

        // Capa + faixa + artista: abre o Spotify.
        spInfo = new FocusCard(this, 22);
        spInfo.focusScale = 1.03f;
        spInfo.setFill(0x00FFFFFF, 0x1AFFFFFF);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(14), Ui.dp(6));
        spArt = new ImageView(this);
        spArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        spArt.setBackground(Ui.round(0x26FFFFFF, 14));
        spArt.setClipToOutline(true);
        inner.addView(spArt, new LinearLayout.LayoutParams(Ui.dp(68), Ui.dp(68)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        spTitle = Ui.text(this, "", 20, Ui.WHITE, Ui.SEMI);
        spSub = Ui.text(this, "", 15, Ui.TEXT2, Ui.MED);
        txt.addView(spTitle);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(WRAP, WRAP);
        sp.topMargin = Ui.dp(6);
        txt.addView(spSub, sp);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Ui.dp(250), WRAP);
        tl.setMarginStart(Ui.dp(16));
        inner.addView(txt, tl);
        spInfo.addView(inner, new FrameLayout.LayoutParams(WRAP, WRAP));
        spInfo.setOnClickListener(this::openSpotify);
        spWidget.addView(spInfo, new LinearLayout.LayoutParams(WRAP, WRAP));

        FocusCard prev = spButton(Glyph.PREV, KeyEvent.KEYCODE_MEDIA_PREVIOUS, 52, false);
        spWidget.addView(prev, spLp(52, 18));
        spPlay = spButton(Glyph.PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 60, true);
        spPlayGlyph = (Glyph) ((ImageView) spPlay.getChildAt(0)).getDrawable();
        spWidget.addView(spPlay, spLp(60, 12));
        spNext = spButton(Glyph.NEXT, KeyEvent.KEYCODE_MEDIA_NEXT, 52, false);
        spWidget.addView(spNext, spLp(52, 12));

        ImageView logo = new ImageView(this);
        logo.setImageDrawable(new Glyph(Glyph.SPOTIFY, 0xE6FFFFFF));
        spWidget.addView(logo, spLp(36, 22));

        for (View v : new View[]{spInfo, prev, spPlay, spNext}) {
            v.setOnKeyListener(spKeys);
            v.setOnFocusChangeListener((x, f) -> {
                if (f) setHero(null);
            });
        }
    }

    private LinearLayout.LayoutParams spLp(int sizeDp, int startDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp));
        lp.setMarginStart(Ui.dp(startDp));
        return lp;
    }

    private FocusCard spButton(int glyph, int keyCode, int sizeDp, boolean solid) {
        FocusCard b = new FocusCard(this, sizeDp / 2f);
        b.focusScale = 1.12f;
        // Play/pausa: círculo branco com o símbolo escuro; anterior/próximo: só o símbolo.
        if (solid) b.setFill(0xE6FFFFFF, 0xFFFFFFFF);
        else b.setFill(0x00FFFFFF, 0x26FFFFFF);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Glyph(glyph, solid ? 0xFF111114 : 0xF2FFFFFF));
        int g = solid ? 26 : 28;
        b.addView(iv, new FrameLayout.LayoutParams(Ui.dp(g), Ui.dp(g), Gravity.CENTER));
        b.setOnClickListener(v -> spotifyKey(keyCode, v));
        return b;
    }

    private void spotifyKey(int keyCode, View v) {
        ContinueRepo.Item it = spItem;
        boolean live = it != null && it.when != 0;
        if (!live && keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            // Sem sessão: tenta acordar o Spotify com "play"; se ele não responder, abre o app.
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY);
            Context app = getApplicationContext();
            Bg.UI.postDelayed(() -> Bg.run(() -> {
                MediaHistory.poll(app);
                ContinueRepo.Item now = MediaHistory.spotify(app, SPOTIFY_PKG);
                Bg.ui(() -> {
                    if (isDestroyed()) return;
                    bindSpotify(now);
                    if (now.when == 0 && resumed) openSpotify(v);
                });
            }), 1500);
            return;
        }
        if (!live) {
            openSpotify(v);
            return;
        }
        sendMediaKey(keyCode);
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            it.playing = !it.playing; // resposta imediata; a leitura seguinte confirma
            spPlayGlyph.setType(it.playing ? Glyph.PAUSE : Glyph.PLAY, 3);
        }
        Bg.UI.postDelayed(() -> {
            if (!isDestroyed()) refreshMedia();
        }, 900);
    }

    private void openSpotify(View v) {
        AppRepo.App a = AppRepo.get(spItem != null ? spItem.pkg : SPOTIFY_PKG);
        if (a == null) a = spotifyApp();
        if (a != null) launch(a, v);
        else toast("Spotify não encontrado");
    }

    private static AppRepo.App spotifyApp() {
        AppRepo.App a = AppRepo.get(SPOTIFY_PKG);
        if (a != null) return a;
        for (AppRepo.App x : AppRepo.all()) if (MediaHistory.isSpotify(x.pkg)) return x;
        return null;
    }

    private final View.OnKeyListener spKeys = (v, code, e) -> {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (lastDock != null && lastDock.getParent() == dockRow) lastDock.requestFocus();
            else if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
            return true;
        }
        // Nada acima do widget; nas pontas o foco não escapa.
        if (code == KeyEvent.KEYCODE_DPAD_UP) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && v == spInfo) return true;
        return code == KeyEvent.KEYCODE_DPAD_RIGHT && v == spNext;
    };

    /** Leitura leve só das sessões de mídia (sem o Watch Next): widget do Spotify e "Tocando agora". */
    private void refreshMedia() {
        Context app = getApplicationContext();
        Bg.run(() -> {
            MediaHistory.poll(app);
            ContinueRepo.Item now = MediaHistory.nowPlaying(app);
            ContinueRepo.Item sp = MediaHistory.spotify(app, SPOTIFY_PKG);
            Bg.ui(() -> {
                if (isDestroyed()) return;
                bindNowPlaying(now);
                bindSpotify(sp);
            });
        });
    }

    /** Com a tela inicial à vista, acompanha a faixa: a cada 5 s tocando, 20 s parado. */
    private final Runnable spTick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            boolean live = spItem != null && spItem.when != 0 && spItem.playing;
            if (saver == null && spWidget.getVisibility() == View.VISIBLE) refreshMedia();
            Bg.UI.postDelayed(this, live ? 5000 : 20000);
        }
    };

    private void bindSpotify(ContinueRepo.Item it) {
        spItem = it;
        AppRepo.App a = it == null ? null : AppRepo.get(it.pkg);
        if (a == null) a = spotifyApp();
        boolean show = prefs.spotifyWidget() && a != null && MediaHistory.allowed(this);
        if (!show) {
            if (spWidget.hasFocus()) {
                if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
            }
            spWidget.setVisibility(View.GONE);
            return;
        }
        spWidget.setVisibility(View.VISIBLE);
        boolean has = it != null && it.title != null;
        spTitle.setText(has ? it.title : "Spotify");
        spSub.setText(has ? (it.subtitle == null ? a.label : it.subtitle) : "Nada tocando");
        spPlayGlyph.setType(has && it.playing ? Glyph.PAUSE : Glyph.PLAY, 3);
        String art = has ? it.image : null;
        String key = art != null ? art : "app:" + a.pkg;
        if (key.equals(spArtKey)) return;
        spArtKey = key;
        if (art != null) {
            Images.load(this, art, spArt, Ui.dp(68), Ui.dp(68));
        } else {
            spArt.setTag(null);
            Drawable own = customLogo(a);
            AppRepo.App app = a;
            if (own != null) spArt.setImageDrawable(own);
            else AppRepo.visual(this, app, () -> spArt.setImageDrawable(AppRepo.copy(app.icon)));
        }
    }

    private View tile(FocusCard card, String label, String token, boolean menu) {
        // O nome fica fora da área do tile (desenhado abaixo dele), assim o card fica centrado na prateleira.
        int cw = Ui.dp(DW), ch = Ui.dp(DH);
        FrameLayout w = new FrameLayout(this);
        w.setClipChildren(false);
        w.setClipToPadding(false);
        w.setTag(token);
        w.addView(card, new FrameLayout.LayoutParams(cw, ch));
        TextView t = Ui.text(this, label, 14, Ui.WHITE, Ui.MED);
        t.setGravity(Gravity.CENTER);
        t.setAlpha(0f);
        t.setTranslationY(-Ui.dp(4));
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(cw + Ui.dp(40), WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tp.topMargin = ch + Ui.dp(14);
        w.addView(t, tp);
        card.setOnFocusChangeListener((v, f) -> {
            t.animate().alpha(f ? 1f : 0f).translationY(f ? 0f : -Ui.dp(4))
                    .setDuration(Ui.DUR).setInterpolator(Ui.OUT).start();
            if (f) {
                heroForToken(token);
                lastDock = w;
            }
        });
        card.setOnKeyListener(dockKeys);
        if (menu) {
            card.setOnLongClickListener(v -> {
                dockMenu(token);
                return true;
            });
        }
        w.setLayoutParams(gridSlot());
        return w;
    }

    /** Mesma grade para a prateleira e a prévia: tiles DW x DH com GAP/2 de cada lado. */
    private LinearLayout.LayoutParams gridSlot() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(DW), Ui.dp(DH));
        lp.setMarginStart(Ui.dp(GAP / 2f));
        lp.setMarginEnd(Ui.dp(GAP / 2f));
        return lp;
    }

    private FocusCard appCard(AppRepo.App a, int w, int h) {
        FocusCard card = new FocusCard(this, h >= 90 ? 18 : 16);
        card.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(w), Ui.dp(h)));
        ImageView img = new ImageView(this);
        card.addView(img, new FrameLayout.LayoutParams(MATCH, MATCH));
        Drawable own = customLogo(a);
        if (own != null) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP); // cobre o card inteiro, sem faixas laterais
            img.setImageDrawable(own);
        } else {
            AppRepo.visual(this, a, () -> setAppArt(img, a, h));
        }
        card.setOnClickListener(v -> launch(a, v));
        return card;
    }

    private FocusCard glyphCard(int glyph, View.OnClickListener click) {
        FocusCard card = new FocusCard(this, 18);
        card.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(DH), Ui.dp(DH)));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Glyph(glyph, Ui.WHITE));
        card.addView(iv, new FrameLayout.LayoutParams(Ui.dp(32), Ui.dp(32), Gravity.CENTER));
        card.setOnClickListener(click);
        return card;
    }

    private FocusCard psCard(String inputId) {
        FocusCard card = new FocusCard(this, 18);
        card.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(DW), Ui.dp(DH)));
        View g = new View(this);
        g.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1C2444, 0xFF0A0D18}));
        card.addView(g, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Drawable official = customLogo("playstation");
        if (official != null) {
            // Logo fornecido pelo usuário em launcher/assets/logos/ (não vem no repositório).
            logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            logo.setImageDrawable(official);
            col.addView(logo, new LinearLayout.LayoutParams(MATCH, MATCH));
        } else {
            logo.setImageDrawable(new Glyph(Glyph.CONTROLLER, Ui.WHITE));
            col.addView(logo, new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34)));
            TextView name = Ui.text(this, "PlayStation", 14, Ui.WHITE, Ui.SEMI);
            name.setLetterSpacing(0.02f);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(WRAP, WRAP);
            np.topMargin = Ui.dp(6);
            col.addView(name, np);
            TextView sub = Ui.text(this, inputId == null ? "Escolher entrada" : TvInputs.label(this, inputId), 11, Ui.TEXT3, Ui.REG);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(WRAP, WRAP);
            sp.topMargin = Ui.dp(2);
            col.addView(sub, sp);
        }
        card.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        card.setOnClickListener(v -> openPlayStation());
        return card;
    }

    private static final java.util.Map<String, Drawable> LOGOS = new java.util.HashMap<>();

    /**
     * Arte própria do usuário em launcher/assets/logos/<nome>.(png|webp|jpg), onde <nome> é o pacote
     * (ex.: com.spotify.tv.android) ou o nome do app só com letras e números (ex.: spotify, omniplay, playstation).
     * Os arquivos não vão para o repositório. Retorna null se não houver.
     */
    private Drawable customLogo(String key) {
        if (key == null || key.isEmpty()) return null;
        Drawable d;
        if (LOGOS.containsKey(key)) {
            d = LOGOS.get(key);
        } else {
            d = null;
            // O aapt2 do Windows grava subpastas de assets com "\\" no nome; tenta os dois separadores.
            for (String name : new String[]{"logos/" + key + ".png", "logos\\" + key + ".png", "logos/" + key + ".webp",
                    "logos\\" + key + ".webp", "logos/" + key + ".jpg", "logos\\" + key + ".jpg"}) {
                try (java.io.InputStream in = getAssets().open(name)) {
                    Bitmap b = android.graphics.BitmapFactory.decodeStream(in);
                    if (b != null) {
                        d = new android.graphics.drawable.BitmapDrawable(getResources(), b);
                        break;
                    }
                } catch (java.io.IOException ignored) {
                    // não existe nesse formato
                }
            }
            LOGOS.put(key, d);
        }
        return d == null ? null : d.getConstantState().newDrawable();
    }

    private Drawable customLogo(AppRepo.App a) {
        Drawable d = customLogo(a.pkg);
        if (d == null) d = customLogo(a.label.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", ""));
        return d;
    }

    private void dockMenu(String token) {
        boolean ps = Prefs.PS_TOKEN.equals(token);
        AppRepo.App app = ps ? null : AppRepo.get(token);
        String title = ps ? "PlayStation" : app == null ? token : app.label;
        String[] opts = {"Mover para a esquerda", "Mover para a direita", "Remover do Dock",
                ps ? "Escolher entrada HDMI" : "Informações do app"};
        showSheet(title, opts, i -> {
            List<String> favs = prefs.favorites();
            int idx = favs.indexOf(token);
            if (i == 0 && idx > 0) {
                favs.remove(idx);
                favs.add(idx - 1, token);
                prefs.setFavorites(favs);
            } else if (i == 1 && idx >= 0 && idx < favs.size() - 1) {
                favs.remove(idx);
                favs.add(idx + 1, token);
                prefs.setFavorites(favs);
            } else if (i == 2) {
                favs.remove(token);
                prefs.setFavorites(favs);
            } else if (i == 3) {
                if (ps) openSettings("hdmi");
                else appInfo(token);
            }
        });
    }

    private Set<String> dockPackages() {
        Set<String> s = new HashSet<>(prefs.favorites());
        String iptv = prefs.iptv();
        if (iptv != null) s.add(iptv);
        return s;
    }

    // ------------------------------------------------------------------ ações

    private void launch(AppRepo.App a, View v) {
        try {
            startActivity(AppRepo.intent(a), scaleUp(v));
        } catch (RuntimeException e) {
            toast("Não foi possível abrir " + a.label);
        }
    }

    private Bundle scaleUp(View v) {
        if (v == null || v.getWidth() == 0) return null;
        return ActivityOptions.makeScaleUpAnimation(v, 0, 0, v.getWidth(), v.getHeight()).toBundle();
    }

    private void openPlayStation() {
        String id = prefs.hdmiInput();
        if (id == null) {
            id = TvInputs.guess(this, PS_DEFAULT_PORT);
            if (id != null) prefs.setHdmiInput(id);
        }
        if (id == null) {
            toast("Escolha a entrada HDMI do PlayStation");
            openSettings("hdmi");
            return;
        }
        if (!TvInputs.open(this, id)) toast("A TV não aceitou a troca direta de entrada");
    }

    private void openSettings(String page) {
        Intent i = new Intent(this, SettingsActivity.class);
        if (page != null) i.putExtra(SettingsActivity.EXTRA_PAGE, page);
        startActivity(i);
        overridePendingTransition(0, 0);
    }

    private void appInfo(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            toast("Tela de informações indisponível nesta TV");
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ gaveta de apps

    private void openDrawer() {
        if (drawerOpen || sheet != null) return;
        drawerOpen = true;
        focusBeforeDrawer = root.findFocus();
        if (drawer == null) buildDrawerShell();
        populateDrawer(null);
        drawer.setVisibility(View.VISIBLE);
        drawer.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        drawer.setAlpha(0f);
        drawer.setTranslationY(Ui.dp(56));
        drawer.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(Ui.OUT).start();
        home.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(240).setInterpolator(Ui.OUT).start();
        focusFirstIn(drawerList);
        home.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        aurora.stop(); // a gaveta cobre o fundo: não precisa animar
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        home.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (focusBeforeDrawer != null && focusBeforeDrawer.isAttachedToWindow()) focusBeforeDrawer.requestFocus();
        else if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
        drawer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        home.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ui.OUT).start();
        aurora.start();
        drawer.animate().alpha(0f).translationY(Ui.dp(56)).setDuration(220).setInterpolator(Ui.OUT).withEndAction(() -> {
            if (drawerOpen) return;
            drawer.setVisibility(View.GONE);
            drawerList.removeAllViews(); // libera as views (e bitmaps) da gaveta
            AppRepo.trim(dockPackages());
        }).start();
    }

    private void buildDrawerShell() {
        drawer = new FrameLayout(this);
        drawer.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xD905060A, 0xF205060A}));
        Rows.VScroll sc = new Rows.VScroll(this);
        drawer.addView(sc, new FrameLayout.LayoutParams(MATCH, MATCH));
        drawerList = new LinearLayout(this);
        drawerList.setOrientation(LinearLayout.VERTICAL);
        drawerList.setClipChildren(false);
        drawerList.setClipToPadding(false);
        drawerList.setPadding(Ui.dp(MARGIN), Ui.dp(84), Ui.dp(MARGIN), Ui.dp(48));
        sc.addView(drawerList, new FrameLayout.LayoutParams(MATCH, WRAP));
        drawer.setVisibility(View.GONE);
        root.addView(drawer, root.indexOfChild(bar), new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void populateDrawer(String focusPkg) {
        drawerList.removeAllViews();
        drawerList.addView(Ui.text(this, "Apps", 30, Ui.WHITE, Ui.BOLD));
        Set<String> hidden = prefs.hidden();
        List<AppRepo.App> list = new ArrayList<>();
        for (AppRepo.App a : AppRepo.all()) if (!hidden.contains(a.pkg)) list.add(a);

        LinearLayout row = null;
        View toFocus = null;
        int total = list.size() + 1; // +1 = Ajustes do Lumen no começo
        for (int i = 0; i < total; i++) {
            if (i % COLS == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                row.setPadding(0, Ui.dp(20), 0, Ui.dp(4));
                drawerList.addView(row);
            }
            if (i == 0) {
                row.addView(settingsTile());
                continue;
            }
            AppRepo.App a = list.get(i - 1);
            View t = drawerTile(a, i < COLS);
            row.addView(t);
            if (a.pkg.equals(focusPkg)) toFocus = t;
        }
        String foot = list.isEmpty() ? "Nenhum app encontrado." : hidden.isEmpty() ? null
                : hidden.size() + (hidden.size() == 1 ? " app oculto" : " apps ocultos") + " · reexiba em Ajustes › Apps ocultos";
        if (foot != null) {
            TextView f = Ui.text(this, foot, 13, Ui.TEXT3, Ui.REG);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(WRAP, WRAP);
            fp.topMargin = Ui.dp(28);
            drawerList.addView(f, fp);
        }
        if (toFocus != null) toFocus.requestFocus();
        else if (drawerOpen && drawerList.findFocus() == null) focusFirstIn(drawerList);
    }

    private View drawerTile(AppRepo.App a, boolean firstRow) {
        FocusCard card = appCard(a, AW, AH);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setGravity(Gravity.CENTER_HORIZONTAL);
        w.setClipChildren(false);
        w.addView(card);
        TextView label = Ui.text(this, a.label, 13, Ui.TEXT2, Ui.MED);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(AW), WRAP);
        lp.topMargin = Ui.dp(12);
        w.addView(label, lp);
        card.setOnFocusChangeListener((v, f) -> {
            label.setTextColor(f ? Ui.WHITE : Ui.TEXT2);
            label.animate().translationY(f ? Ui.dp(3) : 0f).setDuration(Ui.DUR).setInterpolator(Ui.OUT).start();
        });
        card.setOnLongClickListener(v -> {
            drawerMenu(a);
            return true;
        });
        if (firstRow) {
            card.setOnKeyListener((v, code, e) -> {
                if (code == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN) {
                    closeDrawer();
                    return true;
                }
                return false;
            });
        }
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(WRAP, WRAP);
        wp.setMarginEnd(Ui.dp(24));
        w.setLayoutParams(wp);
        return w;
    }

    private View settingsTile() {
        FocusCard card = new FocusCard(this, 16);
        card.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(AW), Ui.dp(AH)));
        card.setFill(0x332A2F3A, 0x55FFFFFF);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Glyph(Glyph.GEAR, Ui.WHITE));
        card.addView(iv, new FrameLayout.LayoutParams(Ui.dp(34), Ui.dp(34), Gravity.CENTER));
        card.setOnClickListener(v -> openSettings(null));
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setGravity(Gravity.CENTER_HORIZONTAL);
        w.setClipChildren(false);
        w.addView(card);
        TextView label = Ui.text(this, "Ajustes", 13, Ui.TEXT2, Ui.MED);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(AW), WRAP);
        lp.topMargin = Ui.dp(12);
        w.addView(label, lp);
        card.setOnFocusChangeListener((v, f) -> {
            label.setTextColor(f ? Ui.WHITE : Ui.TEXT2);
            label.animate().translationY(f ? Ui.dp(3) : 0f).setDuration(Ui.DUR).setInterpolator(Ui.OUT).start();
        });
        card.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN) {
                closeDrawer();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(WRAP, WRAP);
        wp.setMarginEnd(Ui.dp(24));
        w.setLayoutParams(wp);
        return w;
    }

    private void drawerMenu(AppRepo.App a) {
        boolean inDock = prefs.favorites().contains(a.pkg);
        String[] opts = {inDock ? "Remover do Dock" : "Adicionar ao Dock", "Ocultar da gaveta", "Informações do app"};
        showSheet(a.label, opts, i -> {
            if (i == 0) {
                List<String> favs = prefs.favorites();
                if (inDock) favs.remove(a.pkg);
                else favs.add(a.pkg);
                prefs.setFavorites(favs);
                toast(inDock ? "Removido do Dock" : "Adicionado ao Dock");
            } else if (i == 1) {
                Set<String> hidden = prefs.hidden();
                hidden.add(a.pkg);
                prefs.setHidden(hidden);
                String neighbor = null;
                List<AppRepo.App> all = AppRepo.all();
                int idx = all.indexOf(a);
                for (int k = idx + 1; k < all.size() && neighbor == null; k++) if (!hidden.contains(all.get(k).pkg)) neighbor = all.get(k).pkg;
                for (int k = idx - 1; k >= 0 && neighbor == null; k--) if (!hidden.contains(all.get(k).pkg)) neighbor = all.get(k).pkg;
                populateDrawer(neighbor);
            } else {
                appInfo(a.pkg);
            }
        });
    }

    private static void focusFirstIn(ViewGroup g) {
        ArrayList<View> fs = g.getFocusables(View.FOCUS_DOWN);
        if (!fs.isEmpty()) fs.get(0).requestFocus();
    }

    // ------------------------------------------------------------------ menu de ações (sheet)

    private void showSheet(String title, String[] opts, IntConsumer cb) {
        if (sheet != null) return;
        focusBeforeSheet = root.findFocus();
        FrameLayout s = new FrameLayout(this);
        s.setBackgroundColor(0x99000000);
        s.setClickable(true);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClipChildren(false);
        panel.setBackground(Ui.glass(0xF01C1C1F, 0x26FFFFFF, 26));
        panel.setPadding(Ui.dp(16), Ui.dp(18), Ui.dp(16), Ui.dp(16));
        panel.setElevation(Ui.dp(24));
        TextView t = Ui.text(this, title, 15, Ui.TEXT3, Ui.SEMI);
        t.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(10));
        panel.addView(t);
        View first = null;
        for (int i = 0; i < opts.length; i++) {
            MenuRow r = new MenuRow(this, opts[i]);
            final int idx = i;
            r.setOnClickListener(v -> {
                closeSheet();
                cb.accept(idx);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = Ui.dp(4);
            panel.addView(r, lp);
            if (first == null) first = r;
        }
        s.addView(panel, new FrameLayout.LayoutParams(Ui.dp(460), WRAP, Gravity.CENTER));
        sheet = s;
        root.addView(s, new FrameLayout.LayoutParams(MATCH, MATCH));
        if (first != null) first.requestFocus();
        home.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (drawer != null) drawer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        s.setAlpha(0f);
        s.animate().alpha(1f).setDuration(200).setInterpolator(Ui.OUT).start();
        panel.setScaleX(0.94f);
        panel.setScaleY(0.94f);
        panel.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ui.SPRING).start();
    }

    private void closeSheet() {
        if (sheet == null) return;
        FrameLayout s = sheet;
        sheet = null;
        if (drawerOpen) drawer.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        else home.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (focusBeforeSheet != null && focusBeforeSheet.isAttachedToWindow()) focusBeforeSheet.requestFocus();
        s.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        s.animate().alpha(0f).setDuration(160).setInterpolator(Ui.OUT).withEndAction(() -> root.removeView(s)).start();
    }

    // ------------------------------------------------------------------ papel de parede

    static File adbWallpaper(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return null;
        for (String n : new String[]{"wallpaper.jpg", "wallpaper.png", "wallpaper.webp"}) {
            File f = new File(dir, n);
            if (f.isFile()) return f;
        }
        return null;
    }

    private boolean isResumedCompat() {
        return getWindow() != null && getWindow().getDecorView().isShown() && !isFinishing();
    }

    static File customWallpaper(Context c) { return new File(c.getFilesDir(), "custom_wallpaper"); }

    private void applyWallpaper() {
        int w = prefs.wallpaper();
        int token = ++wallToken;
        if (w == Prefs.WALL_AURORA) {
            setWall(new android.graphics.drawable.ColorDrawable(AuroraView.BASE));
            aurora.setVisibility(View.VISIBLE);
            if (hasWindowFocus() || isResumedCompat()) aurora.start();
            return;
        }
        aurora.stop();
        aurora.setVisibility(View.GONE);
        if (w < WallpaperDrawable.COUNT) {
            setWall(new WallpaperDrawable(w, null));
            return;
        }
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int sw = Math.max(dm.widthPixels, dm.heightPixels), sh = Math.min(dm.widthPixels, dm.heightPixels);
        Context app = getApplicationContext();
        Bg.run(() -> {
            File f = w == Prefs.WALL_ADB ? adbWallpaper(app) : customWallpaper(app);
            Bitmap b = f != null && f.isFile() ? Images.decodeCover(app, Uri.fromFile(f), sw, sh) : null;
            Bg.ui(() -> {
                if (token != wallToken || isDestroyed()) return;
                if (b == null) toast("Não foi possível abrir a imagem; usando o papel de parede padrão");
                setWall(b == null ? new WallpaperDrawable(0, null) : new WallpaperDrawable(0, b));
            });
        });
    }

    private void setWall(Drawable next) {
        if (currentWall == null) {
            getWindow().setBackgroundDrawable(next);
        } else {
            TransitionDrawable t = new TransitionDrawable(new Drawable[]{currentWall, next});
            t.setCrossFadeEnabled(true);
            getWindow().setBackgroundDrawable(t);
            t.startTransition(420);
            int token = wallToken;
            Bg.UI.postDelayed(() -> {
                if (token == wallToken && !isDestroyed()) getWindow().setBackgroundDrawable(next);
            }, 480);
        }
        currentWall = next;
    }
}
