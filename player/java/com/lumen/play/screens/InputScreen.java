package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.design.GlassButton;
import com.lumen.play.design.GlassField;
import com.lumen.play.design.Theme;

/** Janela com um campo de texto (ex.: renomear pessoa). */
public final class InputScreen implements Screen {
    public interface Listener { void onText(String value); }

    private final FrameLayout root;
    private final GlassField field;

    public InputScreen(Context c, Host host, String title, String initial, Listener l) {
        this(c, host, title, initial, "Nome", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS, l);
    }

    /** Campo de chave ou senha: sem letra maiúscula automática (inputType) e com outra dica. */
    public InputScreen(Context c, Host host, String title, String initial, String hint, int inputType, Listener l) {
        root = new FrameLayout(c);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(Theme.dp(40), Theme.dp(32), Theme.dp(40), Theme.dp(30));
        panel.setBackground(Theme.glass(0xF016161B, Theme.RIM, Theme.R_PANEL));
        TextView t = Theme.text(c, title, Theme.T_TITLE + 2, Theme.TEXT, Theme.BOLD);
        panel.addView(t, new LinearLayout.LayoutParams(-2, -2));
        boolean pw = (inputType & android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0;
        field = new GlassField(c, hint, pw);
        field.setInputType(inputType);
        if (initial != null) field.setText(initial);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(Theme.dp(380), -2);
        fl.topMargin = Theme.dp(22);
        panel.addView(field, fl);
        LinearLayout row = new LinearLayout(c);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        GlassButton ok = new GlassButton(c, "Salvar");
        GlassButton no = new GlassButton(c, "Cancelar");
        ok.setOnClickListener(v -> {
            String s = field.value();
            if (s.isEmpty()) {
                field.requestFocus();
                return;
            }
            host.closePopup();
            l.onText(s);
        });
        no.setOnClickListener(v -> host.closePopup());
        row.addView(ok);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.leftMargin = Theme.dp(16);
        row.addView(no, nl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = Theme.dp(22);
        panel.addView(row, rl);
        root.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return field; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
