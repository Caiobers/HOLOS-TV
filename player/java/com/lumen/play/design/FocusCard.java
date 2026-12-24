package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/**
 * Card estilo tvOS: em foco amplia com curva de mola, levanta (sombra difusa via translationZ)
 * e acende a borda de 1px. A arte interna ({@link #setArt}) cresce um pouco mais que o card,
 * dando a sensação de profundidade/parallax do Apple TV. OK longo ou Menu = long-click.
 */
public class FocusCard extends FrameLayout {
    private final GradientDrawable fill, ring;
    private final float radius;
    private float amt;
    private ValueAnimator va;
    private int fillN = Theme.CARD, fillF = Theme.CARD_FOCUS;
    private View art;
    public float focusScale = Theme.SCALE_CARD;
    /** Chamado a cada mudança de foco (true = ganhou). */
    public OnFocusChangeListener onFocus;

    public FocusCard(Context c, float radiusDp) {
        super(c);
        radius = Theme.dp(radiusDp);
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        fill = new GradientDrawable();
        fill.setCornerRadius(radius);
        ring = new GradientDrawable();
        ring.setCornerRadius(radius);
        ring.setColor(0x00000000);
        setBackground(fill);
        setForeground(ring);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        setClipToOutline(true);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            setOutlineAmbientShadowColor(0xFF000000);
            setOutlineSpotShadowColor(0xFF000000);
        }
        setAmt(0f);
    }

    public void setFill(int normal, int focused) {
        fillN = normal;
        fillF = focused;
        setAmt(amt);
    }

    /** Arte que ganha o leve "parallax" de escala dentro do card. */
    public void setArt(View v) { art = v; }

    private void setAmt(float a) {
        amt = a;
        fill.setColor(Theme.lerp(fillN, fillF, a));
        int w = Math.round(Theme.hairline() + a * (Theme.dp(2.25f) - Theme.hairline()));
        ring.setStroke(Math.max(1, w), Theme.lerp(Theme.RIM, Theme.RIM_FOCUS, a));
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        setActive(focused);
    }

    private boolean active;

    /**
     * Liga/desliga o visual de foco. Chamado pelo foco normal ou, em grades/listas recicladas
     * (GridView), pela seleção do item.
     */
    public void setActive(boolean on) {
        if (on == active) return;
        active = on;
        float s = on ? focusScale : 1f;
        animate().scaleX(s).scaleY(s).translationZ(on ? Theme.dp(20) : 0f)
                .setDuration(Theme.DUR).setInterpolator(on ? Theme.SPRING : Theme.OUT).start();
        if (art != null) {
            float a = on ? 1.045f : 1f;
            art.animate().scaleX(a).scaleY(a).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
        }
        if (va != null) va.cancel();
        va = ValueAnimator.ofFloat(amt, on ? 1f : 0f);
        va.setDuration(Theme.DUR);
        va.setInterpolator(Theme.OUT);
        va.addUpdateListener(an -> setAmt((Float) an.getAnimatedValue()));
        va.start();
        if (onFocus != null) onFocus.onFocusChange(this, on);
    }

    /** Volta ao estado de repouso sem animar (reciclagem de células). */
    public void reset() {
        active = false;
        animate().cancel();
        if (va != null) va.cancel();
        setScaleX(1f);
        setScaleY(1f);
        setTranslationZ(0f);
        if (art != null) {
            art.animate().cancel();
            art.setScaleX(1f);
            art.setScaleY(1f);
        }
        setAmt(0f);
    }

    @Override
    public void setPressed(boolean pressed) {
        boolean was = isPressed();
        super.setPressed(pressed);
        if (pressed != was && active) {
            float s = pressed ? focusScale * Theme.SCALE_PRESS : focusScale;
            animate().scaleX(s).scaleY(s).setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT).start();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU && isLongClickable()) return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU && isLongClickable()) {
            performLongClick();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
