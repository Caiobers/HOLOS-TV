package com.lumen.play.screens;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Sync;
import com.lumen.play.design.CastButton;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Icons;
import com.lumen.play.design.Theme;
import com.lumen.play.design.TouchBar;
import com.lumen.play.util.Bg;
import com.lumen.play.util.CastClient;
import com.lumen.play.util.CastNotice;
import com.lumen.play.util.CastNow;
import com.lumen.play.util.Images;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Transmitir para a TV" (celular e tablet), com o mesmo desenho do iPhone e do iPad:
 * a lista das TVs, que mostra o que cada uma está passando e deixa assumir o controle, e o controle em tela cheia
 * (a arte do título, a barra do filme, ±10 s e o volume da TV).
 */
public final class CastScreen implements Screen {
    private static final long POLL = 1000, LIST_POLL = 3000;
    /** Sem nada tocando por este tempo, o controle fecha. */
    private static final long IDLE_MS = 6000, FIRST_IDLE_MS = 20000;

    private static final String SEARCHING = "Procurando TVs na rede…";

    private final Context c;
    private final Host host;
    /** Título a transmitir; null = aberto pelo botão da barra. */
    private Media m;
    private final long startMs;
    private final FrameLayout root;
    private boolean shown;
    private View first;

    // lista de TVs
    private LinearLayout sheet, rows;
    private TextView note;
    private Runnable stopDiscovery;
    private List<CastClient.Tv> tvs = new ArrayList<>();
    private final Map<String, JSONObject> now = new HashMap<>();
    private String drawn = "", busy = "";

    // controle
    private FrameLayout full;
    private ImageView art, logo;
    private TextView title, sub, link, time, left, volText;
    private TouchBar scrub, vol;
    private CastButton pause;
    private View back, fwd, times;
    private Media page;
    private String key = "", state = "buffering", episode = "";
    private double pos, dur;
    private long posAt, activeAt;
    private boolean live, polling, everActive;
    private int misses, asked, volMax = 25, volWanted = -1;
    private long volUntil;

    /** Card do Continuar Assistindo: se é o que a TV está passando, abre o controle em vez de tocar de novo. */
    public static void open(Context c, Host host, Media m) {
        if (CastClient.current != null && CastNow.is(m.skey)) control(c, host);
        else host.playVod(m);
    }

    /** Volta ao controle do que a TV está passando. */
    static void control(Context c, Host host) { host.openPopup(new CastScreen(c, host, null, 0)); }

    public CastScreen(Context ctx, Host host, Media media, long startMs) {
        this.c = ctx;
        this.host = host;
        this.m = media;
        this.startMs = startMs;
        root = new FrameLayout(c);
        root.setBackgroundColor(0x99000000);
        root.setClickable(true);
        // Toque fora da lista fecha (a TV continua tocando).
        root.setOnClickListener(v -> { if (full == null) host.closePopup(); });
        if (media == null && CastClient.current != null && CastNow.state() != null) buildFull();
        else if (media != null && CastClient.current != null) buildFull();
        else buildSheet();
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { onShow(); }
            @Override public void onViewDetachedFromWindow(View v) { onHide(); }
        });
    }

    // ---------- lista de TVs ----------

    private void buildSheet() {
        sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setPadding(Theme.dp(16), Theme.dp(22), Theme.dp(16), Theme.dp(16));
        sheet.setBackground(Theme.glass(0xF21A1A20, Theme.RIM, Theme.R_PANEL));
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Theme.dp(10), 0, Theme.dp(10), Theme.dp(16));
        View ic = icon(Icons.CAST, 0xFFFFFFFF);
        FrameLayout circle = new FrameLayout(c);
        circle.setBackground(Theme.round(0x24FFFFFF, Theme.R_PILL));
        circle.addView(ic, new FrameLayout.LayoutParams(Theme.dp(24), Theme.dp(24), Gravity.CENTER));
        head.addView(circle, new LinearLayout.LayoutParams(Theme.dp(46), Theme.dp(46)));
        LinearLayout t = column();
        t.addView(Theme.text(c, "Transmitir para", Theme.T_TITLE, Theme.TEXT, Theme.BOLD));
        if (m != null) t.addView(Theme.text(c, m.title, Theme.T_BODY - 1, Theme.TEXT2, Theme.MED), top(4));
        head.addView(t, side(14));
        sheet.addView(head);
        android.widget.ScrollView sv = new android.widget.ScrollView(c) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Theme.dp(330), View.MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        rows = column();
        sv.addView(rows);
        sheet.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        note = Theme.text(c, "", Theme.T_BODY - 1, Theme.TEXT2, Theme.MED);
        note.setSingleLine(false);
        note.setLineSpacing(Theme.dp(2), 1f);
        note.setPadding(Theme.dp(12), Theme.dp(12), Theme.dp(12), Theme.dp(8));
        sheet.addView(note);
        first = null;
        drawn = "";
        root.addView(sheet, new FrameLayout.LayoutParams(Theme.dp(460), -2, Gravity.CENTER));
        rows();
        say(tvs.isEmpty() ? SEARCHING : null);
    }

    private void say(String s) {
        note.setText(s);
        note.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String id(CastClient.Tv tv) { return tv.host + "|" + tv.port; }

    private String here() {
        // A configuração do app é ajustada para caber na tela (Device.scaled); a do sistema diz o tamanho de verdade.
        return android.content.res.Resources.getSystem().getConfiguration().smallestScreenWidthDp >= 600 ? "Este tablet" : "Este celular";
    }

    /** Redesenha só quando algo muda, para um toque no meio da consulta não se perder. */
    private void rows() {
        if (sheet == null) return;
        List<CastClient.Tv> list = new ArrayList<>();
        CastClient.Tv cur = CastClient.current;
        boolean known = cur == null;
        for (CastClient.Tv t : tvs) {
            if (t.same(cur)) known = true;
            list.add(t);
        }
        if (!known) list.add(0, cur);
        StringBuilder sig = new StringBuilder(busy).append(cur == null ? "" : id(cur));
        for (CastClient.Tv t : list) {
            JSONObject s = now.get(id(t));
            sig.append('|').append(id(t)).append(t.name);
            if (s != null) sig.append(s.optString("title")).append("paused".equals(s.optString("state")));
        }
        if (sig.toString().equals(drawn)) return;
        drawn = sig.toString();
        int focus = rows.indexOfChild(rows.getFocusedChild());
        rows.removeAllViews();
        if (m == null) rows.addView(row(null, cur == null, null));
        for (CastClient.Tv t : list) {
            View r = row(t, t.same(cur), now.get(id(t)));
            rows.addView(r, rows.getChildCount() == 0 ? new LinearLayout.LayoutParams(-1, -2) : top(6));
        }
        first = rows.getChildCount() > 0 ? rows.getChildAt(Math.max(0, Math.min(focus, rows.getChildCount() - 1))) : null;
        if (first != null && shown && !root.isInTouchMode()) first.requestFocus();
    }

    /** Linha de uma TV (ou deste aparelho, com tv = null): ícone, nome, o que está passando e, se der, o controle remoto. */
    private View row(CastClient.Tv tv, boolean on, JSONObject st) {
        final int fg = on ? Theme.ON_LIGHT : Theme.TEXT, fg2 = on ? 0x99000000 : Theme.TEXT2;
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Theme.dp(74));
        r.setPadding(Theme.dp(14), Theme.dp(12), Theme.dp(18), Theme.dp(12));
        r.setFocusable(true);
        r.setClickable(true);
        r.setDefaultFocusHighlightEnabled(false);
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        GradientDrawable lit = Theme.round(on ? 0xFFFFFFFF : 0x29FFFFFF, 22);
        lit.setStroke(Theme.dp(1.5f), 0xB3FFFFFF);
        bg.addState(new int[] {android.R.attr.state_focused}, lit);
        bg.addState(new int[] {android.R.attr.state_pressed}, Theme.round(on ? 0xCCFFFFFF : 0x24FFFFFF, 22));
        bg.addState(new int[] {}, Theme.round(on ? 0xEBFFFFFF : 0x0AFFFFFF, 22));
        r.setBackground(bg);

        View ic = new View(c);
        if (tv == null) {
            FrameLayout f = new FrameLayout(c);
            f.setBackground(Theme.round(on ? 0x14000000 : 0x1FFFFFFF, 12));
            f.addView(icon(Icons.PHONE, fg), new FrameLayout.LayoutParams(Theme.dp(24), Theme.dp(24), Gravity.CENTER));
            ic = f;
        } else {
            ic.setBackground(appIcon(c, 46));
        }
        r.addView(ic, new LinearLayout.LayoutParams(Theme.dp(46), Theme.dp(46)));

        LinearLayout t = column();
        String name = tv == null ? here() : tv.name;
        t.addView(Theme.text(c, name, Theme.T_HEADLINE, fg, Theme.SEMI));
        String what = tv == null ? "Assistir aqui" : st == null ? "Holos TV · todos os formatos"
                : "paused".equals(st.optString("state")) ? "Pausado agora" : "Passando agora";
        t.addView(Theme.text(c, what, Theme.T_CAPTION + 1, fg2, Theme.MED), top(4));
        if (st != null) {
            TextView s = Theme.text(c, st.optString("title"), Theme.T_BODY, fg, Theme.SEMI);
            s.setSingleLine(false);
            s.setMaxLines(2);
            t.addView(s, top(4));
        }
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
        tl.leftMargin = Theme.dp(14);
        tl.rightMargin = Theme.dp(12);
        r.addView(t, tl);
        r.setContentDescription(name + (st == null ? "" : ", " + what + ": " + st.optString("title")));

        if (tv != null && id(tv).equals(busy)) {
            r.addView(Theme.text(c, "Abrindo…", Theme.T_CAPTION + 1, fg2, Theme.SEMI));
        } else if (st != null && m == null) {
            FrameLayout k = new FrameLayout(c);
            k.setContentDescription("Controlar");
            k.addView(icon(Icons.REMOTE, fg), new FrameLayout.LayoutParams(Theme.dp(24), Theme.dp(24), Gravity.CENTER));
            k.setBackground(Theme.round(on ? 0x1A000000 : 0x29FFFFFF, Theme.R_PILL));
            r.addView(k, new LinearLayout.LayoutParams(Theme.dp(44), Theme.dp(44)));
        } else if (on) {
            r.addView(icon(Icons.CHECK, fg), new LinearLayout.LayoutParams(Theme.dp(24), Theme.dp(24)));
        }
        r.setOnClickListener(v -> {
            if (!busy.isEmpty()) return;
            if (tv == null) {
                if (CastClient.current != null) host.hint("O que você escolher toca neste aparelho.");
                CastClient.leave(); // o que está na TV segue passando
                host.closePopup();
            } else if (m != null) play(tv);
            else if (st != null) join(tv, st);
            else {
                if (!tv.same(CastClient.current)) {
                    CastClient.leave();
                    CastClient.current = tv;
                    host.hint("Conectado. O que você escolher abre " + tv.where().replaceFirst("^Na", "na") + ".");
                }
                host.closePopup();
            }
        });
        return r;
    }

    /** Pergunta a cada TV da lista o que está passando nela. */
    private void askAll() {
        if (!shown || sheet == null) return;
        List<CastClient.Tv> list = new ArrayList<>(tvs);
        CastClient.Tv cur = CastClient.current;
        boolean known = cur == null;
        for (CastClient.Tv t : list) if (t.same(cur)) known = true;
        if (!known) list.add(cur);
        for (CastClient.Tv t : list) Bg.net(() -> {
            JSONObject s = null;
            try {
                s = CastClient.call(t, "/state", null);
            } catch (Exception ignored) {
                // sem resposta: a linha fica só com o nome
            }
            final JSONObject fs = s != null && CastNotice.active(s) && !s.optString("title").isEmpty() ? s : null;
            Bg.ui(() -> {
                if (sheet == null) return;
                if (fs == null) now.remove(id(t));
                else now.put(id(t), fs);
                rows();
            });
        });
        root.removeCallbacks(askAll);
        root.postDelayed(askAll, LIST_POLL);
    }

    private final Runnable askAll = this::askAll;

    private void search() {
        stopSearch();
        stopDiscovery = CastClient.discover(c, l -> {
            tvs = l;
            if (sheet == null) return;
            say(null);
            rows();
            askAll();
        });
        askAll();
        root.postDelayed(() -> {
            if (sheet != null && tvs.isEmpty() && SEARCHING.contentEquals(note.getText())) // não apaga o motivo de uma falha
                say("Nenhuma TV encontrada. Ela precisa estar no mesmo Wi-Fi, com o Holos TV aberto.");
        }, 6000);
    }

    private void stopSearch() {
        if (stopDiscovery != null) stopDiscovery.run();
        stopDiscovery = null;
    }

    /** Assume o controle do que a TV já está passando, no ponto em que está. A TV nem percebe. */
    private void join(CastClient.Tv tv, JSONObject st) {
        if (!tv.same(CastClient.current)) {
            CastClient.leave();
            CastClient.current = tv;
            CastNow.joined();
        }
        CastClient.lastPoster = null;
        CastNow.put(c, CastClient.current, st);
        openControl();
        apply(st);
    }

    private void play(CastClient.Tv tv) {
        JSONObject body = CastClient.playBody(m, startMs);
        if (body == null) {
            fail("Este item não pode ser transmitido (só listas Xtream).");
            return;
        }
        try {
            // A TV guarda o ponto para esta pessoa, e não para quem está ativo nela.
            body.put("person", new JSONObject().put("name", com.lumen.play.data.Users.name(c, com.lumen.play.data.Users.active(c))));
        } catch (org.json.JSONException ignored) {
            // sem o nome a TV usa quem está ativo nela, como antes
        }
        final Media what = m;
        busy = id(tv);
        rows();
        Bg.net(() -> {
            String err;
            try {
                JSONObject r = CastClient.call(tv, "/play", body);
                err = r.optBoolean("ok") ? null : r.optString("error", "A TV recusou.");
            } catch (Exception e) {
                err = "Não foi possível falar com a TV. Ela está ligada, no mesmo Wi-Fi e com o Holos TV aberto?";
            }
            final String fe = err;
            Bg.ui(() -> {
                busy = "";
                if (fe != null) {
                    fail(fe);
                    return;
                }
                CastClient.current = tv;
                CastClient.lastPoster = what.poster;
                CastNow.sent(c, what);
                CastNotice.start(c, what.title);
                m = null; // daqui em diante é só o controle
                if (!shown) return;
                if (full == null) openControl();
                key = what.skey;
                look(what.skey, what.title, what);
                poll();
            });
        });
    }

    /** Não deu: volta para a lista, com o motivo. */
    private void fail(String why) {
        if (!shown) {
            host.hint(why);
            return;
        }
        if (sheet == null) {
            root.removeAllViews();
            full = null;
            buildSheet();
            search();
        }
        drawn = "";
        rows();
        say(why);
    }

    // ---------- controle ----------

    private void openControl() {
        stopSearch();
        root.removeCallbacks(askAll);
        root.removeAllViews();
        sheet = null;
        buildFull();
        full.setAlpha(0f);
        full.setTranslationY(Theme.dp(36));
        full.animate().alpha(1f).translationY(0).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
        if (!root.isInTouchMode()) pause.requestFocus();
        activeAt = SystemClock.elapsedRealtime();
        poll();
        tick();
    }

    private void buildFull() {
        full = new FrameLayout(c);
        full.setBackgroundColor(Theme.BG);
        full.setClickable(true);
        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        full.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View side = new View(c);
        side.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0x990A0A0C, 0x330A0A0C, 0x000A0A0C}));
        full.addView(side, new FrameLayout.LayoutParams(-1, -1));
        View low = new View(c);
        low.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x000A0A0C, 0xA60A0A0C, 0xF20A0A0C, 0xFF0A0A0C}));
        full.addView(low, new FrameLayout.LayoutParams(-1, Theme.dp(400), Gravity.BOTTOM));
        logo = new ImageView(c);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(Theme.dp(230), Theme.dp(150), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        ll.topMargin = Theme.dp(80);
        full.addView(logo, ll);
        swipeDown();

        GlassButton min = new GlassButton(c, "").icon(Icons.DOWN, 28);
        min.setContentDescription("Minimizar");
        min.setOnClickListener(v -> host.closePopup());
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        ml.setMargins(Theme.dp(Theme.EDGE) - Theme.dp(8), Theme.dp(26), 0, 0);
        full.addView(min, ml);

        // TV em uso; o toque troca de TV ou larga o controle.
        CastClient.Tv tv = CastClient.current;
        GlassButton dev = new GlassButton(c, tv == null ? "TV" : tv.name).icon(Icons.CAST, 22);
        dev.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY + 1);
        dev.setMaxWidth(Theme.dp(340));
        dev.setContentDescription((tv == null ? "TV" : tv.name) + ", trocar de TV");
        dev.setPadding(Theme.dp(20), Theme.dp(15), Theme.dp(22), Theme.dp(15));
        dev.setOnClickListener(v -> {
            root.removeAllViews();
            full = null;
            now.clear();
            if (CastNow.state() != null) now.put(id(CastClient.current), CastNow.state());
            buildSheet();
            say(null);
            if (first != null && !root.isInTouchMode()) first.requestFocus();
            search();
        });
        FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        dl.setMargins(0, Theme.dp(26), Theme.dp(Theme.EDGE) - Theme.dp(8), 0);
        full.addView(dev, dl);

        LinearLayout ctl = column();
        ctl.setClipChildren(false);
        ctl.setPadding(Theme.dp(Theme.EDGE), 0, Theme.dp(Theme.EDGE), Theme.dp(24));
        title = Theme.text(c, "", 40, Theme.TEXT, Theme.HEAVY);
        ctl.addView(title);
        LinearLayout line = new LinearLayout(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(Theme.dp(44));
        sub = Theme.text(c, "", Theme.T_HEADLINE, Theme.TEXT2, Theme.MED);
        line.addView(sub);
        link = Theme.text(c, "", Theme.T_HEADLINE, Theme.TEXT2, Theme.SEMI);
        link.setPadding(0, Theme.dp(11), Theme.dp(12), Theme.dp(11));
        android.graphics.drawable.Drawable next = Icons.get(Icons.NEXT);
        next.setBounds(0, 0, Theme.dp(20), Theme.dp(20));
        next.setTint(Theme.TEXT2);
        link.setCompoundDrawablesRelative(null, null, next, null);
        link.setFocusable(true);
        link.setDefaultFocusHighlightEnabled(false);
        link.setOnFocusChangeListener((v, f) -> {
            link.setTextColor(f ? Theme.TEXT : Theme.TEXT2);
            next.setTint(f ? Theme.TEXT : Theme.TEXT2);
        });
        link.setOnClickListener(v -> openPage());
        link.setVisibility(View.GONE);
        line.addView(link);
        ctl.addView(line, top(2));

        scrub = new TouchBar(c, "Posição", true, 0, new TouchBar.Listener() {
            @Override public void move(float v) { clocks(v * dur); }
            @Override public void end(float v) {
                if (v >= 0 && dur > 0) seek(Math.min(dur - 1, v * dur));
                else show();
            }
        });
        ctl.addView(scrub, new LinearLayout.LayoutParams(-1, Theme.dp(44)));
        FrameLayout tm = new FrameLayout(c);
        times = tm;
        time = Theme.text(c, "", Theme.T_BODY - 0.5f, Theme.TEXT2, Theme.MED);
        left = Theme.text(c, "", Theme.T_BODY - 0.5f, Theme.TEXT2, Theme.MED);
        tm.addView(time, new FrameLayout.LayoutParams(-2, -2, Gravity.START));
        tm.addView(left, new FrameLayout.LayoutParams(-2, -2, Gravity.END));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = -Theme.dp(6);
        ctl.addView(tm, tl);

        FrameLayout bottom = new FrameLayout(c);
        bottom.setClipChildren(false);
        LinearLayout v = new LinearLayout(c);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.addView(icon(Icons.VOLUME, Theme.TEXT2), new LinearLayout.LayoutParams(Theme.dp(24), Theme.dp(24)));
        vol = new TouchBar(c, "Volume da TV", false, 0.05f, new TouchBar.Listener() {
            @Override public void move(float x) { volume(x); }
            @Override public void end(float x) { if (x >= 0) volume(x); }
        });
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(0, Theme.dp(56), 1f);
        vl.leftMargin = Theme.dp(12);
        vl.rightMargin = Theme.dp(12);
        v.addView(vol, vl);
        volText = Theme.text(c, "", Theme.T_BODY - 0.5f, Theme.TEXT2, Theme.SEMI);
        volText.setMinWidth(Theme.dp(24));
        volText.setGravity(Gravity.END);
        v.addView(volText);
        bottom.addView(v, new FrameLayout.LayoutParams(Theme.dp(250), -2, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout mid = new LinearLayout(c);
        mid.setClipChildren(false);
        back = new CastButton(c, CastButton.BACK, 52);
        pause = new CastButton(c, CastButton.PAUSE, 62);
        fwd = new CastButton(c, CastButton.FWD, 52);
        mid.addView(back, new LinearLayout.LayoutParams(Theme.dp(80), Theme.dp(80)));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(Theme.dp(80), Theme.dp(80));
        pl.leftMargin = pl.rightMargin = Theme.dp(22);
        mid.addView(pause, pl);
        mid.addView(fwd, new LinearLayout.LayoutParams(Theme.dp(80), Theme.dp(80)));
        bottom.addView(mid, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        back.setOnClickListener(x -> { if (dur > 0) seek(Math.max(0, at() - 10)); });
        fwd.setOnClickListener(x -> { if (dur > 0) seek(Math.min(dur - 1, at() + 10)); });
        pause.setOnClickListener(x -> {
            boolean stop = !"paused".equals(state);
            pos = at();
            posAt = SystemClock.elapsedRealtime();
            state = stop ? "paused" : "playing";
            asked++;
            show();
            send(stop ? "pause" : "play", 0);
        });

        GlassButton stop = new GlassButton(c, "Parar na TV");
        stop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY + 1);
        stop.setPadding(Theme.dp(24), Theme.dp(16), Theme.dp(24), Theme.dp(16));
        stop.setOnClickListener(x -> {
            send("stop", 0);
            CastNotice.stop();
            CastNow.clear();
            host.closePopup();
        });
        bottom.addView(stop, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.topMargin = Theme.dp(4);
        ctl.addView(bottom, bl);
        full.addView(ctl, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(full, new FrameLayout.LayoutParams(-1, -1));
        first = pause;

        if (m != null) {
            name(m.title);
            live = Db.LIVE.equals(m.dbKind) || m.skey != null && m.skey.startsWith("x:live:");
        } else if (CastNow.state() != null) {
            apply(CastNow.state());
        }
        show();
    }

    /** Arrastar para baixo (fora dos controles) minimiza, como no iPhone. */
    private void swipeDown() {
        final float[] y = {0};
        full.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) y[0] = e.getY();
            else if (e.getActionMasked() == MotionEvent.ACTION_UP && e.getY() - y[0] > Theme.dp(90)) host.closePopup();
            return true;
        });
    }

    private void name(String s) {
        if (!s.contentEquals(title.getText())) Theme.fitTitle(title, s, 40, 800, 1);
    }

    /** Imagem do título e o acesso à página dele. from = o que este celular mandou, se foi ele. */
    private void look(String k, String called, Media from) {
        page = null;
        link.setVisibility(View.GONE);
        final FrameLayout mine = full;
        Bg.net(() -> {
            Media it = k.isEmpty() ? null : Db.get(c).titleOf(k, called);
            if (it != null && it.kind != Media.CHANNEL) {
                if (it.kind == Media.MOVIE) {
                    try {
                        Sync.vodInfo(c, it);
                    } catch (Exception ignored) {
                        // sem a ficha: fica a capa
                    }
                } else {
                    Sync.applyManualArt(c, it);
                }
            }
            final Media found = it;
            Bg.ui(() -> {
                if (full != mine || !key.equals(k)) return;
                page = found == null || found.kind == Media.CHANNEL ? null : found;
                boolean channel = k.startsWith("x:live:");
                logo.setImageDrawable(null);
                if (!channel) {
                    String wide = found != null ? found.backdrop : null, cover = found != null && found.poster != null ? found.poster : from == null ? null : from.poster;
                    art.setImageDrawable(null);
                    art.setAlpha(1f);
                    Images.wide(art, wide, cover);
                    if (CastClient.lastPoster == null) CastClient.lastPoster = cover;
                } else {
                    art.setImageDrawable(null);
                    String l = found != null ? found.poster : from == null ? null : from.poster;
                    if (l != null && !l.isEmpty()) Images.load(logo, l, Theme.dp(230), Theme.dp(150));
                }
                if (page != null) {
                    link.setText(page.kind == Media.SERIES ? "Ver série" : "Ver filme");
                    link.setVisibility(View.VISIBLE);
                }
                show();
            });
        });
    }

    private void openPage() {
        final Media p = page;
        if (p == null) return;
        host.closePopup();
        if (p.kind == Media.SERIES) host.openSeries(p);
        else host.openMovie(p);
    }

    private double at() {
        double p = pos + ("playing".equals(state) ? (SystemClock.elapsedRealtime() - posAt) / 1000.0 : 0);
        return dur > 0 ? Math.min(dur, p) : p;
    }

    private void seek(double to) {
        pos = to;
        posAt = SystemClock.elapsedRealtime();
        asked++;
        show();
        send("seek", to);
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

    /** Volume da TV, em degraus dela: um pedido por vez, sempre com o valor mais novo. */
    private void volume(float x) {
        int v = Math.round(x * volMax);
        volText.setText(String.valueOf(v));
        volUntil = SystemClock.elapsedRealtime() + 2000;
        if (v == volWanted) return;
        boolean waiting = volWanted >= 0;
        volWanted = v;
        if (!waiting) pushVolume();
    }

    private void pushVolume() {
        final CastClient.Tv tv = CastClient.current;
        final int v = volWanted, max = volMax;
        if (tv == null) return;
        Bg.net(() -> {
            try {
                CastClient.control(tv, "volume", v / (double) max);
            } catch (Exception ignored) {
                // a próxima consulta mostra o volume de verdade
            }
            Bg.ui(() -> {
                if (volWanted != v) pushVolume();
                else volWanted = -1;
            });
        });
    }

    private void poll() {
        if (polling || !shown || full == null || m != null) return;
        final CastClient.Tv tv = CastClient.current;
        if (tv == null) return;
        polling = true;
        final int n = asked;
        Bg.net(() -> {
            JSONObject s = null;
            try {
                s = CastClient.call(tv, "/state", null);
            } catch (Exception ignored) {
                // TV fora do ar: tenta de novo
            }
            final JSONObject fs = s;
            Bg.ui(() -> {
                polling = false;
                if (!shown || full == null || tv != CastClient.current) return;
                if (fs == null || !fs.has("state")) {
                    misses++;
                    show();
                } else if (n == asked) { // resposta de antes de um comando não vale mais
                    misses = 0;
                    if (CastNow.put(c, tv, fs)) apply(fs);
                }
                root.postDelayed(this::poll, POLL);
            });
        });
    }

    private void apply(JSONObject s) {
        long t = SystemClock.elapsedRealtime();
        if (!CastNotice.active(s)) {
            if (activeAt == 0) activeAt = t;
            // Contagem do próximo episódio: o player segue aberto na TV e o controle fica.
            if (!s.optBoolean("open") && t - activeAt > (everActive ? IDLE_MS : FIRST_IDLE_MS)) {
                CastNotice.stop();
                CastNow.clear();
                host.hint("A TV parou de tocar.");
                shown = false;
                host.closePopup();
                return;
            }
            if ("playing".equals(state)) {
                pos = at();
                posAt = t;
            }
            state = "buffering";
            show();
            return;
        }
        activeAt = t;
        everActive = true;
        // Ligou numa TV que já estava tocando: o cartão da tela bloqueada aparece também.
        CastNotice.start(c, null);
        state = s.optString("state");
        pos = s.optDouble("position", 0);
        dur = s.optDouble("duration", 0);
        scrub.step(dur > 0 ? (float) (10 / dur) : 0);
        posAt = t;
        String k = CastNow.keyOf(s), called = s.optString("title", "");
        live = "live".equals(s.optString("kind"));
        if (!called.isEmpty()) name(called);
        java.util.regex.Matcher e = java.util.regex.Pattern.compile("^T(\\d+) · E(\\d+)").matcher(s.optString("subtitle", ""));
        episode = live ? "Ao vivo" : e.find() ? "T" + e.group(1) + "E" + e.group(2) : "";
        if (!k.equals(key)) {
            key = k;
            look(k, called, null);
        }
        if (s.has("volume") && volWanted < 0 && t >= volUntil && !vol.held()) {
            volMax = Math.max(1, s.optInt("volumeMax", 15));
            float v = (float) s.optDouble("volume", 0);
            vol.set(v);
            volText.setText(String.valueOf(Math.round(v * volMax)));
        }
        show();
    }

    private void show() {
        if (full == null) return;
        boolean playing = !"paused".equals(state);
        pause.set(playing ? CastButton.PAUSE : CastButton.PLAY);
        String n = m != null ? "Abrindo na TV…" : misses > 1 ? "Reconectando à TV…" : "buffering".equals(state) ? "Carregando na TV…" : "";
        String s = episode.isEmpty() || n.isEmpty() ? episode + n : episode + "  ·  " + n;
        if (page != null && !s.isEmpty()) s += "  ·  ";
        if (!s.contentEquals(sub.getText())) sub.setText(s);
        int v = live ? View.GONE : View.VISIBLE;
        back.setVisibility(v);
        fwd.setVisibility(v);
        scrub.setVisibility(v);
        times.setVisibility(v);
        scrub.setEnabled(dur > 0);
        if (!scrub.held()) {
            double p = at();
            scrub.set(dur > 0 ? (float) (p / dur) : 0);
            clocks(p);
        }
    }

    private void clocks(double p) {
        time.setText(Theme.evenDigits(clock(p)));
        left.setText(dur > 0 ? Theme.evenDigits("−" + clock(dur - p)) : "");
    }

    /** A barra anda sozinha entre as consultas. */
    private void tick() {
        root.removeCallbacks(tick);
        if (!shown || full == null) return;
        show();
        root.postDelayed(tick, 500);
    }

    private final Runnable tick = this::tick;

    private static String clock(double sec) {
        long s = (long) Math.max(0, sec), h = s / 3600, mi = (s % 3600) / 60, se = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, se)
                : String.format(java.util.Locale.US, "%d:%02d", mi, se);
    }

    // ---------- peças ----------

    private View icon(String svg, int color) {
        View v = new View(c);
        android.graphics.drawable.Drawable d = Icons.get(svg);
        d.setTint(color);
        v.setBackground(d);
        return v;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams top(int dp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Theme.dp(dp);
        return l;
    }

    private static LinearLayout.LayoutParams side(int dp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.leftMargin = Theme.dp(dp);
        return l;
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

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return first != null ? first : root; }
    @Override public boolean onBack() { return false; }

    @Override
    public void onShow() {
        if (shown) return;
        shown = true;
        if (full != null) {
            activeAt = SystemClock.elapsedRealtime();
            if (m != null) play(CastClient.current);
            else poll();
            tick();
        } else {
            search();
        }
    }

    @Override
    public void onHide() {
        shown = false;
        stopSearch();
        root.removeCallbacks(askAll);
        root.removeCallbacks(tick);
    }
}
