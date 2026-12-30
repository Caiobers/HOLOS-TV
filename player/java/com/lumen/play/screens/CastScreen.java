package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.data.Media;
import com.lumen.play.design.Cards;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.CastClient;
import com.lumen.play.util.CastNotice;

import org.json.JSONObject;

import java.util.List;

/**
 * "Transmitir para a TV" (celular): lista as TVs com o Holos TV aberto, manda tocar e vira o controle
 * (pausa, ±10 s, Parar na TV), como o cartão do iPad. Consulta o estado da TV a cada segundo.
 */
public final class CastScreen implements Screen {
    private final Context c;
    private final Host host;
    private final Media m;
    private final long startMs;
    private final FrameLayout root;
    private final LinearLayout list, control;
    private final TextView title, status, time;
    private final Cards.Bar bar;
    private final GlassButton pause;
    private View first;
    private final android.widget.ImageView cover;
    private final FrameLayout coverBox;
    private final LinearLayout waiting;
    private Runnable stopDiscovery;
    private boolean shown, polling;
    private double pos, dur;
    private String state = "";

    public CastScreen(Context ctx, Host host, Media media, long startMs) {
        this.c = ctx;
        this.host = host;
        this.m = media;
        this.startMs = startMs;
        root = new FrameLayout(c);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(Theme.dp(40), Theme.dp(30), Theme.dp(40), Theme.dp(28));
        panel.setBackground(Theme.glass(0xF016161B, Theme.RIM, Theme.R_PANEL));
        panel.addView(Theme.eyebrow(c, "Transmitir para a TV"));
        title = Theme.text(c, media == null ? "" : media.title, Theme.T_TITLE + 2, Theme.TEXT, Theme.BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Theme.dp(380), -2);
        tl.topMargin = Theme.dp(8);
        panel.addView(title, tl);
        status = Theme.text(c, "Procurando TVs com o Holos TV aberto…", Theme.T_CAPTION + 1, Theme.TEXT2, Theme.MED);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Theme.dp(380), -2);
        sl.topMargin = Theme.dp(8);
        panel.addView(status, sl);

        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
        ll.topMargin = Theme.dp(14);
        panel.addView(list, ll);

        control = new LinearLayout(c);
        control.setOrientation(LinearLayout.VERTICAL);
        control.setGravity(Gravity.CENTER_HORIZONTAL);
        control.setClipChildren(false);
        control.setVisibility(View.GONE);
        bar = (Cards.Bar) Cards.progress(c, 0, 4);
        control.addView(bar, new LinearLayout.LayoutParams(Theme.dp(360), Theme.dp(4)));
        time = Theme.text(c, "", Theme.T_MICRO + 0.5f, Theme.TEXT2, Theme.MED);
        LinearLayout.LayoutParams ttl = new LinearLayout.LayoutParams(-2, -2);
        ttl.topMargin = Theme.dp(6);
        control.addView(time, ttl);
        LinearLayout row = new LinearLayout(c);
        row.setClipChildren(false);
        GlassButton back = new GlassButton(c, "−10 s");
        pause = new GlassButton(c, "Pausar");
        GlassButton fwd = new GlassButton(c, "+10 s");
        row.addView(back);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.leftMargin = pl.rightMargin = Theme.dp(10);
        row.addView(pause, pl);
        row.addView(fwd);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = Theme.dp(16);
        control.addView(row, rl);
        GlassButton stop = new GlassButton(c, "Parar na TV");
        LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(Theme.dp(300), -2);
        stl.topMargin = Theme.dp(10);
        control.addView(stop, stl);
        GlassButton close = new GlassButton(c, "Fechar");
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Theme.dp(300), -2);
        cl.topMargin = Theme.dp(10);
        control.addView(close, cl);
        LinearLayout.LayoutParams col = new LinearLayout.LayoutParams(-2, -2);
        col.topMargin = Theme.dp(16);
        panel.addView(control, col);

        back.setOnClickListener(v -> send("seek", Math.max(0, pos - 10)));
        fwd.setOnClickListener(v -> send("seek", dur > 0 ? Math.min(dur, pos + 10) : pos + 10));
        pause.setOnClickListener(v -> send("playing".equals(state) ? "pause" : "play", 0));
        stop.setOnClickListener(v -> {
            send("stop", 0);
            CastNotice.stop();
            host.closePopup();
        });
        close.setOnClickListener(v -> host.closePopup());
        GlassButton off = new GlassButton(c, "Desconectar da TV");
        LinearLayout.LayoutParams ofl = new LinearLayout.LayoutParams(Theme.dp(300), -2);
        ofl.topMargin = Theme.dp(10);
        control.addView(off, ofl);
        off.setOnClickListener(v -> {
            CastClient.current = null;
            CastNotice.stop();
            host.hint("Desconectado da TV. O que você escolher volta a tocar aqui.");
            host.closePopup();
        });

        // Ligado a uma TV sem título: fica aguardando o usuário escolher um (o app manda direto para a TV).
        waiting = new LinearLayout(c);
        waiting.setOrientation(LinearLayout.VERTICAL);
        waiting.setGravity(Gravity.CENTER_HORIZONTAL);
        waiting.setVisibility(View.GONE);
        GlassButton wOk = new GlassButton(c, "Escolher um título");
        GlassButton wOff = new GlassButton(c, "Desconectar da TV");
        waiting.addView(wOk, new LinearLayout.LayoutParams(Theme.dp(300), -2));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(Theme.dp(300), -2);
        wl.topMargin = Theme.dp(10);
        waiting.addView(wOff, wl);
        LinearLayout.LayoutParams wcl = new LinearLayout.LayoutParams(-2, -2);
        wcl.topMargin = Theme.dp(16);
        panel.addView(waiting, wcl);
        wOk.setOnClickListener(v -> host.closePopup());
        wOff.setOnClickListener(v -> {
            CastClient.current = null;
            CastNotice.stop();
            host.hint("Desconectado da TV");
            host.closePopup();
        });

        // Capa do título ao lado (controle remoto com a capa, como pedido).
        LinearLayout outer = new LinearLayout(c);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(Gravity.CENTER_VERTICAL);
        outer.setClipChildren(false);
        outer.setPadding(Theme.dp(28), Theme.dp(26), Theme.dp(8), Theme.dp(26));
        outer.setBackground(Theme.glass(0xF016161B, Theme.RIM, Theme.R_PANEL));
        panel.setBackground(null);
        coverBox = new FrameLayout(c);
        coverBox.setBackground(new com.lumen.play.design.Art(com.lumen.play.design.Art.POSTER, media == null ? 1 : media.seed, media == null ? "" : media.title));
        coverBox.setClipToOutline(true);
        coverBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Theme.dp(Theme.R_POSTER));
            }
        });
        cover = new android.widget.ImageView(c);
        cover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        coverBox.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        outer.addView(coverBox, new LinearLayout.LayoutParams(Theme.dp(120), Theme.dp(180)));
        outer.addView(panel, new LinearLayout.LayoutParams(-2, -2));
        String img = media != null && media.poster != null ? media.poster : media == null ? CastClient.lastPoster : null;
        if (img != null) com.lumen.play.util.Images.load(cover, img, Theme.dp(120), Theme.dp(180));
        coverBox.setVisibility(media != null || (CastClient.current != null && CastClient.lastPoster != null) ? View.VISIBLE : View.GONE);
        root.addView(outer, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        // Toque fora da janela fecha (a TV continua tocando).
        root.setOnClickListener(v -> host.closePopup());
        outer.setClickable(true);

        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { onShow(); }
            @Override public void onViewDetachedFromWindow(View v) { onHide(); }
        });
    }

    private void addCancel() {
        GlassButton cancel = new GlassButton(c, "Cancelar");
        cancel.setOnClickListener(v -> host.closePopup());
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Theme.dp(300), -2);
        l.topMargin = Theme.dp(10);
        list.addView(cancel, l);
        if (first == null) first = cancel;
    }

    /** Ícone do app (res/drawable ic_launcher) com cantos arredondados, no tamanho dado em dp. */
    static android.graphics.drawable.Drawable appIcon(Context c, int dp) {
        int id = c.getResources().getIdentifier("ic_launcher", "drawable", c.getPackageName());
        android.graphics.Bitmap src = id == 0 ? null : android.graphics.BitmapFactory.decodeResource(c.getResources(), id);
        return src == null ? null : roundIcon(c, src, dp);
    }

    static android.graphics.drawable.Drawable roundIcon(Context c, android.graphics.Bitmap src, int dp) {
        int px = Theme.dp(dp);
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(new android.graphics.RectF(0, 0, px, px), px * 0.22f, px * 0.22f, android.graphics.Path.Direction.CW);
        cv.clipPath(clip);
        cv.drawBitmap(src, null, new android.graphics.Rect(0, 0, px, px), p);
        // O GlassButton pinta os ícones na cor do texto; o do app fica colorido.
        android.graphics.drawable.BitmapDrawable d = new android.graphics.drawable.BitmapDrawable(c.getResources(), out) {
            @Override public void setTintList(android.content.res.ColorStateList t) {}
        };
        d.setBounds(0, 0, px, px);
        return d;
    }

    private void showTvs(List<CastClient.Tv> tvs) {
        list.removeAllViews();
        first = null;
        status.setText(tvs.isEmpty() ? "Procurando TVs com o Holos TV aberto…" : "Escolha a TV");
        for (CastClient.Tv tv : tvs) {
            GlassButton b = new GlassButton(c, tv.name);
            // Ícone atual do Holos TV ao lado do nome da TV (como no iPad).
            android.graphics.drawable.Drawable ic = appIcon(c, 30);
            if (ic != null) {
                b.setCompoundDrawablesRelative(ic, null, null, null);
                b.setCompoundDrawablePadding(Theme.dp(12));
            }
            b.setOnClickListener(v -> {
                if (m != null) play(tv);
                else connect(tv);
            });
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Theme.dp(300), -2);
            l.topMargin = Theme.dp(list.getChildCount() == 0 ? 0 : 10);
            list.addView(b, l);
            if (first == null) first = b;
        }
        addCancel();
        if (first != null && !first.isInTouchMode()) first.requestFocus();
    }

    /** Botão da barra: só liga o celular à TV; o próximo título escolhido abre nela. */
    private void connect(CastClient.Tv tv) {
        CastClient.current = tv;
        if (stopDiscovery != null) stopDiscovery.run();
        showWaiting();
    }

    private void showWaiting() {
        list.setVisibility(View.GONE);
        control.setVisibility(View.GONE);
        waiting.setVisibility(View.VISIBLE);
        title.setText(CastClient.current.name);
        status.setText("Ligado. Escolha um filme, episódio ou canal e ele abre na TV, já com o controle remoto.");
        first = waiting.getChildAt(0);
        if (!first.isInTouchMode()) first.requestFocus();
    }

    private void play(CastClient.Tv tv) {
        JSONObject body = CastClient.playBody(m, startMs);
        if (body == null) {
            status.setText("Este item não pode ser transmitido (só listas Xtream).");
            return;
        }
        status.setText("Enviando para " + tv.name + "…");
        Bg.net(() -> {
            String err;
            try {
                JSONObject r = CastClient.call(tv, "/play", body);
                err = r.optBoolean("ok") ? null : r.optString("error", "A TV recusou.");
            } catch (Exception e) {
                err = "Não foi possível falar com a TV. Ela está ligada e na mesma rede?";
            }
            final String fe = err;
            Bg.ui(() -> {
                if (fe != null) {
                    status.setText(fe);
                    return;
                }
                CastClient.current = tv;
                CastClient.lastPoster = m.poster;
                CastNotice.start(c, m.title);
                if (stopDiscovery != null) stopDiscovery.run();
                showControl();
            });
        });
    }

    private void showControl() {
        list.setVisibility(View.GONE);
        waiting.setVisibility(View.GONE);
        control.setVisibility(View.VISIBLE);
        status.setText("Na TV " + CastClient.current.name);
        first = pause;
        if (!pause.isInTouchMode()) pause.requestFocus();
        if (!polling && shown) poll();
    }

    private void send(String action, double value) {
        final CastClient.Tv tv = CastClient.current;
        if (tv == null) return;
        Bg.net(() -> {
            try {
                CastClient.control(tv, action, value);
            } catch (Exception ignored) {
                // a próxima consulta mostra o estado
            }
        });
    }

    private void poll() {
        polling = true;
        final CastClient.Tv tv = CastClient.current;
        if (!shown || tv == null) {
            polling = false;
            return;
        }
        Bg.net(() -> {
            JSONObject s = null;
            try {
                s = CastClient.call(tv, "/state", null);
            } catch (Exception ignored) {
                // TV fora do ar: tenta de novo
            }
            final JSONObject fs = s;
            Bg.ui(() -> {
                if (fs != null) {
                    // Ligou numa TV que já estava tocando: o cartão da tela bloqueada aparece também.
                    if (tv == CastClient.current && CastNotice.active(fs)) CastNotice.start(c, null);
                    state = fs.optString("state");
                    pos = fs.optDouble("position", 0);
                    dur = fs.optDouble("duration", 0);
                    if (fs.optString("title", "").length() > 0) title.setText(fs.optString("title"));
                    bar.set(dur > 0 ? (float) (pos / dur) : 0f);
                    time.setText(dur > 0 ? clock(pos) + " / " + clock(dur) : "idle".equals(state) ? "Nada tocando na TV" : "Ao vivo");
                    pause.setText("playing".equals(state) ? "Pausar" : "Continuar");
                } else {
                    time.setText("Sem resposta da TV…");
                }
                root.postDelayed(this::poll, 1000);
            });
        });
    }

    private static String clock(double sec) {
        long s = (long) sec, h = s / 3600, mi = (s % 3600) / 60, se = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, se)
                : String.format(java.util.Locale.US, "%d:%02d", mi, se);
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return first != null ? first : root; }
    @Override public boolean onBack() { return false; }

    @Override
    public void onShow() {
        if (shown) return;
        shown = true;
        if (control.getVisibility() == View.VISIBLE) {
            if (!polling) poll();
            return;
        }
        if (m != null && CastClient.current != null) {
            play(CastClient.current);
            return;
        }
        if (m == null && CastClient.current != null) {
            showControl();
            return;
        }
        showTvs(new java.util.ArrayList<>());
        stopDiscovery = CastClient.discover(c, this::showTvs);
    }

    @Override
    public void onHide() {
        shown = false;
        if (stopDiscovery != null) stopDiscovery.run();
    }
}
