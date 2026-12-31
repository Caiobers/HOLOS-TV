package com.lumen.play.screens;

import android.content.Context;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CursorAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Epg;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Art;
import com.lumen.play.design.Cards;
import com.lumen.play.design.CatSearch;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.NavBar;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * TV ao Vivo, como no iPad: canais à esquerda (lista virtualizada direto do SQLite) e prévia grande à direita, com o
 * programa atual e o próximo embaixo. As categorias ficam na sidebar, igual a Filmes e Séries: ← na lista (ou a pílula
 * com a categoria) abre, OK escolhe, → e Voltar fecham. Nos canais, OK assiste; segurar OK ou Menu favorita.
 */
public final class LiveScreen implements Screen {
    private final Context c;
    private final Host host;
    private final FrameLayout root;
    private final LinearLayout body;
    private final ListView cats, chans;
    private final CatAdapter catAdapter = new CatAdapter();
    private final CatSearch catSearch;
    private com.lumen.play.design.TitleSearch chanSearch;
    private String query = "";
    private final Set<String> favCats = new HashSet<>();
    private final GlassButton favBtn;
    private ChanAdapter chanAdapter;
    private final FrameLayout empty;
    private final TextView emptyTitle, emptyBody;
    private final GlassButton emptyBtn;
    // painel de informações
    private final ImageView infoLogo;
    private final View infoArt;
    /** Altura reservada embaixo da prévia: nome, no ar, barra e a seguir. */
    private static final int INFO_H = 112;
    private int infoPos;
    private final LivePreview preview;
    private final TextView infoName, infoNum, nowTitle, nowTime, nextTitle;
    private final Cards.Bar nowBar;
    private final TextView live;
    /** Depois de uma busca por voz: foco na lista quando os canais chegarem (ou no campo, se nada achou). */
    private boolean focusAfterLoad;
    private String currentCid = Db.CAT_FAV; // abre sempre em Favoritos
    private final com.lumen.play.design.SideDrawer drawer;
    private final GlassButton catBtn;
    /** Canais por categoria (aparece depois da lista: contar não segura a abertura da tela). */
    private Map<String, Integer> counts = new HashMap<>();
    /** Roda quando a lista recebe os canais pedidos. */
    private Runnable whenLoaded;
    private final Set<String> favs = new HashSet<>();
    private long epgFor = -1;
    private boolean loaded, shown;

    public LiveScreen(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new FrameLayout(c);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(Theme.dp(Theme.EDGE - 24), Theme.dp(96), Theme.dp(Theme.EDGE - 16), 0);
        body.setClipChildren(false);
        body.setClipToPadding(false); // Favoritar cresce no foco sem cortar na borda
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        // categorias
        cats = list();
        cats.setAdapter(catAdapter);
        catSearch = new CatSearch(c, cats, this::showCats);
        drawer = new com.lumen.play.design.SideDrawer(c, CatSearch.column(c, catSearch, cats), this::closeDrawer, catSearch::clear);
        // canais
        chanAdapter = new ChanAdapter();
        chans = list();
        chans.setAdapter(chanAdapter);
        chanSearch = new com.lumen.play.design.TitleSearch(c, chans, q -> {
            query = q;
            loadChannels();
        }, false); // sempre aberta, como em Filmes e Séries
        chanSearch.setScope("Favoritos");
        // Em cima da lista: a pílula com a categoria aberta e o microfone; embaixo dela, a busca de canais.
        catBtn = new GlassButton(c, "Favoritos").icon(com.lumen.play.design.Icons.LIST, 18);
        catBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY);
        catBtn.setPadding(Theme.dp(16), 0, Theme.dp(16), 0);
        catBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        catBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        catBtn.setOnClickListener(v -> openDrawer());
        catBtn.setOnFocusChangeListener((v, f) -> {
            if (f) settleFocus();
            else leaving();
        });
        catBtn.setOnKeyListener((v, code, e) -> {
            settled = true;
            if (code != KeyEvent.KEYCODE_DPAD_LEFT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) openDrawer();
            return true;
        });
        LinearLayout chanHead = new LinearLayout(c);
        chanHead.setOrientation(LinearLayout.HORIZONTAL);
        chanHead.setClipChildren(false);
        chanHead.addView(catBtn, new LinearLayout.LayoutParams(0, Theme.dp(38), 1f));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(Theme.dp(38), Theme.dp(38));
        ml.leftMargin = Theme.dp(10);
        chanHead.addView(com.lumen.play.design.MicButton.create(c, () -> host.voiceSearch()), ml);
        LinearLayout chanCol = new LinearLayout(c);
        chanCol.setOrientation(LinearLayout.VERTICAL);
        chanCol.setClipChildren(false);
        // As linhas têm 8dp de respiro para o seletor: a pílula e a busca recuam o mesmo tanto e tudo se alinha.
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.leftMargin = hl.rightMargin = Theme.dp(8);
        chanCol.addView(chanHead, hl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Theme.dp(38));
        sl.leftMargin = sl.rightMargin = Theme.dp(8);
        sl.topMargin = Theme.dp(10);
        chanCol.addView(chanSearch, sl);
        LinearLayout.LayoutParams cll = new LinearLayout.LayoutParams(-1, 0, 1f);
        cll.topMargin = Theme.dp(4);
        chanCol.addView(chans, cll);
        // painel do canal: prévia grande de ponta a ponta no topo, dados do canal embaixo
        LinearLayout info = new LinearLayout(c) {
            // Prévia sempre em 16:9, do tamanho que o painel tiver. Em tela baixa (celular deitado) ela encolhe
            // para o nome do canal, o Favoritar e a programação continuarem aparecendo embaixo.
            @Override
            protected void onMeasure(int ws, int hs) {
                int w = MeasureSpec.getSize(ws), room = MeasureSpec.getSize(hs) - Theme.dp(INFO_H);
                if (w > 0 && room > 0 && getChildCount() > 0) {
                    int h = Math.round(w * 9f / 16f);
                    if (h > room) h = Math.max(1, room - Theme.dp(12));
                    ViewGroup.LayoutParams box = getChildAt(0).getLayoutParams();
                    box.height = h;
                    box.width = Math.min(w, Math.round(h * 16f / 9f));
                }
                super.onMeasure(ws, hs);
            }
        };
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        // Caixa 16:9: vídeo da prévia por baixo, logo do canal por cima (some quando o vídeo começa).
        FrameLayout logoBox = new FrameLayout(c);
        logoBox.setBackground(Theme.round(0xFF000000, 20));
        logoBox.setClipToOutline(true); // o vídeo segue os cantos arredondados
        android.view.TextureView video = new android.view.TextureView(c);
        logoBox.addView(video, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout cover = new FrameLayout(c);
        cover.setBackgroundColor(Theme.CARD);
        infoArt = new View(c);
        cover.addView(infoArt, new FrameLayout.LayoutParams(-1, -1));
        infoLogo = new ImageView(c);
        infoLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(-1, -1);
        ll.setMargins(Theme.dp(60), Theme.dp(40), Theme.dp(60), Theme.dp(40));
        cover.addView(infoLogo, ll);
        TextView noSignal = Theme.text(c, "Prévia indisponível", Theme.T_CAPTION, Theme.TEXT2, Theme.SEMI);
        noSignal.setPadding(Theme.dp(12), Theme.dp(6), Theme.dp(12), Theme.dp(6));
        noSignal.setBackground(Theme.round(0x99000000, 8));
        noSignal.setVisibility(View.GONE);
        FrameLayout.LayoutParams nsl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        nsl.bottomMargin = Theme.dp(14);
        cover.addView(noSignal, nsl);
        logoBox.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        preview = new LivePreview(c, video, cover, noSignal);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, Theme.dp(260));
        pl.gravity = Gravity.CENTER_HORIZONTAL;
        info.addView(logoBox, pl);
        LinearLayout text = new LinearLayout(c);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(Theme.dp(2), Theme.dp(10), Theme.dp(2), Theme.dp(10));
        // O botão Favoritar cresce ao ganhar foco: não pode ser cortado pela linha nem pela margem do painel.
        text.setClipChildren(false);
        text.setClipToPadding(false);
        info.addView(text, new LinearLayout.LayoutParams(-1, 0, 1f));
        // Linha do nome: número + nome à esquerda, Favoritar à direita (como os botões de rodapé).
        LinearLayout nameRow = new LinearLayout(c);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.setClipChildren(false);
        nameRow.setClipToPadding(false);
        infoNum = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT3, Theme.SEMI);
        LinearLayout.LayoutParams inl = new LinearLayout.LayoutParams(-2, -2);
        inl.rightMargin = Theme.dp(10);
        nameRow.addView(infoNum, inl);
        infoName = Theme.text(c, "", Theme.T_HEADLINE + 2, Theme.TEXT, Theme.BOLD);
        infoName.setSingleLine(true);
        infoName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1f);
        nameRow.addView(infoName, nl);
        favBtn = new GlassButton(c, "☆  Favoritar canal");
        favBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_CAPTION + 1);
        favBtn.setPadding(Theme.dp(14), Theme.dp(7), Theme.dp(14), Theme.dp(7));
        favBtn.setOnClickListener(v -> toggleFav(current()));
        favBtn.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && e.getAction() == KeyEvent.ACTION_DOWN) {
                chans.requestFocus();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams fbl = new LinearLayout.LayoutParams(-2, -2);
        fbl.leftMargin = Theme.dp(10);
        nameRow.addView(favBtn, fbl);
        text.addView(nameRow, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout nowRow = new LinearLayout(c);
        nowRow.setOrientation(LinearLayout.HORIZONTAL);
        nowRow.setGravity(Gravity.CENTER_VERTICAL);
        live = Theme.text(c, "AO VIVO", Theme.T_MICRO, Theme.TEXT, Theme.BOLD);
        live.setLetterSpacing(0.08f);
        live.setPadding(Theme.dp(7), Theme.dp(3), Theme.dp(7), Theme.dp(3));
        live.setBackground(Theme.round(Theme.LIVE, 5));
        nowRow.addView(live);
        nowTime = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT3, Theme.MED);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.leftMargin = Theme.dp(10);
        tl.rightMargin = Theme.dp(12);
        nowRow.addView(nowTime, tl);
        nowTitle = Theme.text(c, "", Theme.T_BODY, Theme.TEXT, Theme.SEMI);
        nowTitle.setSingleLine(true);
        nowTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ntl = new LinearLayout.LayoutParams(0, -2, 1f);
        nowRow.addView(nowTitle, ntl);
        text.addView(nowRow, lp(8));
        nowBar = (Cards.Bar) Cards.progress(c, 0, 3);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Theme.dp(3.5f));
        bl.topMargin = Theme.dp(10);
        text.addView(nowBar, bl);
        nextTitle = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        nextTitle.setSingleLine(true);
        nextTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(-1, -2);
        xl.topMargin = Theme.dp(8);
        text.addView(nextTitle, xl);

        body.addView(chanCol, new LinearLayout.LayoutParams(Theme.dp(286), -1));
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -1, 1f);
        il.leftMargin = Theme.dp(14);
        body.addView(info, il);
        drawer.addTo(root);

        // estado vazio (sem lista / baixando)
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

        // comportamento
        // Abrindo a sidebar: o seletor cai na categoria aberta, não na que está na mesma altura do canal.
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
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e.getAction() == KeyEvent.ACTION_DOWN) {
                closeDrawer();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) {
                catMenu(cats.getSelectedItemPosition());
                return true;
            }
            return code == KeyEvent.KEYCODE_MENU;
        });
        cats.setOnItemClickListener((p, v, pos, id) -> {
            // A sidebar sai quando os canais chegam (ou logo depois, se demorarem): trocar a lista no meio da
            // animação a faria engasgar.
            Runnable close = this::closeDrawer;
            whenLoaded = () -> {
                root.removeCallbacks(close);
                root.post(close);
            };
            if (applyCat(pos)) root.postDelayed(close, 250);
            else whenLoaded.run();
        });
        chans.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { showInfo(pos); }

            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        chans.setOnItemClickListener((p, v, pos, id) -> {
            preview.release(); // libera a conexão antes da tela cheia (limite de telas do plano)
            host.playChannel(currentCid, id);
        });
        favBtn.setOnFocusChangeListener((v, f) -> { if (!f) leaving(); });
        chans.setOnFocusChangeListener((v, f) -> {
            if (f) {
                settled = true;
                showInfo(current());
            } else leaving();
        });
        chans.setOnItemLongClickListener((p, v, pos, id) -> {
            chanMenu(pos);
            return true;
        });
        chans.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && e.getAction() == KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) openDrawer();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e.getAction() == KeyEvent.ACTION_DOWN) {
                // → vai para o botão Favoritar, ao lado da prévia.
                if (favBtn.getVisibility() == View.VISIBLE) favBtn.requestFocus();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) {
                chanMenu(chans.getSelectedItemPosition());
                return true;
            }
            return code == KeyEvent.KEYCODE_MENU;
        });
    }

    private static LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    /** ListView com seleção de vidro (D-pad nativo, reciclagem de linhas). */
    ListView list() {
        ListView l = new ListView(c);
        l.setDivider(null);
        l.setDividerHeight(Theme.dp(4));
        l.setVerticalScrollBarEnabled(false);
        l.setSelector(Theme.listSelector(12));
        l.setDrawSelectorOnTop(false);
        l.setItemsCanFocus(false);
        l.setCacheColorHint(0);
        l.setOverScrollMode(View.OVER_SCROLL_NEVER);
        l.setPadding(Theme.dp(8), Theme.dp(8), Theme.dp(8), Theme.dp(8));
        l.setClipToPadding(true); // a lista rola por baixo do campo de busca, sem passar por cima dele
        return l;
    }

    // ---------- sidebar de categorias ----------

    /**
     * Primeira abertura: com a lista ainda vazia, o foco cai na pílula de categorias. Se ninguém mexeu no controle
     * desde então, ele desce para o primeiro canal assim que der.
     */
    private boolean settled;

    private void settleFocus() {
        if (settled || !catBtn.hasFocus() || chans.getCount() == 0) return;
        chans.post(() -> { if (!settled && catBtn.hasFocus()) chans.requestFocus(); });
    }

    /** O foco saiu de um ponto da tela: a prévia só para se ele saiu da tela toda (barra de abas, janela aberta). */
    private void leaving() {
        chans.post(() -> { if (!body.hasFocus() && !drawer.isOpen()) preview.select(null); });
    }

    private void openDrawer() {
        if (drawer.isOpen() || body.getVisibility() != View.VISIBLE) return;
        int row = 0;
        for (int i = 0; i < catAdapter.getCount(); i++) if (catAdapter.cid(i).equals(currentCid)) row = i;
        cats.setSelectionFromTop(row, row < 6 ? row * Theme.dp(48) : cats.getHeight() / 3);
        drawer.open(); // a prévia continua tocando atrás
        cats.requestFocus();
    }

    /** Recolhe a sidebar e devolve o foco aos canais. */
    private void closeDrawer() {
        if (!drawer.isOpen()) return;
        whenLoaded = null;
        if (chans.getCount() > 0) chans.requestFocus();
        else catBtn.requestFocus();
        drawer.close();
    }

    /** Sem animação (a aba saiu da tela, busca por voz ou lista vazia). */
    private void dropDrawer() {
        if (!drawer.isOpen()) return;
        whenLoaded = null;
        drawer.drop();
    }

    /** Total da categoria: null enquanto não foi contado (Vistos recentemente não mostra). */
    private Integer count(String cid) {
        if (Db.CAT_FAV.equals(cid)) return loaded ? (Integer) favs.size() : null;
        if (!Db.CAT_ALL.equals(cid)) return counts.get(cid);
        int n = 0;
        for (int v : counts.values()) n += v;
        return n == 0 ? null : (Integer) n;
    }

    private static String num(int n) { return java.text.NumberFormat.getIntegerInstance(new Locale("pt", "BR")).format(n); }

    /** Pílula com a categoria aberta e o total: "Esportes · 48". */
    private void bindCatBtn() {
        String name = "Todos os canais";
        for (String[] r : catSearch.all()) if (r[0].equals(currentCid)) name = r[1];
        Integer n = count(currentCid);
        catBtn.setText(n == null ? name : name + "  ·  " + num(n));
    }

    /** Segurar OK (ou Menu) numa categoria: vira uma fileira no Início. */
    private void toggleCat(int pos) {
        if (pos < 0 || pos >= catAdapter.getCount()) return;
        String cid = catAdapter.cid(pos);
        String name = catAdapter.name(pos);
        if (cid.startsWith("\u0001") || Db.CAT_ALL.equals(cid) || Db.CAT_FAV.equals(cid) || Db.CAT_RECENT.equals(cid)) return;
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFavCat(Db.LIVE, cid);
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
                        Db.get(c).setHidden(Db.LIVE, "cat", cid, name, true);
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
        int sel = filtering && list.size() > 3 ? 3 : 0;
        if (!filtering) for (int i = 0; i < list.size(); i++) if (list.get(i)[0].equals(currentCid)) sel = i;
        cats.setSelection(sel);
    }

    /** Abre a categoria da linha. false = já era a aberta. */
    private boolean applyCat(int pos) {
        if (pos < 0 || pos >= catAdapter.getCount()) return false;
        String cid = catAdapter.cid(pos);
        if (cid.equals(currentCid) && chanAdapter.getCursor() != null) return false;
        currentCid = cid;
        catAdapter.notifyDataSetChanged();
        chanSearch.clearSilently();
        query = "";
        chanSearch.setScope(catAdapter.name(pos));
        loadChannels();
        return true;
    }

    // ---------- dados ----------

    private void load() {
        loaded = true;
        final String me = com.lumen.play.data.Users.active(c);
        Bg.run(() -> {
            Db db = Db.get(c);
            List<String[]> list = new ArrayList<>();
            list.add(new String[] {Db.CAT_FAV, "Favoritos"}); // sempre no topo
            list.add(new String[] {Db.CAT_ALL, "Todos os canais"});
            list.add(new String[] {Db.CAT_RECENT, "Vistos recentemente"});
            try (Cursor cu = db.categories(Db.LIVE)) {
                while (cu.moveToNext()) list.add(new String[] {cu.getString(1), cu.getString(2)});
            }
            Set<String> fc = new HashSet<>();
            List<String> fcOrder = new ArrayList<>();
            for (String[] k : db.favCategories()) if (k[0].equals(Db.LIVE)) { fc.add(k[1]); fcOrder.add(k[1]); }
            // Categorias favoritas sobem para logo abaixo das fixas do topo, na ordem em que foram favoritadas.
            List<String[]> favRows = new ArrayList<>();
            for (String id : fcOrder) {
                for (int i = 3; i < list.size(); i++) {
                    if (list.get(i)[0].equals(id)) { favRows.add(list.remove(i)); break; }
                }
            }
            list.addAll(3, favRows);
            Set<String> f = new HashSet<>();
            try (Cursor cu = db.favorites(Db.LIVE, -1)) {
                while (cu.moveToNext()) f.add(cu.getString(Db.C_KEY));
            }
            int total = db.count(Db.LIVE);
            Bg.ui(() -> {
                if (!me.equals(com.lumen.play.data.Users.active(c))) return; // da pessoa anterior: a leitura da nova já foi pedida
                favCats.clear();
                favCats.addAll(fc);
                favs.clear();
                favs.addAll(f);
                showEmpty(total == 0);
                if (total == 0) {
                    catSearch.setAll(list, 3);
                    return;
                }
                if (f.isEmpty() && Db.CAT_FAV.equals(currentCid)) currentCid = Db.CAT_ALL;
                boolean found = false;
                for (String[] it : list) if (it[0].equals(currentCid)) found = true;
                if (!found) currentCid = Db.CAT_ALL;
                for (String[] it : list) if (it[0].equals(currentCid)) chanSearch.setScope(it[1]);
                catSearch.setAll(list, 3);
                loadChannels();
            });
            if (total == 0) return;
            Map<String, Integer> n = db.countByCat(Db.LIVE);
            Bg.ui(() -> {
                counts = n;
                catAdapter.notifyDataSetChanged();
                bindCatBtn();
            });
        });
    }

    private void loadChannels() {
        final String cid = currentCid, me = com.lumen.play.data.Users.active(c);
        bindCatBtn();
        Bg.run(() -> {
            Cursor cu = Db.get(c).liveItems(cid, query);
            cu.getCount(); // executa a consulta fora da thread principal
            Bg.ui(() -> {
                if (!me.equals(com.lumen.play.data.Users.active(c)) || !cid.equals(currentCid)) {
                    cu.close();
                    return;
                }
                Cursor old = chanAdapter.swapCursor(cu);
                if (old != null) old.close();
                chans.setSelection(0);
                showInfo(0);
                if (focusAfterLoad) {
                    focusAfterLoad = false;
                    if (cu.getCount() > 0) chans.requestFocus();
                    else chanSearch.requestFocus();
                }
                if (whenLoaded != null) whenLoaded.run();
                // Sem canais (ou ainda sem tamanho) a lista não segura o foco: ele não pode se perder.
                if (shown && cu.getCount() > 0) settleFocus();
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
            emptyBody.setText("Cadastre seu servidor Xtream Codes ou link M3U em Ajustes para ver os canais aqui.");
            emptyBtn.setVisibility(View.VISIBLE);
        } else {
            emptyTitle.setText("Nenhum canal ao vivo");
            emptyBody.setText("Sua lista não trouxe canais ao vivo. Tente atualizar em Ajustes.");
            emptyBtn.setVisibility(View.VISIBLE);
        }
    }

    private Media at(int pos) {
        Cursor cu = chanAdapter.getCursor();
        if (cu == null || pos < 0 || !cu.moveToPosition(pos)) return null;
        return Db.media(cu);
    }

    /** Canal em destaque; no toque a lista não tem seleção, então vale o último mostrado. */
    private int current() {
        int pos = chans.getSelectedItemPosition();
        return pos >= 0 ? pos : infoPos;
    }

    private void showInfo(int pos) {
        infoPos = Math.max(0, pos);
        Media m = at(pos);
        if (m == null) {
            // Categoria vazia: limpa o painel (nada do canal anterior).
            epgFor = -1;
            preview.select(null);
            boolean searching = query != null && !query.trim().isEmpty();
            infoName.setText(searching ? "Nenhum canal encontrado" : "Nenhum canal aqui");
            live.setVisibility(View.GONE);
            nowTime.setVisibility(View.GONE);
            infoNum.setVisibility(View.GONE);
            infoLogo.setImageDrawable(null);
            infoArt.setBackground(null);
            favBtn.setVisibility(View.INVISIBLE);
            nowTitle.setText(searching ? "Tente outro nome ou procure em Todos os canais."
                    : Db.CAT_FAV.equals(currentCid) ? "Segure OK num canal para favoritá-lo." : "");
            nowTime.setText("");
            nextTitle.setText("");
            nowBar.setVisibility(View.INVISIBLE);
            return;
        }
        favBtn.setVisibility(View.VISIBLE);
        live.setVisibility(View.VISIBLE);
        nowTime.setVisibility(View.VISIBLE);
        infoName.setText(m.title);
        markFav(m);
        // Prévia só quando o seletor está na lista de canais (não ao abrir a aba).
        preview.select((chans.hasFocus() || drawer.isOpen()) && shown ? m.url : null);
        infoNum.setText(m.number > 0 ? String.valueOf(m.number) : "");
        infoNum.setVisibility(m.number > 0 ? View.VISIBLE : View.GONE);
        infoArt.setBackground(m.poster == null ? new Art(Art.LOGO, m.seed, m.title) : null);
        Images.load(infoLogo, m.poster, Theme.dp(228), Theme.dp(98));
        nowTitle.setText("Carregando programação…");
        nowTime.setText("");
        nextTitle.setText("");
        nowBar.set(0);
        nowBar.setVisibility(View.INVISIBLE);
        final long id = m.id;
        epgFor = id;
        chans.removeCallbacks(epgTask);
        epgTask = () -> Bg.net(() -> {
            String[] e = Epg.nowNext(c, m);
            List<String[]> later = Db.get(c).programs(m.epg, 5);
            Bg.ui(() -> {
                if (epgFor != id) return;
                if (e == null || e[0] == null) {
                    nowTitle.setText("Programação indisponível");
                    return;
                }
                SimpleDateFormat f = new SimpleDateFormat("HH:mm", new Locale("pt", "BR"));
                nowTitle.setText(e[0]);
                try {
                    long st = Long.parseLong(e[2]), en = Long.parseLong(e[3]);
                    nowTime.setText(f.format(new Date(st)) + " – " + f.format(new Date(en)));
                    nowBar.set((System.currentTimeMillis() - st) / (float) Math.max(1, en - st));
                    nowBar.setVisibility(View.VISIBLE);
                } catch (Exception ignored) {
                    // sem horário
                }
                // Guia local: o próximo com horário; sem ele, o "a seguir" do Xtream. Os outros já estão no guia do player.
                String next = e[1];
                for (String[] p : later) {
                    if (Long.parseLong(p[1]) <= System.currentTimeMillis()) continue;
                    next = f.format(new Date(Long.parseLong(p[1]))) + "  ·  " + p[0];
                    break;
                }
                nextTitle.setText(next == null ? "" : "A seguir   " + next);
            });
        });
        chans.postDelayed(epgTask, 450);
    }

    private Runnable epgTask = () -> {};

    private void markFav(Media m) {
        boolean on = m != null && favs.contains(m.skey);
        favBtn.setText(on ? "★  Nos favoritos" : "☆  Favoritar canal");
        favBtn.setOn(on);
    }

    private static LinearLayout.LayoutParams lpw(int w, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    @Override
    public boolean onVoice(String text) {
        // Favoritos e Vistos recentemente têm poucos canais: a busca por voz procura em Todos os canais.
        if (Db.CAT_FAV.equals(currentCid) || Db.CAT_RECENT.equals(currentCid)) {
            currentCid = Db.CAT_ALL;
            catAdapter.notifyDataSetChanged();
            for (int i = 0; i < catAdapter.getCount(); i++) {
                if (Db.CAT_ALL.equals(catAdapter.cid(i))) {
                    cats.setSelection(i);
                    chanSearch.setScope(catAdapter.name(i));
                }
            }
        }
        dropDrawer();
        focusAfterLoad = true;
        chanSearch.setText(text);
        chanSearch.setSelection(chanSearch.length());
        return true;
    }

    private void chanMenu(int pos) {
        Media m = at(pos);
        if (m == null) return;
        TitleMenu.channel(c, host, m, Db.CAT_RECENT.equals(currentCid), () -> favChanged(m, Db.get(c).isFav(m.skey)), this::loadChannels);
    }

    private void toggleFav(int pos) {
        Media m = at(pos);
        if (m == null) return;
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFav(m.skey, Db.LIVE);
            Bg.ui(() -> {
                favChanged(m, on);
                host.hint(on ? "★  " + m.title + " nos favoritos" : m.title + " saiu dos favoritos");
            });
        });
    }

    private void favChanged(Media m, boolean on) {
        if (on) favs.add(m.skey);
        else favs.remove(m.skey);
        chanAdapter.notifyDataSetChanged();
        catAdapter.notifyDataSetChanged();
        bindCatBtn();
        markFav(m);
        if (Db.CAT_FAV.equals(currentCid)) loadChannels();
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
            // Categoria aberta em amarelo; o foco é o vidro do seletor (assim dá para ver os dois).
            t.setTextColor(cur ? Theme.CURRENT : Theme.TEXT2);
            t.setTypeface(cur ? Theme.BOLD : Theme.MED);
            Integer total = count(it[0]);
            n.setText(total == null ? "" : num(total));
            return row;
        }
    }

    private static final int[] CHAN_SOLID = {0xFF1F3A68, 0xFF5B2A6E, 0xFF7A2E3A, 0xFF1E5A4C, 0xFF6B4A1E, 0xFF2D3F7A, 0xFF4A2F5E, 0xFF22545E};

    /** "Globo News HD" -> "GN"; números ficam ("SporTV 2" -> "S2"). */
    static String initials(String name) {
        if (name == null) return "";
        StringBuilder b = new StringBuilder();
        for (String w : name.replaceAll("(?i)\\b(hd|fhd|sd|4k|uhd|h265)\\b", "").trim().split("[\\s|:\\-]+")) {
            if (w.isEmpty()) continue;
            b.append(Character.toUpperCase(w.charAt(0)));
            if (b.length() == 2) break;
        }
        return b.toString();
    }

    private static final java.text.SimpleDateFormat HHMM = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT);

    private final class ChanAdapter extends CursorAdapter {
        ChanAdapter() { super(c, null, 0); }

        @Override
        public View newView(Context ctx, Cursor cu, ViewGroup parent) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Theme.dp(6), Theme.dp(7), Theme.dp(10), Theme.dp(7));
            TextView num = Theme.text(ctx, "", Theme.T_CAPTION, Theme.TEXT3, Theme.SEMI);
            num.setGravity(Gravity.END);
            row.addView(num, new LinearLayout.LayoutParams(Theme.dp(28), -2));
            FrameLayout box = new FrameLayout(ctx);
            GradientDrawable g = Theme.round(0x14FFFFFF, 8);
            box.setBackground(g);
            ImageView logo = new ImageView(ctx);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(-1, -1);
            il.setMargins(Theme.dp(3), Theme.dp(3), Theme.dp(3), Theme.dp(3));
            // Sem logo (ou logo que não carrega): iniciais do canal no lugar.
            TextView ini = Theme.text(ctx, "", Theme.T_MICRO, Theme.TEXT2, Theme.BOLD);
            ini.setGravity(Gravity.CENTER);
            box.addView(ini, new FrameLayout.LayoutParams(-1, -1));
            box.addView(logo, il);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Theme.dp(46), Theme.dp(30));
            bl.leftMargin = Theme.dp(8);
            row.addView(box, bl);
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = Theme.text(ctx, "", Theme.T_BODY, Theme.TEXT, Theme.SEMI);
            texts.addView(name);
            TextView now = Theme.text(ctx, "", Theme.T_MICRO + 0.5f, Theme.TEXT3, Theme.MED);
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
            wl.topMargin = Theme.dp(2);
            texts.addView(now, wl);
            // Como no iPad: barrinha do programa atual e "21:30 · Próximo programa".
            View bar = Cards.progress(ctx, 0, 2);
            LinearLayout.LayoutParams brl = new LinearLayout.LayoutParams(Theme.dp(120), Theme.dp(2));
            brl.topMargin = Theme.dp(4);
            texts.addView(bar, brl);
            TextView next = Theme.text(ctx, "", Theme.T_MICRO, Theme.TEXT3, Theme.REG);
            LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(-1, -2);
            xl.topMargin = Theme.dp(3);
            texts.addView(next, xl);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1f);
            nl.leftMargin = Theme.dp(10);
            row.addView(texts, nl);
            TextView star = Theme.text(ctx, "★", Theme.T_BODY, Theme.TEXT, Theme.BOLD);
            row.addView(star);
            row.setTag(new View[] {num, logo, name, star, now, ini, bar, next});
            return row;
        }

        @Override
        public void bindView(View v, Context ctx, Cursor cu) {
            View[] h = (View[]) v.getTag();
            int n = cu.getInt(Db.C_NUM);
            ((TextView) h[0]).setText(n > 0 ? String.valueOf(n) : "");
            String nm = cu.getString(Db.C_NAME);
            TextView ini = (TextView) h[5];
            ini.setText(initials(nm));
            ini.setTextColor(Theme.TEXT);
            ini.setVisibility(View.VISIBLE);
            final View box = (View) ini.getParent();
            box.setBackground(Theme.round(CHAN_SOLID[Math.abs((nm == null ? 0 : nm.hashCode()) % CHAN_SOLID.length)], 8));
            ImageView logo = (ImageView) h[1];
            String url = cu.getString(Db.C_LOGO);
            logo.setTag(url);
            logo.setImageDrawable(null);
            if (url != null && !url.isEmpty()) {
                Images.into(logo, url, Theme.dp(52), Theme.dp(30), false, b -> {
                    logo.setImageBitmap(b);
                    ini.setVisibility(View.INVISIBLE);
                    box.setBackground(Theme.round(0x14FFFFFF, 8));
                });
            }
            ((TextView) h[2]).setText(nm);
            h[3].setVisibility(favs.contains(cu.getString(Db.C_KEY)) ? View.VISIBLE : View.GONE);
            String now = cu.getColumnCount() > Db.C_NOW ? cu.getString(Db.C_NOW) : null;
            ((TextView) h[4]).setText(now == null ? "" : now);
            h[4].setVisibility(now == null ? View.GONE : View.VISIBLE);
            long st = now == null || cu.isNull(Db.C_NOW_START) ? 0 : cu.getLong(Db.C_NOW_START);
            long en = now == null || cu.isNull(Db.C_NOW_STOP) ? 0 : cu.getLong(Db.C_NOW_STOP);
            long t = System.currentTimeMillis();
            boolean hasBar = en > st && st > 0;
            h[6].setVisibility(hasBar ? View.VISIBLE : View.GONE);
            if (hasBar) ((Cards.Bar) h[6]).set(Math.max(0f, Math.min(1f, (t - st) / (float) (en - st))));
            String nx = cu.getColumnCount() > Db.C_NEXT ? cu.getString(Db.C_NEXT) : null;
            TextView nt = (TextView) h[7];
            if (en > 0 && nx != null) {
                nt.setText(HHMM.format(new java.util.Date(en)) + "  ·  " + nx);
                nt.setVisibility(View.VISIBLE);
            } else nt.setVisibility(View.GONE);
        }
    }

    // ---------- Screen ----------

    @Override public View view() { return root; }

    @Override
    public View defaultFocus() { return empty.getVisibility() == View.VISIBLE ? emptyBtn : chans.getCount() == 0 ? catBtn : chans; }

    /** ↓ a partir da aba: direto nos canais (o vizinho mais próximo poderia ser o botão Favoritar). */
    @Override
    public View focusFromNav() { return defaultFocus(); }

    @Override
    public boolean onBack() {
        if (drawer.isOpen()) {
            // Com uma busca de categoria digitada, o primeiro Voltar limpa; o seguinte fecha a sidebar.
            if (catSearch.clear()) cats.requestFocus();
            else closeDrawer();
            return true;
        }
        if (chanSearch.clearSilently()) {
            query = "";
            focusAfterLoad = true;
            loadChannels();
            return true;
        }
        if (chanSearch.hasFocus()) {
            defaultFocus().requestFocus();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        shown = true;
        if (!loaded) load();
        root.removeCallbacks(tick);
        root.postDelayed(tick, 60_000);
    }

    /** A cada minuto, redesenha as barrinhas de progresso da programação na lista. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!shown) return;
            chanAdapter.notifyDataSetChanged();
            root.postDelayed(this, 60_000);
        }
    };

    /**
     * A aba TV ao Vivo foi aberta pela barra: volta para Favoritos (sem busca pendente). Voltar do player, fechar um
     * menu ou a busca por voz não passam por aqui, então a categoria em que a pessoa estava continua.
     */
    public void openedFromNav() {
        if (loaded && !Db.CAT_FAV.equals(currentCid)) {
            currentCid = Db.CAT_FAV;
            catSearch.clear();
            chanSearch.clearSilently();
            query = "";
            chanSearch.setScope("Favoritos");
            load();
        }
    }

    @Override
    public void onHide() {
        shown = false;
        dropDrawer();
        root.removeCallbacks(tick);
        preview.release();
    }

    @Override
    public void onCatalogChanged() {
        if (shown) load();
        else loaded = false; // fora da tela: carrega quando for aberta
    }

    /** Favoritos mudaram em outro aparelho: só as estrelas (e a lista, se for a dos favoritos aberta) atualizam. */
    @Override
    public void onListsChanged() {
        if (!loaded) return;
        final String me = com.lumen.play.data.Users.active(c);
        Bg.run(() -> {
            Set<String> f = Db.get(c).favKeys(Db.LIVE);
            Bg.ui(() -> {
                if (!me.equals(com.lumen.play.data.Users.active(c))) return;
                if (!shown && Db.CAT_RECENT.equals(currentCid)) loaded = false;
                if (f.equals(favs)) return;
                favs.clear();
                favs.addAll(f);
                chanAdapter.notifyDataSetChanged();
                catAdapter.notifyDataSetChanged();
                bindCatBtn();
                markFav(at(infoPos));
                if (Db.CAT_FAV.equals(currentCid)) {
                    if (shown) loadChannels();
                    else loaded = false;
                }
            });
        });
    }

    @Override
    public void onGuideChanged() {
        if (!loaded) return;
        final String cid = currentCid;
        Bg.run(() -> {
            Cursor cu = Db.get(c).liveItems(cid, query);
            cu.getCount();
            Bg.ui(() -> {
                if (!cid.equals(currentCid)) {
                    cu.close();
                    return;
                }
                Cursor old = chanAdapter.swapCursor(cu);
                if (old != null) old.close();
                showInfo(current());
            });
        });
    }

    @Override
    public void onSyncProgress(String status, boolean running) {
        if (empty.getVisibility() == View.VISIBLE) showEmpty(true);
    }
}
