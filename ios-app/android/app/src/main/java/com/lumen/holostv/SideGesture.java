package com.lumen.holostv;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

/**
 * Brilho e volume por gesto, iguais aos do iOS (SideGesture.swift): deslizar para cima ou para baixo na lateral esquerda
 * do vídeo muda o brilho; na direita, o volume. O mesmo gesto do Holos TV Android (player/.../design/SideLine.java).
 * Uma linha fina translúcida surge durante o gesto e some logo depois.
 * O volume é o de mídia do aparelho. Já o brilho, no Android um app só muda o brilho da própria janela sem pedir permissão especial: vale enquanto o player está
 * aberto e é lembrado para o próximo vídeo.
 */
final class SideGesture {
    enum Kind { BRIGHTNESS, VOLUME }

    /** Largura de cada lateral. A faixa que sobra no centro fica com o "deslizar para baixo fecha". */
    private static final float SIDE = 0.4f;
    static final int WIDTH = 24, HEIGHT = 226;
    /** O olho percebe melhor as mudanças no escuro: o valor anda numa curva, como na barra do sistema. */
    private static final double GAMMA = 2.2;
    /** Último brilho escolhido pela pessoa neste uso do app (-1 = ainda segue o brilho do aparelho). */
    private static float chosen = -1;

    final Line line;
    private final Kind kind;
    private final Activity act;
    private final AudioManager audio;
    private final Runnable onBegin;
    private final float dp;
    private float value, startValue, startX, startY;
    private boolean candidate, active;

    SideGesture(Kind kind, Activity act, Runnable onBegin) {
        this.kind = kind;
        audio = act.getSystemService(AudioManager.class);
        this.act = act;
        this.onBegin = onBegin;
        dp = act.getResources().getDisplayMetrics().density;
        line = new Line(act, dp);
        if (kind == Kind.VOLUME) value = systemVolume();
        else if (chosen >= 0) apply(chosen);
        else value = system();
    }

    /** O gesto dono deste ponto; null na faixa do centro. */
    static Kind owner(float x, View host) {
        float w = host.getWidth();
        return x < w * SIDE ? Kind.BRIGHTNESS : x > w * (1 - SIDE) ? Kind.VOLUME : null;
    }

    float value() { return value; }

    /** true enquanto o gesto é deste lado (o player não deve tratar o mesmo toque). */
    boolean onTouch(View host, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                active = false;
                startX = e.getX();
                startY = e.getY();
                // As bordas de cima e de baixo são do sistema (notificações e voltar ao início).
                candidate = owner(startX, host) == kind && startY > 28 * dp && startY < host.getHeight() - 28 * dp;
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
                    if (kind == Kind.VOLUME) value = systemVolume();
                    else if (chosen < 0) value = system();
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
        value = Math.max(0, Math.min(1, v));
        line.invalidate();
        if (kind == Kind.VOLUME) {
            setVolume(value);
            return;
        }
        chosen = value;
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        // Nunca 0: em alguns aparelhos isso apaga a tela.
        lp.screenBrightness = (float) Math.max(0.01, Math.pow(value, GAMMA));
        act.getWindow().setAttributes(lp);
    }

    /** O volume de mídia do aparelho (o mesmo dos botões), sem o aviso do sistema por cima do vídeo. */
    private void setVolume(float v) {
        int step = Math.round(v * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        if (step == audio.getStreamVolume(AudioManager.STREAM_MUSIC)) return;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0);
        } catch (SecurityException ignored) {
            // "Não perturbe" de alguns aparelhos não deixa mudar.
        }
    }

    private float systemVolume() {
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private boolean silent() { return audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0; }

    /** O desenho: sol ou alto-falante em cima e um traço fino que enche de baixo para cima. */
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
            if (kind == Kind.VOLUME) speaker(c, cx, y, dp);
            else {
                sun.setBounds(x - s, y - s, x + s, y + s);
                sun.draw(c);
            }
            r.set(cx - w, top, cx + w, bottom);
            paint.setColor(0x59FFFFFF);
            c.drawRoundRect(r, w, w, paint);
            c.save();
            c.clipRect(0, bottom - (bottom - top) * value, getWidth(), bottom);
            paint.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, w, w, paint);
            c.restore();
        }

        /** Alto-falante com as ondas conforme o volume; com um X quando está sem som. */
        private void speaker(Canvas c, float cx, float cy, float u) {
            Path body = new Path();
            body.moveTo(cx - 10 * u, cy - 3.2f * u);
            body.lineTo(cx - 6.5f * u, cy - 3.2f * u);
            body.lineTo(cx - 2 * u, cy - 7 * u);
            body.lineTo(cx - 2 * u, cy + 7 * u);
            body.lineTo(cx - 6.5f * u, cy + 3.2f * u);
            body.lineTo(cx - 10 * u, cy + 3.2f * u);
            body.close();
            paint.setColor(0xFFFFFFFF);
            c.drawPath(body, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(1.8f * u);
            if (silent()) {
                c.drawLine(cx + 3 * u, cy - 3.2f * u, cx + 9.4f * u, cy + 3.2f * u, paint);
                c.drawLine(cx + 3 * u, cy + 3.2f * u, cx + 9.4f * u, cy - 3.2f * u, paint);
            } else for (int i = 0; i < 3; i++) {
                float r = (4.4f + i * 3.4f) * u, x = cx - 1.8f * u;
                paint.setColor(value > i / 3f ? 0xFFFFFFFF : 0x59FFFFFF);
                c.drawArc(x - r, cy - r, x + r, cy + r, -40, 80, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
