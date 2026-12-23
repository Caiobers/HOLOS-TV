package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;

/** Menu de opções em janela (ex.: segurar OK numa pessoa: Renomear, Editar, Excluir). */
public final class OptionsScreen implements Screen {
    private final FrameLayout root;
    private final GlassButton[] buttons;
    private View first;

    /** Cada opção fecha a janela e depois roda a ação correspondente. */
    public OptionsScreen(Context c, Host host, String title, String subtitle, String[] labels, Runnable[] actions) {
        root = new FrameLayout(c);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(Theme.dp(40), Theme.dp(32), Theme.dp(40), Theme.dp(30));
        panel.setBackground(Theme.glass(0xF816161B, Theme.RIM, Theme.R_PANEL));
        panel.addView(Theme.sheetHead(c, title, subtitle, 340), new LinearLayout.LayoutParams(-2, -2));
        buttons = new GlassButton[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final Runnable a = actions[i];
            GlassButton b = new GlassButton(c, labels[i]);
            b.setOnClickListener(v -> {
                host.closePopup();
                a.run();
            });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Theme.dp(330), -2);
            bl.topMargin = Theme.dp(i == 0 ? 24 : 10);
            panel.addView(b, bl);
            buttons[i] = b;
            if (first == null) first = b;
        }
        root.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }

    /** Opções que apagam, removem ou ocultam, em vermelho (posições na lista). */
    public OptionsScreen red(int... which) {
        for (int i : which) buttons[i].danger();
        return this;
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return first; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
