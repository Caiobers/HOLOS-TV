package com.lumen.play.screens;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.design.Theme;

/** Teclado numérico de 4 dígitos (controle parental). Números do controle também digitam. */
public final class PinScreen implements Screen {
    public interface Listener {
        /** Devolve true para fechar; false = PIN errado (limpa e treme). */
        boolean onPin(String pin);
    }

    private final Context c;
    private final FrameLayout root;
    private final LinearLayout dots;
    private final TextView title, sub;
    private final StringBuilder pin = new StringBuilder();
    private final Listener listener;
    private final Runnable close;
    private View first;

    public PinScreen(Context ctx, String titleText, String subText, Listener l, Runnable close) {
        this.c = ctx;
        this.listener = l;
        this.close = close;
        root = new FrameLayout(c);
        root.setBackgroundColor(0xEB0A0A0C);
        root.setClickable(true);
        root.setFocusable(false);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(Theme.dp(44), Theme.dp(34), Theme.dp(44), Theme.dp(34));
        panel.setBackground(Theme.glass(0xCC16161B, Theme.RIM, Theme.R_PANEL));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        title = Theme.text(c, titleText, Theme.T_TITLE + 2, Theme.TEXT, Theme.BOLD);
        panel.addView(title, lp(0));
        sub = Theme.text(c, subText == null ? "" : subText, Theme.T_CAPTION + 1, Theme.TEXT2, Theme.MED);
        panel.addView(sub, lp(8));
        dots = new LinearLayout(c);
        for (int i = 0; i < 4; i++) {
            View d = new View(c);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Theme.dp(16), Theme.dp(16));
            if (i > 0) dl.leftMargin = Theme.dp(16);
            dots.addView(d, dl);
        }
        panel.addView(dots, lp(24));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "✕", "0", "⌫"};
        LinearLayout row = null;
        for (int i = 0; i < keys.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(c);
                row.setClipChildren(false);
                panel.addView(row, lp(i == 0 ? 26 : 10));
            }
            String k = keys[i];
            TextView b = key(k);
            b.setOnClickListener(v -> press(k));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Theme.dp(64), Theme.dp(52));
            if (i % 3 > 0) bl.leftMargin = Theme.dp(10);
            row.addView(b, bl);
            if ("5".equals(k)) first = b;
        }
        root.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.setOnKeyListener((v, code, e) -> false);
        refresh();
    }

    private static LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        l.topMargin = Theme.dp(top);
        return l;
    }

    private TextView key(String label) {
        TextView k = new TextView(c) {
            @Override
            protected void onFocusChanged(boolean f, int dir, Rect prev) {
                super.onFocusChanged(f, dir, prev);
                ((GradientDrawable) getBackground()).setColor(f ? 0xFFFFFFFF : 0x1FFFFFFF);
                setTextColor(f ? Theme.ON_LIGHT : Theme.TEXT);
                animate().scaleX(f ? 1.1f : 1f).scaleY(f ? 1.1f : 1f).setDuration(Theme.DUR_FAST + 40)
                        .setInterpolator(f ? Theme.SPRING : Theme.OUT).start();
            }
        };
        k.setText(label);
        k.setGravity(Gravity.CENTER);
        k.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_TITLE);
        k.setTypeface(Theme.SEMI);
        k.setTextColor(Theme.TEXT);
        k.setFocusable(true);
        k.setClickable(true);
        k.setDefaultFocusHighlightEnabled(false);
        k.setBackground(Theme.glass(0x1FFFFFFF, 0x1FFFFFFF, 14));
        return k;
    }

    private void press(String k) {
        if ("✕".equals(k)) {
            close.run();
            return;
        }
        if ("⌫".equals(k)) {
            if (pin.length() > 0) pin.setLength(pin.length() - 1);
            refresh();
            return;
        }
        if (pin.length() >= 4) return;
        pin.append(k);
        refresh();
        if (pin.length() == 4) {
            String p = pin.toString();
            root.postDelayed(() -> {
                if (listener.onPin(p)) return;
                pin.setLength(0);
                refresh();
                dots.animate().translationX(Theme.dp(14)).setDuration(60).withEndAction(() ->
                        dots.animate().translationX(-Theme.dp(10)).setDuration(60).withEndAction(() ->
                                dots.animate().translationX(0).setDuration(80).start()).start()).start();
            }, 120);
        }
    }

    /** Para o host: troca o texto de baixo (ex.: "Digite de novo para confirmar"). */
    public void setSubtitle(String s) {
        sub.setText(s);
        pin.setLength(0);
        refresh();
    }

    private void refresh() {
        for (int i = 0; i < dots.getChildCount(); i++) {
            dots.getChildAt(i).setBackground(Theme.round(i < pin.length() ? 0xFFFFFFFF : 0x33FFFFFF, 999));
        }
    }

    /** Dígitos do controle remoto. */
    public boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            press(String.valueOf(code - KeyEvent.KEYCODE_0));
            return true;
        }
        if (code == KeyEvent.KEYCODE_DEL) {
            press("⌫");
            return true;
        }
        return false;
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return first; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
