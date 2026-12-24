package com.lumen.play.screens;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;
import com.lumen.play.design.Cards;
import com.lumen.play.design.NavBar;
import com.lumen.play.design.Shelf;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;

import java.util.List;

/**
 * Busca estilo tvOS: teclado em grade à esquerda (letras, números, espaço e apagar)
 * e resultados à direita em fileiras (Canais, Filmes, Séries), atualizados enquanto se digita.
 * A busca ignora acentos e maiúsculas ("acao" acha "Ação").
 */
public final class SearchScreen implements Screen {
    private static final String KEYS = "abcdefghijklmnopqrstuvwxyz1234567890";
    private static final int COLS = 6, LIMIT = 40;

    private final Context c;
    private final Host host;
    private final FrameLayout root;
    private final TextView query, status;
    private final LinearLayout results;
    private final Results scroll;
    private final View firstKey;
    private final StringBuilder q = new StringBuilder();
    private int generation;

    public SearchScreen(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new FrameLayout(c);
        root.setClipChildren(false);

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setClipChildren(false);
        body.setPadding(Theme.dp(Theme.EDGE - 16), Theme.dp(100), 0, 0);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        // ---- teclado ----
        LinearLayout kb = new LinearLayout(c);
        kb.setOrientation(LinearLayout.VERTICAL);
        kb.setClipChildren(false);
        kb.setClipToPadding(false);
        kb.setPadding(Theme.dp(18), Theme.dp(18), Theme.dp(18), Theme.dp(18));
        kb.setBackground(Theme.glass(0x8C16161B, Theme.RIM, Theme.R_PANEL));

        query = Theme.text(c, "", Theme.T_TITLE, Theme.TEXT, Theme.SEMI);
        query.setSingleLine(true);
        query.setEllipsize(android.text.TextUtils.TruncateAt.START);
        query.setPadding(Theme.dp(14), Theme.dp(10), Theme.dp(14), Theme.dp(10));
        query.setBackground(Theme.glass(0x24FFFFFF, 0x2EFFFFFF, 12));
        kb.addView(query, new LinearLayout.LayoutParams(-1, -2));

        View first = null;
        LinearLayout row = null;
        for (int i = 0; i < KEYS.length(); i++) {
            if (i % COLS == 0) {
                row = new LinearLayout(c);
                row.setClipChildren(false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
                rl.topMargin = Theme.dp(i == 0 ? 14 : 6);
                kb.addView(row, rl);
            }
            final char ch = KEYS.charAt(i);
            TextView k = key(String.valueOf(ch).toUpperCase(), 40);
            k.setOnClickListener(v -> type(String.valueOf(ch)));
            LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(Theme.dp(40), Theme.dp(40));
            if (i % COLS != 0) kl.leftMargin = Theme.dp(6);
            row.addView(k, kl);
            if (first == null) first = k;
        }
        firstKey = first;

        LinearLayout last = new LinearLayout(c);
        last.setClipChildren(false);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
        ll.topMargin = Theme.dp(6);
        kb.addView(last, ll);
        TextView space = key("espaço", 0);
        space.setOnClickListener(v -> { if (q.length() > 0 && q.charAt(q.length() - 1) != ' ') type(" "); });
        last.addView(space, new LinearLayout.LayoutParams(Theme.dp(40 * 3 + 12), Theme.dp(40)));
        TextView del = key("⌫", 0);
        del.setOnClickListener(v -> backspace());
        del.setOnLongClickListener(v -> { clear(); return true; });
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Theme.dp(40 + 40 + 6), Theme.dp(40));
        dl.leftMargin = Theme.dp(6);
        last.addView(del, dl);
        TextView clr = key("✕", 0);
        clr.setOnClickListener(v -> clear());
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(Theme.dp(40), Theme.dp(40));
        xl.leftMargin = Theme.dp(6);
        last.addView(clr, xl);

        TextView tip = Theme.text(c, "Segure ⌫ para limpar", Theme.T_MICRO, Theme.TEXT3, Theme.MED);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Theme.dp(12);
        kb.addView(tip, tl);

        LinearLayout.LayoutParams kbl = new LinearLayout.LayoutParams(-2, -2);
        body.addView(kb, kbl);

        // ---- resultados ----
        FrameLayout right = new FrameLayout(c);
        right.setClipChildren(false);
        scroll = new Results(c);
        results = new LinearLayout(c);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setClipChildren(false);
        results.setClipToPadding(false);
        results.setPadding(0, 0, 0, Theme.dp(80));
        scroll.addView(results, new ViewGroup.LayoutParams(-1, -2));
        right.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        status = Theme.text(c, "", Theme.T_HEADLINE, Theme.TEXT2, Theme.MED);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(Theme.dp(380), -2, Gravity.CENTER);
        sl.bottomMargin = Theme.dp(80);
        right.addView(status, sl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, -1, 1f);
        rl.leftMargin = Theme.dp(4);
        body.addView(right, rl);

        // Teclas físicas (controle com teclado ou teclado USB) também digitam.
        root.setOnKeyListener(null);
        refreshQuery();
        showStatus();
    }

    private TextView key(String label, int unused) {
        TextView k = new TextView(c) {
            @Override
            protected void onFocusChanged(boolean f, int dir, Rect prev) {
                super.onFocusChanged(f, dir, prev);
                GradientDrawable g = (GradientDrawable) getBackground();
                g.setColor(f ? 0xFFFFFFFF : 0x1AFFFFFF);
                setTextColor(f ? Theme.ON_LIGHT : Theme.TEXT);
                animate().scaleX(f ? 1.12f : 1f).scaleY(f ? 1.12f : 1f).translationZ(f ? Theme.dp(8) : 0)
                        .setDuration(Theme.DUR_FAST + 40).setInterpolator(f ? Theme.SPRING : Theme.OUT).start();
            }
        };
        k.setText(label);
        k.setGravity(Gravity.CENTER);
        k.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, label.length() > 1 ? Theme.T_CAPTION + 1 : Theme.T_HEADLINE);
        k.setTypeface(Theme.SEMI);
        k.setTextColor(Theme.TEXT);
        k.setIncludeFontPadding(false);
        k.setFocusable(true);
        k.setClickable(true);
        k.setDefaultFocusHighlightEnabled(false);
        k.setBackground(Theme.glass(0x1AFFFFFF, 0x1FFFFFFF, 10));
        return k;
    }

    // ---------- digitação ----------

    private void type(String s) {
        if (q.length() >= 40) return;
        q.append(s);
        changed();
    }

    private void backspace() {
        if (q.length() == 0) return;
        q.setLength(q.length() - 1);
        changed();
    }

    /** Busca por voz: troca o texto e busca. */
    public void setQuery(String text) {
        q.setLength(0);
        q.append(text == null ? "" : text.trim());
        changed();
    }

    private void clear() {
        if (q.length() == 0) return;
        q.setLength(0);
        changed();
    }

    private void changed() {
        refreshQuery();
        root.removeCallbacks(run);
        root.postDelayed(run, 260);
    }

    private void refreshQuery() {
        if (q.length() == 0) {
            query.setText("Buscar");
            query.setTextColor(Theme.TEXT3);
        } else {
            query.setText(q + "▏");
            query.setTextColor(Theme.TEXT);
        }
    }

    private final Runnable run = this::search;

    private void search() {
        final String term = q.toString().trim();
        final int gen = ++generation;
        if (term.length() < 2 || !Store.configured(c)) {
            results.removeAllViews();
            showStatus();
            return;
        }
        Bg.run(() -> {
            Db db = Db.get(c);
            List<Media> live = db.list(db.search(Db.LIVE, term, LIMIT));
            List<Media> vod = db.list(db.search(Db.VOD, term, LIMIT));
            List<Media> ser = db.list(db.search(Db.SERIES, term, LIMIT));
            Bg.ui(() -> {
                if (gen != generation) return;
                boolean keepFocus = results.hasFocus();
                results.removeAllViews();
                add("Filmes", vod, 1);
                add("Séries", ser, 2);
                add("Canais", live, 0);
                if (results.getChildCount() == 0) {
                    status.setText("Nada encontrado para “" + term + "”.");
                    status.setVisibility(View.VISIBLE);
                } else {
                    status.setVisibility(View.GONE);
                }
                scroll.scrollTo(0, 0);
                if (keepFocus) firstKey.requestFocus();
            });
        });
    }

    private void showStatus() {
        status.setVisibility(View.VISIBLE);
        if (!Store.configured(c)) status.setText("Cadastre sua lista em Ajustes para buscar canais, filmes e séries.");
        else status.setText("Digite pelo menos 2 letras.\nCanais, filmes e séries aparecem aqui.");
    }

    /** kind: 0 canal, 1 filme, 2 série. */
    private void add(String title, List<Media> items, int kind) {
        if (items.isEmpty()) return;
        Shelf s = new Shelf(c, title + "  ·  " + (items.size() >= LIMIT ? LIMIT + "+" : items.size()));
        s.setInset(26);
        for (Media m : items) {
            Cards.Slot slot = kind == 0 ? Cards.channel(c, m) : Cards.poster(c, m);
            slot.card.setOnClickListener(v -> {
                if (kind == 0) host.playChannel(Db.CAT_ALL, m.id);
                else if (kind == 1) host.openMovie(m);
                else host.openSeries(m);
            });
            slot.card.setOnLongClickListener(v -> {
                if (kind == 0) TitleMenu.channel(c, host, m, false, null, this::search);
                else TitleMenu.list(c, host, m, null);
                return true;
            });
            s.add(slot);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = results.getChildCount() == 0 ? Theme.dp(4) : Theme.dp(6);
        results.addView(s, lp);
    }

    /** Letras e números do teclado físico/controle com teclado também funcionam. */
    public boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DEL) {
            backspace();
            return true;
        }
        int uc = e.getUnicodeChar();
        if (uc > 0 && (Character.isLetterOrDigit(uc) || uc == ' ')) {
            type(Db.norm(String.valueOf((char) uc)));
            return true;
        }
        return false;
    }

    /** Rolagem vertical própria (como a da Home): a fileira focada sobe para perto do topo. */
    private final class Results extends ScrollView {
        private ObjectAnimator anim;

        Results(Context c) {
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
            while (section != null && section.getParent() != results) section = (View) section.getParent();
            if (section == null) return;
            int target = Math.max(0, section.getTop() - Theme.dp(4));
            if (target == getScrollY()) return;
            if (anim != null) anim.cancel();
            anim = ObjectAnimator.ofInt(this, "scrollY", getScrollY(), target);
            anim.setDuration(Theme.DUR_SLOW);
            anim.setInterpolator(Theme.OUT);
            anim.start();
        }
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return firstKey; }

    @Override
    public boolean onBack() {
        if (results.hasFocus()) {
            firstKey.requestFocus();
            return true;
        }
        return false;
    }

    @Override public void onShow() {}
    @Override public void onHide() {}

    @Override
    public void onCatalogChanged() {
        root.removeCallbacks(run);
        search();
    }
}
