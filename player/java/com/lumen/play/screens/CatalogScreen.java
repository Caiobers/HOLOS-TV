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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Filmes ou Séries: categorias à esquerda e grade de pôsteres 2:3 (GridView reciclada, lida do SQLite).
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
    private int pendingCat = -1;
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
        body.setPadding(Theme.dp(Theme.EDGE - 16), Theme.dp(100), Theme.dp(Theme.EDGE - 30), 0);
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
        View cf = CatSearch.column(c, catSearch, cats);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Theme.dp(230), -1);
        cl.bottomMargin = Theme.dp(28);
        body.addView(cf, cl);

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
        grid.setHorizontalSpacing(Theme.dp(18));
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
        titleSearch.setScope(Db.SERIES.equals(kind) ? "Todas as séries" : "Todos os filmes");
        // Mesma largura da grade: começa no 1º pôster e termina no último (com o microfone na ponta).
        LinearLayout sr = new LinearLayout(c);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setClipChildren(false);
        sr.addView(titleSearch, new LinearLayout.LayoutParams(0, -2, 1f));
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
        gl.leftMargin = Theme.dp(6);
        // A grade termina na mesma linha da coluna de categorias (28dp do fim, contando o respiro de 10dp).
        gl.bottomMargin = Theme.dp(18);
        body.addView(right, gl);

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

        cats.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (!cats.hasFocus()) return; // a lista mudou pela busca: não troca a grade sozinha
                pendingCat = pos;
                cats.removeCallbacks(applyCat);
                cats.postDelayed(applyCat, 220);
            }

            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        // Voltando dos títulos (←): o seletor cai na categoria aberta, não na que está na mesma altura do título.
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
            return code == KeyEvent.KEYCODE_MENU;
        });
        cats.setOnItemClickListener((p, v, pos, id) -> {
            pendingCat = pos;
            applyCat.run();
            grid.requestFocus();
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { activate(v); }

            @Override
            public void onNothingSelected(AdapterView<?> p) { activate(null); }
        });
        grid.setOnFocusChangeListener((v, f) -> activate(f ? grid.getSelectedView() : null));
        // ← na 1ª coluna: volta direto para a categoria aberta (sem a ListView escolher pela altura do título).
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
            for (int i = 0; i < catAdapter.getCount(); i++) if (catAdapter.cid(i).equals(currentCid)) cats.setSelection(i);
            cats.requestFocus();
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
        FocusCard next = cell == null ? null : ((Cell) cell.getTag()).card;
        if (next == activeCard) return;
        if (activeCard != null) activeCard.setActive(false);
        activeCard = next;
        if (next != null && grid.hasFocus()) next.setActive(true);
    }

    private final Runnable applyCat = () -> {
        if (pendingCat < 0 || pendingCat >= catAdapter.getCount()) return;
        String cid = catAdapter.cid(pendingCat);
        if (cid.equals(currentCid) && gridAdapter.getCursor() != null) return;
        currentCid = cid;
        catAdapter.notifyDataSetChanged();
        // Categoria nova: a busca recomeça e passa a valer para ela.
        titleSearch.clearSilently();
        query = "";
        titleSearch.setScope(catAdapter.name(pendingCat));
        loadItems();
    };

    @Override
    public boolean onVoice(String text) {
        titleSearch.setText(text);
        titleSearch.setSelection(titleSearch.length());
        grid.requestFocus();
        return true;
    }

    /** Vem do "Ver todos" do Início: mostra a categoria pedida (null = todos os títulos). */
    private boolean focusGridOnLoad;

    public void openCategory(String cid) {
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
            list.add(new String[] {Db.CAT_ALL, Db.SERIES.equals(kind) ? "Todas as séries" : "Todos os filmes"});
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
        });
    }

    private void loadItems() {
        final String cid = currentCid, q = query;
        Bg.run(() -> {
            Cursor cu = Db.get(c).items(kind, cid, q);
            int n = cu.getCount();
            Bg.ui(() -> {
                if (!cid.equals(currentCid) || !q.equals(query)) {
                    cu.close();
                    return;
                }
                if (n == 0 && !q.isEmpty()) host.hint("Nada encontrado para \"" + q + "\" aqui.");
                activate(null);
                Cursor old = gridAdapter.swapCursor(cu);
                if (old != null) old.close();
                grid.setSelection(0);
                if (focusGridOnLoad && n > 0) {
                    focusGridOnLoad = false;
                    grid.post(grid::requestFocus);
                }
            });
        });
    }

    private void showEmpty(boolean on) {
        empty.setVisibility(on ? View.VISIBLE : View.GONE);
        body.setVisibility(on ? View.GONE : View.VISIBLE);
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
            TextView t = (TextView) v;
            if (t == null) {
                t = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
                t.setPadding(Theme.dp(16), Theme.dp(12), Theme.dp(16), Theme.dp(12));
            }
            String[] it = items.get(pos);
            boolean cur = it[0].equals(currentCid);
            t.setText(favCats.contains(it[0]) ? Theme.starred(it[1]) : it[1]);
            t.setTextColor(cur ? Theme.CURRENT : Theme.TEXT2);
            t.setTypeface(cur ? Theme.BOLD : Theme.MED);
            return t;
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
    public View defaultFocus() { return empty.getVisibility() == View.VISIBLE ? emptyBtn : grid; }

    @Override
    public boolean onBack() {
        // Voltar com a busca aberta: limpa e recolhe para a lupa, devolvendo o foco à lista.
        if (catSearch.hasFocus()) {
            catSearch.clear();
            cats.requestFocus();
            return true;
        }
        if (titleSearch.hasFocus()) {
            if (titleSearch.clearSilently()) {
                query = "";
                loadItems();
            }
            if (grid.getCount() > 0) grid.requestFocus();
            else cats.requestFocus();
            return true;
        }
        if (cats.hasFocus() && catSearch.clear()) return true;
        if ((grid.hasFocus() || titleSearch.hasFocus()) && titleSearch.clearSilently()) {
            query = "";
            loadItems();
            return true;
        }
        if (grid.hasFocus() || titleSearch.hasFocus()) {
            cats.requestFocus();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        if (!loaded) load();
        else onNewEpisodes(); // viu um episódio novo: o selo sai
    }

    @Override public void onHide() {}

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
