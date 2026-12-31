package com.lumen.play.design;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * Fileira horizontal ("swimlane") estilo tvOS: título + cards.
 * - Rolagem animada que mantém o card em foco alinhado à margem esquerda.
 * - Memória de foco: ao voltar para a fileira, o foco cai no último card visitado, não no mais próximo.
 * - Leve: carrega só as capas perto do que está na tela e, numa página com muitas fileiras, os cards podem ser montados
 *   aos poucos ({@link #later}), com o espaço da fileira já reservado para nada pular.
 */
public final class Shelf extends LinearLayout {
    public final LinearLayout row;
    private final TextView h;
    private final Scroller scroller;
    private View last;
    /** Cards que ainda não foram montados. */
    private java.util.function.IntFunction<Cards.Slot> make;
    private int made, total;
    /** A fileira está perto da tela: as capas podem carregar. */
    private boolean near = true;

    public Shelf(Context c, String title) {
        super(c);
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);

        h = Theme.text(c, title, Theme.T_TITLE, 0xEBFFFFFF, Theme.SEMI);
        h.setPadding(Theme.dp(Theme.EDGE), 0, Theme.dp(Theme.EDGE), 0);
        addView(h);

        scroller = new Scroller(c);
        row = new LinearLayout(c) {
            @Override
            public void addFocusables(ArrayList<View> views, int direction, int mode) {
                // ↑/↓ vindo de outra fileira: só o card visível logo acima/abaixo do que está em foco.
                if (!hasFocus() && isShown() && (direction == View.FOCUS_DOWN || direction == View.FOCUS_UP)) {
                    View below = nearest();
                    if (below != null) {
                        views.add(below);
                        return;
                    }
                }
                // Entrando na fileira de fora: só o último card visitado concorre ao foco.
                if (!hasFocus() && last != null && last.getParent() != null && isShown()) {
                    views.add(last);
                    return;
                }
                super.addFocusables(views, direction, mode);
            }

            @Override
            public void requestChildFocus(View child, View focused) {
                super.requestChildFocus(child, focused);
                last = focused;
            }

            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                covers(scroller.getScrollX(), scroller.getScrollX());
            }
        };
        row.setOrientation(HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        scroller.addView(row, new ViewGroup.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        addView(scroller, lp);
    }

    /** Card visível da fileira com o centro mais perto (na horizontal) do centro da view em foco agora. */
    private View nearest() {
        View f = getRootView().findFocus();
        if (f == null || row.getChildCount() == 0) return null;
        int[] p = new int[2];
        f.getLocationOnScreen(p);
        int cx = p[0] + f.getWidth() / 2;
        int[] s = new int[2];
        scroller.getLocationOnScreen(s);
        int left = s[0], right = s[0] + scroller.getWidth();
        View best = null, bestAny = null;
        int bd = Integer.MAX_VALUE, bdAny = Integer.MAX_VALUE;
        for (int i = 0; i < row.getChildCount(); i++) {
            View ch = row.getChildAt(i);
            if (ch.getVisibility() != VISIBLE || !ch.isFocusable() && !(ch instanceof ViewGroup)) continue;
            ch.getLocationOnScreen(p);
            int x0 = p[0], x1 = p[0] + ch.getWidth();
            int d = Math.abs((x0 + x1) / 2 - cx);
            if (d < bdAny) { bdAny = d; bestAny = ch; }
            boolean onScreen = x1 > left + Theme.dp(8) && x0 < right - Theme.dp(8);
            if (onScreen && d < bd) { bd = d; best = ch; }
        }
        View slot = best != null ? best : bestAny;
        if (slot == null) return null;
        // O slot pode envolver o card focável.
        if (slot.isFocusable()) return slot;
        ArrayList<View> in = new ArrayList<>();
        slot.addFocusables(in, View.FOCUS_DOWN);
        return in.isEmpty() ? null : in.get(0);
    }

    /** Margem lateral (padrão: {@link Theme#EDGE}), para fileiras dentro de painéis. */
    public void setInset(int dp) {
        h.setPadding(Theme.dp(dp), 0, Theme.dp(dp), 0);
        scroller.setPadding(Theme.dp(dp), scroller.getPaddingTop(), Theme.dp(dp), scroller.getPaddingBottom());
    }

    /**
     * Olho ao lado do título (como no iPad): esconde ou mostra os cards da fileira. O estado fica com quem chama;
     * onToggle recebe o novo valor de "escondida".
     */
    public GlassButton eye(boolean off, java.util.function.Consumer<Boolean> onToggle) {
        Context c = getContext();
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setClipChildren(false);
        head.setClipToPadding(false);
        head.setPadding(h.getPaddingLeft(), 0, h.getPaddingRight(), 0);
        removeView(h);
        h.setPadding(0, 0, 0, 0);
        head.addView(h, new LinearLayout.LayoutParams(-2, -2));
        final GlassButton b = new GlassButton(c, "");
        b.setContentDescription("Mostrar ou ocultar a fileira");
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.leftMargin = Theme.dp(14);
        head.addView(b, bl);
        addView(head, 0);
        final boolean[] st = {off};
        Runnable show = () -> {
            b.setCompoundDrawablesRelative(null, null, null, null);
            b.icon(st[0] ? Icons.EYE_OFF : Icons.EYE, 18);
            scroller.setVisibility(st[0] ? GONE : VISIBLE);
            h.setAlpha(st[0] ? 0.6f : 1f);
            setPadding(0, 0, 0, st[0] ? Theme.dp(14) : 0);
        };
        show.run();
        b.setOnClickListener(v -> {
            st[0] = !st[0];
            show.run();
            onToggle.accept(st[0]);
        });
        return b;
    }

    public void add(Cards.Slot s) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (row.getChildCount() > 0) lp.leftMargin = Theme.dp(Theme.GAP);
        if (s.cover != null) s.cover.managed = true; // carrega em covers(), depois que a fileira tem lugar na tela
        row.addView(s, lp);
    }

    /** n cards, montados aos poucos com {@link #fill}. O primeiro já entra: é ele que dá a altura da fileira. */
    public void later(int n, java.util.function.IntFunction<Cards.Slot> make) {
        this.make = make;
        total = n;
        fill(1);
    }

    /** Monta até n cards dos que faltam. true = montou algum. */
    public boolean fill(int n) {
        if (make == null) return false;
        java.util.function.IntFunction<Cards.Slot> mk = make;
        for (; n > 0 && made < total; n--) add(mk.apply(made++));
        if (made >= total) make = null;
        return true;
    }

    /** Longe da tela a fileira solta as capas (elas voltam da memória ou do disco quando ela chega perto). */
    public void setNear(boolean on) {
        if (on == near) return;
        near = on;
        if (on) covers(scroller.getScrollX(), scroller.getScrollX());
        else for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v instanceof Cards.Slot && ((Cards.Slot) v).cover != null) ((Cards.Slot) v).cover.show(false);
        }
    }

    /** Carrega as capas do trecho que está (ou vai ficar) à vista, com folga para os dois lados. */
    private void covers(int from, int to) {
        int w = scroller.getWidth();
        if (!near || w == 0) return;
        int l = Math.min(from, to) - w / 2, r = Math.max(from, to) + w + w / 2;
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v.getLeft() > r) break;
            if (v.getRight() < l || v.getWidth() == 0) continue;
            if (v instanceof Cards.Slot && ((Cards.Slot) v).cover != null) ((Cards.Slot) v).cover.show(true);
        }
    }

    /** Rolagem horizontal própria: anima até deixar o card focado na margem (sem "pulos"). */
    private final class Scroller extends HorizontalScrollView {
        private ObjectAnimator anim;

        Scroller(Context c) {
            super(c);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipChildren(false);
            setClipToPadding(false);
            setFillViewport(false);
            // Espaço para o card ampliado e a sombra não serem cortados.
            setPadding(Theme.dp(Theme.EDGE), Theme.dp(18), Theme.dp(Theme.EDGE), Theme.dp(22));
            setSmoothScrollingEnabled(false);
        }

        @Override
        protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) { return 0; }

        /** Dedo na tela (celular): as capas acompanham a rolagem. */
        @Override
        protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            covers(l, l);
        }

        /** ← no primeiro e → no último card ficam na fileira (não pulam para a fileira de baixo). */
        @Override
        public boolean dispatchKeyEvent(android.view.KeyEvent e) {
            int k = e.getKeyCode();
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && (k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT || k == android.view.KeyEvent.KEYCODE_DPAD_LEFT)) {
                View f = findFocus();
                if (f != null) {
                    int dir = k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : View.FOCUS_LEFT;
                    View next = android.view.FocusFinder.getInstance().findNextFocus(this, f, dir);
                    if (next == null) {
                        if (super.dispatchKeyEvent(e)) return true; // o próprio card pode tratar a seta
                        return true;
                    }
                }
            }
            return super.dispatchKeyEvent(e);
        }

        @Override
        public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            View slot = focused;
            while (slot != null && slot.getParent() != row) slot = (View) slot.getParent();
            if (slot == null) return;
            int max = Math.max(0, row.getWidth() - (getWidth() - getPaddingLeft() - getPaddingRight()));
            int target = Math.max(0, Math.min(max, slot.getLeft()));
            if (target == getScrollX()) return;
            covers(getScrollX(), target); // antes de a rolagem chegar lá
            if (anim != null) anim.cancel();
            anim = ObjectAnimator.ofInt(this, "scrollX", getScrollX(), target);
            anim.setDuration(Theme.DUR_SLOW);
            anim.setInterpolator(Theme.OUT);
            anim.start();
        }
    }
}
