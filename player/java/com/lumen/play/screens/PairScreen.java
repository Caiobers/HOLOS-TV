package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;

/**
 * Código para parear o iPhone ou iPad (Sincronizar listas e histórico). Aparece sozinho quando o aparelho pede, com os
 * 6 dígitos grandes; fecha quando ele acerta o código, quando vence (3 min) ou em Fechar.
 */
public final class PairScreen implements Screen {
    private final FrameLayout root;
    private final GlassButton close;

    public PairScreen(Context c, Host host, String pin, String deviceName) {
        root = new FrameLayout(c);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(Theme.dp(52), Theme.dp(38), Theme.dp(52), Theme.dp(34));
        panel.setBackground(Theme.glass(0xF016161B, Theme.RIM, Theme.R_PANEL));
        panel.addView(Theme.eyebrow(c, "Sincronizar com " + deviceName));
        TextView t = Theme.text(c, "Digite este código no " + deviceName, Theme.T_TITLE + 2, Theme.TEXT, Theme.BOLD);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Theme.dp(10);
        panel.addView(t, tl);
        TextView code = Theme.text(c, pin.substring(0, 3) + " " + pin.substring(3), 64, Theme.TEXT, Theme.BOLD);
        code.setLetterSpacing(0.12f);
        code.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.topMargin = Theme.dp(18);
        panel.addView(code, cl);
        TextView sub = Theme.text(c, "Vale por 3 minutos. Depois disso, Minha Lista, Já assistidos e o histórico de cada pessoa "
                + "ficam iguais nos dois sempre que estiverem abertos na mesma rede.", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        sub.setSingleLine(false);
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Theme.dp(480), -2);
        sl.topMargin = Theme.dp(14);
        panel.addView(sub, sl);
        close = new GlassButton(c, "Fechar");
        close.setOnClickListener(v -> host.closePopup());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.topMargin = Theme.dp(26);
        panel.addView(close, bl);
        root.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return close; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
