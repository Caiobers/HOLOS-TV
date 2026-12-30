package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Barra fina que se arrasta de qualquer ponto, como as do iOS: o valor anda junto com o dedo a partir de onde estava,
 * então um toque sem querer não muda o volume da TV. Com tap, o toque leva a barra até ali.
 */
public final class TouchBar extends View {
    public interface Listener {
        /** Durante o gesto. */
        void move(float v);
        /** Fim do gesto; v = -1 se nada mudou. */
        void end(float v);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean tap;
    private float step;
    private final int slop;
    private final Listener listener;
    private float value, thick, downX, from, now;
    private boolean held, moved;
    private ValueAnimator va;

    /** step: quanto as setas do controle ou do teclado andam (0 a 1). */
    public TouchBar(Context c, String label, boolean tap, float step, Listener l) {
        super(c);
        this.tap = tap;
        this.step = step;
        listener = l;
        slop = ViewConfiguration.get(c).getScaledTouchSlop() / 2;
        setFocusable(true);
        setDefaultFocusHighlightEnabled(false);
        setContentDescription(label);
    }

    public void set(float v) {
        if (held) return;
        v = Math.max(0f, Math.min(1f, v));
        if (v == value) return;
        value = v;
        invalidate();
    }

    public void step(float v) { step = v; }

    public float value() { return value; }

    public boolean held() { return held; }

    private void thick(boolean on) {
        if (va != null) va.cancel();
        va = ValueAnimator.ofFloat(thick, on ? 1f : 0f);
        va.setDuration(Theme.DUR);
        va.setInterpolator(Theme.OUT);
        va.addUpdateListener(a -> {
            thick = (Float) a.getAnimatedValue();
            invalidate();
        });
        va.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return true;
        float w = Math.max(1, getWidth());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                downX = e.getX();
                from = now = value;
                held = true;
                moved = false;
                thick(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!held) return true;
                if (!moved && Math.abs(e.getX() - downX) < slop) return true;
                moved = true;
                now = Math.max(0f, Math.min(1f, from + (e.getX() - downX) / w));
                value = now;
                invalidate();
                listener.move(now);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!held) return true;
                held = false;
                thick(false);
                boolean ok = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (ok && !moved && tap) {
                    now = Math.max(0f, Math.min(1f, e.getX() / w));
                    moved = true;
                }
                value = ok && moved ? now : from;
                invalidate();
                listener.end(ok && moved ? now : -1);
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        int d = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        if (d == 0 || !isEnabled()) return super.onKeyDown(code, e);
        set(value + d * step);
        listener.end(value);
        return true;
    }

    @Override
    protected void onFocusChanged(boolean f, int dir, Rect prev) {
        super.onFocusChanged(f, dir, prev);
        thick(f);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = Theme.dp(5) + Theme.dp(5) * thick, y = (getHeight() - h) / 2f, r = h / 2f;
        paint.setColor(0x38FFFFFF);
        c.drawRoundRect(0, y, w, y + h, r, r, paint);
        if (value <= 0) return;
        paint.setColor(isEnabled() ? 0xFFFFFFFF : 0x66FFFFFF);
        c.save();
        c.clipRect(0, 0, w * value, getHeight());
        c.drawRoundRect(0, y, w, y + h, r, r, paint);
        c.restore();
    }
}
