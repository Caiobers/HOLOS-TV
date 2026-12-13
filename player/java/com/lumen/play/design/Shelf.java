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
 */
public final class Shelf extends LinearLayout {
    public final LinearLayout row;
    private final TextView h;
    private final Scroller scroller;
    private View last;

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
        };
        row.setOrientation(HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        scroller.addView(row, new ViewGroup.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        addView(scroller, lp);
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
        b.setContentDescription("Mostrar ou esconder a fileira");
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
        row.addView(s, lp);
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

        @Override
        public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            View slot = focused;
            while (slot != null && slot.getParent() != row) slot = (View) slot.getParent();
            if (slot == null) return;
            int max = Math.max(0, row.getWidth() - (getWidth() - getPaddingLeft() - getPaddingRight()));
            int target = Math.max(0, Math.min(max, slot.getLeft()));
            if (target == getScrollX()) return;
            if (anim != null) anim.cancel();
            anim = ObjectAnimator.ofInt(this, "scrollX", getScrollX(), target);
            anim.setDuration(Theme.DUR_SLOW);
            anim.setInterpolator(Theme.OUT);
            anim.start();
        }
    }
}
