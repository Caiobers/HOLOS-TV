package com.lumen.play.screens;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.data.Users;
import com.lumen.play.design.Cards;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.NavBar;
import com.lumen.play.design.Shelf;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minha Lista da pessoa ativa: Continuar Assistindo, Séries e Filmes que ela guardou.
 * OK abre; segurar OK tira da fileira (do histórico ou da lista).
 */
public final class MyListScreen implements Screen {
    private static final String[] ORDER = {"cw", "ser", "vod", "dl", "done_vod", "done_ser"};

    private final Context c;
    private final Host host;
    private final FrameLayout root;
    private final Page page;
    private final LinearLayout content;
    private final com.lumen.play.design.Rows rows;
    private final TextView title, subtitle;
    private final LinearLayout empty;
    private final TextView emptyBody;
    private final GlassButton emptyBtn;
    private final Map<String, Shelf> shelves = new HashMap<>();
    private final Map<String, String> signatures = new HashMap<>();
    private boolean loading, again, shown;

    public MyListScreen(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new FrameLayout(c);
        root.setClipChildren(false);

        page = new Page(c);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setPadding(0, Theme.dp(100), 0, Math.round(c.getResources().getDisplayMetrics().heightPixels * 0.5f));
        rows = new com.lumen.play.design.Rows(content);
        page.addView(content, new ViewGroup.LayoutParams(-1, -2));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(Theme.dp(Theme.EDGE), 0, Theme.dp(Theme.EDGE), Theme.dp(18));
        title = Theme.text(c, "Minha Lista", Theme.T_LARGE, Theme.TEXT, Theme.BOLD);
        head.addView(title);
        subtitle = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = Theme.dp(6);
        head.addView(subtitle, sl);
        content.addView(head);

        empty = new LinearLayout(c);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setClipChildren(false);
        empty.setPadding(Theme.dp(48), Theme.dp(36), Theme.dp(48), Theme.dp(36));
        empty.setBackground(Theme.glass(0x8C16161B, Theme.RIM, Theme.R_PANEL));
        empty.addView(Theme.text(c, "Sua lista está vazia", Theme.T_TITLE, Theme.TEXT, Theme.BOLD));
        emptyBody = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        emptyBody.setSingleLine(false);
        emptyBody.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams ebl = new LinearLayout.LayoutParams(Theme.dp(440), -2);
        ebl.topMargin = Theme.dp(10);
        empty.addView(emptyBody, ebl);
        emptyBtn = new GlassButton(c, "Ver filmes");
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.topMargin = Theme.dp(22);
        empty.addView(emptyBtn, bl);
        emptyBtn.setOnClickListener(v -> host.openTab(Store.configured(c) ? NavBar.MOVIES : NavBar.SETTINGS));
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-2, -2);
        el.gravity = Gravity.CENTER_HORIZONTAL;
        el.topMargin = Theme.dp(40);
        content.addView(empty, el);
        empty.setVisibility(View.GONE);
    }

    private void reload() {
        if (loading) {
            again = true; // algo mudou no meio da leitura: lê de novo ao terminar
            return;
        }
        loading = true;
        final String me = Users.active(c), who = Users.name(c, me);
        Bg.run(() -> {
            Db db = Db.get(c);
            List<Media> cw = db.continueWatching(20);
            List<Media> ser = db.list(db.favorites(Db.SERIES, -1));
            List<Media> vod = db.list(db.favorites(Db.VOD, -1));
            com.lumen.play.data.NewEps.mark(ser, com.lumen.play.data.NewEps.badges(c, com.lumen.play.data.NewEps.forActive(c).keySet()));
            // Celular: o que foi baixado para ver sem internet (como a fileira Baixados do iPad).
            List<Media> dls = new java.util.ArrayList<>();
            if (com.lumen.play.util.Downloads.enabled(c))
                for (com.lumen.play.util.Downloads.Info i : com.lumen.play.util.Downloads.all(c)) dls.add(com.lumen.play.util.Downloads.media(i));
            List<Media> done = db.watched(60);
            List<Media> doneVod = new java.util.ArrayList<>(), doneSer = new java.util.ArrayList<>();
            for (Media m : done) (m.kind == Media.SERIES ? doneSer : doneVod).add(m);
            Bg.ui(() -> {
                loading = false;
                if (!me.equals(Users.active(c))) {
                    // Trocaram de pessoa no meio da leitura: isto é da anterior.
                    again = false;
                    reload();
                    return;
                }
                content.animate().alpha(1f).setDuration(com.lumen.play.design.Theme.DUR);
                subtitle.setText(who + " · segure OK num título para tirar da lista ou trocar a capa");
                setShelf("cw", "Continuar Assistindo", cw);
                com.lumen.play.data.NextEps.refresh(c, this::reload);
                setShelf("ser", "Séries", ser);
                setShelf("vod", "Filmes", vod);
                setShelf("dl", "Baixados", dls);
                // Como no iPad: Já assistidos separado em Filmes e Séries, cada um com o olho para esconder.
                setShelf("done_vod", "Já assistidos · Filmes", doneVod);
                setShelf("done_ser", "Já assistidos · Séries", doneSer);
                boolean none = shelves.isEmpty();
                empty.setVisibility(none ? View.VISIBLE : View.GONE);
                emptyBody.setText(Store.configured(c)
                        ? "Em Filmes ou Séries, segure OK (ou aperte Menu) num título para guardá-lo aqui. O que você começar a assistir também aparece aqui."
                        : "Cadastre sua lista em Ajustes para começar.");
                emptyBtn.setText(Store.configured(c) ? "Ver filmes" : "Ir para Ajustes");
                rows.changed();
                if (again) {
                    again = false;
                    reload();
                }
            });
        });
    }

    private com.lumen.play.design.GlassButton eyeBtn;

    private void setShelf(String key, String name, List<Media> items) {
        // O olho de Já assistidos é de cada pessoa.
        StringBuilder sig = new StringBuilder(key.startsWith("done") ? Users.active(c) : "");
        for (Media m : items) sig.append('|').append(m.skey).append(':').append(m.id).append(':').append(Math.round(m.progress * 50)).append(':').append(m.myRate).append(':').append(m.poster).append(':').append(m.backdrop).append(':').append(m.subtitle).append(m.isNew).append(m.isNext);
        if (sig.toString().equals(signatures.get(key)) && (items.isEmpty() || shelves.containsKey(key))) return;
        signatures.put(key, sig.toString());
        Shelf old = shelves.remove(key);
        int at = -1, focusIndex = -1;
        if (old != null) {
            at = content.indexOfChild(old);
            if (old.hasFocus()) {
                View f = old.findFocus();
                for (int i = 0; i < old.row.getChildCount(); i++) if (old.row.getChildAt(i).findFocus() == f) focusIndex = i;
                // O mesmo título continua em foco, mesmo que a sincronização tenha posto outros antes dele.
                Object k = focusIndex < 0 ? null : old.row.getChildAt(focusIndex).getTag();
                for (int i = 0; k != null && i < items.size(); i++) if (k.equals(items.get(i).skey)) focusIndex = i;
            }
            content.removeView(old);
        }
        if (items.isEmpty()) {
            if (focusIndex >= 0) root.post(() -> { View d = defaultFocus(); if (d != null) d.requestFocus(); });
            return;
        }
        Shelf s = new Shelf(c, name + "  ·  " + items.size());
        if (key.startsWith("done")) {
            final String pk = Users.active(c) + ":" + key;
            final android.content.SharedPreferences sp = c.getSharedPreferences("mylist_eye", 0);
            eyeBtn = s.eye(sp.getBoolean(pk, false), off -> sp.edit().putBoolean(pk, off).apply());
            eyeBtn.setId(View.generateViewId());
        }
        final int up = key.startsWith("done") ? eyeBtn.getId() : 0;
        s.later(items.size(), i -> {
            Cards.Slot v = slot(items.get(i), key, up);
            v.setTag(items.get(i).skey);
            return v;
        });
        if (focusIndex >= 0) s.fill(Integer.MAX_VALUE); // o foco volta para o mesmo card
        int pos = 1; // depois do cabeçalho
        for (String k : ORDER) {
            if (k.equals(key)) break;
            if (shelves.containsKey(k)) pos = content.indexOfChild(shelves.get(k)) + 1;
        }
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Theme.dp(pos == 1 ? 0 : 12);
        content.addView(s, at >= 0 ? at : pos, l);
        shelves.put(key, s);
        if (focusIndex >= 0) {
            View t = s.row.getChildAt(Math.min(focusIndex, s.row.getChildCount() - 1));
            if (t instanceof Cards.Slot) ((Cards.Slot) t).card.requestFocus();
        }
    }

    /** Um card da fileira, com o que o OK e o segurar fazem. up: o olho da fileira, para onde ↑ vai. */
    private Cards.Slot slot(Media m, String key, int up) {
        final boolean wide = key.equals("cw");
        // Minha Lista: poucos itens, capa no maior tamanho do TMDB.
        Cards.Slot slot = wide ? Cards.wide(c, m) : Cards.poster(c, m, true);
        slot.card.setOnClickListener(v -> {
            if (wide) CastScreen.open(c, host, m);
            else if (m.kind == Media.SERIES) host.openSeries(m);
            else host.openMovie(m);
        });
        if (key.equals("dl")) {
            slot.card.setOnClickListener(v -> {
                com.lumen.play.util.Downloads.Info i = com.lumen.play.util.Downloads.info(c, m.skey);
                if (i != null && i.status == com.lumen.play.util.Downloads.DONE) host.playVod(m);
                else host.hint(i == null ? "Download apagado" : com.lumen.play.util.Downloads.label(i));
            });
            slot.card.setOnLongClickListener(v -> {
                host.openPopup(new ConfirmScreen(c, host, "Apagar o download de " + m.title + (m.subtitle != null && m.kind == Media.EPISODE ? " · " + m.subtitle.trim() : "") + "?", "Apagar", () -> {
                    com.lumen.play.util.Downloads.remove(c, m.skey);
                    reload();
                }));
                return true;
            });
            return slot;
        }
        if (key.startsWith("done")) {
            // ↑ num card de Já assistidos vai para o olho da fileira.
            slot.card.setNextFocusUpId(up);
            // Já assistidos: abre para rever ou mudar o joinha; segurar só troca a capa.
            slot.card.setOnLongClickListener(v -> {
                host.openPopup(new OptionsScreen(c, host, m.title, null, new String[] {"Trocar capa"},
                        new Runnable[] {() -> host.openPopup(new ArtPicker(c, host, m))}));
                return true;
            });
            return slot;
        }
        if (wide) {
            slot.card.setOnLongClickListener(v -> {
                TitleMenu.continuing(c, host, m, this::reload, "Remover da lista");
                return true;
            });
            return slot;
        }
        // Segurar: Ir para Episódios (série), Remover da lista ou Trocar capa (como no iPad).
        slot.card.setOnLongClickListener(v -> {
            TitleMenu.list(c, host, m, this::reload);
            return true;
        });
        return slot;
    }

    /** Leva a fileira em foco para perto do topo, com ease-out. */
    private final class Page extends ScrollView {
        private ObjectAnimator anim;

        Page(Context c) {
            super(c);
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipChildren(false);
            setClipToPadding(false);
            setSmoothScrollingEnabled(false);
        }

        @Override
        protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) { return 0; }

        @Override
        public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            View section = focused;
            while (section != null && section.getParent() != content) section = (View) section.getParent();
            if (section == null) return;
            int first = 1;
            int target = content.indexOfChild(section) <= first ? 0 : Math.max(0, section.getTop() - Theme.dp(100));
            rows.going(target);
            if (target == getScrollY()) return;
            if (anim != null) anim.cancel();
            anim = ObjectAnimator.ofInt(this, "scrollY", getScrollY(), target);
            anim.setDuration(Theme.DUR_SLOW);
            anim.setInterpolator(Theme.OUT);
            anim.start();
        }

        @Override
        protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            host.setNavHidden(t > Theme.dp(24));
            rows.scrolled(t);
        }
    }

    // ---------- Screen ----------

    @Override public View view() { return root; }

    @Override
    public View defaultFocus() {
        for (String k : ORDER) {
            Shelf s = shelves.get(k);
            if (s != null && s.row.getChildCount() > 0) {
                View v = s.row.getChildAt(0);
                return v instanceof Cards.Slot ? ((Cards.Slot) v).card : v;
            }
        }
        return emptyBtn;
    }

    @Override
    public boolean onBack() {
        if (page.getScrollY() > 0) {
            defaultFocus().requestFocus();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        shown = true;
        reload();
        artOnce();
    }

    /** Busca capas maiores dos itens da lista (poucos por vez) e recarrega se achou alguma. */
    private boolean artRunning;

    private void artOnce() {
        if (artRunning) return;
        artRunning = true;
        com.lumen.play.util.Bg.net(() -> {
            boolean any = com.lumen.play.data.Sync.fillArt(c, 12);
            Bg.ui(() -> {
                artRunning = false;
                if (any) reload();
            });
        });
    }

    @Override
    public void onHide() {
        shown = false;
        host.setNavHidden(false);
    }

    @Override public void onNewEpisodes() { reload(); }

    /** As fileiras da pessoa anterior somem na hora; voltam já com as da nova. */
    @Override
    public void onUserChanged() {
        content.animate().cancel();
        content.setAlpha(0f);
        reload();
    }

    @Override public void onListsChanged() { reload(); }

    @Override
    public void onCatalogChanged() {
        signatures.clear();
        reload();
    }
}
