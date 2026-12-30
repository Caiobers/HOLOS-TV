package com.lumen.play.design;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * Ícones vetoriais desenhados em código (caminhos SVG em grade 24×24, Material Icons, Apache 2.0).
 * Sem recursos XML: o APK fica menor e os ícones pegam a cor do texto do botão (setTint).
 */
public final class Icons {
    private Icons() {}

    public static final String MIC = "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3C10.34,2 9,3.34 9,5v6c0,1.66 1.34,3 3,3z"
            + "M17.3,11c0,3 -2.54,5.1 -5.3,5.1C9.24,16.1 6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z";
    public static final String LIST = "M3,18h18v-2H3v2zM3,13h18v-2H3v2zM3,6v2h18V6H3z";
    public static final String NEXT = "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z";
    public static final String DOWN = "M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6z";
    public static final String PLAY = "M8,5v14l11,-7z";
    public static final String ADD = "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z";
    public static final String CHECK = "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z";
    public static final String LIKE = "M1,21h4V9H1v12zM23,10c0,-1.1 -0.9,-2 -2,-2h-6.31l0.95,-4.57 0.03,-0.32c0,-0.41 -0.17,-0.79 -0.44,-1.06"
            + "L14.17,1 7.59,7.59C7.22,7.95 7,8.45 7,9v10c0,1.1 0.9,2 2,2h9c0.83,0 1.54,-0.5 1.84,-1.22l3.02,-7.05"
            + "c0.09,-0.23 0.14,-0.47 0.14,-0.73v-2z";
    /** Não gostei: o mesmo polegar, virado de cabeça para baixo. */
    public static final String DISLIKE = "flip:" + LIKE;
    public static final String DOWNLOAD = "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z";
    public static final String CAST = "M1,18v3h3c0,-1.66 -1.34,-3 -3,-3zM1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7zM1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z"
            + "M21,3H3c-1.1,0 -2,0.9 -2,2v3h2V5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2z";
    public static final String EYE = "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5z"
            + "M12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z";
    public static final String EYE_OFF = "M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 -1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7z"
            + "M2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27z"
            + "M7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2z"
            + "M11.84,9.02l3.15,3.15 0.02,-0.16c0,-1.66 -1.34,-3 -3,-3l-0.17,0.01z";

    public static final String VOLUME = "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02z"
            + "M14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z";
    public static final String PHONE = "M17,1.01L7,1c-1.1,0 -2,0.9 -2,2v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3c0,-1.1 -0.9,-1.99 -2,-1.99zM17,19H7V5h10v14z";

    /** Controle remoto fino, com o disco de direções. */
    public static final String REMOTE = "M10.4,1.2C8,1.2 6.2,3 6.2,5.4V18.6C6.2,21 8,22.8 10.4,22.8H13.6C16,22.8 17.8,21 17.8,18.6V5.4C17.8,3 16,1.2 13.6,1.2z"
            + "M10.4,2.8H13.6C15.1,2.8 16.2,3.9 16.2,5.4V18.6C16.2,20.1 15.1,21.2 13.6,21.2H10.4C8.9,21.2 7.8,20.1 7.8,18.6V5.4C7.8,3.9 8.9,2.8 10.4,2.8z"
            + "M12,5C13.7,5 15,6.3 15,8C15,9.7 13.7,11 12,11C10.3,11 9,9.7 9,8C9,6.3 10.3,5 12,5z";

    public static Drawable get(String svg) {
        if (svg.startsWith("flip:")) {
            Path p = parse(svg.substring(5));
            Matrix m = new Matrix();
            m.setScale(1, -1, 12, 12);
            p.transform(m);
            return new PathDrawable(p);
        }
        return new PathDrawable(parse(svg));
    }

    /** Lê M/L/H/V/C/Z (maiúsculas absolutas, minúsculas relativas); números seguidos repetem o comando. */
    static Path parse(String d) {
        Path p = new Path();
        float x = 0, y = 0, sx = 0, sy = 0, lx = 0, ly = 0; // lx/ly: 2º ponto de controle da última curva (para S)
        boolean lastCurve = false;
        int i = 0, n = d.length();
        char cmd = 'M';
        float[] a = new float[6];
        while (i < n) {
            char ch = d.charAt(i);
            if (Character.isLetter(ch)) {
                cmd = ch;
                i++;
                if (cmd == 'z' || cmd == 'Z') {
                    p.close();
                    x = sx;
                    y = sy;
                }
                continue;
            }
            if (ch == ',' || ch == ' ') {
                i++;
                continue;
            }
            int need;
            switch (Character.toUpperCase(cmd)) {
                case 'H': case 'V': need = 1; break;
                case 'C': need = 6; break;
                case 'S': need = 4; break;
                default: need = 2;
            }
            for (int k = 0; k < need; k++) {
                while (i < n && (d.charAt(i) == ',' || d.charAt(i) == ' ')) i++;
                int st = i;
                if (i < n && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
                boolean dot = false;
                while (i < n) {
                    char c = d.charAt(i);
                    if (Character.isDigit(c)) i++;
                    else if (c == '.' && !dot) { dot = true; i++; }
                    else break;
                }
                a[k] = Float.parseFloat(d.substring(st, i));
            }
            boolean rel = Character.isLowerCase(cmd);
            boolean curve = false;
            switch (Character.toUpperCase(cmd)) {
                case 'M':
                    x = rel ? x + a[0] : a[0];
                    y = rel ? y + a[1] : a[1];
                    p.moveTo(x, y);
                    sx = x;
                    sy = y;
                    cmd = rel ? 'l' : 'L'; // pares seguintes são linhas
                    break;
                case 'L':
                    x = rel ? x + a[0] : a[0];
                    y = rel ? y + a[1] : a[1];
                    p.lineTo(x, y);
                    break;
                case 'H':
                    x = rel ? x + a[0] : a[0];
                    p.lineTo(x, y);
                    break;
                case 'V':
                    y = rel ? y + a[0] : a[0];
                    p.lineTo(x, y);
                    break;
                case 'C':
                    float ox = rel ? x : 0, oy = rel ? y : 0;
                    p.cubicTo(ox + a[0], oy + a[1], ox + a[2], oy + a[3], ox + a[4], oy + a[5]);
                    lx = ox + a[2];
                    ly = oy + a[3];
                    x = ox + a[4];
                    y = oy + a[5];
                    curve = true;
                    break;
                case 'S': {
                    float bx = rel ? x : 0, by = rel ? y : 0;
                    float c1x = lastCurve ? 2 * x - lx : x, c1y = lastCurve ? 2 * y - ly : y;
                    p.cubicTo(c1x, c1y, bx + a[0], by + a[1], bx + a[2], by + a[3]);
                    lx = bx + a[0];
                    ly = by + a[1];
                    x = bx + a[2];
                    y = by + a[3];
                    curve = true;
                    break;
                }
                default:
                    i++;
            }
            lastCurve = curve;
        }
        return p;
    }

    static final class PathDrawable extends Drawable {
        private final Path src, scaled = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();

        PathDrawable(Path p) {
            src = p;
            paint.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            m.setScale(b.width() / 24f, b.height() / 24f);
            m.postTranslate(b.left, b.top);
            src.transform(m, scaled);
        }

        @Override public void draw(Canvas c) { c.drawPath(scaled, paint); }

        @Override
        public void setTintList(ColorStateList t) {
            if (t != null) paint.setColor(t.getDefaultColor());
            invalidateSelf();
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
    }
}
