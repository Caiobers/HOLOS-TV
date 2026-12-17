package com.lumen.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.view.Choreographer;
import android.view.View;

import java.util.Random;

/**
 * Fundo "Aurora" animado, fluido e leve, com cor que segue o app focado.
 *
 * Por que é leve: tudo é desenhado numa imagem pequena (256x144) e a GPU só amplia essa imagem para a tela
 * com filtro bilinear. Gradientes suaves ampliados ficam idênticos ao desenho em tela cheia, e o trabalho
 * cai de ~8 camadas de 1920x1080 por quadro (o jeito antigo) para 1 camada + um grão fino.
 *
 * Por que é fluido: o relógio é o Choreographer (vsync). Desenha 1 quadro a cada 2 vsyncs = 30 fps com
 * cadência constante (o jeito antigo pulava quadros de forma irregular e o olho sentia o tranco). O tempo da
 * animação vem do horário do vsync, então mesmo um quadro atrasado cai no lugar certo.
 *
 * Cor do foco: {@link #setAccent(int)} faz 3 das 5 manchas irem para a cor do app (85%) em ~250 ms, com
 * suavização exponencial; {@code 0} volta à paleta da aurora.
 */
final class AuroraView extends View implements Choreographer.FrameCallback {
    static final int BASE = 0xFF06080E;
    /** 60 s: as manchas fazem 2 voltas (30 s cada) e o brilho faz 1 vai-e-volta, vivo -> escuro -> vivo. */
    private static final long CYCLE_NS = 60_000_000_000L;
    private static final int BW = 256, BH = 144;
    /** Constante de tempo da troca de cor: ~95% em 3*TAU = 240 ms. */
    private static final float TAU_MS = 80f;

    /** {x, y, raio(fração do maior lado), amplitudeX, amplitudeY, freqX, freqY, freqPulso, fase} */
    private static final float[][] BLOBS = {
        {0.22f, 0.28f, 0.62f, 0.10f, 0.08f, 1, 1, 2, 0.00f},
        {0.78f, 0.70f, 0.66f, 0.09f, 0.10f, 1, 2, 1, 0.33f},
        {0.62f, 0.18f, 0.48f, 0.12f, 0.06f, 2, 1, 1, 0.58f},
        {0.30f, 0.86f, 0.55f, 0.08f, 0.07f, 1, 1, 2, 0.81f},
        {0.92f, 0.22f, 0.44f, 0.07f, 0.09f, 2, 1, 1, 0.12f},
    };
    /** Aurora viva: verde-esmeralda, violeta, ciano, azul-royal e magenta. */
    private static final int[] COLORS = {0xFF10B981, 0xFF7C3AED, 0xFF06A6D4, 0xFF2547D0, 0xFFD0307E};
    /** Manchas que assumem a cor do app focado (as outras mantêm a aurora por trás, para dar profundidade). */
    private static final boolean[] TINTED = {true, false, true, false, true};

    private final Bitmap buf = Bitmap.createBitmap(BW, BH, Bitmap.Config.ARGB_8888);
    private final Canvas bc = new Canvas(buf);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint grain = new Paint();
    private final Matrix m = new Matrix();
    private final RadialGradient[] shaders = new RadialGradient[BLOBS.length];
    private final float[] radius = new float[BLOBS.length];
    private final float[][] cur = new float[BLOBS.length][3];
    private final int[] shown = new int[BLOBS.length];
    private final PorterDuffColorFilter[] filters = new PorterDuffColorFilter[BLOBS.length];
    private final Rect src = new Rect(0, 0, BW, BH), dst = new Rect();
    private final Shader vignette, bottom;

    private int accent; // 0 = paleta da aurora
    private boolean running, odd;
    private long startNs = -1, elapsedNs, lastNs;
    private float t;

    AuroraView(Context c) {
        super(c);
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        float big = BW;
        for (int i = 0; i < BLOBS.length; i++) {
            radius[i] = BLOBS[i][2] * big;
            // Gradiente só de alfa (branco); a cor entra pelo filtro SRC_IN, que dá para trocar sem refazer o shader.
            shaders[i] = new RadialGradient(0, 0, radius[i],
                    new int[]{0xE6FFFFFF, 0xA6FFFFFF, 0x40FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP);
            int col = COLORS[i];
            cur[i][0] = Color.red(col);
            cur[i][1] = Color.green(col);
            cur[i][2] = Color.blue(col);
        }
        // Scrim para legibilidade: vinheta nas bordas + escurecimento suave embaixo (onde fica a prateleira).
        vignette = new RadialGradient(BW / 2f, BH * 0.42f, (float) Math.hypot(BW, BH) * 0.62f,
                new int[]{0x00000000, 0x00000000, 0x66000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        bottom = new LinearGradient(0, BH * 0.5f, 0, BH, 0x00000000, 0x80000000, Shader.TileMode.CLAMP);

        // Grão fino estático (64x64 repetido, ~2,5%): quebra as faixas de degradê da TV de 8 bits.
        int n = 64;
        int[] px = new int[n * n];
        Random r = new Random(7);
        for (int i = 0; i < px.length; i++) {
            int v = r.nextInt(256);
            px[i] = Color.argb(7, v, v, v);
        }
        Bitmap nb = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
        grain.setShader(new BitmapShader(nb, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        updateFilters(true);
        render();
    }

    /** Cor do app focado (ARGB), ou 0 para voltar à aurora. */
    void setAccent(int color) {
        if (color == accent) return;
        accent = color;
        if (!running) { // parada: troca na hora e redesenha uma vez
            for (int i = 0; i < BLOBS.length; i++) {
                int tg = target(i);
                cur[i][0] = Color.red(tg);
                cur[i][1] = Color.green(tg);
                cur[i][2] = Color.blue(tg);
            }
            updateFilters(false);
            render();
            invalidate();
        }
    }

    private int target(int i) {
        if (accent == 0 || !TINTED[i]) return COLORS[i];
        int c = COLORS[i];
        return Color.rgb(mix(Color.red(c), Color.red(accent)), mix(Color.green(c), Color.green(accent)),
                mix(Color.blue(c), Color.blue(accent)));
    }

    private static int mix(int base, int acc) { return Math.round(base * 0.15f + acc * 0.85f); }

    /** Aproxima as cores do alvo; devolve true se ainda está em transição. */
    private boolean stepColors(float dtMs) {
        float k = 1f - (float) Math.exp(-dtMs / TAU_MS);
        boolean moving = false;
        for (int i = 0; i < BLOBS.length; i++) {
            int tg = target(i);
            float[] c = cur[i];
            float tr = Color.red(tg), tgG = Color.green(tg), tb = Color.blue(tg);
            c[0] += (tr - c[0]) * k;
            c[1] += (tgG - c[1]) * k;
            c[2] += (tb - c[2]) * k;
            if (Math.abs(tr - c[0]) + Math.abs(tgG - c[1]) + Math.abs(tb - c[2]) < 1.5f) {
                c[0] = tr;
                c[1] = tgG;
                c[2] = tb;
            } else {
                moving = true;
            }
        }
        return moving;
    }

    private void updateFilters(boolean force) {
        for (int i = 0; i < BLOBS.length; i++) {
            int col = Color.rgb(Math.round(cur[i][0]), Math.round(cur[i][1]), Math.round(cur[i][2]));
            if (force || col != shown[i]) { // só aloca um filtro quando a cor mudou (durante os ~250 ms da troca)
                shown[i] = col;
                filters[i] = new PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN);
            }
        }
    }

    /** Desenha a aurora na imagem pequena (CPU, ~37 mil pixels: poucos ms). */
    private void render() {
        Canvas c = bc;
        c.drawColor(BASE);
        double tau = Math.PI * 2;
        float tm = t * 2f; // 30 s por volta
        for (int i = 0; i < BLOBS.length; i++) {
            float[] b = BLOBS[i];
            float ph = b[8];
            float cx = BW * (b[0] + b[3] * (float) Math.sin(tau * (tm * b[5] + ph)));
            float cy = BH * (b[1] + b[4] * (float) Math.cos(tau * (tm * b[6] + ph)));
            float sc = 1f + 0.10f * (float) Math.sin(tau * (tm * b[7] + ph * 1.7f));
            m.setScale(sc, sc);
            m.postTranslate(cx, cy);
            shaders[i].setLocalMatrix(m);
            paint.setShader(shaders[i]);
            paint.setColorFilter(filters[i]);
            c.drawCircle(cx, cy, radius[i] * sc, paint);
        }
        paint.setColorFilter(null);
        paint.setShader(vignette);
        c.drawRect(0, 0, BW, BH, paint);
        paint.setShader(bottom);
        c.drawRect(0, 0, BW, BH, paint);
        paint.setShader(null);
        // Intercala cores vivas e escuras: escurece devagar até um tom profundo e volta (suave, sem degrau).
        float dark = 0.5f - 0.5f * (float) Math.cos(tau * t); // 0 = vivo, 1 = escuro
        dark = dark * dark * (3f - 2f * dark);
        int a = 0x14 + Math.round(dark * (0xB4 - 0x14));
        c.drawColor(a << 24);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        dst.set(0, 0, w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawBitmap(buf, src, dst, blit); // a GPU amplia 256x144 -> tela, com filtro bilinear
        c.drawRect(dst, grain);
    }

    @Override
    public void doFrame(long now) {
        if (!running) return;
        Choreographer.getInstance().postFrameCallback(this);
        odd = !odd;
        if (odd) return; // 1 quadro a cada 2 vsyncs: 30 fps constantes
        if (startNs < 0) startNs = now - elapsedNs;
        float dtMs = lastNs == 0 ? 33f : Math.min(100f, (now - lastNs) / 1e6f);
        lastNs = now;
        elapsedNs = now - startNs;
        t = (elapsedNs % CYCLE_NS) / (float) CYCLE_NS;
        stepColors(dtMs);
        updateFilters(false); // só aloca quando alguma cor mudou
        render();
        invalidate();
    }

    void start() {
        if (getVisibility() != VISIBLE || running) return;
        running = true;
        startNs = -1; // retoma de onde parou (elapsedNs)
        lastNs = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    void stop() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
