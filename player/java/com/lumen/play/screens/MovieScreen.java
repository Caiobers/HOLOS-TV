package com.lumen.play.screens;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Actions;
import com.lumen.play.design.Art;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;

/**
 * Página do filme (estilo tvOS): arte larga ao fundo, pôster, título, ano/gênero/duração,
 * sinopse do servidor (get_vod_info) e as ações Assistir, Minha Lista, Gostei e Não gostei.
 */
public final class MovieScreen implements Screen {
    private final Context c;
    private final Host host;
    private final Media m;
    private final FrameLayout root;
    private final ImageView backdrop, poster;
    private final TextView title, meta, plot;
    private final Actions actions;
    private GlassButton dl;
    private TextView dlLabel;

    /** Estado do download (atualiza a cada segundo enquanto baixa). */
    private void refreshDl() {
        if (dl == null) return;
        com.lumen.play.util.Downloads.Info i = com.lumen.play.util.Downloads.info(c, m.skey);
        boolean on = i != null && i.status == com.lumen.play.util.Downloads.DONE;
        dl.setOn(on);
        dlLabel.setText(i == null ? "" : com.lumen.play.util.Downloads.label(i));
        dlLabel.setVisibility(i == null ? View.GONE : View.VISIBLE);
        root.removeCallbacks(dlTick);
        if (i != null && (i.status == com.lumen.play.util.Downloads.RUNNING || i.status == com.lumen.play.util.Downloads.QUEUED))
            root.postDelayed(dlTick, 1000);
    }

    private final Runnable dlTick = new Runnable() {
        @Override
        public void run() { if (root.isAttachedToWindow()) refreshDl(); }
    };

    public MovieScreen(Context ctx, Host host, Media movie) {
        this.c = ctx;
        this.host = host;
        this.m = movie;
        root = new FrameLayout(c);
        root.setBackgroundColor(Theme.BG);
        root.setClipChildren(false);

        backdrop = new ImageView(c);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(0.85f);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0xE60A0A0C, 0x8C0A0A0C, 0x1A0A0A0C}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        View bottom = new View(c);
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x000A0A0C, 0xB30A0A0C, 0xFF0A0A0C}));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, Theme.dp(330), Gravity.BOTTOM));

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        // Como no iPad: arte larga em cima e pôster + informações embaixo, à esquerda.
        body.setGravity(Gravity.BOTTOM);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(Theme.dp(Theme.EDGE), Theme.dp(40), Theme.dp(Theme.EDGE), Theme.dp(52));
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout pf = new FrameLayout(c);
        pf.setBackground(new Art(Art.POSTER, m.seed, m.title));
        pf.setClipToOutline(true);
        pf.setElevation(Theme.dp(10));
        pf.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Theme.dp(Theme.R_POSTER));
            }
        });
        poster = new ImageView(c);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pf.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams pfl = new LinearLayout.LayoutParams(Theme.dp(150), Theme.dp(225));
        pfl.bottomMargin = Theme.dp(4);
        body.addView(pf, pfl);

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        info.setClipToPadding(false);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -2, 1f);
        il.leftMargin = Theme.dp(32);
        body.addView(info, il);

        info.addView(Theme.eyebrow(c, "FILME"));
        title = Theme.text(c, m.title, Theme.T_LARGE + 6, Theme.TEXT, Theme.HEAVY);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title, lp(6));
        meta = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        info.addView(meta, lp(6));
        plot = Theme.text(c, "Carregando sinopse…", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        plot.setSingleLine(false);
        plot.setMaxLines(4);
        plot.setEllipsize(TextUtils.TruncateAt.END);
        plot.setLineSpacing(Theme.dp(3), 1f);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(Theme.dp(600), -2);
        pl.topMargin = Theme.dp(10);
        info.addView(plot, pl);

        actions = new Actions(c, true);
        info.addView(actions, lp(18));
        actions.play.setOnClickListener(v -> host.playVod(m));
        actions.bind(m.skey, Db.VOD, host::hint);
        if (com.lumen.play.util.Device.isMobile(c)) {
            // Celular: Baixar (para ver sem internet) e Transmitir para a TV, como no iPad.
            dl = actions.extra(com.lumen.play.design.Icons.DOWNLOAD, "Baixar");
            dl.setOnClickListener(v -> DownloadUi.toggle(c, host, m, this::refreshDl));
            GlassButton cast = actions.extra(com.lumen.play.design.Icons.CAST, "Transmitir para a TV");
            cast.setOnClickListener(v -> Bg.run(() -> {
                long resume = m.skey == null ? 0 : Db.get(c).resumePos(m.skey);
                Bg.ui(() -> host.openPopup(new CastScreen(c, host, m, resume)));
            }));
            dlLabel = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
            info.addView(dlLabel, lp(10));
            refreshDl();
        }

        Images.load(poster, m.poster, Theme.dp(150), Theme.dp(225));
        bindMeta();
        load();
    }

    private static LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    private void bindMeta() {
        StringBuilder s = new StringBuilder();
        if (m.year != null) s.append(m.year);
        if (m.genre != null) s.append(s.length() > 0 ? "  ·  " : "").append(m.genre);
        if (m.durationMin > 0) {
            s.append(s.length() > 0 ? "  ·  " : "");
            if (m.durationMin >= 60) s.append(m.durationMin / 60).append(" h ");
            s.append(m.durationMin % 60).append(" min");
        }
        if (m.rating != null) s.append(s.length() > 0 ? "  ·  " : "").append("★ ").append(m.rating);
        if (m.age != null) s.append(s.length() > 0 ? "  ·  " : "").append(m.age.equals("L") ? "Livre" : m.age + " anos");
        meta.setText(s);
        meta.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** "Assistir" ou "Continuar de 12:34" (relido ao voltar do player). */
    private void refreshResume() {
        final String skey = m.skey;
        Bg.run(() -> {
            long resume = skey == null ? 0 : Db.get(c).resumePos(skey);
            Bg.ui(() -> actions.setPlayLabel(resume > 0 ? "Continuar de " + clock(resume) : "Assistir"));
        });
    }

    private void load() {
        refreshResume();
        Bg.net(() -> {
            try {
                Sync.vodInfo(c, m);
            } catch (Exception ignored) {
                // sem detalhes do servidor
            }
            Bg.ui(() -> {
                bindMeta();
                if (m.synopsis != null && !m.synopsis.isEmpty()) {
                    plot.setText(m.synopsis);
                    plot.setVisibility(View.VISIBLE);
                } else {
                    plot.setText("Sem sinopse.");
                }
                if (m.backdrop != null && !Images.portrait(m.backdrop)) {
                    Images.load(backdrop, m.backdrop, Theme.dp(640), Theme.dp(360));
                } else if (m.poster != null) {
                    // Sem arte larga: a capa em baixa resolução vira um fundo desfocado (como no iPad).
                    backdrop.setAlpha(0.6f);
                    Images.load(backdrop, m.poster, Theme.dp(36), Theme.dp(54));
                }
                Images.load(poster, m.poster, Theme.dp(150), Theme.dp(225));
            });
        });
    }

    private static String clock(long ms) {
        long s = ms / 1000, h = s / 3600, mi = (s % 3600) / 60, se = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, se)
                : String.format(java.util.Locale.US, "%d:%02d", mi, se);
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return actions.play; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() { refreshResume(); }
    @Override public void onHide() {}
}
