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
    /** A versão aberta; as outras ficam em versions. */
    private Media m;
    private java.util.List<Media> versions = java.util.Collections.emptyList();
    private final FrameLayout root;
    private final ImageView backdrop;
    private final TextView title, meta, plot, cast;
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
        backdrop.setAlpha(0.95f);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0xCC0A0A0C, 0x660A0A0C, 0x0D0A0A0C, 0x000A0A0C}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        View bottom = new View(c);
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x000A0A0C, 0x8C0A0A0C, 0xE60A0A0C, 0xFF0A0A0C}));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, Theme.dp(330), Gravity.BOTTOM));

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        // Como no iPad e no Pro: a arte toma a tela e as informações ficam embaixo, à esquerda, sem o pôster.
        body.setGravity(Gravity.BOTTOM);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(Theme.dp(Theme.EDGE), Theme.dp(40), Theme.dp(Theme.EDGE), Theme.dp(52));
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        info.setClipToPadding(false);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -2, 1f);
        body.addView(info, il);

        info.addView(Theme.eyebrow(c, "FILME"));
        title = Theme.text(c, m.title, Theme.T_HERO - 4, Theme.TEXT, Theme.HEAVY);
        Theme.fitTitle(title, m.title, Theme.T_HERO - 4, 640, 2);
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
        cast = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        cast.setSingleLine(true);
        cast.setEllipsize(TextUtils.TruncateAt.END);
        cast.setVisibility(View.GONE);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Theme.dp(600), -2);
        cl.topMargin = Theme.dp(10);
        info.addView(cast, cl);

        actions = new Actions(c, true);
        info.addView(actions, lp(18));
        actions.play.setOnClickListener(v -> {
            if (actions.remote()) CastScreen.control(c, host);
            else host.playVod(m);
        });
        if (com.lumen.play.util.Device.isMobile(c)) {
            actions.onTv(() -> com.lumen.play.util.CastNow.is(m.skey));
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
        }

        bindMeta();
        VersionPill.open(c, movie, true, (v, all) -> {
            versions = all;
            show(v);
        });
    }

    /** Liga a página a uma versão do filme (a primeira vez e a cada troca no menu). */
    private void show(Media v) {
        m = v;
        if (versions.size() > 1)
            actions.version(m.version, x -> VersionPill.menu(c, host, actions.version, root, versions, m, this::show));
        actions.bind(m.skey, Db.VOD, host::hint);
        actions.changed();
        refreshDl();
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
        if (m.durationMin > 0) s.append(s.length() > 0 ? "  ·  " : "").append(com.lumen.play.design.Cards.duration(m.durationMin));
        if (m.rating != null) s.append(s.length() > 0 ? "  ·  " : "").append("★ ").append(m.rating);
        if (m.age != null) s.append(s.length() > 0 ? "  ·  " : "").append(m.age.equals("L") ? "Livre" : m.age + " anos");
        String only = VersionPill.only(versions);
        if (only != null) s.append(s.length() > 0 ? "  ·  " : "").append(only);
        meta.setText(s);
        meta.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** "Assistir" ou "Continuar de 12:34" (relido ao voltar do player). */
    private void refreshResume() {
        final String skey = m.skey;
        Bg.run(() -> {
            long resume = skey == null ? 0 : Db.get(c).resumePos(skey);
            Bg.ui(() -> {
                if (skey == m.skey) actions.setPlayLabel(resume > 0 ? "Continuar de " + clock(resume) : "Assistir");
            });
        });
    }

    private void load() {
        refreshResume();
        final Media v = m;
        Bg.net(() -> {
            try {
                Sync.vodInfo(c, v);
            } catch (Exception ignored) {
                // sem detalhes do servidor
            }
            Bg.ui(() -> {
                if (v != m) return; // já trocou de versão
                bindMeta();
                if (m.synopsis != null && !m.synopsis.isEmpty()) {
                    plot.setText(m.synopsis);
                    plot.setVisibility(View.VISIBLE);
                } else {
                    plot.setText("Sem sinopse.");
                }
                cast.setText(m.cast == null ? "" : "Elenco: " + m.cast);
                cast.setVisibility(m.cast == null ? View.GONE : View.VISIBLE);
                Images.wide(backdrop, m.backdrop, m.poster);
            });
        });
    }

    private static String clock(long ms) {
        long s = ms / 1000, h = s / 3600, mi = (s % 3600) / 60, se = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, se)
                : String.format(java.util.Locale.US, "%d:%02d", mi, se);
    }

    /** Esta página é deste filme (qualquer versão). */
    public boolean shows(Media o) { return m.skey != null && (m.skey.equals(o.skey) || m.title.equals(o.title)); }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return actions.play; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() { refreshResume(); }
    @Override public void onHide() {}
}
