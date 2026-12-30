package com.lumen.play.design;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Design system do Lumen Play ("Apple TV + Liquid Glass" escuro). Todos os tokens moram aqui;
 * as telas nunca usam cor, tamanho ou curva soltos. A documentação está em player/DESIGN.md.
 */
public final class Theme {
    private Theme() {}

    // ---------- Cores ----------
    /** Fundo base: preto-carvão profundo. */
    public static final int BG = 0xFF0A0A0C, BG_RAISED = 0xFF121216;
    /** Texto: primário, secundário e terciário (alto contraste para leitura a 3 m). */
    public static final int TEXT = 0xFFFFFFFF, TEXT2 = 0xB8FFFFFF, TEXT3 = 0x7AFFFFFF;
    /** Vidro: preenchimento e borda especular de 1px (rgba(255,255,255,.12)), normal e em foco. */
    public static final int GLASS = 0x2E1E1E24, GLASS_STRONG = 0xB3141418, GLASS_FOCUS = 0x33FFFFFF;
    public static final int RIM = 0x1FFFFFFF, RIM_FOCUS = 0xF2FFFFFF;
    /** Superfície de card sem arte (logos de canais). */
    public static final int CARD = 0xFF1C1C21, CARD_FOCUS = 0xFF2A2A31;
    /** Ação primária em foco: branco sólido com texto escuro (padrão tvOS). */
    public static final int ON_LIGHT = 0xFF0A0A0C;
    public static final int LIVE = 0xFFFF453A, PROGRESS = 0xFFFFFFFF, TRACK = 0x33FFFFFF;
    public static final int SCRIM = 0xFF0A0A0C;

    // ---------- Tipografia (sp) ----------
    public static final float T_HERO = 48, T_LARGE = 30, T_TITLE = 21, T_HEADLINE = 17, T_BODY = 15, T_CAPTION = 12.5f, T_MICRO = 11;
    public static Typeface REG, MED, SEMI, BOLD, HEAVY;

    // ---------- Forma (dp) ----------
    public static final float R_CARD = 16, R_POSTER = 14, R_PANEL = 24, R_PILL = 999;
    public static final float GAP = 22, EDGE = 64;

    // ---------- Movimento ----------
    /** Mola com leve overshoot para ganhar foco. */
    public static final Interpolator SPRING = new PathInterpolator(0.25f, 0.9f, 0.3f, 1.06f);
    /** Ease-out suave (perder foco, transições de tela). */
    public static final Interpolator OUT = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    public static final int DUR = 240, DUR_FAST = 140, DUR_SLOW = 420;
    public static final float SCALE_POSTER = 1.06f, SCALE_CARD = 1.05f, SCALE_PRESS = 0.97f;

    public static float density = 2f;
    private static final ArgbEvaluator ARGB = new ArgbEvaluator();

    public static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        if (REG != null) return;
        AssetManager am = c.getAssets();
        // Coloque Inter-*.ttf em player/assets/fonts para usar a Inter; sem elas, a sans-serif do sistema.
        REG = font(am, "Inter-Regular.ttf", "sans-serif", Typeface.NORMAL);
        MED = font(am, "Inter-Medium.ttf", "sans-serif-medium", Typeface.NORMAL);
        SEMI = font(am, "Inter-SemiBold.ttf", "sans-serif-medium", Typeface.NORMAL);
        BOLD = font(am, "Inter-Bold.ttf", "sans-serif", Typeface.BOLD);
        HEAVY = font(am, "Inter-ExtraBold.ttf", "sans-serif-black", Typeface.NORMAL);
    }

    private static Typeface font(AssetManager am, String file, String family, int style) {
        try {
            return Typeface.createFromAsset(am, "fonts/" + file);
        } catch (RuntimeException e) {
            return Typeface.create(family, style);
        }
    }

    public static int dp(float v) { return Math.round(v * density); }

    public static int hairline() { return Math.max(1, Math.round(density * 0.5f)); }

    public static int lerp(int from, int to, float t) { return (Integer) ARGB.evaluate(t, from, to); }

    public static int alpha(int color, float a) { return (Math.round(a * 255) << 24) | (color & 0xFFFFFF); }

    public static TextView text(Context c, CharSequence s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        // Títulos grandes com espaçamento levemente negativo, como a SF Pro Display.
        if (sp >= 28) t.setLetterSpacing(-0.03f);
        else t.setLetterSpacing(sp >= 17 ? -0.018f : -0.012f); // a Inter é mais larga que a fonte do sistema
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /**
     * Todos os algarismos com a largura do mais largo, para uma contagem não mexer no tamanho do texto. A Inter
     * embutida é um recorte sem a variante "tnum", por isso a largura é fixada aqui.
     */
    public static CharSequence evenDigits(CharSequence s) {
        android.text.SpannableString out = new android.text.SpannableString(s);
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) >= '0' && s.charAt(i) <= '9')
                out.setSpan(new EvenDigit(), i, i + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }

    private static final class EvenDigit extends android.text.style.ReplacementSpan {
        @Override
        public int getSize(android.graphics.Paint p, CharSequence s, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            float w = 0;
            for (char c = '0'; c <= '9'; c++) w = Math.max(w, p.measureText(String.valueOf(c)));
            return (int) Math.ceil(w);
        }

        @Override
        public void draw(android.graphics.Canvas c, CharSequence s, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint p) {
            float gap = getSize(p, s, start, end, null) - p.measureText(s, start, end);
            c.drawText(s, start, end, x + gap / 2, y, p);
        }
    }

    /**
     * Nome de filme ou série: no tamanho padrão quando cabe em uma linha de widthDp. Longo, diminui até 70% e, se ainda
     * não couber, quebra em duas linhas equilibradas (lines = 2) ou diminui mais um pouco (lines = 1).
     */
    public static void fitTitle(TextView t, CharSequence s, float sp, int widthDp, int lines) {
        int w = dp(widthDp);
        android.text.TextPaint p = new android.text.TextPaint(t.getPaint());
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, t.getResources().getDisplayMetrics());
        String str = s == null ? "" : s.toString();
        float size = sp, min = sp * (lines > 1 ? 0.7f : 0.62f);
        p.setTextSize(size * px);
        while (size > min && p.measureText(str) > w) p.setTextSize((size = Math.max(min, size - 1)) * px);
        boolean two = lines > 1 && p.measureText(str) > w;
        if (two) {
            // Duas linhas: só diminui mais se nem assim couber inteiro.
            float floor = sp * 0.58f;
            while (size > floor && android.text.StaticLayout.Builder.obtain(str, 0, str.length(), p, w).build().getLineCount() > 2) {
                p.setTextSize((size = Math.max(floor, size - 1)) * px);
            }
        }
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setSingleLine(!two);
        t.setMaxLines(two ? 2 : 1);
        t.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMaxWidth(w);
        t.setText(str);
    }

    /** Rótulo de seção em caixa alta com tracking aberto ("EM DESTAQUE"). */
    public static TextView eyebrow(Context c, CharSequence s) {
        TextView t = text(c, s.toString().toUpperCase(java.util.Locale.ROOT), T_MICRO, TEXT2, SEMI);
        t.setLetterSpacing(0.14f);
        return t;
    }

    public static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    /** Vidro escuro: preenchimento translúcido + borda especular de 1px. */
    public static GradientDrawable glass(int fill, int rim, float radiusDp) {
        if (radiusDp == R_PANEL) return panel(fill, radiusDp);
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(hairline(), rim);
        return g;
    }

    /**
     * Vidro dos painéis, menus e da barra de abas: mais claro no alto e com a borda acesa em cima, apagando para baixo.
     * É só degradê (sem desfoque ao vivo), então pesa o mesmo que uma cor lisa.
     */
    public static GradientDrawable panel(int fill, float radiusDp) {
        return new Panel(fill, radiusDp);
    }

    private static final class Panel extends GradientDrawable {
        private final android.graphics.Paint edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final float radius;

        Panel(int fill, float radiusDp) {
            super(Orientation.TOP_BOTTOM, new int[] {lift(fill, 0.085f), lift(fill, 0.02f), fill});
            radius = dp(radiusDp);
            setCornerRadius(radius);
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            edge.setStrokeWidth(hairline());
        }

        /** Clareia sem mexer na transparência. */
        private static int lift(int c, float k) {
            int r = c >> 16 & 0xFF, g = c >> 8 & 0xFF, b = c & 0xFF;
            return c & 0xFF000000 | Math.round(r + (255 - r) * k) << 16 | Math.round(g + (255 - g) * k) << 8 | Math.round(b + (255 - b) * k);
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b) {
            super.onBoundsChange(b);
            edge.setShader(new android.graphics.LinearGradient(0, b.top, 0, b.bottom,
                    new int[] {0x57FFFFFF, 0x24FFFFFF, 0x14FFFFFF}, new float[] {0f, 0.35f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(android.graphics.Canvas c) {
            super.draw(c);
            android.graphics.Rect b = getBounds();
            float h = edge.getStrokeWidth() / 2f, r = Math.min(radius, Math.min(b.width(), b.height()) / 2f) - h;
            c.drawRoundRect(b.left + h, b.top + h, b.right - h, b.bottom - h, r, r, edge);
        }
    }

    public static GradientDrawable glass() { return glass(GLASS, RIM, R_PILL); }

    /** Amarelo suave do que está escolhido, ex.: a categoria aberta (só o texto, quando o seletor está em outra coluna). */
    public static final int CURRENT = 0xFFF3D58A;
    /** Amarelo dos selos ("Novo episódio", "Assistida"). */
    public static final int ACCENT = 0xFFF5C542;
    /** Ação que apaga, remove ou oculta: em repouso e sobre o botão branco em foco. */
    public static final int DANGER = 0xFFFF453A, DANGER_ON_LIGHT = 0xFFD70015;
    /** Texto sobre o amarelo. */
    public static final int ON_ACCENT = 0xFF1A1400;

    /** "★  Nome": a estrela é sempre branca, mesmo quando o nome está em amarelo. */
    public static CharSequence starred(String name) {
        android.text.SpannableString s = new android.text.SpannableString("★  " + name);
        s.setSpan(new android.text.style.ForegroundColorSpan(TEXT), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** Cabeçalho igual em todas as janelas: título centralizado e, embaixo, a explicação (null = sem). */
    public static android.widget.LinearLayout sheetHead(Context c, CharSequence title, CharSequence sub, int widthDp) {
        android.widget.LinearLayout h = new android.widget.LinearLayout(c);
        h.setOrientation(android.widget.LinearLayout.VERTICAL);
        h.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        TextView t = text(c, title, T_TITLE + 2, TEXT, BOLD);
        t.setSingleLine(false);
        t.setMaxLines(5);
        t.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        t.setMaxWidth(dp(widthDp));
        h.addView(t, new android.widget.LinearLayout.LayoutParams(-2, -2));
        if (sub != null) {
            TextView s = text(c, sub, T_CAPTION + 1, TEXT2, MED);
            s.setSingleLine(false);
            s.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            s.setMaxWidth(dp(widthDp));
            android.widget.LinearLayout.LayoutParams l = new android.widget.LinearLayout.LayoutParams(-2, -2);
            l.topMargin = dp(6);
            h.addView(s, l);
        }
        return h;
    }

    /**
     * Seletor de lista que só aparece com a lista em foco: o contorno fica apenas onde o seletor do controle está,
     * nunca em duas colunas ao mesmo tempo.
     */
    public static android.graphics.drawable.Drawable listSelector(float radiusDp) {
        android.graphics.drawable.StateListDrawable d = new android.graphics.drawable.StateListDrawable();
        d.addState(new int[] {android.R.attr.state_focused}, glass(0x2EFFFFFF, 0x80FFFFFF, radiusDp));
        d.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0));
        return d;
    }
}
