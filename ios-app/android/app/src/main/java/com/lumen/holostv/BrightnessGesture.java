package com.lumen.holostv;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

/**
 * Brilho por gesto, igual ao do iOS (BrightnessGesture.swift): deslizar para cima ou para baixo na metade esquerda do
 * vídeo clareia ou escurece. O mesmo gesto do Holos TV Android (player/.../design/BrightnessLine.java). Uma linha fina translúcida com um sol surge durante o gesto e some logo depois.
 * No Android um app só muda o brilho da própria janela sem pedir permissão especial: vale enquanto o player está
 * aberto e é lembrado para o próximo vídeo.
 */
final class BrightnessGesture {
    static final int WIDTH = 24, HEIGHT = 226;
    /** O olho percebe melhor as mudanças no escuro: o valor anda numa curva, como na barra do sistema. */
    private static final double GAMMA = 2.2;
    /** Última escolha da pessoa neste uso do app (-1 = ainda segue o brilho do aparelho). */
    private static float chosen = -1;

    final Line line;
    private final Activity act;
    private final Runnable onBegin;
    private final float dp;
    private float value, startValue, startX, startY;
    private boolean candidate, active;

    BrightnessGesture(Activity act, Runnable onBegin) {
        this.act = act;
        this.onBegin = onBegin;
        dp = act.getResources().getDisplayMetrics().density;
        line = new Line(act, dp);
        if (chosen >= 0) apply(chosen); else value = system();
    }

    /** Metade esquerda da tela: ali o deslizar é do brilho. */
    static boolean owns(float x, View host) { return x < host.getWidth() / 2f; }

    float value() { return value; }

    /** true enquanto o gesto é do brilho (o player não deve tratar o mesmo toque). */
    boolean onTouch(View host, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                active = false;
                startX = e.getX();
                startY = e.getY();
                // As bordas de cima e de baixo são do sistema (notificações e voltar ao início).
                candidate = owns(startX, host) && startY > 28 * dp && startY < host.getHeight() - 28 * dp;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!active) candidate = false;
                return active;
            case MotionEvent.ACTION_MOVE:
                if (!candidate) return false;
                float dx = e.getX() - startX, dy = e.getY() - startY;
                if (!active) {
                    if (Math.hypot(dx, dy) < 8 * dp) return false;
                    if (Math.abs(dy) <= Math.abs(dx)) { candidate = false; return false; }
                    active = true;
                    startY = e.getY();
                    if (chosen < 0) value = system();
                    startValue = value;
                    onBegin.run();
                    line.show();
                    return true;
                }
                // Curso do dedo de 0 a 100%: 60% da altura, sem ficar curto deitado nem longo em pé e no tablet.
                float travel = Math.min(320 * dp, Math.max(170 * dp, host.getHeight() * 0.6f));
                apply(startValue - dy / travel);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = active;
                active = candidate = false;
                if (was) line.hideSoon();
                return was;
            default:
                return active;
        }
    }

    private float system() {
        int v = Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return (float) Math.pow(Math.max(0, Math.min(1, v / 255.0)), 1 / GAMMA);
    }

    void apply(float v) {
        value = chosen = Math.max(0, Math.min(1, v));
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        // Nunca 0: em alguns aparelhos isso apaga a tela.
        lp.screenBrightness = (float) Math.max(0.01, Math.pow(value, GAMMA));
        act.getWindow().setAttributes(lp);
        line.invalidate();
    }

    /** O desenho: sol em cima e um traço fino que enche de baixo para cima. */
    final class Line extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Drawable sun;

        Line(Activity a, float dp) {
            super(a);
            sun = a.getDrawable(R.drawable.ic_p_sun).mutate();
            setAlpha(0);
            // Sombra suave para a linha não sumir em cena clara.
            paint.setShadowLayer(6 * dp, 0, 0, 0x66000000);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private final Runnable hide = () -> animate().alpha(0).setDuration(280).setInterpolator(new DecelerateInterpolator()).start();

        void show() {
            removeCallbacks(hide);
            invalidate();
            animate().alpha(0.55f).setDuration(160).setInterpolator(new DecelerateInterpolator()).start();
        }

        void hideSoon() {
            removeCallbacks(hide);
            postDelayed(hide, 700);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, w = 2 * dp, top = 36 * dp, bottom = getHeight();
            int s = Math.round(11 * dp), y = Math.round(12 * dp), x = Math.round(cx);
            sun.setBounds(x - s, y - s, x + s, y + s);
            sun.draw(c);
            r.set(cx - w, top, cx + w, bottom);
            paint.setColor(0x59FFFFFF);
            c.drawRoundRect(r, w, w, paint);
            c.save();
            c.clipRect(0, bottom - (bottom - top) * value, getWidth(), bottom);
            paint.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, w, w, paint);
            c.restore();
        }
    }
}
