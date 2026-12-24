package com.lumen.play.screens;

import android.content.Context;
import android.database.Cursor;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CursorAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Users;
import com.lumen.play.design.Art;
import com.lumen.play.design.Cards;
import com.lumen.play.design.CatSearch;
import com.lumen.play.design.FocusCard;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.NavBar;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Filmes ou Séries: grade de pôsteres 2:3 na tela toda (GridView reciclada, lida do SQLite). As categorias ficam numa
 * sidebar que desliza por cima das capas: ← na 1ª coluna (ou a pílula com a categoria) abre, OK escolhe, Voltar fecha.
 * A grade não muda de tamanho nem de conteúdo enquanto a pessoa passeia pela lista.
 * O pôster selecionado ganha o foco tvOS (escala com mola, sombra, título embaixo).
 * OK abre (filme toca / série abre os episódios); segurar OK ou Menu = Minha Lista.
 */
public final class CatalogScreen implements Screen {
    private final Context c;
    private final Host host;
    private final String kind;
    private final FrameLayout root;
    private final LinearLayout body;
    private final ListView cats;
    private final GridView grid;
    private final CatAdapter catAdapter = new CatAdapter();
    private final CatSearch catSearch;
    private com.lumen.play.design.TitleSearch titleSearch;
    private String query = "";
    private final Set<String> favCats = new HashSet<>();
    private GridAdapter gridAdapter;
    private final FrameLayout empty;
    private final TextView emptyTitle, emptyBody;
    private final GlassButton emptyBtn;
    private String currentCid = Db.CAT_ALL;
    private final FrameLayout drawer;
    private final View scrim;
    private final GlassButton catBtn, sortBtn;
    private boolean drawerOpen;
    /** Títulos por categoria (aparece depois da lista: contar não segura a abertura da tela). */
    private Map<String, Integer> counts = new HashMap<>();
    /** Roda quando a grade recebe os títulos pedidos. */
    private Runnable whenLoaded;
    private static final String[] SORTS = {"Novidades", "A\u2013Z", "Z\u2013A", "Avaliação"};
    private static final int DRAWER_W = 320, DRAWER_X = 26;
    private final Set<String> favs = new HashSet<>();
    private FocusCard activeCard;
    private boolean loaded;

    public CatalogScreen(Context ctx, Host host, String kind) {
        this.c = ctx;
        this.host = host;
        this.kind = kind;
        root = new FrameLayout(c);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(Theme.dp(26), Theme.dp(100), Theme.dp(26), 0);
        body.setClipChildren(false);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        cats = new ListView(c);
        cats.setDivider(null);
        cats.setDividerHeight(Theme.dp(4));
        cats.setVerticalScrollBarEnabled(false);
        cats.setSelector(Theme.listSelector(12));
        cats.setCacheColorHint(0);
        cats.setPadding(Theme.dp(8), Theme.dp(8), Theme.dp(8), Theme.dp(8));
        cats.setClipToPadding(true); // a lista rola por baixo do campo de busca, sem passar por cima dele
        cats.setAdapter(catAdapter);
        catSearch = new CatSearch(c, cats, this::showCats);
        LinearLayout cf = CatSearch.column(c, catSearch, cats);
        cf.setBackground(Theme.glass(0xFF16161B, Theme.RIM, Theme.R_PANEL)); // opaca: fica por cima das capas
        cf.setClickable(true); // toque no vidro não fecha
        drawer = new FrameLayout(c) {
            /** Aberta, as setas não saem dela: → e Voltar fecham. */
            @Override
            public View focusSearch(View focused, int dir) {
                View n = android.view.FocusFinder.getInstance().findNextFocus(this, focused, dir);
                return n != null ? n : focused;
            }
        };
        drawer.addView(cf, new FrameLayout.LayoutParams(-1, -1));
        drawer.setVisibility(View.INVISIBLE);
        scrim = new View(c);
        scrim.setBackgroundColor(0x80000000);
        scrim.setVisibility(View.INVISIBLE);
        scrim.setFocusable(false);
        scrim.setOnClickListener(v -> closeDrawer());

        grid = new GridView(c) {
            @Override
            protected void dispatchDraw(android.graphics.Canvas cv) {
                // Recorta só em cima (os pôsteres rolam por baixo da busca). Dos lados não: o card em foco cresce 7%
                // e a moldura dos cantos esquerdo e direito precisa aparecer inteira no recuo lateral.
                int save = cv.save();
                cv.clipRect(0, getPaddingTop(), getWidth(), getHeight());
                super.dispatchDraw(cv);
                cv.restoreToCount(save);
            }
        };
        grid.setColumnWidth(Theme.dp(Cards.POSTER_W));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_SPACING); // 1ª e última colunas rentes às bordas: alinham com a busca
        grid.setHorizontalSpacing(Theme.dp(14)); // seis por fileira na TV
        grid.setVerticalSpacing(Theme.dp(10));
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setDrawSelectorOnTop(false);
        grid.setVerticalScrollBarEnabled(false);
        grid.setClipChildren(false);
        grid.setClipToPadding(false); // o recorte de cima é feito no dispatchDraw acima
        grid.setPadding(Theme.dp(22), Theme.dp(18), Theme.dp(22), Theme.dp(10));
        grid.setCacheColorHint(0);
        gridAdapter = new GridAdapter();
        grid.setAdapter(gridAdapter);
        // Coluna da direita: busca de títulos da categoria em cima, grade embaixo.
        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setClipChildren(false);
        right.setClipToPadding(false);
        titleSearch = new com.lumen.play.design.TitleSearch(c, grid, q -> {
            query = q;
            loadItems();
        }, false); // em Filmes/Séries a busca fica sempre aberta
        titleSearch.setScope(titleAll());
        // Mesma largura da grade: começa no 1º pôster e termina no último (com o microfone na ponta).
        LinearLayout sr = new LinearLayout(c);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setClipChildren(false);
        catBtn = small(new GlassButton(c, titleAll())).icon(com.lumen.play.design.Icons.LIST, 18);
        catBtn.setMaxWidth(Theme.dp(300));
        catBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        catBtn.setOnClickListener(v -> openDrawer());
        catBtn.setOnFocusChangeListener((v, f) -> { if (f) settleFocus(); });
        catBtn.setOnKeyListener((v, code, e) -> {
            settled = true;
            if (code != KeyEvent.KEYCODE_DPAD_LEFT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) openDrawer();
            return true;
        });
        sr.addView(catBtn, new LinearLayout.LayoutParams(-2, Theme.dp(40)));
        LinearLayout.LayoutParams tsl = new LinearLayout.LayoutParams(0, Theme.dp(40), 1f);
        tsl.leftMargin = tsl.rightMargin = Theme.dp(12);
        sr.addView(titleSearch, tsl);
        sortBtn = small(new GlassButton(c, SORTS[sort()])).iconEnd(com.lumen.play.design.Icons.DOWN, 18);
        sortBtn.setOnClickListener(v -> sortMenu());
        sr.addView(sortBtn, new LinearLayout.LayoutParams(-2, Theme.dp(40)));
        com.lumen.play.design.FocusCard mic = new com.lumen.play.design.FocusCard(c, Theme.R_PILL);
        mic.setFill(0x24FFFFFF, 0xFFFFFFFF);
        View micIcon = new View(c);
        android.graphics.drawable.Drawable md = com.lumen.play.design.Icons.get(com.lumen.play.design.Icons.MIC);
        md.setTint(Theme.TEXT);
        micIcon.setBackground(md);
        mic.addView(micIcon, new FrameLayout.LayoutParams(Theme.dp(20), Theme.dp(20), Gravity.CENTER));
        mic.onFocus = (v, f) -> md.setTint(f ? Theme.ON_LIGHT : Theme.TEXT);
        mic.setContentDescription("Buscar por voz");
        mic.setOnClickListener(v -> host.voiceSearch());
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(Theme.dp(40), Theme.dp(40));
        ml.leftMargin = Theme.dp(12);
        sr.addView(mic, ml);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.leftMargin = tl.rightMargin = Theme.dp(22);
        right.addView(sr, tl);
        right.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, -1, 1f);
        gl.bottomMargin = Theme.dp(18);
        body.addView(right, gl);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(Theme.dp(DRAWER_W), -1);
        dl.leftMargin = Theme.dp(DRAWER_X);
        dl.topMargin = Theme.dp(92);
        dl.bottomMargin = Theme.dp(18);
        root.addView(drawer, dl);

        empty = new FrameLayout(c);
        LinearLayout ep = new LinearLayout(c);
        ep.setOrientation(LinearLayout.VERTICAL);
        ep.setGravity(Gravity.CENTER_HORIZONTAL);
        ep.setClipChildren(false);
        ep.setPadding(Theme.dp(48), Theme.dp(40), Theme.dp(48), Theme.dp(40));
        ep.setBackground(Theme.glass(0x8C16161B, Theme.RIM, Theme.R_PANEL));
        emptyTitle = Theme.text(c, "", Theme.T_LARGE, Theme.TEXT, Theme.BOLD);
        ep.addView(emptyTitle);
        emptyBody = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        emptyBody.setSingleLine(false);
        emptyBody.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams ebl = new LinearLayout.LayoutParams(Theme.dp(420), -2);
        ebl.topMargin = Theme.dp(12);
        ep.addView(emptyBody, ebl);
        emptyBtn = new GlassButton(c, "Ir para Ajustes");
        LinearLayout.LayoutParams bbl = new LinearLayout.LayoutParams(-2, -2);
        bbl.topMargin = Theme.dp(26);
        ep.addView(emptyBtn, bbl);
        emptyBtn.setOnClickListener(v -> host.openTab(NavBar.SETTINGS));
        empty.addView(ep, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        empty.setClipChildren(false);
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));

        // Abrindo a sidebar: o seletor cai na categoria aberta, não na que está na mesma altura do título.
        cats.setOnFocusChangeListener((v, f) -> {
            if (!f) return;
            // A ListView escolhe a linha pela altura de onde o foco veio depois deste aviso: corrige agora e de novo
            // logo em seguida, para valer a categoria aberta.
            selectCurrentCat();
            cats.post(this::selectCurrentCat);
        });
        cats.setOnItemLongClickListener((p, v, pos, id) -> {
            catMenu(pos);
            return true;
        });
        cats.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) {
                catMenu(cats.getSelectedItemPosition());
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e.getAction() == KeyEvent.ACTION_DOWN) {
                closeDrawer();
                return true;
            }
            return code == KeyEvent.KEYCODE_MENU;
        });
        cats.setOnItemClickListener((p, v, pos, id) -> {
            // A sidebar sai quando os títulos chegam (ou logo depois, se demorarem): trocar as capas no meio da
            // animação a faria engasgar.
            Runnable close = this::closeDrawer;
            whenLoaded = () -> {
                root.removeCallbacks(close);
                root.post(close);
            };
            if (applyCat(pos)) root.postDelayed(close, 250);
            else whenLoaded.run();
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { activate(v); }

            @Override
            public void onNothingSelected(AdapterView<?> p) { activate(null); }
        });
        grid.setOnFocusChangeListener((v, f) -> {
            if (f) settled = true;
            activate(f ? grid.getSelectedView() : null);
        });
        // ← na 1ª coluna: abre a sidebar na categoria aberta.
        grid.setOnKeyListener((v, code, e) -> {
            // Menu: favoritar (um só OnKeyListener na grade: um segundo substituiria este).
            if (code == KeyEvent.KEYCODE_MENU) {
                if (e.getAction() == KeyEvent.ACTION_UP) listMenu(grid.getSelectedItemPosition());
                return true;
            }
            // → no último título da fileira (ou da lista): fica onde está, sem pular para o microfone ou a barra.
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                int cols = Math.max(1, grid.getNumColumns());
                int pos = grid.getSelectedItemPosition();
                return pos % cols == cols - 1 || pos == grid.getCount() - 1;
            }
            if (code != KeyEvent.KEYCODE_DPAD_LEFT || e.getAction() != KeyEvent.ACTION_DOWN) return false;
            int cols = Math.max(1, grid.getNumColumns());
            if (grid.getSelectedItemPosition() % cols != 0) return false;
            if (e.getRepeatCount() == 0) openDrawer(); // segurando ←, para na 1ª coluna
            return true;
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int s) {}

            @Override
            public void onScroll(AbsListView v, int first, int count, int total) {
                if (grid.hasFocus()) grid.post(() -> activate(grid.getSelectedView()));
            }
        });
        grid.setOnItemClickListener((p, v, pos, id) -> open(pos));
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            listMenu(pos);
            return true;
        });
    }

    /** Segurar OK (ou Menu) num título: pergunta se adiciona ou tira da Minha Lista. */
    private void listMenu(int pos) {
        Media m = at(pos);
        if (m == null) return;
        boolean fav = favs.contains(m.skey);
        String q = fav ? "Deseja remover " + m.title + " da Minha Lista?" : "Deseja adicionar " + m.title + " à Minha Lista?";
        host.openPopup(new ConfirmScreen(c, host, q, fav ? "Remover" : "Adicionar", fav, () -> toggleFav(pos)));
    }

    private void activate(View cell) {
        // Sem foco na grade nada fica marcado: senão o 1º pôster não acenderia quando ela o recebesse.
        FocusCard next = cell == null || !grid.hasFocus() ? null : ((Cell) cell.getTag()).card;
        if (next == activeCard) return;
        if (activeCard != null) activeCard.setActive(false);
        activeCard = next;
        if (next != null) next.setActive(true);
    }

    /** Abre a categoria da linha. false = já era a aberta. */
    private boolean applyCat(int pos) {
        if (pos < 0 || pos >= catAdapter.getCount()) return false;
        String cid = catAdapter.cid(pos);
        if (cid.equals(currentCid) && gridAdapter.getCursor() != null) return false;
        currentCid = cid;
        catAdapter.notifyDataSetChanged();
        // Categoria nova: a busca recomeça e passa a valer para ela.
        titleSearch.clearSilently();
        query = "";
        titleSearch.setScope(catAdapter.name(pos));
        loadItems();
        return true;
    }

    // ---------- sidebar de categorias ----------

    /**
     * Primeira abertura: com a grade ainda vazia (ou sem tamanho), o foco cai na pílula de categorias. Se ninguém
     * mexeu no controle desde então, ele desce para o primeiro título assim que der.
     */
    private boolean settled;

    private void settleFocus() {
        if (settled || !catBtn.hasFocus() || grid.getCount() == 0) return;
        grid.post(() -> { if (!settled && catBtn.hasFocus()) grid.requestFocus(); });
    }

    private void openDrawer() {
        if (drawerOpen || body.getVisibility() != View.VISIBLE) return;
        drawerOpen = true;
        activate(null);
        int row = 0;
        for (int i = 0; i < catAdapter.getCount(); i++) if (catAdapter.cid(i).equals(currentCid)) row = i;
        cats.setSelectionFromTop(row, row < 6 ? row * Theme.dp(48) : cats.getHeight() / 3);
        drawer.animate().cancel();
        scrim.animate().cancel();
        if (drawer.getVisibility() != View.VISIBLE) {
            drawer.setTranslationX(-Theme.dp(DRAWER_W + DRAWER_X));
            scrim.setAlpha(0f);
        }
        drawer.setVisibility(View.VISIBLE);
        scrim.setVisibility(View.VISIBLE);
        drawer.animate().translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).withLayer().start();
        scrim.animate().alpha(1f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        cats.requestFocus();
    }

    /** Recolhe a sidebar e devolve o foco aos títulos. */
    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        whenLoaded = null;
        if (grid.getCount() > 0) grid.requestFocus();
        else catBtn.requestFocus();
        drawer.animate().cancel();
        scrim.animate().cancel();
        drawer.animate().translationX(-Theme.dp(DRAWER_W + DRAWER_X)).setDuration(Theme.DUR).setInterpolator(Theme.OUT).withLayer()
                .withEndAction(this::drawerGone).start();
        scrim.animate().alpha(0f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
    }

    private void drawerGone() {
        if (drawerOpen) return;
        drawer.setVisibility(View.INVISIBLE);
        scrim.setVisibility(View.INVISIBLE);
        catSearch.clear();
    }

    /** Sem animação (a aba saiu da tela ou a lista ficou vazia). */
    private void dropDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        whenLoaded = null;
        drawer.animate().cancel();
        scrim.animate().cancel();
        drawerGone();
    }

    private String titleAll() { return Db.SERIES.equals(kind) ? "Todas as séries" : "Todos os filmes"; }

    private static GlassButton small(GlassButton b) {
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY);
        b.setPadding(Theme.dp(16), 0, Theme.dp(16), 0);
        return b;
    }

    /** Total da categoria: null enquanto não foi contado. */
    private Integer count(String cid) {
        if (Db.CAT_FAV.equals(cid)) return loaded ? (Integer) favs.size() : null;
        if (!Db.CAT_ALL.equals(cid)) return counts.get(cid);
        int n = 0;
        for (int v : counts.values()) n += v;
        return n == 0 ? null : (Integer) n;
    }

    private static String num(int n) { return java.text.NumberFormat.getIntegerInstance(new java.util.Locale("pt", "BR")).format(n); }

    /** Pílula com a categoria aberta e o total: "Ação · 318". */
    private void bindCatBtn() {
        String name = titleAll();
        for (String[] r : catSearch.all()) if (r[0].equals(currentCid)) name = Db.CAT_FAV.equals(currentCid) ? "Minha Lista" : r[1];
        Integer n = count(currentCid);
        catBtn.setText(n == null ? name : name + "  ·  " + num(n));
    }

    // ---------- ordem ----------

    private int sort() { return Math.max(0, Math.min(SORTS.length - 1, com.lumen.play.data.Prefs.catSort(c, kind))); }

    private void sortMenu() {
        List<SeasonMenu.Row> rows = new ArrayList<>();
        for (int i = 0; i < SORTS.length; i++) {
            SeasonMenu.Row r = new SeasonMenu.Row();
            r.season = String.valueOf(i);
            r.label = SORTS[i];
            rows.add(r);
        }
        int[] at = new int[2], base = new int[2];
        sortBtn.getLocationInWindow(at);
        root.getLocationInWindow(base);
        int y = at[1] - base[1], x = at[0] - base[0] + sortBtn.getWidth() - Theme.dp(260);
        host.openPopup(new SeasonMenu(c, host, rows, String.valueOf(sort()), x, y, y + sortBtn.getHeight(), s -> {
            int v = Integer.parseInt(s);
            if (v == sort()) return;
            com.lumen.play.data.Prefs.setCatSort(c, kind, v);
            loadItems();
        }));
    }

    @Override
    public boolean onVoice(String text) {
        dropDrawer();
        titleSearch.setText(text);
        titleSearch.setSelection(titleSearch.length());
        grid.requestFocus();
        return true;
    }

    /** Vem do "Ver todos" do Início: mostra a categoria pedida (null = todos os títulos). */
    private boolean focusGridOnLoad;

    public void openCategory(String cid) {
        dropDrawer();
        focusGridOnLoad = true; // a grade ainda vai carregar: o foco vai para ela quando chegar
        currentCid = cid == null ? Db.CAT_ALL : cid;
        catSearch.clear();
        titleSearch.clearSilently();
        query = "";
        for (int i = 0; i < catAdapter.getCount(); i++) {
            if (catAdapter.cid(i).equals(currentCid)) {
                cats.setSelection(i);
                titleSearch.setScope(catAdapter.name(i));
            }
        }
        catAdapter.notifyDataSetChanged();
        loadItems();
    }

    /** Segurar OK (ou Menu) numa categoria: vira uma fileira no Início. */
    private void toggleCat(int pos) {
        if (pos < 0 || pos >= catAdapter.getCount()) return;
        String cid = catAdapter.cid(pos);
        String name = catAdapter.name(pos);
        if (cid.startsWith("\u0001") || Db.CAT_ALL.equals(cid) || Db.CAT_FAV.equals(cid) || Db.CAT_RECENT.equals(cid)) return;
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFavCat(kind, cid);
            Bg.ui(() -> {
                if (on) favCats.add(cid);
                else favCats.remove(cid);
                host.hint(on ? "★  " + name + " favoritada: fica no topo da lista e no Início" : name + " saiu dos favoritos");
                load(); // reordena: favoritas logo abaixo das fixas do topo
            });
        });
    }

    /** Segurar OK numa categoria: favoritar (topo da lista + fileira no Início) ou ocultar. */
    private void selectCurrentCat() {
        if (!cats.hasFocus()) return;
        for (int i = 0; i < catAdapter.getCount(); i++) {
            if (catAdapter.cid(i).equals(currentCid)) {
                if (cats.getSelectedItemPosition() != i) cats.setSelection(i);
                return;
            }
        }
    }

    private void catMenu(int pos) {
        if (pos < 0 || pos >= catAdapter.getCount()) return;
        String cid = catAdapter.cid(pos);
        String name = catAdapter.name(pos);
        if (cid.startsWith("\u0001") || Db.CAT_ALL.equals(cid) || Db.CAT_FAV.equals(cid) || Db.CAT_RECENT.equals(cid)) return;
        boolean pinned = favCats.contains(cid);
        host.openPopup(new OptionsScreen(c, host, name, null,
                new String[] {pinned ? "Tirar dos favoritos" : "★  Favoritar categoria", "Ocultar categoria"},
                new Runnable[] {
                    () -> toggleCat(pos),
                    () -> Bg.run(() -> {
                        Db.get(c).setHidden(kind, "cat", cid, name, true);
                        Bg.ui(() -> {
                            host.hint(name + " foi ocultada. Para ver de novo: Ajustes › Filtrar conteúdo.");
                            if (cid.equals(currentCid)) currentCid = Db.CAT_ALL;
                            load();
                        });
                    })
                }).red(1));
    }

    /** Mostra a lista de categorias (completa ou filtrada) mantendo a categoria atual marcada. */
    private void showCats(List<String[]> list, boolean filtering) {
        catAdapter.set(list);
        int sel = filtering && list.size() > 2 ? 2 : 0;
        if (!filtering) for (int i = 0; i < list.size(); i++) if (list.get(i)[0].equals(currentCid)) sel = i;
        cats.setSelection(sel);
    }

    /** Séries com episódio novo para a pessoa ativa (selo na capa). */
    private Set<String> newSids = new HashSet<>();

    private String label() { return Db.SERIES.equals(kind) ? "séries" : "filmes"; }

    private void load() {
        loaded = true;
        Bg.run(() -> {
            Db db = Db.get(c);
            List<String[]> list = new ArrayList<>();
            list.add(new String[] {Db.CAT_ALL, titleAll()});
            list.add(new String[] {Db.CAT_FAV, "Minha Lista · " + Users.name(c, Users.active(c))});
            try (Cursor cu = db.categories(kind)) {
                while (cu.moveToNext()) list.add(new String[] {cu.getString(1), cu.getString(2)});
            }
            Set<String> fc = new HashSet<>();
            List<String> fcOrder = new ArrayList<>();
            for (String[] k : db.favCategories()) if (k[0].equals(kind)) { fc.add(k[1]); fcOrder.add(k[1]); }
            // Categorias favoritas sobem para logo abaixo das fixas do topo, na ordem em que foram favoritadas.
            List<String[]> favRows = new ArrayList<>();
            for (String id : fcOrder) {
                for (int i = 2; i < list.size(); i++) {
                    if (list.get(i)[0].equals(id)) { favRows.add(list.remove(i)); break; }
                }
            }
            list.addAll(2, favRows);
            Set<String> f = new HashSet<>();
            try (Cursor cu = db.favorites(kind, -1)) {
                while (cu.moveToNext()) f.add(cu.getString(Db.C_KEY));
            }
            int total = db.count(kind);
            final Set<String> ns = Db.SERIES.equals(kind) ? com.lumen.play.data.NewEps.forActive(c).keySet() : new HashSet<>();
            Bg.ui(() -> {
                favCats.clear();
                favCats.addAll(fc);
                favs.clear();
                favs.addAll(f);
                newSids = ns;
                showEmpty(total == 0);
                if (total == 0) {
                    catSearch.setAll(list, 2);
                    return;
                }
                if (f.isEmpty() && Db.CAT_FAV.equals(currentCid)) currentCid = Db.CAT_ALL;
                boolean found = false;
                for (String[] it : list) if (it[0].equals(currentCid)) found = true;
                if (!found) currentCid = Db.CAT_ALL;
                catSearch.setAll(list, 2);
                loadItems();
            });
            if (total == 0) return;
            Map<String, Integer> n = db.countByCat(kind);
            Bg.ui(() -> {
                counts = n;
                catAdapter.notifyDataSetChanged();
                bindCatBtn();
            });
        });
    }

    private void loadItems() {
        final String cid = currentCid, q = query;
        final int sort = sort();
        sortBtn.setText(SORTS[sort]);
        bindCatBtn();
        Bg.run(() -> {
            Cursor cu = Db.get(c).titles(kind, cid, q, sort);
            int n = cu.getCount();
            Bg.ui(() -> {
                if (!cid.equals(currentCid) || !q.equals(query) || sort != sort()) {
                    cu.close();
                    return;
                }
                if (n == 0 && !q.isEmpty()) host.hint("Nada encontrado para \"" + q + "\" aqui.");
                else if (n == 0 && Db.CAT_FAV.equals(cid)) host.hint("Sua Minha Lista está vazia. Segure OK num título para guardar.");
                activate(null);
                Cursor old = gridAdapter.swapCursor(cu);
                if (old != null) old.close();
                grid.setSelection(0);
                if (whenLoaded != null) whenLoaded.run();
                if (focusGridOnLoad && n > 0) {
                    focusGridOnLoad = false;
                    grid.post(grid::requestFocus);
                }
                settleFocus();
            });
        });
    }

    private void showEmpty(boolean on) {
        empty.setVisibility(on ? View.VISIBLE : View.GONE);
        body.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) dropDrawer();
        if (!on) return;
        if (host.syncing()) {
            emptyTitle.setText("Baixando sua lista…");
            emptyBody.setText(host.syncStatus());
            emptyBtn.setVisibility(View.GONE);
        } else if (!Store.configured(c)) {
            emptyTitle.setText("Adicione sua lista");
            emptyBody.setText("Cadastre seu servidor Xtream Codes ou link M3U em Ajustes para ver os " + label() + " aqui.");
            emptyBtn.setVisibility(View.VISIBLE);
        } else {
            emptyTitle.setText(Db.SERIES.equals(kind) ? "Nenhuma série" : "Nenhum filme");
            emptyBody.setText("Sua lista não trouxe " + label() + ". Tente atualizar em Ajustes.");
            emptyBtn.setVisibility(View.VISIBLE);
        }
    }

    private Media at(int pos) {
        Cursor cu = gridAdapter.getCursor();
        if (cu == null || pos < 0 || !cu.moveToPosition(pos)) return null;
        return Db.media(cu);
    }

    private void open(int pos) {
        Media m = at(pos);
        if (m == null) return;
        if (Db.SERIES.equals(kind)) host.openSeries(m);
        else host.openMovie(m);
    }

    private void toggleFav(int pos) {
        Media m = at(pos);
        if (m == null) return;
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFav(m.skey, kind);
            Bg.ui(() -> {
                if (on) favs.add(m.skey);
                else favs.remove(m.skey);
                gridAdapter.notifyDataSetChanged();
                catAdapter.notifyDataSetChanged();
                bindCatBtn();
                host.hint(on ? "＋  " + m.title + " na Minha Lista" : m.title + " saiu da Minha Lista");
                if (Db.CAT_FAV.equals(currentCid)) loadItems();
            });
        });
    }

    // ---------- adapters ----------

    private final class CatAdapter extends BaseAdapter {
        private List<String[]> items = new ArrayList<>();

        void set(List<String[]> l) {
            items = l;
            notifyDataSetChanged();
        }

        String cid(int pos) { return items.get(pos)[0]; }

        String name(int pos) { return items.get(pos)[1]; }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int p) { return items.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            LinearLayout row = (LinearLayout) v;
            if (row == null) {
                row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Theme.dp(16), Theme.dp(12), Theme.dp(16), Theme.dp(12));
                row.addView(Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.MED), new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
                nl.leftMargin = Theme.dp(10);
                row.addView(Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT3, Theme.MED), nl);
            }
            TextView t = (TextView) row.getChildAt(0), n = (TextView) row.getChildAt(1);
            String[] it = items.get(pos);
            boolean cur = it[0].equals(currentCid);
            t.setText(favCats.contains(it[0]) ? Theme.starred(it[1]) : it[1]);
            t.setTextColor(cur ? Theme.CURRENT : Theme.TEXT2);
            t.setTypeface(cur ? Theme.BOLD : Theme.MED);
            Integer total = count(it[0]);
            n.setText(total == null ? "" : num(total));
            return row;
        }
    }

    private static final class Cell {
        FocusCard card;
        FrameLayout art;
        ImageView img;
        TextView title, badge;
    }

    private final class GridAdapter extends CursorAdapter {
        GridAdapter() { super(c, null, 0); }

        @Override
        public View newView(Context ctx, Cursor cu, ViewGroup parent) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setClipChildren(false);
            col.setClipToPadding(false);
            col.setPadding(0, Theme.dp(10), 0, Theme.dp(6));
            Cell h = new Cell();
            h.card = new FocusCard(ctx, Theme.R_POSTER);
            h.card.setFocusable(false);
            h.card.setClickable(false);
            h.card.focusScale = Theme.SCALE_POSTER;
            h.art = new FrameLayout(ctx);
            h.img = new ImageView(ctx);
            h.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            h.art.addView(h.img, new FrameLayout.LayoutParams(-1, -1));
            h.card.addView(h.art, new FrameLayout.LayoutParams(-1, -1));
            h.card.setArt(h.art);
            h.badge = Theme.text(ctx, "", Theme.T_MICRO, Theme.TEXT, Theme.BOLD);
            h.badge.setPadding(Theme.dp(7), Theme.dp(3), Theme.dp(7), Theme.dp(3));
            h.badge.setBackground(Theme.glass(0xB3101014, Theme.RIM, Theme.R_PILL));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            bl.setMargins(0, Theme.dp(8), Theme.dp(8), 0);
            h.card.addView(h.badge, bl);
            col.addView(h.card, new LinearLayout.LayoutParams(Theme.dp(Cards.POSTER_W), Theme.dp(Cards.POSTER_H)));
            h.title = Theme.text(ctx, "", Theme.T_CAPTION, Theme.TEXT2, Theme.SEMI);
            h.title.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Theme.dp(Cards.POSTER_W), -2);
            tl.topMargin = Theme.dp(12);
            col.addView(h.title, tl);
            h.card.onFocus = (v, f) -> {
                h.title.setTextColor(f ? Theme.TEXT : Theme.TEXT2);
                h.title.animate().translationY(f ? Theme.dp(5) : 0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
            };
            col.setTag(h);
            return col;
        }

        @Override
        public void bindView(View v, Context ctx, Cursor cu) {
            Cell h = (Cell) v.getTag();
            if (h.card == activeCard) activeCard = null;
            h.card.reset();
            h.title.setTranslationY(0);
            h.title.setTextColor(Theme.TEXT2);
            String name = cu.getString(Db.C_NAME);
            h.art.setBackground(new Art(Art.POSTER, cu.getLong(Db.C_ID) * 31 + name.hashCode(), name));
            Images.load(h.img, cu.getString(Db.C_LOGO), Theme.dp(Cards.POSTER_W), Theme.dp(Cards.POSTER_H));
            h.title.setText(name);
            boolean fav = favs.contains(cu.getString(Db.C_KEY));
            String r = cu.getString(Db.C_RATING);
            String badge = fav ? "✓" : (r != null && !r.isEmpty() && !"0".equals(r) ? "★ " + shortRating(r) : null);
            boolean isNew = newSids.contains(cu.getString(Db.C_SID));
            if (isNew) badge = "Novo episódio";
            h.badge.setTextColor(isNew ? Theme.ON_ACCENT : Theme.TEXT);
            h.badge.setBackground(isNew ? Theme.round(Theme.ACCENT, Theme.R_PILL) : Theme.glass(0xB3101014, Theme.RIM, Theme.R_PILL));
            h.badge.setText(badge == null ? "" : badge);
            h.badge.setVisibility(badge == null ? View.GONE : View.VISIBLE);
        }
    }

    private static String shortRating(String r) {
        try {
            double d = Double.parseDouble(r);
            if (d > 10) d = d / 10;
            return String.format(java.util.Locale.ROOT, "%.1f", d);
        } catch (NumberFormatException e) {
            return r;
        }
    }

    // ---------- Screen ----------

    @Override public View view() { return root; }

    @Override
    public View defaultFocus() { return empty.getVisibility() == View.VISIBLE ? emptyBtn : gridAdapter.getCursor() != null && grid.getCount() == 0 ? catBtn : grid; }

    @Override
    public boolean onBack() {
        if (drawerOpen) {
            // Com uma busca de categoria digitada, o primeiro Voltar limpa; o seguinte fecha a sidebar.
            if (catSearch.clear()) cats.requestFocus();
            else closeDrawer();
            return true;
        }
        if (titleSearch.clearSilently()) {
            query = "";
            loadItems();
            grid.requestFocus();
            return true;
        }
        if (titleSearch.hasFocus()) {
            if (grid.getCount() > 0) grid.requestFocus();
            else catBtn.requestFocus();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        if (!loaded) load();
        else onNewEpisodes(); // viu um episódio novo: o selo sai
    }

    @Override public void onHide() { dropDrawer(); }

    @Override public void onCatalogChanged() { load(); }

    @Override
    public void onNewEpisodes() {
        if (!loaded || !Db.SERIES.equals(kind)) return;
        Bg.run(() -> {
            Set<String> ns = com.lumen.play.data.NewEps.forActive(c).keySet();
            Bg.ui(() -> {
                if (ns.equals(newSids)) return;
                newSids = ns;
                gridAdapter.notifyDataSetChanged();
            });
        });
    }

    @Override
    public void onSyncProgress(String status, boolean running) {
        if (empty.getVisibility() == View.VISIBLE) showEmpty(true);
    }
}
