package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Botão em pílula de vidro (tvOS): translúcido em repouso; em foco vira branco sólido
 * com texto escuro, amplia com mola e ganha sombra.
 */
public class GlassButton extends TextView {
    private final GradientDrawable bg;
    private ValueAnimator va;
    private float amt;
    private boolean on, dim, danger;

    public GlassButton(Context c, CharSequence label) {
        super(c);
        setText(label);
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_HEADLINE);
        setTypeface(Theme.SEMI);
        setIncludeFontPadding(false);
        setSingleLine(true);
        setGravity(Gravity.CENTER);
        setPadding(Theme.dp(26), Theme.dp(13), Theme.dp(26), Theme.dp(13));
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        bg = Theme.glass(Theme.GLASS, Theme.RIM, Theme.R_PILL);
        setBackground(bg);
        setAmt(0);
    }

    private void setAmt(float a) {
        amt = a;
        bg.setColor(Theme.lerp(on ? 0x8CFFFFFF : dim ? 0x0DFFFFFF : 0x40FFFFFF, 0xFFFFFFFF, a));
        bg.setStroke(on ? Theme.dp(1.5f) : Theme.hairline(), Theme.lerp(on ? 0xFFFFFFFF : dim ? 0x12FFFFFF : 0x2EFFFFFF, 0xFFFFFFFF, a));
        int fg = danger ? Theme.lerp(Theme.DANGER, Theme.DANGER_ON_LIGHT, a) : Theme.lerp(dim ? 0x80FFFFFF : Theme.TEXT, Theme.ON_LIGHT, a);
        setTextColor(fg);
        for (android.graphics.drawable.Drawable d : getCompoundDrawablesRelative()) if (d != null) d.setTint(fg);
    }

    /** Ícone à esquerda do texto (ou sozinho, em botão redondo), na cor do texto. */
    public GlassButton icon(String svg, int sizeDp) {
        android.graphics.drawable.Drawable d = Icons.get(svg);
        d.setBounds(0, 0, Theme.dp(sizeDp), Theme.dp(sizeDp));
        setCompoundDrawablesRelative(d, null, null, null);
        CharSequence t = getText();
        if (t == null || t.length() == 0) {
            setPadding(Theme.dp(13), Theme.dp(13), Theme.dp(13), Theme.dp(13));
        } else {
            setCompoundDrawablePadding(Theme.dp(8));
        }
        setAmt(amt);
        return this;
    }

    /** Ícone à direita do texto (ex.: a seta de um menu). */
    public GlassButton iconEnd(String svg, int sizeDp) {
        android.graphics.drawable.Drawable d = Icons.get(svg);
        d.setBounds(0, 0, Theme.dp(sizeDp), Theme.dp(sizeDp));
        setCompoundDrawablesRelative(null, null, d, null);
        setCompoundDrawablePadding(Theme.dp(6));
        setAmt(amt);
        return this;
    }

    /** Estado ligado (ex.: "Gostei" marcado): vidro mais claro e borda branca. */
    public void setOn(boolean v) {
        on = v;
        setAmt(amt);
    }

    public boolean isOn() { return on; }

    /** Ligar/desligar numa pílula só: "✓ Ligado", ou "Desligado" meio apagado e fosco. */
    public GlassButton toggle(boolean v) {
        dim = !v;
        setText(v ? "\u2713\u2002Ligado" : "Desligado");
        setAmt(amt);
        return this;
    }

    /** Ação que apaga, remove ou oculta: texto vermelho. */
    public GlassButton danger() {
        danger = true;
        setAmt(amt);
        return this;
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        float s = focused ? Theme.SCALE_CARD + 0.01f : 1f;
        animate().scaleX(s).scaleY(s).translationZ(focused ? Theme.dp(12) : 0)
                .setDuration(Theme.DUR).setInterpolator(focused ? Theme.SPRING : Theme.OUT).start();
        if (va != null) va.cancel();
        va = ValueAnimator.ofFloat(amt, focused ? 1f : 0f);
        va.setDuration(Theme.DUR_FAST + 40);
        va.setInterpolator(Theme.OUT);
        va.addUpdateListener(an -> setAmt((Float) an.getAnimatedValue()));
        va.start();
    }

    @Override
    public void setPressed(boolean pressed) {
        boolean was = isPressed();
        super.setPressed(pressed);
        if (pressed != was && isFocused()) {
            float s = pressed ? Theme.SCALE_PRESS : Theme.SCALE_CARD + 0.01f;
            animate().scaleX(s).scaleY(s).setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT).start();
        }
    }
}
