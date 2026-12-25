package com.lumen.play.design;

import android.content.Context;
import android.view.FocusFinder;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Sidebar de vidro que desliza da esquerda por cima da tela (categorias de Filmes, Séries e TV ao Vivo).
 * Aberta, as setas não saem dela; quem usa decide o que fecha (→, Voltar, OK numa linha, toque fora).
 */
public final class SideDrawer extends FrameLayout {
    private static final int W = 320, X = 26;

    private final View scrim;
    private final Runnable gone;
    private boolean open;

    /** gone: roda quando ela termina de sair (ex.: limpar a busca de categoria). */
    public SideDrawer(Context c, View content, Runnable onOutside, Runnable gone) {
        super(c);
        this.gone = gone;
        content.setBackground(Theme.glass(0xFF16161B, Theme.RIM, Theme.R_PANEL)); // opaca: fica por cima do conteúdo
        content.setClickable(true); // toque no vidro não fecha
        addView(content, new LayoutParams(-1, -1));
        setVisibility(INVISIBLE);
        scrim = new View(c);
        scrim.setBackgroundColor(0x80000000);
        scrim.setVisibility(INVISIBLE);
        scrim.setFocusable(false);
        scrim.setOnClickListener(v -> onOutside.run());
    }

    /** Põe a sombra e a sidebar por cima do que já está na tela. */
    public void addTo(FrameLayout root) {
        root.addView(scrim, new LayoutParams(-1, -1));
        LayoutParams l = new LayoutParams(Theme.dp(W), -1);
        l.leftMargin = Theme.dp(X);
        l.topMargin = Theme.dp(92);
        l.bottomMargin = Theme.dp(18);
        root.addView(this, l);
    }

    @Override
    public View focusSearch(View focused, int dir) {
        View n = FocusFinder.getInstance().findNextFocus(this, focused, dir);
        return n != null ? n : focused;
    }

    public boolean isOpen() { return open; }

    public void open() {
        open = true;
        animate().cancel();
        scrim.animate().cancel();
        if (getVisibility() != VISIBLE) {
            setTranslationX(-Theme.dp(W + X));
            scrim.setAlpha(0f);
        }
        setVisibility(VISIBLE);
        scrim.setVisibility(VISIBLE);
        animate().translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).withLayer().start();
        scrim.animate().alpha(1f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
    }

    /** Recolhe com animação. O foco já deve ter saído dela. */
    public void close() {
        open = false;
        animate().cancel();
        scrim.animate().cancel();
        animate().translationX(-Theme.dp(W + X)).setDuration(Theme.DUR).setInterpolator(Theme.OUT).withLayer()
                .withEndAction(this::hidden).start();
        scrim.animate().alpha(0f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
    }

    /** Sem animação (a aba saiu da tela ou a lista ficou vazia). */
    public void drop() {
        open = false;
        animate().cancel();
        scrim.animate().cancel();
        hidden();
    }

    private void hidden() {
        if (open) return;
        setVisibility(INVISIBLE);
        scrim.setVisibility(INVISIBLE);
        gone.run();
    }
}
