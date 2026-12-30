package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import com.lumen.play.util.CastNow;

/**
 * Selo do Continuar Assistindo: "Restam 48 min" e, no título que a TV está passando por este celular, "Assistindo
 * agora" com um ponto amarelo pulsando. A animação só existe enquanto isso é verdade e o selo está na tela.
 */
public final class NowBadge extends TextView implements CastNow.Listener {
    private static final float ALPHA = 0.85f;
    private final CharSequence normal;
    private final String skey;
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator pulse;
    private boolean now;
    private float t;

    NowBadge(Context c, CharSequence normal, String skey) {
        super(c);
        this.normal = normal;
        this.skey = skey;
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_MICRO - 0.5f);
        setTypeface(Theme.MED);
        setIncludeFontPadding(false);
        setSingleLine(true);
        setBackground(Theme.glass(0x66101014, 0x14FFFFFF, Theme.R_PILL));
        changed();
    }

    @Override
    public void changed() {
        boolean is = CastNow.is(skey);
        now = is && !CastNow.paused();
        setText(now ? "Assistindo agora" : is ? "Pausado na TV" : normal);
        setTextColor(now ? Theme.TEXT : Theme.TEXT2);
        setAlpha(now ? 1f : ALPHA);
        setPadding(Theme.dp(now ? 19 : 7), Theme.dp(3), Theme.dp(now ? 8 : 7), Theme.dp(3));
        animateDot();
    }

    private void animateDot() {
        boolean run = now && isAttachedToWindow() && ValueAnimator.areAnimatorsEnabled();
        if (run == (pulse != null)) return;
        if (!run) {
            pulse.cancel();
            pulse = null;
            t = 0;
            invalidate();
            return;
        }
        pulse = ValueAnimator.ofFloat(0f, 1f);
        pulse.setDuration(1800);
        pulse.setInterpolator(new LinearInterpolator());
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.addUpdateListener(a -> {
            t = (Float) a.getAnimatedValue();
            // Cintila de leve: o texto vai de 100% a 72% e volta.
            setAlpha(0.86f + 0.14f * (float) Math.cos(2 * Math.PI * t));
            invalidate();
        });
        pulse.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        CastNow.listen(this);
        changed();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        CastNow.unlisten(this);
        animateDot();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!now) return;
        float r = Theme.dp(3.2f), x = Theme.dp(10.5f), y = getHeight() / 2f, k = Math.min(1f, t / 0.8f);
        if (pulse != null) {
            dot.setColor(Theme.alpha(Theme.CURRENT, 0.75f * (1 - k)));
            c.drawCircle(x, y, r * (1 + 1.7f * k), dot);
        }
        dot.setColor(Theme.CURRENT);
        c.drawCircle(x, y, r, dot);
    }
}
