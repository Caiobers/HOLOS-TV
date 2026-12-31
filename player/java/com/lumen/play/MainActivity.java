package com.lumen.play;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Epg;
import com.lumen.play.data.Media;
import com.lumen.play.data.Profiles;
import com.lumen.play.data.Prefs;
import com.lumen.play.data.Store;
import com.lumen.play.data.Users;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Ambient;
import com.lumen.play.design.NavBar;
import com.lumen.play.design.Theme;
import com.lumen.play.screens.CatalogScreen;
import com.lumen.play.screens.HomeScreen;
import com.lumen.play.screens.LiveScreen;
import com.lumen.play.screens.MyListScreen;
import com.lumen.play.screens.MovieScreen;
import com.lumen.play.screens.SearchScreen;
import com.lumen.play.screens.WhoScreen;
import com.lumen.play.screens.PinScreen;
import com.lumen.play.screens.Screen;
import com.lumen.play.screens.SeriesScreen;
import com.lumen.play.screens.SettingsScreen;
import com.lumen.play.util.Bg;
import com.lumen.play.util.WatchNext;

/** Casca do app: fundo ambiente, barra de abas flutuante, a tela da aba atual e a sincronização da lista. */
public final class MainActivity extends Activity implements Screen.Host, NavBar.Listener {

    private final Ambient ambient = new Ambient();
    private final Screen[] screens = new Screen[NavBar.TABS.length];
    private FrameLayout root, stage;
    private NavBar nav;
    private TextView hud;
    private Screen current;
    /** Página sobreposta (série) por cima da aba atual. */
    private Screen overlay;
    private View overlayReturnFocus;
    /** O "Quem está assistindo?" atual fecha o app no Voltar (aberto ao iniciar ou pelo Voltar no Início). */
    private boolean whoExits;
    private static boolean syncing;
    private static String syncStatus = "";

    /** Celular/tablet: mesma interface da TV, com a escala ajustada à tela (na TV não muda nada). */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(com.lumen.play.util.Device.scaled(base));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);

        root = new FrameLayout(this);
        root.setBackground(ambient);
        root.setClipChildren(false);

        stage = new FrameLayout(this);
        stage.setClipChildren(false);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));

        nav = new NavBar(this);
        nav.setListener(this);
        nav.setOnAvatar(() -> showWho(false));
        nav.setOnCast(() -> showOverlay(new com.lumen.play.screens.CastScreen(this, this, null, 0), true));
        // Recebe "Transmitir" do Holos TV no iPad enquanto o app está aberto.
        if (com.lumen.play.util.Device.isTv(this)) com.lumen.play.util.CastServer.start(this);
        refreshNavUser();
        root.addView(nav, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        hud = Theme.text(this, "", Theme.T_BODY, Theme.TEXT, Theme.MED);
        hud.setPadding(Theme.dp(22), Theme.dp(13), Theme.dp(22), Theme.dp(13));
        hud.setBackground(Theme.glass(0xD916161B, 0x33FFFFFF, Theme.R_PILL));
        hud.setElevation(Theme.dp(16));
        hud.setAlpha(0f);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = Theme.dp(36);
        root.addView(hud, hl);

        setContentView(root);
        int first = Store.configured(this) ? NavBar.HOME : NavBar.SETTINGS;
        if (first != NavBar.HOME) nav.select(first, false);
        show(first, false);
        root.post(() -> current.defaultFocus().requestFocus());

        if (Store.configured(this)) Bg.run(() -> {
            Db db = Db.get(this);
            // Primeira vez (ou lista vazia): baixa já. Lista velha: espera a TV ficar parada (idleUpdate).
            boolean none = db.count(Db.LIVE) + db.count(Db.VOD) == 0;
            boolean noGuide = !none && !Store.epgUrl(this).isEmpty() && Store.lastEpg(this) == 0;
            Bg.ui(() -> {
                if (isFinishing()) return;
                if (none) sync();
                else if (noGuide) refreshGuide(true);
            });
        });
        // Lista baixada por uma versão antiga do app: junta as versões de cada título e redesenha.
        Bg.thread(() -> {
            if (Db.get(this).mergePending()) Bg.ui(this::refreshAll);
        });
        com.lumen.play.util.Nightly.schedule(this); // atualização da madrugada
        Bg.run(() -> android.util.Log.i("HolosArt", Db.get(this).artReport()));
        handleIntent(getIntent());
        if (b == null && !WatchNext.ACTION_RESUME.equals(getIntent().getAction()) && !getIntent().getBooleanExtra("sameUser", false) && !getIntent().getBooleanExtra("configured", false)
                && Users.askOnStart(this) && Store.configured(this)) showWho(true);
        if (Users.needsName(this)) root.post(this::askFirstName);
    }

    /** Versão solta, primeiro acesso: cria e nomeia a primeira pessoa (dá para mudar depois em Ajustes › Pessoas). */
    private void askFirstName() {
        if (!Users.needsName(this) || overlay != null) return;
        openPopup(new com.lumen.play.screens.InputScreen(this, this, "Bem-vindo! Como você se chama?", "", v -> {
            Users.rename(this, Users.active(this), v);
            hint("Olá, " + Users.name(this, Users.active(this)) + "! Em Ajustes › Pessoas dá para criar mais pessoas.");
            refreshAll();
        }));
    }

    @Override
    public PinScreen askPin(String title, String subtitle, PinScreen.Listener l) {
        PinScreen p = new PinScreen(this, title, subtitle, l, this::closeOverlay);
        showOverlay(p);
        return p;
    }

    @Override
    public void closePopup() { closeOverlay(); }

    @Override
    public void userChanged() {
        refreshNavUser();
        for (Screen s : screens) if (s != null) s.onUserChanged();
        checkNewEpisodes();
    }

    @Override
    public void refreshAll() {
        refreshNavUser();
        for (Screen s : screens) if (s != null) s.onCatalogChanged();
        checkNewEpisodes();
    }

    @Override
    public void refreshLists() {
        for (Screen s : screens) if (s != null) s.onListsChanged();
        checkNewEpisodes();
    }

    /** Novos episódios das séries acompanhadas, em segundo plano (só consulta as que faltam desde a última atualização). */
    private void checkNewEpisodes() {
        final android.content.Context app = getApplicationContext();
        Bg.thread(() -> {
            if (!com.lumen.play.data.NewEps.check(app)) return;
            Bg.ui(() -> {
                for (Screen s : screens) if (s != null) s.onNewEpisodes();
            });
        });
    }

    /** "Quem está assistindo?" Trocar de pessoa recarrega favoritos, Minha Lista e Continuar Assistindo. */
    @Override
    public void chooseUser() { showWho(false); }

    /** Avatar do canto esquerdo da barra = pessoa ativa. */
    private void refreshNavUser() {
        String id = Users.active(this);
        if (id != null) nav.setUser(Users.name(this, id), Users.color(this, id));
    }

    private void showWho(boolean exitOnBack) {
        showOverlay(new WhoScreen(this, id -> {
            boolean changed = !id.equals(Users.active(this));
            Users.setActive(this, id);
            closeOverlay();
            if (changed) userChanged();
            else refreshNavUser();
            hint("Olá, " + Users.name(this, id) + "!");
        }));
        whoExits = exitOnBack;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    /** Vindo do configurar-player.ps1 (via ConfigActivity): mostra Ajustes e baixa a lista nova. */
    private void handleIntent(Intent i) {
        if (i != null && WatchNext.ACTION_RESUME.equals(i.getAction())) {
            resumeFromHome(i);
            return;
        }
        if (i == null || !i.getBooleanExtra("configured", false)) return;
        i.removeExtra("configured");
        closeOverlay();
        nav.select(NavBar.SETTINGS, false);
        show(NavBar.SETTINGS, true);
        hint("Lista recebida pelo notebook. Baixando…");
        sync();
    }

    /** Clique no "Continuar assistindo" da tela inicial da TV: troca para a pessoa dona do item e retoma. */
    private void resumeFromHome(Intent i) {
        String key = i.getStringExtra(WatchNext.EXTRA_KEY), usr = i.getStringExtra(WatchNext.EXTRA_USER);
        if (key == null) return;
        if (usr != null && Users.all(this).contains(usr) && !usr.equals(Users.active(this))) {
            Users.setActive(this, usr);
            userChanged();
        }
        closeOverlay();
        Bg.run(() -> {
            com.lumen.play.data.Media m = Db.get(this).resumeItem(key);
            Bg.ui(() -> {
                if (m == null) {
                    WatchNext.remove(this, key);
                    hint("Este vídeo não está mais na sua lista.");
                } else {
                    playVod(m);
                }
            });
        });
    }

    private Screen screen(int i) {
        if (screens[i] != null) return screens[i];
        Screen s;
        switch (i) {
            case NavBar.HOME:
                s = new HomeScreen(this, this);
                break;
            case NavBar.MYLIST:
                s = new MyListScreen(this, this);
                break;
            case NavBar.LIVE:
                s = new LiveScreen(this, this);
                break;
            case NavBar.MOVIES:
                s = new CatalogScreen(this, this, Db.VOD);
                break;
            case NavBar.SERIES:
                s = new CatalogScreen(this, this, Db.SERIES);
                break;
            case NavBar.SEARCH:
                s = new SearchScreen(this, this);
                break;
            default:
                s = new SettingsScreen(this, this);
        }
        screens[i] = s;
        return s;
    }

    private void show(int i, boolean animate) {
        Screen next = screen(i);
        if (next == current) return;
        if (current != null) {
            current.onHide();
            final View old = current.view();
            old.animate().alpha(0f).setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT)
                    .withEndAction(() -> {
                        if (current == null || current.view() != old) stage.removeView(old);
                    }).start();
        }
        current = next;
        View v = next.view();
        v.animate().cancel();
        if (v.getParent() == null) stage.addView(v, new FrameLayout.LayoutParams(-1, -1));
        if (animate) {
            v.setAlpha(0f);
            v.setTranslationY(Theme.dp(14));
            v.animate().alpha(1f).translationY(0).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
        } else {
            v.setAlpha(1f);
        }
        if (next instanceof com.lumen.play.screens.LiveScreen) ((com.lumen.play.screens.LiveScreen) next).openedFromNav();
        next.onShow();
    }

    private void goHome() {
        closeOverlay();
        nav.select(NavBar.HOME, true);
        nav.tab(NavBar.HOME).requestFocus();
    }

    // ---------- NavBar.Listener ----------

    @Override
    public void onTab(int index) {
        // OK na engrenagem com Ajustes já aberto: fecha o assunto e volta ao mosaico.
        if (index == NavBar.SETTINGS && current instanceof com.lumen.play.screens.SettingsScreen) {
            ((com.lumen.play.screens.SettingsScreen) current).showGallery();
            return;
        }
        show(index, true);
    }

    // ---------- Screen.Host ----------

    @Override public void setAmbient(int color) { ambient.setColor(color, true); }

    @Override public void setNavHidden(boolean hidden) { nav.setHidden(hidden); }

    @Override public void focusNav() { goHome(); }

    @Override
    public void openCatalog(String kind, String cid) {
        int tab = Db.SERIES.equals(kind) ? NavBar.SERIES : NavBar.MOVIES;
        Screen s = screen(tab);
        if (s instanceof com.lumen.play.screens.CatalogScreen) ((com.lumen.play.screens.CatalogScreen) s).openCategory(cid);
        openTab(tab);
    }

    @Override
    public void openTab(int tab) {
        closeOverlay();
        nav.select(tab, true);
        root.post(() -> current.defaultFocus().requestFocus());
    }

    @Override
    public void hint(String message) {
        hud.setText(message);
        hud.animate().cancel();
        hud.setTranslationY(Theme.dp(10));
        hud.animate().alpha(1f).translationY(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        hud.removeCallbacks(hideHud);
        hud.postDelayed(hideHud, 2800);
    }

    private final Runnable hideHud = () ->
            hud.animate().alpha(0f).translationY(Theme.dp(10)).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();

    @Override public boolean syncing() { return syncing; }

    @Override public String syncStatus() { return syncStatus; }

    @Override
    public void sync() {
        if (syncing || !Store.configured(this)) return;
        syncing = true;
        progress("Conectando…");
        Bg.thread(() -> {
            String err = null;
            try {
                Sync.run(getApplicationContext(), msg -> Bg.ui(() -> progress(msg)));
            } catch (Sync.AuthException e) {
                err = e.getMessage();
            } catch (Exception e) {
                err = e.getMessage() == null ? "Falha ao baixar a lista." : e.getMessage();
                if (e instanceof java.net.UnknownHostException) err = "Servidor não encontrado. Confira o endereço.";
                else if (e instanceof java.net.SocketTimeoutException) err = "O servidor demorou demais para responder.";
            }
            final String fe = err;
            Db db = Db.get(this);
            final String total = err != null ? null : "Lista atualizada: " + db.count(Db.LIVE) + " canais, " + db.count(Db.VOD) + " filmes, "
                    + db.count(Db.SERIES) + " séries.";
            Bg.ui(() -> {
                syncing = false;
                if (fe != null) {
                    progress("Não deu certo: " + fe);
                    hint(fe);
                } else {
                    progress("");
                    hint(total);
                }
                for (Screen s : screens) if (s != null) s.onCatalogChanged();
                if (fe == null) {
                    refreshGuide(true);
                    checkNewEpisodes();
                }
            });
        });
    }

    /** Última vez que alguém mexeu no controle (ou na tela) com o app aberto. */
    private long touched = android.os.SystemClock.uptimeMillis();
    private boolean resumed;

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        touched = android.os.SystemClock.uptimeMillis();
    }

    /**
     * Lista e guia se atualizam de madrugada. Se a TV estava fora da tomada, atualizam aqui, com o app aberto e o
     * controle parado há um tempo, para não disputar com quem está navegando. Só uma lista muito velha não espera tanto.
     */
    private final Runnable idleUpdate = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            stage.postDelayed(this, 60_000);
            long now = System.currentTimeMillis(), still = android.os.SystemClock.uptimeMillis() - touched;
            long old = now - Store.lastSync(MainActivity.this);
            if (!Store.configured(MainActivity.this) || still < (old > VERY_OLD_MS ? 30_000 : IDLE_MS)) return;
            if (old > com.lumen.play.util.Nightly.OLD_MS) {
                if (now - triedSync < 3600_000) return; // servidor fora: não insiste a cada minuto
                triedSync = now;
                sync();
            } else refreshGuide(false);
        }
    };
    private static final long IDLE_MS = 5 * 60_000, VERY_OLD_MS = 4 * 86_400_000L;
    private static long triedSync;

    private static boolean guideLoading;

    /** Guia XMLTV em segundo plano, depois do catálogo (ou sozinho quando venceu). Não bloqueia nada. */
    private void refreshGuide(boolean force) {
        if (guideLoading || !Store.configured(this) || (!force && !Epg.due(this))) return;
        guideLoading = true;
        final android.content.Context app = getApplicationContext();
        Bg.thread(() -> {
            boolean ok = Sync.guide(app, msg -> { });
            Bg.ui(() -> {
                guideLoading = false;
                if (ok) for (Screen s : screens) if (s != null) s.onGuideChanged();
            });
        });
    }

    private void progress(String msg) {
        syncStatus = msg;
        for (Screen s : screens) if (s != null) s.onSyncProgress(msg, syncing);
    }

    @Override
    public void switchProfile(String id) {
        if (syncing) {
            hint("Aguarde a lista terminar de baixar.");
            return;
        }
        if (id == null) Profiles.create(this);
        else if (id.equals(Profiles.active(this))) return;
        else Profiles.setActive(this, id);
        restart();
    }

    @Override
    public void removeProfile() {
        if (syncing) {
            hint("Aguarde a lista terminar de baixar.");
            return;
        }
        Profiles.remove(this, Profiles.active(this));
        restart();
    }

    /** Recria a casca inteira com os dados da lista ativa (telas, fileiras e banco). */
    private void restart() {
        syncStatus = "";
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("sameUser", true);
        startActivity(i);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    public void playChannel(String cid, long itemId) {
        if (com.lumen.play.util.CastClient.current != null && com.lumen.play.util.Device.isMobile(this)) {
            // Celular ligado a uma TV: o canal abre na TV.
            Media ch = Db.get(this).item(itemId);
            if (ch != null) {
                showOverlay(new com.lumen.play.screens.CastScreen(this, this, ch, 0), true);
                return;
            }
        }
        startActivity(PlayerActivity.live(this, cid, itemId));
    }

    @Override
    public void playVod(Media m) {
        if (com.lumen.play.util.CastClient.current != null && com.lumen.play.util.Device.isMobile(this) && m.skey != null) {
            castVod(m);
            return;
        }
        // Celular: baixado e completo toca do arquivo, sem internet.
        String local = com.lumen.play.util.Downloads.local(this, m.skey);
        if (local != null) m.url = local;
        if (m.url == null || m.url.isEmpty()) {
            hint("Este item não tem link de vídeo.");
            return;
        }
        startActivity(PlayerActivity.vod(this, m));
    }

    /** Celular ligado a uma TV: em andamento pergunta Continuar ou Do começo, e manda para a TV. */
    private void castVod(Media m) {
        com.lumen.play.util.Bg.run(() -> {
            Db db = Db.get(this);
            long pos = db.resumePos(m.skey);
            com.lumen.play.util.Bg.ui(() -> {
                if (pos <= 0) {
                    showOverlay(new com.lumen.play.screens.CastScreen(this, this, m, 0), true);
                    return;
                }
                long s = pos / 1000;
                String at = s >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
                        : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
                showOverlay(new com.lumen.play.screens.OptionsScreen(this, this, m.title, com.lumen.play.util.CastClient.current.where(),
                        new String[] {"Retomar de " + at, "Assistir do começo"},
                        new Runnable[] {
                            () -> showOverlay(new com.lumen.play.screens.CastScreen(this, this, m, pos), true),
                            () -> showOverlay(new com.lumen.play.screens.CastScreen(this, this, m, 0), true)
                        }), true);
            });
        });
    }

    @Override
    public void openPopup(Screen s) { showOverlay(s, true); }

    @Override
    public void openMovie(Media m) {
        if (overlay instanceof MovieScreen && ((MovieScreen) overlay).shows(m)) return; // o controle da TV foi aberto desta página
        showOverlay(new MovieScreen(this, this, m));
    }

    @Override
    public void openSeries(Media m) {
        if (overlay instanceof SeriesScreen && ((SeriesScreen) overlay).shows(m)) return;
        showOverlay(new SeriesScreen(this, this, m));
    }

    // ---------- sincronizar com o iPad (util/LanSync) ----------

    private com.lumen.play.screens.PairScreen pairPopup;
    /** O iPad mudou algo enquanto o app estava atrás do player: recarrega as abas ao voltar. */
    private static boolean lanChanged;
    private final Runnable pairTimeout = () -> closePair();

    private void closePair() {
        stage.removeCallbacks(pairTimeout);
        if (pairPopup != null && overlay == pairPopup) closeOverlay();
        pairPopup = null;
    }

    private final com.lumen.play.util.LanSync.Ui lanUi = new com.lumen.play.util.LanSync.Ui() {
        @Override public void onPin(String pin, String deviceName) {
            closePair();
            if (pin == null) return;
            pairPopup = new com.lumen.play.screens.PairScreen(MainActivity.this, MainActivity.this, pin, deviceName);
            showOverlay(pairPopup, true);
            stage.postDelayed(pairTimeout, 3 * 60_000);
        }

        @Override public void onPaired(String deviceName) {
            closePair();
            hint(deviceName + " pareado. Listas e histórico vão ficar iguais nos dois.");
            refreshLists();
        }

        @Override public void onSynced(String deviceName, int changes) {
            if (current instanceof SettingsScreen) ((SettingsScreen) current).lanSynced();
            if (changes <= 0) return;
            refreshLists();
            hint("Sincronizado com " + deviceName);
        }
    };

    /** Chamado de fora da tela (o player estava na frente). */
    public static void markLanChanged() { lanChanged = true; }

    /** Janelas abertas por baixo da atual (ex.: o menu de um episódio por cima da página da série). */
    private final java.util.ArrayDeque<Object[]> under = new java.util.ArrayDeque<>();

    private void showOverlay(Screen s) { showOverlay(s, false); }

    private void showOverlay(Screen s, boolean stack) {
        if (stack && overlay != null) {
            // Empilha: a janela de baixo fica, mas sem foco, e volta quando esta fechar.
            View ov = overlay.view();
            under.push(new Object[] {overlay, overlayReturnFocus, root.findFocus()});
            if (ov instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) ov).setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            overlay = null;
        } else {
            while (closeOverlay()) { /* fecha todas */ }
        }
        overlayReturnFocus = root.findFocus();
        overlay = s;
        View v = overlay.view();
        root.addView(v, root.indexOfChild(hud), new FrameLayout.LayoutParams(-1, -1));
        v.setAlpha(0f);
        // Página que cobre tudo: depois de abrir, a TV deixa de desenhar a tela que ficou escondida embaixo.
        v.animate().alpha(1f).setDuration(Theme.DUR).setInterpolator(Theme.OUT)
                .withEndAction(covers(s) ? () -> { if (overlay == s || inStack(s)) stage.setAlpha(0f); } : null).start();
        View card = card(v);
        if (card != null) {
            card.setScaleX(0.96f);
            card.setScaleY(0.96f);
            card.animate().scaleX(1f).scaleY(1f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        }
        nav.setVisibility(View.INVISIBLE);
        // Com uma janela aberta, as setas não podem chegar no que está por trás.
        stage.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        nav.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        v.post(() -> { if (overlay != null) overlay.defaultFocus().requestFocus(); });
    }

    /** Páginas opacas de tela cheia. */
    private static boolean covers(Screen s) { return s instanceof SeriesScreen || s instanceof com.lumen.play.screens.MovieScreen; }

    private boolean inStack(Screen s) {
        for (Object[] u : under) if (u[0] == s) return true;
        return false;
    }

    /** O cartão de uma janela (menu, confirmação, PIN); null numa página que ocupa a tela toda. */
    private static View card(View v) {
        View k = v instanceof android.view.ViewGroup && ((android.view.ViewGroup) v).getChildCount() == 1
                ? ((android.view.ViewGroup) v).getChildAt(0) : null;
        return k != null && k.getLayoutParams().width != FrameLayout.LayoutParams.MATCH_PARENT && k.getLayoutParams().height != FrameLayout.LayoutParams.MATCH_PARENT
                ? k : null;
    }

    /** A janela já fechou (o foco está embaixo): só termina de sumir, pelo mesmo caminho da entrada. */
    private void leave(View v) {
        if (v.hasFocus()) { // ninguém embaixo pegou o foco: sai na hora, como o Android espera
            root.removeView(v);
            return;
        }
        if (v instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) v).setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        View card = card(v);
        if (card != null) card.animate().scaleX(0.96f).scaleY(0.96f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        v.animate().cancel();
        v.animate().alpha(0f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).withEndAction(() -> root.removeView(v)).start();
    }

    private boolean closeOverlay() {
        if (overlay == null) return false;
        if (!under.isEmpty()) {
            // Volta para a janela de baixo (ex.: a página da série), com o foco onde estava.
            Screen o = overlay;
            View ov = o.view();
            Object[] u = under.pop();
            overlay = (Screen) u[0];
            overlayReturnFocus = (View) u[1];
            View uv = overlay.view();
            if (uv instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) uv).setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
            View f = (View) u[2];
            if (f == null || !f.isAttachedToWindow() || !f.requestFocus()) {
                View d = overlay.defaultFocus();
                if (d != null) d.requestFocus();
            }
            leave(ov);
            o.onHide();
            overlay.onShow();
            return true;
        }
        Screen o = overlay;
        View ov = overlay.view();
        overlay = null;
        whoExits = false;
        stage.setAlpha(1f);
        stage.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        nav.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        nav.setVisibility(View.VISIBLE);
        // Devolve o foco ANTES de tirar a janela: senão o Android joga o foco na primeira aba (Busca) e troca de tela.
        View back = overlayReturnFocus;
        overlayReturnFocus = null;
        boolean ok = back != null && back.isAttachedToWindow() && back.isShown() && back.requestFocus();
        if (!ok && current != null) {
            View d = current.defaultFocus();
            if (d != null) d.requestFocus();
        }
        leave(ov);
        o.onHide();
        nav.setCasting(com.lumen.play.util.CastClient.current != null);
        if (o instanceof WhoScreen) stage.postDelayed(this::checkExpiry, 1200);
        // A tela de baixo relê o que pode ter mudado (Minha Lista, joinhas, categorias do Início).
        if (current != null && !(o instanceof PinScreen) && !(o instanceof WhoScreen)) current.onShow();
        if (o instanceof SeriesScreen) checkNewEpisodes(); // pode ter entrado na Minha Lista
        return true;
    }

    // ---------- Voltar ----------

    // ---------- busca por voz ----------

    private static final int REQ_VOICE = 77;
    private static final int REQ_MIC = 78;
    private android.speech.SpeechRecognizer recognizer;
    private boolean listening;

    /**
     * Busca por voz. Primeiro tenta ouvir dentro do app (SpeechRecognizer), o que pede a permissão do
     * microfone na primeira vez. Se a TV não tiver serviço de reconhecimento para apps, cai para a tela
     * de voz do sistema (RecognizerIntent).
     */
    @Override
    public void voiceSearch() {
        if (listening) { stopListening(); return; }
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                return;
            }
            startListening();
            return;
        }
        systemVoice();
    }

    private void systemVoice() {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Fale o nome do filme, série ou canal");
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (android.content.ActivityNotFoundException e) {
            hint("Esta TV não tem reconhecimento de voz disponível para apps.");
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req != REQ_MIC) return;
        if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            startListening();
        } else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
            hint("Microfone bloqueado. Libere em Configurações › Apps › Holos TV › Permissões.");
        } else {
            hint("Sem o microfone não dá para buscar por voz. Aperte o microfone de novo para permitir.");
        }
    }

    private void startListening() {
        try {
            if (recognizer == null) {
                recognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(voiceListener);
            }
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            listening = true;
            showListening("Ouvindo… fale o nome do filme, série ou canal");
            recognizer.startListening(i);
        } catch (RuntimeException e) {
            releaseRecognizer();
            systemVoice();
        }
    }

    private void stopListening() {
        if (recognizer != null) recognizer.cancel();
        listening = false;
        hideHud.run();
    }

    private void releaseRecognizer() {
        listening = false;
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (RuntimeException ignored) { }
            recognizer = null;
        }
    }

    /** Mostra o aviso fixo enquanto ouve (o hint comum some sozinho). */
    private void showListening(String text) {
        hud.setText("🎤  " + text);
        hud.removeCallbacks(hideHud);
        hud.animate().cancel();
        hud.animate().alpha(1f).translationY(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
    }

    private final android.speech.RecognitionListener voiceListener = new android.speech.RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float v) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { if (listening) showListening("Procurando…"); }
        @Override public void onEvent(int t, Bundle b) { }

        @Override public void onPartialResults(Bundle b) {
            java.util.ArrayList<String> r = b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
            if (listening && r != null && !r.isEmpty() && !r.get(0).isEmpty()) showListening(r.get(0));
        }

        @Override public void onResults(Bundle b) {
            listening = false;
            hideHud.run();
            java.util.ArrayList<String> r = b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty()) onVoiceText(r.get(0));
            else hint("Não entendi. Aperte o microfone e tente de novo.");
        }

        @Override public void onError(int err) {
            if (!listening) return;
            listening = false;
            switch (err) {
                case android.speech.SpeechRecognizer.ERROR_NO_MATCH:
                case android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    hint("Não ouvi nada. Aperte o microfone e fale perto do controle.");
                    break;
                case android.speech.SpeechRecognizer.ERROR_NETWORK:
                case android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    hint("Sem internet para reconhecer a voz. Tente de novo.");
                    break;
                case android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                case android.speech.SpeechRecognizer.ERROR_CLIENT:
                case android.speech.SpeechRecognizer.ERROR_SERVER:
                    // O serviço da TV recusou ouvir pelo app: usa a tela de voz do sistema.
                    hideHud.run();
                    releaseRecognizer();
                    systemVoice();
                    break;
                default:
                    hint("Não deu para ouvir agora. Tente de novo.");
            }
        }
    };

    @Override
    public boolean onSearchRequested() {
        voiceSearch();
        return true;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_VOICE || res != RESULT_OK || data == null) return;
        java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (r == null || r.isEmpty()) return;
        onVoiceText(r.get(0));
    }

    private void onVoiceText(String text) {
        if (text == null || text.trim().isEmpty()) return;
        text = text.trim();
        // Filmes, Séries e TV ao Vivo buscam dentro da categoria aberta; nas outras telas, busca em tudo.
        if (overlay == null && current != null && current.onVoice(text)) return;
        closeOverlay();
        nav.select(NavBar.SEARCH, true);
        Screen s = screen(NavBar.SEARCH);
        if (s instanceof SearchScreen) ((SearchScreen) s).setQuery(text);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Botão de busca ou de microfone do controle (quando a TV entrega a tecla ao app).
        if (keyCode == KeyEvent.KEYCODE_SEARCH || keyCode == KeyEvent.KEYCODE_VOICE_ASSIST) {
            voiceSearch();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && listening) {
            stopListening();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            event.startTracking();
            return true;
        }
        if (overlay instanceof PinScreen && ((PinScreen) overlay).onKey(event)) return true;
        if (overlay == null && current instanceof SearchScreen && ((SearchScreen) current).onKey(event)) return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.isTracking() && !event.isCanceled()) {
            if (overlay != null) {
                if (overlay instanceof WhoScreen && whoExits) {
                    finish(); // 2º Voltar a partir do Início: volta para a tela inicial da TV
                    return true;
                }
                if (!overlay.onBack()) closeOverlay();
                return true;
            }
            if (current != null && current.onBack()) return true;
            View f = root.findFocus();
            boolean onNav = f != null && isDescendant(nav, f);
            if (nav.selected() != NavBar.HOME) {
                goHome();
                return true;
            }
            if (!onNav) {
                nav.tab(NavBar.HOME).requestFocus();
                return true;
            }
            // Voltar na barra do Início: no máximo até "Quem está assistindo?"; mais um Voltar sai do app.
            if (Store.configured(this)) showWho(true);
            else finish();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** ↑ saindo do conteúdo para a barra: cai na aba da tela atual, não na aba que estiver logo acima. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN && overlay == null && current != null) {
            View f = root.findFocus();
            View to = current.focusFromNav();
            if (f != null && isDescendant(nav, f) && to != null && to.isShown() && to.isFocusable() && to.requestFocus()) return true;
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN && overlay == null) {
            View f = root.findFocus();
            if (f != null && !isDescendant(nav, f)) {
                View next = f.focusSearch(View.FOCUS_UP);
                if (next != null && isDescendant(nav, next)) {
                    View tab = nav.tab(nav.selected());
                    if (tab.isFocusable()) {
                        // Deixa a tela tratar o ↑ primeiro (ex.: lista que ainda rola); se ninguém tratar, vai para a aba.
                        if (f.dispatchKeyEvent(e)) return true;
                        tab.requestFocus();
                        return true;
                    }
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private static boolean isDescendant(View parent, View v) {
        while (v != null) {
            if (v == parent) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.lumen.play.data.Hero.back(System.currentTimeMillis());
        com.lumen.play.util.Device.immersive(this);
        com.lumen.play.util.CastServer.onVisible(true);
        com.lumen.play.util.EpDur.setVisible(this, true);
        com.lumen.play.util.LanSync.setUi(lanUi);
        if (lanChanged) {
            lanChanged = false;
            refreshLists();
        }
        if (current != null) current.onShow();
        if (overlay != null) overlay.onShow();
        resumed = true;
        touched = android.os.SystemClock.uptimeMillis();
        stage.removeCallbacks(idleUpdate);
        stage.postDelayed(idleUpdate, 30_000);
        stage.postDelayed(this::checkExpiry, 2500);
        stage.removeCallbacks(newEpsLater);
        stage.postDelayed(newEpsLater, 4000);
        stage.removeCallbacks(epTimesLater);
        stage.postDelayed(epTimesLater, 8000);
    }

    /** Pouco depois de abrir ou de voltar do player, sem disputar com o carregamento da tela. */
    private final Runnable newEpsLater = this::checkNewEpisodes;
    /** Tempos dos episódios das séries da Minha Lista, em segundo plano. */
    private final Runnable epTimesLater = () -> com.lumen.play.util.EpDur.scan(this);

    /** Assinatura vence em até 7 dias (ou já venceu): avisa uma vez por dia, sem atrapalhar outra janela aberta. */
    private void checkExpiry() {
        if (isFinishing() || overlay != null || !Store.configured(this)) return;
        long exp = Store.expiry(this);
        if (exp <= 0) return;
        java.util.Calendar now = java.util.Calendar.getInstance();
        int today = now.get(java.util.Calendar.YEAR) * 10000 + (now.get(java.util.Calendar.MONTH) + 1) * 100 + now.get(java.util.Calendar.DAY_OF_MONTH);
        if (Store.expiryWarned(this) == today) return;
        // Dias de calendário até o vencimento (hoje = 0).
        java.util.Calendar d0 = (java.util.Calendar) now.clone();
        d0.set(java.util.Calendar.HOUR_OF_DAY, 0);
        d0.set(java.util.Calendar.MINUTE, 0);
        d0.set(java.util.Calendar.SECOND, 0);
        d0.set(java.util.Calendar.MILLISECOND, 0);
        long days = (long) Math.floor((exp - d0.getTimeInMillis()) / 86_400_000d);
        if (days > 7) return;
        Store.setExpiryWarned(this, today);
        String date = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, new java.util.Locale("pt", "BR"))
                .format(new java.util.Date(exp));
        String title = exp < System.currentTimeMillis() ? "Sua assinatura IPTV venceu"
                : days <= 0 ? "Sua assinatura IPTV vence hoje"
                : days == 1 ? "Sua assinatura IPTV vence amanhã"
                : "Sua assinatura IPTV vence em " + days + " dias";
        String sub = (exp < System.currentTimeMillis() ? "Venceu em " : "Vencimento: ") + date
                + ". Renove com o seu fornecedor para não perder os canais.";
        openPopup(new com.lumen.play.screens.OptionsScreen(this, this, title, sub, new String[] {"Entendi"},
                new Runnable[] {() -> {}}));
    }

    /** Em segundo plano (ou com pouca memória na TV): solta as capas guardadas; elas voltam do disco ao reabrir. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            com.lumen.play.util.Images.clearMemory();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        stage.removeCallbacks(idleUpdate);
        com.lumen.play.util.CastServer.onVisible(false);
        com.lumen.play.util.EpDur.setVisible(this, false);
        stage.removeCallbacks(epTimesLater);
        com.lumen.play.util.LanSync.setUi(null);
        releaseRecognizer();
        if (current != null) current.onHide();
    }

    @Override
    protected void onStop() {
        super.onStop();
        com.lumen.play.data.Hero.leave(System.currentTimeMillis());
    }

    @Override
    protected void onDestroy() {
        // Desbloqueio do controle parental vale só até fechar o app.
        if (isFinishing()) Prefs.lock();
        com.lumen.play.util.CastServer.stop();
        super.onDestroy();
    }
}
