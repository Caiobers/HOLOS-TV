package com.lumen.play.design;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.widget.ImageView;

import com.lumen.play.data.Media;
import com.lumen.play.util.Images;

/** Fábrica dos cards das fileiras: pôster 2:3, card 16:9 com progresso e card de canal com logotipo. */
public final class Cards {
    private Cards() {}

    public static final int POSTER_W = 132, POSTER_H = 198;
    public static final int WIDE_W = 248, WIDE_H = 140;
    public static final int CHANNEL_W = 150, CHANNEL_H = 112;

    /** Container vertical (card + legenda). O card focável fica em getChildAt(0). */
    public static final class Slot extends LinearLayout {
        public final FocusCard card;
        /** Capa do card, quando ele tem uma (a fileira decide quando carregar e quando soltar). */
        Cover cover;

        Slot(Context c, FocusCard card) {
            super(c);
            this.card = card;
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
        }
    }

    // ---------- pôster 2:3 (filmes e séries) ----------

    public static Slot poster(Context c, Media m) { return poster(c, m, false); }

    /** hq: capa no maior tamanho do TMDB (Minha Lista). */
    public static Slot poster(Context c, Media m, boolean hq) {
        FocusCard card = new FocusCard(c, Theme.R_POSTER);
        card.focusScale = Theme.SCALE_POSTER;
        card.setContentDescription(m.title);
        Cover cover = art(c, card, new Art(Art.POSTER, m.seed, m.title), m.poster, POSTER_W, POSTER_H, true, hq);
        card.setArt(cover);
        if (m.myRate != 0) {
            // Selo da avaliação da pessoa (joinha) no canto do pôster.
            android.widget.TextView b = new android.widget.TextView(c);
            android.graphics.drawable.Drawable d = Icons.get(m.myRate > 0 ? Icons.LIKE : Icons.DISLIKE);
            d.setBounds(0, 0, Theme.dp(16), Theme.dp(16));
            d.setTint(0xFFFFFFFF);
            b.setCompoundDrawablesRelative(d, null, null, null);
            b.setPadding(Theme.dp(7), Theme.dp(7), Theme.dp(7), Theme.dp(7));
            b.setBackground(Theme.round(m.myRate > 0 ? 0xE630D158 : 0xE6FF453A, Theme.R_PILL));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            bl.setMargins(0, Theme.dp(m.isNew ? 36 : 8), Theme.dp(8), 0);
            card.addView(b, bl);
        }
        if (m.isNew) card.addView(newBadge(c), newLp());

        Slot s = new Slot(c, card);
        s.cover = cover;
        s.addView(card, new LinearLayout.LayoutParams(Theme.dp(POSTER_W), Theme.dp(POSTER_H)));
        // tvOS: o título aparece sob o pôster só quando ele está em foco.
        TextView cap = Theme.text(c, m.title, Theme.T_CAPTION + 0.5f, Theme.TEXT, Theme.SEMI);
        cap.setGravity(Gravity.CENTER_HORIZONTAL);
        cap.setAlpha(0f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(POSTER_W), -2);
        lp.topMargin = Theme.dp(16);
        s.addView(cap, lp);
        card.onFocus = (v, f) -> cap.animate().alpha(f ? 1f : 0f).translationY(f ? Theme.dp(3) : 0)
                .setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        return s;
    }

    // ---------- 16:9 com barra de progresso (Continuar Assistindo) ----------

    public static Slot wide(Context c, Media m) {
        FocusCard card = new FocusCard(c, Theme.R_CARD);
        // Sem imagem larga: a capa em pé aparece inteira sobre a arte do card, em vez de cortada numa faixa.
        boolean hasWide = m.backdrop != null && !Images.portrait(m.backdrop);
        Cover cover = art(c, card, new Art(Art.STILL, m.seed, null), hasWide ? m.backdrop : m.poster, WIDE_W, WIDE_H, hasWide, false);
        card.setArt(cover);

        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x00000000, 0x14000000, 0xD9000000}));
        card.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Theme.dp(14), 0, Theme.dp(14), Theme.dp(16));
        TextView title = Theme.text(c, m.title, Theme.T_BODY, Theme.TEXT, Theme.BOLD);
        info.addView(title);
        if (m.subtitle != null) {
            TextView sub = Theme.text(c, m.subtitle, Theme.T_MICRO + 0.5f, Theme.TEXT2, Theme.MED);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = Theme.dp(4);
            info.addView(sub, lp);
        }
        card.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        if (m.progress > 0) card.addView(progress(c, m.progress, 3), progressLp(14, 9));
        if (m.progress > 0 || m.isNext) {
            // Discreto: texto menor e vidro bem leve, sem competir com a capa. Na TV agora: "Assistindo agora".
            NowBadge left = new NowBadge(c, m.progress > 0 ? "Restam " + duration(m.remainingMin) : "Próximo episódio", m.skey);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            lp.setMargins(0, Theme.dp(10), Theme.dp(10), 0);
            card.addView(left, lp);
        }
        if (m.isNew) card.addView(newBadge(c), newLp());
        card.setContentDescription(m.title);

        Slot s = new Slot(c, card);
        s.cover = cover;
        s.addView(card, new LinearLayout.LayoutParams(Theme.dp(WIDE_W), Theme.dp(WIDE_H)));
        return s;
    }

    // ---------- canal: logotipo sobre fundo limpo + programa atual ----------

    /** Cores sólidas (escuras, saturadas) para canais sem logo. */
    private static final int[] SOLID = {0xFF1F3A68, 0xFF5B2A6E, 0xFF7A2E3A, 0xFF1E5A4C, 0xFF6B4A1E, 0xFF2D3F7A, 0xFF4A2F5E, 0xFF22545E};

    public static Slot channel(Context c, Media m) {
        FocusCard card = new FocusCard(c, Theme.R_CARD);
        card.setFill(Theme.CARD, Theme.CARD_FOCUS);
        // Sem logo (ou logo que não carrega): cor sólida com o nome do canal.
        View fill = new View(c);
        fill.setBackground(Theme.round(SOLID[(int) Math.abs(m.seed % SOLID.length)], Theme.R_CARD));
        card.addView(fill, new FrameLayout.LayoutParams(-1, -1));
        View name = new View(c);
        name.setBackground(new Art(Art.LOGO, m.seed, m.logo != null ? m.logo : m.title));
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(-1, -1);
        nl.setMargins(Theme.dp(10), Theme.dp(10), Theme.dp(10), Theme.dp(10));
        card.addView(name, nl);
        ImageView logo = new ImageView(c);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(-1, -1);
        llp.setMargins(Theme.dp(20), Theme.dp(24), Theme.dp(20), Theme.dp(22));
        if (m.poster != null && !m.poster.isEmpty()) {
            Images.into(logo, m.poster, Theme.dp(CHANNEL_W - 40), Theme.dp(CHANNEL_H - 44), false, b -> {
                logo.setImageBitmap(b);
                fill.setVisibility(View.GONE);
                name.setVisibility(View.GONE);
            });
        }
        card.addView(logo, llp);
        card.setArt(logo);

        TextView num = Theme.text(c, m.number > 0 ? String.valueOf(m.number) : "", Theme.T_MICRO, Theme.TEXT3, Theme.SEMI);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        nlp.setMargins(Theme.dp(10), Theme.dp(9), 0, 0);
        card.addView(num, nlp);

        View dot = new View(c);
        dot.setBackground(Theme.round(Theme.LIVE, Theme.R_PILL));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(Theme.dp(7), Theme.dp(7), Gravity.TOP | Gravity.END);
        dlp.setMargins(0, Theme.dp(11), Theme.dp(11), 0);
        card.addView(dot, dlp);
        if (m.nowTitle != null) card.addView(progress(c, m.nowProgress, 2), progressLp(12, 8));
        card.setContentDescription(m.title);

        Slot s = new Slot(c, card);
        s.addView(card, new LinearLayout.LayoutParams(Theme.dp(CHANNEL_W), Theme.dp(CHANNEL_H)));
        TextView now = Theme.text(c, m.nowTitle != null ? m.nowTitle : m.title, Theme.T_CAPTION, Theme.TEXT, Theme.SEMI);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(CHANNEL_W), -2);
        lp.topMargin = Theme.dp(12);
        s.addView(now, lp);
        TextView time = Theme.text(c, m.nowTime != null ? m.nowTime : (m.nowTitle != null ? "" : "Ao vivo"), Theme.T_MICRO, Theme.TEXT3, Theme.MED);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(Theme.dp(CHANNEL_W), -2);
        tlp.topMargin = Theme.dp(4);
        s.addView(time, tlp);
        card.onFocus = (v, f) -> {
            float y = f ? Theme.dp(4) : 0;
            now.animate().translationY(y).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
            time.animate().translationY(y).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        };
        return s;
    }

    // ---------- card de ação (ex.: "+ Adicionar categoria") ----------

    /** Card de vidro com ícone "+" e texto, do tamanho de um pôster (ou largo, se wide). */
    /** Moldura "Ver todos …" no fim de uma fileira de pôsteres. */
    public static Slot seeAll(Context c, String title) {
        Slot s = action(c, title, null, false);
        s.card.setFill(0x0AFFFFFF, 0x33FFFFFF);
        LinearLayout col = (LinearLayout) s.card.getChildAt(0);
        col.getChildAt(0).setBackground(Icons.get(Icons.NEXT));
        return s;
    }

    public static Slot action(Context c, String title, String sub, boolean wide) {
        FocusCard card = new FocusCard(c, wide ? Theme.R_CARD : Theme.R_POSTER);
        card.setFill(0x1FFFFFFF, 0x33FFFFFF);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(Theme.dp(12), Theme.dp(12), Theme.dp(12), Theme.dp(12));
        View plus = new View(c);
        android.graphics.drawable.Drawable d = Icons.get(Icons.ADD);
        plus.setBackground(d);
        col.addView(plus, new LinearLayout.LayoutParams(Theme.dp(34), Theme.dp(34)));
        TextView t = Theme.text(c, title, Theme.T_BODY, Theme.TEXT, Theme.SEMI);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Theme.dp(10);
        col.addView(t, tl);
        if (sub != null) {
            TextView s2 = Theme.text(c, sub, Theme.T_MICRO + 0.5f, Theme.TEXT2, Theme.MED);
            s2.setSingleLine(false);
            s2.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
            sl.topMargin = Theme.dp(6);
            col.addView(s2, sl);
        }
        card.addView(col, new FrameLayout.LayoutParams(-1, -1));
        card.setContentDescription(title);
        Slot s = new Slot(c, card);
        s.addView(card, new LinearLayout.LayoutParams(Theme.dp(wide ? WIDE_W : POSTER_W), Theme.dp(wide ? WIDE_H : POSTER_H)));
        return s;
    }

    // ---------- peças ----------

    /** Selo amarelo das séries acompanhadas com episódio ainda não visto. */
    private static TextView newBadge(Context c) {
        TextView b = Theme.text(c, "Novo episódio", Theme.T_MICRO, Theme.ON_ACCENT, Theme.BOLD);
        b.setPadding(Theme.dp(8), Theme.dp(3), Theme.dp(8), Theme.dp(3));
        b.setBackground(Theme.round(Theme.ACCENT, Theme.R_PILL));
        return b;
    }

    private static FrameLayout.LayoutParams newLp() {
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        l.setMargins(0, Theme.dp(8), Theme.dp(8), 0);
        return l;
    }

    /**
     * Camada de arte do card: a arte gerada fica embaixo (placeholder instantâneo) e a capa real,
     * se houver, entra por cima com fade quando termina de baixar.
     */
    static Cover art(Context c, FrameLayout card, Art placeholder, String url, int wDp, int hDp, boolean crop, boolean hq) {
        Cover layer = new Cover(c, placeholder, url, wDp, hDp, crop, hq);
        card.addView(layer, 0, new FrameLayout.LayoutParams(-1, -1));
        return layer;
    }

    /**
     * Arte de um card. A capa carrega quando o card entra na tela ou, dentro de uma fileira ({@link Shelf}), quando ela
     * chega perto. Coberta pela capa, a arte gerada deixa de ser desenhada.
     */
    public static final class Cover extends FrameLayout {
        private final ImageView iv;
        private final int w, h;
        private final boolean crop, hq;
        private Art placeholder;
        private String url;
        /** Quem criou cuida da hora de carregar. */
        boolean managed;
        private boolean on, quiet;

        Cover(Context c, Art placeholder, String url, int wDp, int hDp, boolean crop, boolean hq) {
            super(c);
            this.placeholder = placeholder;
            this.url = url;
            this.crop = crop;
            this.hq = hq;
            w = Theme.dp(wDp);
            h = Theme.dp(hDp);
            iv = new Fit(c, wDp > hDp, crop);
            addView(iv, new FrameLayout.LayoutParams(-1, -1));
            setBackground(placeholder);
        }

        /** Célula de grade reciclada: passa a mostrar outro título. */
        public void bind(Art placeholder, String url) {
            managed = true;
            this.placeholder = placeholder;
            this.url = url;
            setBackground(placeholder);
            on = false;
            show(true);
        }

        void show(boolean yes) {
            if (yes == on) return;
            on = yes;
            if (!yes) setBackground(placeholder);
            Images.load(iv, yes ? url : null, w, h, hq, b -> {
                // Imagem com transparência ou que não cobre o card inteiro: a arte continua embaixo.
                boolean full = crop || w > h && b.getHeight() > b.getWidth();
                if (on && full && !b.hasAlpha()) setBackground(null);
            });
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!managed) show(true);
        }

        /** O tamanho é sempre o do card: trocar a arte não pede para medir a tela inteira de novo. */
        @Override
        public void setBackground(android.graphics.drawable.Drawable d) {
            quiet = true;
            super.setBackground(d);
            quiet = false;
        }

        @Override
        public void requestLayout() { if (!quiet) super.requestLayout(); }
    }

    /** Capa de pôster para células de grade (o conteúdo vem em {@link Cover#bind}). */
    public static Cover posterCover(Context c) {
        Cover v = new Cover(c, null, null, POSTER_W, POSTER_H, true, false);
        v.managed = true;
        return v;
    }

    /** Imagem de tamanho fixo que preenche o espaço dela sem fazer a tela ser medida de novo a cada troca. */
    public static ImageView still(Context c) { return new Fit(c, false, true); }

    /** Imagem que preenche o card; capa em pé num card largo é recortada perto do topo. */
    private static final class Fit extends ImageView {
        private final boolean wideBox, crop;
        private boolean topCrop, quiet;

        Fit(Context c, boolean wideBox, boolean crop) {
            super(c);
            this.wideBox = wideBox;
            this.crop = crop;
            setScaleType(crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        }

        @Override
        public void setImageDrawable(android.graphics.drawable.Drawable d) {
            // Capa em pé num card largo: preenche a moldura inteira, recortada perto do topo
            // (onde ficam o nome e os rostos), em vez de cortar uma faixa do meio.
            quiet = true;
            topCrop = wideBox && d != null && d.getIntrinsicHeight() > d.getIntrinsicWidth();
            setScaleType(topCrop ? ImageView.ScaleType.MATRIX
                    : crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            super.setImageDrawable(d);
            quiet = false;
            fit();
        }

        @Override
        public void requestLayout() { if (!quiet) super.requestLayout(); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }

        private void fit() {
            android.graphics.drawable.Drawable d = getDrawable();
            if (!topCrop || d == null || getWidth() == 0) return;
            float sc = (float) getWidth() / d.getIntrinsicWidth();
            float extra = d.getIntrinsicHeight() * sc - getHeight();
            android.graphics.Matrix mx = new android.graphics.Matrix();
            mx.setScale(sc, sc);
            mx.postTranslate(0, -Math.max(0f, extra) * 0.12f);
            setImageMatrix(mx);
        }
    }

    /** Barra de progresso fina em pílula (trilho translúcido + preenchimento branco), desenhada direto no canvas. */
    public static View progress(Context c, float p, float heightDp) {
        return new Bar(c, p);
    }

    public static final class Bar extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float value;

        public Bar(Context c, float v) {
            super(c);
            value = v;
        }

        public void set(float v) {
            value = v;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            paint.setColor(Theme.TRACK);
            cv.drawRoundRect(0, 0, w, h, r, r, paint);
            float f = Math.max(h, w * Math.max(0f, Math.min(1f, value)));
            paint.setColor(Theme.PROGRESS);
            cv.drawRoundRect(0, 0, f, h, r, r, paint);
        }
    }

    private static FrameLayout.LayoutParams progressLp(int sideDp, int bottomDp) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, Theme.dp(3.5f), Gravity.BOTTOM);
        lp.setMargins(Theme.dp(sideDp), 0, Theme.dp(sideDp), Theme.dp(bottomDp));
        return lp;
    }

    /** "48 min", "1h 20 min", "2h": o mesmo formato no app todo. */
    public static String duration(int min) {
        if (min < 60) return min + " min";
        return min / 60 + "h" + (min % 60 > 0 ? " " + min % 60 + " min" : "");
    }
}
