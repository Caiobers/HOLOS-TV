package com.lumen.launcher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Ícones vetoriais desenhados em código (grade 24x24): zero bytes de imagem no APK. */
final class Glyph extends Drawable {
    static final int WIFI = 0, WIFI_OFF = 1, ETHERNET = 2, GRID = 3, GEAR = 4, CONTROLLER = 5, CHEVRON = 6, CHECK = 7,
            PLAY = 8, PAUSE = 9, PREV = 10, NEXT = 11, SPOTIFY = 12;

    int type;
    private int level = 3;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    Glyph(int type, int color) {
        this.type = type;
        p.setColor(color);
    }

    void setType(int t, int lvl) {
        type = t;
        level = lvl;
        invalidateSelf();
    }

    void setColor(int c) {
        p.setColor(c);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 24f;
        if (s <= 0) return;
        int save = c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
        c.scale(s, s);
        int alpha = p.getAlpha();
        stroke(2f);
        switch (type) {
            case WIFI:
            case WIFI_OFF: {
                boolean off = type == WIFI_OFF;
                int dim = alpha * 35 / 100;
                for (int i = 0; i < 3; i++) {
                    float rad = 5f + i * 5f;
                    r.set(12 - rad, 19 - rad, 12 + rad, 19 + rad);
                    p.setAlpha(off || i >= level ? dim : alpha);
                    c.drawArc(r, 225, 90, false, p);
                }
                fill();
                p.setAlpha(off ? dim : alpha);
                c.drawCircle(12, 19, 1.8f, p);
                p.setAlpha(alpha);
                if (off) {
                    stroke(2f);
                    c.drawLine(4, 4, 20, 20, p);
                }
                break;
            }
            case ETHERNET:
                stroke(1.8f);
                r.set(9, 3, 15, 8);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                r.set(2.5f, 16, 8.5f, 21);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                r.set(15.5f, 16, 21.5f, 21);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                c.drawLine(12, 8, 12, 12, p);
                c.drawLine(5.5f, 12, 18.5f, 12, p);
                c.drawLine(5.5f, 12, 5.5f, 16, p);
                c.drawLine(18.5f, 12, 18.5f, 16, p);
                break;
            case GRID:
                fill();
                for (int y = 0; y < 3; y++) {
                    for (int x = 0; x < 3; x++) {
                        float l = 3.5f + x * 6.25f, t = 3.5f + y * 6.25f;
                        r.set(l, t, l + 4.5f, t + 4.5f);
                        c.drawRoundRect(r, 1.4f, 1.4f, p);
                    }
                }
                break;
            case GEAR:
                stroke(2f);
                c.drawCircle(12, 12, 3.2f, p);
                c.drawCircle(12, 12, 7f, p);
                stroke(2.8f);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    float cx = (float) Math.cos(a), cy = (float) Math.sin(a);
                    c.drawLine(12 + cx * 8.4f, 12 + cy * 8.4f, 12 + cx * 10.4f, 12 + cy * 10.4f, p);
                }
                break;
            case CONTROLLER:
                stroke(1.7f);
                path.reset();
                path.moveTo(7, 7);
                path.lineTo(17, 7);
                path.cubicTo(20.5f, 7, 22, 9, 22.5f, 13);
                path.lineTo(23, 17);
                path.cubicTo(23.3f, 19.5f, 21, 20.5f, 19.2f, 18.8f);
                path.lineTo(16.5f, 16);
                path.lineTo(7.5f, 16);
                path.lineTo(4.8f, 18.8f);
                path.cubicTo(3, 20.5f, 0.7f, 19.5f, 1, 17);
                path.lineTo(1.5f, 13);
                path.cubicTo(2, 9, 3.5f, 7, 7, 7);
                path.close();
                c.drawPath(path, p);
                c.drawLine(5, 11.5f, 9, 11.5f, p);
                c.drawLine(7, 9.5f, 7, 13.5f, p);
                fill();
                c.drawCircle(16.3f, 10.6f, 1.2f, p);
                c.drawCircle(18.4f, 12.7f, 1.2f, p);
                break;
            case CHEVRON:
                stroke(2.2f);
                path.reset();
                path.moveTo(9, 5);
                path.lineTo(16, 12);
                path.lineTo(9, 19);
                c.drawPath(path, p);
                break;
            case CHECK:
                stroke(2.6f);
                path.reset();
                path.moveTo(4.5f, 12.5f);
                path.lineTo(9.5f, 17.5f);
                path.lineTo(19.5f, 6.5f);
                c.drawPath(path, p);
                break;
            case PLAY:
                fill();
                path.reset();
                path.moveTo(8, 5);
                path.lineTo(19, 12);
                path.lineTo(8, 19);
                path.close();
                c.drawPath(path, p);
                break;
            case PAUSE:
                fill();
                r.set(6.5f, 5, 10.5f, 19);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                r.set(13.5f, 5, 17.5f, 19);
                c.drawRoundRect(r, 1.2f, 1.2f, p);
                break;
            case PREV:
            case NEXT: {
                fill();
                boolean next = type == NEXT;
                c.save();
                if (!next) c.scale(-1, 1, 12, 12);
                path.reset();
                path.moveTo(5, 6);
                path.lineTo(14, 12);
                path.lineTo(5, 18);
                path.close();
                c.drawPath(path, p);
                r.set(15.5f, 6, 18.5f, 18);
                c.drawRoundRect(r, 1f, 1f, p);
                c.restore();
                break;
            }
            case SPOTIFY: {
                // Círculo cheio com as três ondas recortadas (transparentes), como o logo monocromático.
                int layer = c.saveLayer(0, 0, 24, 24, null);
                fill();
                c.drawCircle(12, 12, 11.5f, p);
                android.graphics.Xfermode old = p.getXfermode();
                p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
                float[][] waves = {
                    {5.4f, 9.2f, 12f, 6.5f, 18.8f, 10.1f, 2.3f},
                    {6.4f, 12.7f, 12f, 10.5f, 17.7f, 13.4f, 1.95f},
                    {7.4f, 16.0f, 12f, 14.3f, 16.4f, 16.5f, 1.6f},
                };
                for (float[] w : waves) {
                    stroke(w[6]);
                    path.reset();
                    path.moveTo(w[0], w[1]);
                    path.quadTo(w[2], w[3], w[4], w[5]);
                    c.drawPath(path, p);
                }
                p.setXfermode(old);
                c.restoreToCount(layer);
                break;
            }
            default:
                break;
        }
        p.setAlpha(alpha);
        c.restoreToCount(save);
    }

    private void stroke(float w) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    private void fill() { p.setStyle(Paint.Style.FILL); }

    @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }

    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
