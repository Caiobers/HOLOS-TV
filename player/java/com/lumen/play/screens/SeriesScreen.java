package com.lumen.play.screens;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Actions;
import com.lumen.play.design.Art;
import com.lumen.play.design.Cards;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Página de uma série: arte e sinopse à esquerda, temporadas em pílulas e episódios com miniatura 16:9. */
public final class SeriesScreen implements Screen {
    private final Context c;
    private final Host host;
    private final Media series;
    private final FrameLayout root;
    private final ImageView backdrop;
    private final TextView title, meta, plot, status;
    private final LinearLayout seasons;
    private final ListView list;
    private final EpAdapter adapter = new EpAdapter();
    private final Map<String, List<Media>> bySeason = new LinkedHashMap<>();
    private final Map<String, Long> progress = new java.util.HashMap<>();
    private GlassButton firstSeason;
    private final Actions actions;
    private final List<Media> allEps = new ArrayList<>();
    private final java.util.Set<String> seen = new java.util.HashSet<>();

    public SeriesScreen(Context ctx, Host host, Media s) {
        this.c = ctx;
        this.host = host;
        this.series = s;
        root = new FrameLayout(c);
        root.setBackgroundColor(Theme.BG);

        backdrop = new ImageView(c);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(0.45f);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0xF20A0A0C, 0xB30A0A0C, 0xE60A0A0C}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(Theme.dp(Theme.EDGE), Theme.dp(48), Theme.dp(Theme.EDGE - 20), Theme.dp(28));
        body.setClipChildren(false);
        body.setClipToPadding(false);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        left.setClipToPadding(false);
        FrameLayout poster = new FrameLayout(c);
        poster.setBackground(new Art(Art.POSTER, s.seed, s.title));
        poster.setClipToOutline(true);
        poster.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Theme.dp(Theme.R_POSTER));
            }
        });
        ImageView pi = new ImageView(c);
        pi.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.addView(pi, new FrameLayout.LayoutParams(-1, -1));
        Images.load(pi, s.poster, Theme.dp(150), Theme.dp(225));
        left.addView(poster, new LinearLayout.LayoutParams(Theme.dp(150), Theme.dp(225)));
        title = Theme.text(c, s.title, Theme.T_LARGE - 4, Theme.TEXT, Theme.BOLD);
        title.setSingleLine(false);
        title.setMaxLines(2);
        left.addView(title, lp(-1, 20));
        meta = Theme.text(c, "", Theme.T_CAPTION + 1, Theme.TEXT2, Theme.MED);
        meta.setSingleLine(false);
        left.addView(meta, lp(-1, 8));
        actions = new Actions(c, true);
        left.addView(actions, lp(-2, 16));
        actions.play.setOnClickListener(v -> {
            Media e = nextEpisode();
            if (e != null) playEpisode(e);
        });
        actions.bind(s.skey, Db.SERIES, host::hint);
        plot = Theme.text(c, "", Theme.T_CAPTION + 1, Theme.TEXT2, Theme.REG);
        plot.setSingleLine(false);
        plot.setMaxLines(7);
        plot.setEllipsize(TextUtils.TruncateAt.END);
        plot.setLineSpacing(Theme.dp(2), 1f);
        left.addView(plot, lp(-1, 12));
        // Largura que cabe Assistir/Continuar + Minha Lista + joinhas sem invadir a lista de episódios.
        body.addView(left, new LinearLayout.LayoutParams(Theme.dp(420), -1));

        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setClipChildren(false);
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.setPadding(Theme.dp(6), Theme.dp(8), Theme.dp(6), Theme.dp(8));
        seasons = new LinearLayout(c);
        seasons.setOrientation(LinearLayout.HORIZONTAL);
        seasons.setClipChildren(false);
        hs.addView(seasons);
        right.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        status = Theme.text(c, "Carregando episódios…", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        right.addView(status, lp(-2, 16));
        list = new ListView(c);
        list.setDivider(null);
        list.setDividerHeight(Theme.dp(6));
        list.setVerticalScrollBarEnabled(false);
        list.setSelector(Theme.listSelector(14));
        list.setCacheColorHint(0);
        list.setPadding(Theme.dp(6), Theme.dp(6), Theme.dp(6), Theme.dp(40));
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        right.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, -1, 1f);
        rl.leftMargin = Theme.dp(44);
        body.addView(right, rl);

        list.setOnItemClickListener((p, v, pos, id) -> playEpisode(adapter.get(pos)));
        // Segurar OK num episódio: marcar como assistido (ele ou a temporada inteira).
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            episodeMenu(adapter.get(pos));
            return true;
        });

        load();
    }

    /** O último episódio começado e não terminado; senão o seguinte ao último visto; senão o primeiro. */
    private Media nextEpisode() {
        if (allEps.isEmpty()) return null;
        int last = -1;
        for (int i = 0; i < allEps.size(); i++) {
            String k = allEps.get(i).skey;
            if (progress.containsKey(k) || seen.contains(k)) last = i;
        }
        if (last < 0) return allEps.get(0);
        Media e = allEps.get(last);
        if (!seen.contains(e.skey)) return e;
        return last + 1 < allEps.size() ? allEps.get(last + 1) : e;
    }

    private void episodeMenu(Media e) {
        boolean on = seen.contains(e.skey);
        List<String> season = new ArrayList<>();
        List<Media> sl = bySeason.get(e.year);
        if (sl != null) for (Media x : sl) season.add(x.skey);
        boolean allSeen = seen.containsAll(season);
        host.openPopup(new OptionsScreen(c, host, "E" + e.number + "  ·  " + e.title, "Temporada " + e.year,
                new String[] {on ? "Marcar como não assistido" : "Marcar como assistido",
                        allSeen ? "Desmarcar a temporada " + e.year : "Marcar a temporada " + e.year + " como assistida"},
                new Runnable[] {
                    () -> markSeen(java.util.Collections.singletonList(e.skey), !on),
                    () -> markSeen(season, !allSeen)
                }));
    }

    private void markSeen(List<String> keys, boolean on) {
        Bg.run(() -> {
            Db.get(c).setSeen(keys, on);
            Bg.ui(() -> {
                if (on) seen.addAll(keys);
                else {
                    seen.removeAll(keys);
                    for (String k : keys) progress.remove(k);
                }
                adapter.notifyDataSetChanged();
                updatePlayLabel();
                host.hint(on ? "Marcado como assistido" : "Desmarcado");
                host.refreshAll();
            });
        });
    }

    private void updatePlayLabel() {
        Media e = nextEpisode();
        if (e == null) return;
        boolean started = progress.containsKey(e.skey) && !seen.contains(e.skey);
        actions.setPlayLabel((started ? "Continuar " : "Assistir ") + (e.subtitle == null ? "" : e.subtitle.replace(" · ", "")));
    }

    private void playEpisode(Media e) {
        Media play = new Media(Media.EPISODE, e.id, series.title);
        play.skey = e.skey;
        play.dbKind = Db.EPISODE;
        play.url = e.url;
        play.subtitle = e.subtitle + "  " + e.title;
        play.poster = e.poster != null ? e.poster : series.poster;
        play.parent = series.sid; // o player busca o próximo episódio desta série
        host.playVod(play);
    }

    private static LinearLayout.LayoutParams lp(int w, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    private void load() {
        Bg.net(() -> {
            List<Media> eps;
            String err = null;
            try {
                eps = Sync.seriesInfo(c, series);
            } catch (Exception e) {
                eps = new ArrayList<>();
                err = "Não foi possível carregar os episódios.";
            }
            Db db = Db.get(c);
            Map<String, Long> prog = new java.util.HashMap<>();
            List<String> keys = new ArrayList<>();
            for (Media e : eps) {
                keys.add(e.skey);
                long p = db.resumePos(e.skey);
                if (p > 0) prog.put(e.skey, p);
            }
            final java.util.Set<String> fs = db.seenOf(keys);
            for (Media e : eps) if (e.durationMin <= 0) e.durationMin = com.lumen.play.util.EpDur.get(c, e.skey);
            final boolean inList = series.skey != null && db.isFav(series.skey);
            final List<Media> fe = eps;
            final String ferr = err;
            Bg.ui(() -> {
                progress.putAll(prog);
                seen.addAll(fs);
                StringBuilder m = new StringBuilder();
                if (series.year != null) m.append(series.year);
                if (series.genre != null) m.append(m.length() > 0 ? "  ·  " : "").append(series.genre);
                if (series.rating != null) m.append(m.length() > 0 ? "  ·  " : "").append("★ ").append(series.rating);
                meta.setText(m);
                plot.setText(series.synopsis == null ? "" : series.synopsis);
                if (series.backdrop != null) Images.load(backdrop, series.backdrop, Theme.dp(480), Theme.dp(270));
                for (Media e : fe) {
                    List<Media> l = bySeason.get(e.year);
                    if (l == null) bySeason.put(e.year, l = new ArrayList<>());
                    l.add(e);
                }
                if (fe.isEmpty()) {
                    status.setText(ferr != null ? ferr : "Esta série ainda não tem episódios.");
                    return;
                }
                status.setVisibility(View.GONE);
                for (String season : bySeason.keySet()) {
                    GlassButton b = new GlassButton(c, "Temporada " + season);
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
                    if (seasons.getChildCount() > 0) l.leftMargin = Theme.dp(10);
                    seasons.addView(b, l);
                    b.setOnFocusChangeListener((v, f) -> { if (f) adapter.set(bySeason.get(season)); });
                    b.setOnClickListener(v -> list.requestFocus());
                    if (firstSeason == null) firstSeason = b;
                }
                allEps.clear();
                allEps.addAll(fe);
                updatePlayLabel();
                adapter.set(bySeason.values().iterator().next());
                actions.play.requestFocus();
                if (inList) measureDurations(fe);
            });
        });
    }

    private final class EpAdapter extends BaseAdapter {
        private List<Media> items = new ArrayList<>();

        void set(List<Media> l) {
            if (l == null || l == items) return;
            items = l;
            notifyDataSetChanged();
            list.setSelection(0);
        }

        Media get(int p) { return items.get(p); }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int p) { return items.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            if (v == null) {
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Theme.dp(10), Theme.dp(10), Theme.dp(16), Theme.dp(10));
                FrameLayout thumb = new FrameLayout(c);
                thumb.setClipToOutline(true);
                thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View vv, android.graphics.Outline o) {
                        o.setRoundRect(0, 0, vv.getWidth(), vv.getHeight(), Theme.dp(10));
                    }
                });
                ImageView img = new ImageView(c);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.addView(img, new FrameLayout.LayoutParams(-1, -1));
                View bar = Cards.progress(c, 0, 3);
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-1, Theme.dp(3), Gravity.BOTTOM);
                bl.setMargins(Theme.dp(8), 0, Theme.dp(8), Theme.dp(6));
                thumb.addView(bar, bl);
                row.addView(thumb, new LinearLayout.LayoutParams(Theme.dp(136), Theme.dp(76)));
                LinearLayout txt = new LinearLayout(c);
                txt.setOrientation(LinearLayout.VERTICAL);
                TextView t = Theme.text(c, "", Theme.T_BODY + 1, Theme.TEXT, Theme.SEMI);
                TextView d = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.REG);
                d.setSingleLine(false);
                d.setMaxLines(2);
                txt.addView(t);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
                dl.topMargin = Theme.dp(5);
                txt.addView(d, dl);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
                tl.leftMargin = Theme.dp(16);
                row.addView(txt, tl);
                row.setTag(new View[] {thumb, img, bar, t, d});
                v = row;
            }
            View[] h = (View[]) v.getTag();
            Media e = items.get(pos);
            h[0].setBackground(new Art(Art.STILL, e.seed, null));
            Images.load((ImageView) h[1], e.poster != null ? e.poster : series.backdrop, Theme.dp(136), Theme.dp(76));
            Long p = progress.get(e.skey);
            long dur = e.durationMin * 60_000L;
            boolean watched = seen.contains(e.skey);
            h[2].setVisibility(!watched && p != null && dur > 0 ? View.VISIBLE : View.GONE);
            if (p != null && dur > 0) ((Cards.Bar) h[2]).set(p / (float) dur);
            ((TextView) h[3]).setText((watched ? "✓  " : "") + "E" + e.number + "  ·  " + e.title);
            ((TextView) h[3]).setAlpha(watched ? 0.7f : 1f);
            String desc = (e.durationMin > 0 ? Cards.duration(e.durationMin) : "")
                    + (e.synopsis != null ? (e.durationMin > 0 ? "  ·  " : "") + e.synopsis : "");
            ((TextView) h[4]).setText(desc);
            return v;
        }
    }

    @Override public View view() { return root; }

    @Override public View defaultFocus() { return actions.play; }

    @Override
    public boolean onBack() {
        if (list.hasFocus() && firstSeason != null && bySeason.size() > 1) {
            firstSeason.requestFocus();
            return true;
        }
        return false;
    }

    /** Voltando do player: atualiza progresso e "já assistido" dos episódios (sem baixar de novo). */
    @Override
    public void onShow() {
        if (allEps.isEmpty()) return;
        final List<String> keys = new ArrayList<>();
        for (Media e : allEps) keys.add(e.skey);
        Bg.run(() -> {
            Db db = Db.get(c);
            final Map<String, Long> prog = new java.util.HashMap<>();
            for (String k : keys) {
                long p = db.resumePos(k);
                if (p > 0) prog.put(k, p);
            }
            final java.util.Set<String> fs = db.seenOf(keys);
            Bg.ui(() -> {
                progress.clear();
                progress.putAll(prog);
                seen.clear();
                seen.addAll(fs);
                adapter.notifyDataSetChanged();
                updatePlayLabel();
            });
        });
    }

    @Override public void onHide() { measuring = false; }

    /** Página aberta e série na Minha Lista: mede, um por vez, a duração dos episódios sem ela. */
    private volatile boolean measuring;

    private void measureDurations(List<Media> eps) {
        measuring = true;
        final String ua = com.lumen.play.data.Store.ua(c);
        new Thread(() -> {
            for (Media e : eps) {
                if (!measuring) return;
                if (e.durationMin > 0 || e.url == null) continue;
                while (com.lumen.play.util.EpDur.paused && measuring) {
                    try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
                }
                if (!measuring) return;
                int m = com.lumen.play.util.EpDur.measure(c, e.skey, e.url, ua);
                if (m > 0) Bg.ui(() -> {
                    e.durationMin = m;
                    adapter.notifyDataSetChanged();
                });
            }
        }, "ep-dur").start();
    }
}
