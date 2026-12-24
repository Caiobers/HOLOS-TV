package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import com.lumen.play.util.Bg;

/**
 * Fundo com iluminação ambiente: a cor da arte em destaque num canto e um tom vizinho no outro, como no Holos TV Pro.
 * A luz é calculada uma vez, numa imagem de 192x108, e só ampliada na hora de desenhar: custa menos para a TV do que
 * refazer os degradês em tela cheia a cada quadro. Trocar de cor é um fade entre duas imagens prontas.
 */
public final class Ambient extends Drawable {
    private static final int W = 192, H = 108;
    private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap from, to;
    private float t = 1f;
    private int color;
    private ValueAnimator va;

    public Ambient() {
        color = 0xFF3D5AFE;
        to = light(color);
    }

    public void setColor(int target, boolean animate) {
        if (target == color) return;
        color = target;
        Bg.run(() -> {
            Bitmap b = light(target);
            Bg.ui(() -> { if (target == color) show(b, animate); });
        });
    }

    private void show(Bitmap b, boolean animate) {
        if (va != null) va.cancel();
        from = t < 0.5f && from != null ? from : to; // trocou no meio do fade: parte da que está mais visível
        to = b;
        if (!animate) {
            from = null;
            t = 1f;
            invalidateSelf();
            return;
        }
        t = 0f;
        va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(900);
        va.setInterpolator(Theme.OUT);
        va.addUpdateListener(a -> {
            t = (Float) a.getAnimatedValue();
            if (t >= 1f) from = null;
            invalidateSelf();
        });
        va.start();
    }

    /** Duas luzes sobre o preto do app. O ruído de menos de um nível evita faixas visíveis no degradê escuro. */
    private static Bitmap light(int rgb) {
        float[] hsv = new float[3];
        Color.colorToHSV(rgb, hsv);
        hsv[0] = (hsv[0] + 42f) % 360f;
        hsv[1] *= 0.7f; // o segundo tom só acompanha
        int near = Color.HSVToColor(hsv);
        int[] px = new int[W * H];
        java.util.Random r = new java.util.Random(7);
        for (int y = 0, i = 0; y < H; y++) {
            for (int x = 0; x < W; x++, i++) {
                float a = 0.26f * glow(x, y, 0.10f, 0.98f, 0.62f) + 0.10f * glow(x, y, 0.0f, 0.10f, 0.45f);
                float b = 0.20f * glow(x, y, 0.96f, 0.06f, 0.58f);
                float n = r.nextFloat();
                px[i] = 0xFF000000 | mix(rgb, near, a, b, 16, n) << 16 | mix(rgb, near, a, b, 8, n) << 8 | mix(rgb, near, a, b, 0, n);
            }
        }
        return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888);
    }

    /** Força da luz no ponto: 1 no centro, 0 no raio, com queda suave (centro e raio em fração da largura/altura). */
    private static float glow(int x, int y, float cx, float cy, float radius) {
        float dx = x - cx * W, dy = y - cy * H;
        float d = 1f - (float) Math.sqrt(dx * dx + dy * dy) / (radius * W);
        return d <= 0 ? 0 : d * d * (3 - 2 * d);
    }

    private static int mix(int c1, int c2, float a, float b, int shift, float noise) {
        float v = Theme.BG >> shift & 0xFF;
        v += ((c1 >> shift & 0xFF) - v) * a;
        v += ((c2 >> shift & 0xFF) - v) * b;
        return Math.max(0, Math.min(255, (int) (v + noise)));
    }

    @Override
    public void draw(Canvas c) {
        if (from != null && t < 1f) {
            p.setAlpha(255);
            c.drawBitmap(from, null, getBounds(), p);
        }
        p.setAlpha(from != null ? Math.round(255 * t) : 255);
        c.drawBitmap(to, null, getBounds(), p);
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
