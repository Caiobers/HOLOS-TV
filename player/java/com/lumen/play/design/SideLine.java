package com.lumen.play.design;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.media.AudioManager;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;

/**
 * Brilho e volume por gesto no celular/tablet (iguais ao iPhone/iPad): deslizar para cima ou para baixo na lateral
 * esquerda do vídeo muda o brilho; na direita, o volume. Nada fica na tela; uma linha fina translúcida surge durante
 * o gesto e some logo depois. O brilho é só o da janela do player (não pede permissão nem mexe no ajuste do
 * aparelho); o volume é o de mídia do aparelho.
 */
public final class SideLine extends View {
    /** Largura de cada lateral. A faixa que sobra no centro fica com os outros gestos (canal, painel). */
    private static final float SIDE = 0.4f;
    private static final float ALPHA = 0.55f;
    /** O brilho da janela é linear e o olho não: com a curva, o começo da linha não fica sensível demais. */
    private static final double GAMMA = 2.2;

    /** Último brilho (0 a 1), para o próximo episódio ou canal abrir igual; -1 = segue o aparelho. */
    private static float saved = -1f;

    private final boolean volume;
    private final Activity host;
    private final AudioManager audio;
    private final Runnable onBegin;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int slop;
    private float value, startValue, downX, downY, startY;
    private boolean candidate, active;

    /** volume: true = volume, na direita; false = brilho, na esquerda. */
    public SideLine(boolean volume, Activity host, Runnable onBegin) {
        super(host);
        this.volume = volume;
        audio = host.getSystemService(AudioManager.class);
        this.host = host;
        this.onBegin = onBegin;
        slop = ViewConfiguration.get(host).getScaledTouchSlop();
        paint.setStrokeCap(Paint.Cap.ROUND);
        // Sombra suave para a linha não sumir em cena clara.
        paint.setShadowLayer(Theme.dp(6), 0, 0, 0x66000000);
        setAlpha(0f);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!volume && saved >= 0) apply(saved);
    }

    /**
     * Recebe todo toque do player. Devolve true a partir do momento em que o gesto é deste lado: aí quem chama
     * cancela os outros gestos (trocar de canal, segurar) e não passa mais nada adiante até o dedo soltar.
     */
    public boolean onScreenTouch(MotionEvent ev, int width, int height) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                active = false;
                downX = ev.getX();
                downY = ev.getY();
                // As bordas de cima e de baixo são do Android (barras do sistema).
                float edge = Theme.dp(32);
                candidate = (volume ? downX > width * (1 - SIDE) : downX < width * SIDE) && downY > edge && downY < height - edge;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!active) candidate = false;
                return active;
            case MotionEvent.ACTION_MOVE:
                if (!candidate) return false;
                float dx = Math.abs(ev.getX() - downX), dy = Math.abs(ev.getY() - downY);
                if (!active) {
                    if (Math.max(dx, dy) < slop) return false;
                    if (dx >= dy) {
                        candidate = false;
                        return false;
                    }
                    active = true;
                    startY = ev.getY();
                    startValue = value = current();
                    onBegin.run();
                    removeCallbacks(hide);
                    animate().alpha(ALPHA).setDuration(160).setInterpolator(Theme.OUT).start();
                } else {
                    apply(startValue + (startY - ev.getY()) / (height * 0.6f));
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = active;
                active = candidate = false;
                if (was) postDelayed(hide, 700);
                return was;
            default:
                return active;
        }
    }

    /** Faixa do centro, livre para os outros gestos na vertical. */
    public static boolean center(float x, int width) { return x >= width * SIDE && x <= width * (1 - SIDE); }

    private final Runnable hide = () -> animate().alpha(0f).setDuration(280).setInterpolator(Theme.OUT).start();

    private float current() {
        if (volume) return systemVolume();
        float b = host.getWindow().getAttributes().screenBrightness;
        if (b < 0) b = Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128) / 255f;
        return (float) Math.pow(Math.max(0f, Math.min(1f, b)), 1 / GAMMA);
    }

    private void apply(float v) {
        value = Math.max(0f, Math.min(1f, v));
        if (volume) {
            setVolume(value);
            return;
        }
        saved = value;
        WindowManager.LayoutParams lp = host.getWindow().getAttributes();
        // Nunca 0: em alguns aparelhos isso apaga a tela.
        lp.screenBrightness = Math.max(0.01f, (float) Math.pow(value, GAMMA));
        host.getWindow().setAttributes(lp);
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

    /** O sol ou o alto-falante em cima e o traço que enche de baixo para cima. */
    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, r = Theme.dp(6), cy = Theme.dp(20);
        paint.setColor(0xFFFFFFFF);
        if (volume) speaker(c, cx, cy, Theme.dp(12) / 10f);
        else {
            c.drawCircle(cx, cy, r, paint);
            paint.setStrokeWidth(Theme.dp(2.5f));
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                float x = (float) Math.cos(a), y = (float) Math.sin(a);
                c.drawLine(cx + x * r * 1.65f, cy + y * r * 1.65f, cx + x * r * 2.15f, cy + y * r * 2.15f, paint);
            }
        }
        float half = Theme.dp(5) / 2f, top = Theme.dp(50), bottom = getHeight() - Theme.dp(8);
        paint.setColor(0x59FFFFFF);
        c.drawRoundRect(cx - half, top, cx + half, bottom, half, half, paint);
        paint.setColor(0xFFFFFFFF);
        if (value > 0) c.drawRoundRect(cx - half, bottom - (bottom - top) * value, cx + half, bottom, half, half, paint);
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
