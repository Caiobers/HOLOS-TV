package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;

/** Janela de confirmação (ex.: "Deseja remover X da sua lista?"). O foco começa em Cancelar. */
public final class ConfirmScreen implements Screen {
    private final FrameLayout root;
    private final GlassButton no;

    /** Quase toda confirmação é para apagar ou remover: o botão da ação fica vermelho. */
    public ConfirmScreen(Context c, Host host, String question, String yesLabel, Runnable onYes) {
        this(c, host, question, yesLabel, true, onYes);
    }

    public ConfirmScreen(Context c, Host host, String question, String yesLabel, boolean danger, Runnable onYes) {
        root = new FrameLayout(c);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(Theme.dp(44), Theme.dp(36), Theme.dp(44), Theme.dp(32));
        panel.setBackground(Theme.glass(0xF016161B, Theme.RIM, Theme.R_PANEL));
        panel.addView(Theme.sheetHead(c, question, null, 460), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout row = new LinearLayout(c);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        GlassButton yes = new GlassButton(c, yesLabel);
        if (danger) yes.danger();
        no = new GlassButton(c, "Cancelar");
        yes.setOnClickListener(v -> {
            host.closePopup();
            onYes.run();
        });
        no.setOnClickListener(v -> host.closePopup());
        row.addView(yes);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.leftMargin = Theme.dp(16);
        row.addView(no, nl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = Theme.dp(28);
        panel.addView(row, rl);
        root.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return no; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
