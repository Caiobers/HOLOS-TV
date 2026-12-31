package com.lumen.play.screens;

import android.content.Context;
import android.text.TextUtils;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.GridView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Sync;
import com.lumen.play.design.Actions;
import com.lumen.play.design.Art;
import com.lumen.play.design.Cards;
import com.lumen.play.design.FocusCard;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Página de uma série como no iPad: arte larga no alto, pôster + SÉRIE/título/sinopse/ações, temporadas em
 * um menu na pílula e episódios em 2 colunas (miniatura 16:9 + "1. Título" + sinopse). Descer para os
 * episódios recolhe o topo; subir até as ações o mostra de novo.
 */
public final class SeriesScreen implements Screen {
    private static final int HEADER_H = 318, SEASONS_H = 66, COLLAPSED_TOP = 22, GRID_PAD = 10, THUMB_W = 149, THUMB_H = 84;
    private final Context c;
    private final Host host;
    /** A versão aberta; as outras ficam em versions. */
    private Media series;
    private List<Media> versions = java.util.Collections.emptyList();
    /** Onde a pessoa parou em outra versão (Db.stoppedElsewhere) ou null. */
    private String[] stop;
    private final FrameLayout root, heroBg;
    private final LinearLayout pane, top;
    private final ImageView backdrop;
    private final TextView title, meta, plot, status;
    private final LinearLayout seasons;
    /** Pílula com a temporada atual (OK abre o menu) e, ao lado, "10 episódios · 8h 2 min". */
    private final GlassButton pill;
    private final TextView summary;
    private final GridView list;
    private final EpAdapter adapter = new EpAdapter();
    private final Map<String, List<Media>> bySeason = new LinkedHashMap<>();
    private final Map<String, Long> progress = new java.util.HashMap<>();
    private String curSeason;
    private final Actions actions;
    private final List<Media> allEps = new ArrayList<>();
    private final java.util.Set<String> seen = new java.util.HashSet<>();
    /** Episódios que surgiram depois que a pessoa passou a acompanhar a série e ela ainda não viu. */
    private final java.util.Set<String> fresh = new java.util.HashSet<>();
    private FocusCard activeCard;
    private boolean collapsed;

    public SeriesScreen(Context ctx, Host host, Media s) {
        this.c = ctx;
        this.host = host;
        this.series = s;
        root = new FrameLayout(c);
        root.setBackgroundColor(Theme.BG);
        root.setClipChildren(false);

        // Arte larga no alto, apagando para o fundo (como o DetailHero do iPad).
        heroBg = new FrameLayout(c);
        backdrop = new ImageView(c);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(0.95f);
        heroBg.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View side = new View(c);
        side.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0xCC0A0A0C, 0x660A0A0C, 0x0D0A0A0C, 0x000A0A0C}));
        heroBg.addView(side, new FrameLayout.LayoutParams(-1, -1));
        View down = new View(c);
        down.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x1A0A0A0C, 0x260A0A0C, 0xA60A0A0C, 0xFF0A0A0C}));
        heroBg.addView(down, new FrameLayout.LayoutParams(-1, -1));
        root.addView(heroBg, new FrameLayout.LayoutParams(-1, Theme.dp(HEADER_H + 40)));

        pane = new LinearLayout(c);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setClipChildren(false);
        pane.setClipToPadding(false);
        pane.setPadding(Theme.dp(Theme.EDGE), 0, Theme.dp(Theme.EDGE), 0);
        root.addView(pane, new FrameLayout.LayoutParams(-1, -2));

        top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.BOTTOM);
        top.setClipChildren(false);
        top.setClipToPadding(false);
        pane.addView(top, new LinearLayout.LayoutParams(-1, Theme.dp(HEADER_H)));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        info.setClipToPadding(false);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -2, 1f);
        top.addView(info, il);
        info.addView(Theme.eyebrow(c, "Série"));
        title = Theme.text(c, s.title, Theme.T_HERO - 4, Theme.TEXT, Theme.HEAVY);
        Theme.fitTitle(title, s.title, Theme.T_HERO - 4, 830, 1); // o topo tem altura fixa: sempre uma linha
        info.addView(title, lp(-1, 6));
        meta = Theme.text(c, "", Theme.T_BODY - 1, Theme.TEXT2, Theme.MED);
        info.addView(meta, lp(-1, 6));
        plot = Theme.text(c, "Carregando…", Theme.T_BODY - 1, Theme.TEXT2, Theme.REG);
        plot.setSingleLine(false);
        plot.setMaxLines(3);
        plot.setEllipsize(TextUtils.TruncateAt.END);
        plot.setLineSpacing(Theme.dp(2), 1f);
        info.addView(plot, lp(Theme.dp(600), 10));
        actions = new Actions(c, true);
        actions.play.setId(View.generateViewId());
        info.addView(actions, lp(-2, 16));
        actions.play.setOnClickListener(v -> {
            if (actions.remote()) {
                CastScreen.control(c, host);
                return;
            }
            Media e = nextEpisode();
            if (e != null) playEpisode(e);
        });
        if (com.lumen.play.util.Device.isMobile(c)) {
            actions.onTv(() -> {
                for (Media e : allEps) if (com.lumen.play.util.CastNow.is(e.skey)) return true;
                return false;
            });
            // Celular: transmite o próximo episódio para a TV (como o botão do iPad).
            GlassButton cast = actions.extra(com.lumen.play.design.Icons.CAST, "Transmitir para a TV");
            cast.setOnClickListener(v -> {
                Media e = nextEpisode();
                if (e == null) return;
                Long p = progress.get(e.skey);
                host.openPopup(new CastScreen(c, host, episodeMedia(e), seen.contains(e.skey) || p == null ? 0 : p));
            });
        }

        seasons = new LinearLayout(c);
        seasons.setOrientation(LinearLayout.HORIZONTAL);
        seasons.setGravity(Gravity.CENTER_VERTICAL);
        seasons.setClipChildren(false);
        seasons.setClipToPadding(false);
        seasons.setPadding(0, Theme.dp(9), 0, Theme.dp(9));
        pill = new GlassButton(c, "Temporada").iconEnd(com.lumen.play.design.Icons.DOWN, 20);
        pill.setId(View.generateViewId());
        pill.setNextFocusUpId(actions.play.getId());
        pill.setNextFocusRightId(pill.getId()); // → fica na pílula (não pula para a grade)
        pill.setOnClickListener(v -> seasonMenu());
        seasons.addView(pill);
        summary = Theme.text(c, "", Theme.T_BODY - 1, Theme.TEXT2, Theme.MED);
        LinearLayout.LayoutParams suml = new LinearLayout.LayoutParams(-2, -2);
        suml.leftMargin = Theme.dp(18);
        seasons.addView(summary, suml);
        seasons.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Theme.dp(12);
        pane.addView(seasons, hl);
        status = Theme.text(c, "Carregando episódios…", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        pane.addView(status, lp(-2, 4));

        list = new GridView(c);
        list.setId(View.generateViewId());
        list.setNumColumns(2);
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        list.setHorizontalSpacing(Theme.dp(16));
        list.setVerticalSpacing(Theme.dp(14));
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setDrawSelectorOnTop(false);
        list.setVerticalScrollBarEnabled(false);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(Theme.dp(GRID_PAD), Theme.dp(8), Theme.dp(GRID_PAD), Theme.dp(40));
        list.setCacheColorHint(0);
        list.setAdapter(adapter);
        // A grade ocupa a tela toda abaixo das temporadas quando o topo recolhe.
        int screenH = Math.round(c.getResources().getDisplayMetrics().heightPixels);
        int gridH = Math.max(Theme.dp(200), screenH - Theme.dp(COLLAPSED_TOP + SEASONS_H));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, gridH);
        gl.leftMargin = gl.rightMargin = -Theme.dp(GRID_PAD);
        pane.addView(list, gl);

        list.setOnItemClickListener((p, v, pos, id) -> playEpisode(adapter.get(pos)));
        // Segurar OK num episódio: marcar como assistido (ele ou a temporada inteira).
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            episodeMenu(adapter.get(pos));
            return true;
        });
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { activate(v); }

            @Override
            public void onNothingSelected(AdapterView<?> p) { activate(null); }
        });
        list.setOnFocusChangeListener((v, f) -> activate(f ? list.getSelectedView() : null));
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView v, int st) {
                // Toque: arrastar os episódios recolhe o topo (no controle remoto quem faz isso é o foco).
                if (st == SCROLL_STATE_TOUCH_SCROLL && v.isInTouchMode()) setCollapsed(true);
            }

            @Override
            public void onScroll(android.widget.AbsListView v, int first, int count, int total) {
                if (list.hasFocus()) list.post(() -> activate(list.getSelectedView()));
            }
        });
        list.setOnKeyListener((v, code, e) -> {
            // ↑ na 1ª fileira: volta para a pílula da temporada (ou para Assistir, numa série de temporada única).
            if (code != KeyEvent.KEYCODE_DPAD_UP || e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (list.getSelectedItemPosition() >= list.getNumColumns()) return false;
            (pill.isFocusable() ? pill : actions.play).requestFocus();
            return true;
        });

        // Toque nas temporadas com o topo recolhido: mostra o topo de novo.
        heroBg.setOnClickListener(v -> setCollapsed(false));
        final android.view.ViewTreeObserver.OnGlobalFocusChangeListener focusWatch = (o, n) -> {
            if (n == null || !isInside(n)) return;
            setCollapsed(isInside(n, seasons) || isInside(n, list));
        };
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnGlobalFocusChangeListener(focusWatch); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnGlobalFocusChangeListener(focusWatch); }
        });

        VersionPill.open(c, s, s.goSeason == null, (v, all) -> {
            versions = all;
            show(v);
        });
    }

    /** Liga a página a uma versão da série (a primeira vez e a cada troca no menu): os episódios são outros. */
    private void show(Media v) {
        if (v != series) v.goSeason = null;
        series = v;
        if (versions.size() > 1)
            actions.version(v.version, x -> VersionPill.menu(c, host, actions.version, root, versions, series, this::show));
        actions.bind(v.skey, Db.SERIES, host::hint);
        if (!allEps.isEmpty()) {
            com.lumen.play.util.EpDur.unfocus();
            bySeason.clear();
            allEps.clear();
            progress.clear();
            seen.clear();
            fresh.clear();
            curSeason = null;
            stop = null;
            adapter.set(new ArrayList<>());
            seasons.setVisibility(View.INVISIBLE);
            actions.setPlayLabel("Assistir");
        }
        status.setText("Carregando episódios…");
        status.setVisibility(View.VISIBLE);
        load();
    }

    private boolean isInside(View v) { return isInside(v, root); }

    private static boolean isInside(View v, View parent) {
        for (android.view.ViewParent p = v.getParent(); v != null; ) {
            if (v == parent) return true;
            if (!(p instanceof View)) return false;
            v = (View) p;
            p = v.getParent();
        }
        return false;
    }

    /** Recolhe o topo (episódios em tela cheia) ou o mostra de novo, com a arte acompanhando. */
    private void setCollapsed(boolean on) {
        if (on == collapsed) return;
        collapsed = on;
        float y = on ? collapsedY() : 0f;
        pane.animate().translationY(y).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
        top.animate().alpha(on ? 0f : 1f).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        heroBg.animate().withLayer().translationY(y * 0.6f).alpha(on ? 0.35f : 1f).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
    }

    private void activate(View cell) {
        FocusCard next = cell == null ? null : (FocusCard) ((View[]) cell.getTag())[5];
        if (next == activeCard) return;
        if (activeCard != null) activeCard.setActive(false);
        activeCard = next;
        if (next != null && list.hasFocus()) next.setActive(true);
    }

    private void showSeason(String season) {
        if (season == null || season.equals(curSeason)) return;
        curSeason = season;
        pill.setText("Temporada " + season);
        summary.setText(summary(bySeason.get(season)));
        adapter.set(bySeason.get(season));
    }

    /** "10 episódios · 8h 2 min". Sem o tempo de todos, só a quantidade: uma soma parcial enganaria. */
    static String summary(List<Media> eps) {
        String n = eps.size() + (eps.size() == 1 ? " episódio" : " episódios");
        int min = 0;
        for (Media e : eps) {
            if (e.durationMin <= 0) return n;
            min += e.durationMin;
        }
        return n + "  ·  " + Cards.duration(min);
    }

    private void seasonMenu() {
        List<SeasonMenu.Row> rows = new ArrayList<>();
        for (Map.Entry<String, List<Media>> s : bySeason.entrySet()) {
            SeasonMenu.Row r = new SeasonMenu.Row();
            r.season = s.getKey();
            r.sub = summary(s.getValue());
            int n = 0;
            for (Media e : s.getValue()) if (seen.contains(e.skey)) n++;
            r.all = n == s.getValue().size();
            r.seen = n == 0 ? null : r.all ? "Assistida" : n + " de " + s.getValue().size();
            rows.add(r);
        }
        // Onde a pílula vai estar quando o topo terminar de recolher.
        int[] at = new int[2], base = new int[2];
        pill.getLocationInWindow(at);
        root.getLocationInWindow(base);
        int y = at[1] - base[1] - Math.round(pane.getTranslationY()) + (collapsed ? collapsedY() : 0);
        host.openPopup(new SeasonMenu(c, host, rows, curSeason, Theme.dp(Theme.EDGE), y, y + pill.getHeight(), s -> {
            showSeason(s);
            if (!list.isInTouchMode()) list.requestFocus();
        }));
    }

    private static int collapsedY() { return -Theme.dp(HEADER_H + 12 - COLLAPSED_TOP); }

    /** O último episódio começado e não terminado; senão o seguinte ao último visto; senão o primeiro. */
    private Media nextEpisode() {
        if (allEps.isEmpty()) return null;
        // Parou em outra versão: o mesmo episódio aqui, ou o seguinte se aquele terminou.
        if (stop != null) for (int i = 0; i < allEps.size(); i++) {
            Media e = allEps.get(i);
            if (stop[0].equals(e.year) && stop[1].equals(String.valueOf(e.number))) return "1".equals(stop[2]) && i + 1 < allEps.size() ? allEps.get(i + 1) : e;
        }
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
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add(on ? "Marcar como não assistido" : "Marcar como assistido");
        acts.add(() -> markSeen(java.util.Collections.singletonList(e.skey), !on));
        labels.add(allSeen ? "Desmarcar a temporada " + e.year : "Marcar a temporada " + e.year + " como assistida");
        acts.add(() -> markSeen(season, !allSeen));
        if (com.lumen.play.util.Device.isMobile(c)) {
            // Celular: transmitir e baixar, como no iPad.
            labels.add("Transmitir para a TV");
            acts.add(() -> {
                Long p = progress.get(e.skey);
                host.openPopup(new CastScreen(c, host, episodeMedia(e), seen.contains(e.skey) || p == null ? 0 : p));
            });
            com.lumen.play.util.Downloads.Info di = com.lumen.play.util.Downloads.info(c, e.skey);
            labels.add(di == null || di.status == com.lumen.play.util.Downloads.FAILED ? "Baixar episódio"
                    : di.status == com.lumen.play.util.Downloads.DONE ? "Apagar download" : "Cancelar download");
            acts.add(() -> DownloadUi.toggle(c, host, episodeMedia(e), adapter::notifyDataSetChanged));
            if (sl != null && sl.size() > 1) {
                labels.add("Baixar a temporada " + e.year);
                acts.add(() -> {
                    List<Media> all = new ArrayList<>();
                    for (Media x : sl) all.add(episodeMedia(x));
                    DownloadUi.season(c, host, all, adapter::notifyDataSetChanged);
                    startDlTick();
                });
            }
        }
        host.openPopup(new OptionsScreen(c, host, e.number + ". " + epTitle(e), "Temporada " + e.year,
                labels.toArray(new String[0]), acts.toArray(new Runnable[0])));
    }

    /** Celular: redesenha a grade a cada 2 s enquanto houver episódio baixando. */
    private final Runnable dlTick = new Runnable() {
        @Override
        public void run() {
            if (!root.isAttachedToWindow()) return;
            boolean busy = false;
            for (Media x : allEps) {
                com.lumen.play.util.Downloads.Info i = com.lumen.play.util.Downloads.info(c, x.skey);
                if (i != null && (i.status == com.lumen.play.util.Downloads.RUNNING || i.status == com.lumen.play.util.Downloads.QUEUED)) busy = true;
            }
            adapter.notifyDataSetChanged();
            if (busy) root.postDelayed(this, 2000);
        }
    };

    private void startDlTick() {
        root.removeCallbacks(dlTick);
        root.postDelayed(dlTick, 1500);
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
                host.refreshLists();
            });
        });
    }

    private void updatePlayLabel() {
        Media e = nextEpisode();
        if (e == null) return;
        boolean started = progress.containsKey(e.skey) && !seen.contains(e.skey);
        actions.setPlayLabel((started ? "Continuar " : "Assistir ") + (e.subtitle == null ? "" : e.subtitle.replace(" · ", "")));
    }

    /** O episódio como item tocável (título da série, "T1 · E2  Nome", próximo episódio pela série). */
    private Media episodeMedia(Media e) {
        Media play = new Media(Media.EPISODE, e.id, series.title);
        play.skey = e.skey;
        play.dbKind = Db.EPISODE;
        play.url = e.url;
        play.subtitle = e.subtitle + "  " + e.title;
        play.poster = e.poster != null ? e.poster : series.poster;
        play.parent = series.sid; // o player busca o próximo episódio desta série
        play.seriesTitle = series.title;
        return play;
    }

    private void playEpisode(Media e) {
        host.playVod(episodeMedia(e));
    }

    private static LinearLayout.LayoutParams lp(int w, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    private void load() {
        final Media series = this.series;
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
            final java.util.Set<String> fs = db.seenOf(keys), nw = freshKeys(series.sid);
            final String[] at = db.stoppedElsewhere(series.sid);
            com.lumen.play.util.EpDur.fill(c, eps);
            final boolean inList = series.skey != null && db.isFav(series.skey);
            final List<Media> fe = eps;
            final String ferr = err;
            Bg.ui(() -> {
                if (series != this.series) return; // já trocou de versão
                stop = at;
                progress.putAll(prog);
                seen.addAll(fs);
                fresh.addAll(nw);
                StringBuilder m = new StringBuilder();
                if (series.year != null) m.append(series.year);
                if (series.genre != null) m.append(m.length() > 0 ? "  ·  " : "").append(series.genre);
                if (series.rating != null) m.append(m.length() > 0 ? "  ·  " : "").append("★ ").append(series.rating);
                String only = VersionPill.only(versions);
                if (only != null) m.append(m.length() > 0 ? "  ·  " : "").append(only);
                meta.setText(m);
                plot.setText(series.synopsis == null || series.synopsis.isEmpty() ? "Sem sinopse." : series.synopsis);
                Images.wide(backdrop, series.backdrop, series.poster);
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
                // Temporada única: não há o que escolher, a pílula é só o nome.
                boolean many = bySeason.size() > 1;
                if (many) pill.iconEnd(com.lumen.play.design.Icons.DOWN, 20);
                else pill.setCompoundDrawablesRelative(null, null, null, null);
                pill.setFocusable(many);
                pill.setClickable(many);
                seasons.setVisibility(View.VISIBLE);
                for (View a : new View[] {actions.play, actions.list, actions.like, actions.dislike, actions.version})
                    if (a != null) a.setNextFocusDownId(bySeason.size() < 2 ? list.getId() : pill.getId());
                allEps.clear();
                allEps.addAll(fe);
                updatePlayLabel();
                Media next = nextEpisode();
                if (series.goSeason != null && bySeason.containsKey(series.goSeason)) showSeason(series.goSeason);
                else showSeason(next != null && bySeason.containsKey(next.year) ? next.year : bySeason.keySet().iterator().next());
                actions.play.requestFocus();
                if (inList) readTimes();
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
                FocusCard card = new FocusCard(c, Theme.R_CARD);
                card.setFocusable(false);
                card.setClickable(false);
                card.setFill(0xCC17171C, 0xFF26262D);
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Theme.dp(7), Theme.dp(7), Theme.dp(10), Theme.dp(7));
                card.addView(row, new FrameLayout.LayoutParams(-1, -1));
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
                bl.setMargins(Theme.dp(7), 0, Theme.dp(7), Theme.dp(6));
                thumb.addView(bar, bl);
                TextView badge = Theme.text(c, "✓", Theme.T_MICRO, Theme.TEXT, Theme.BOLD);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(Theme.glass(0xB3101014, Theme.RIM, Theme.R_PILL));
                FrameLayout.LayoutParams gl = new FrameLayout.LayoutParams(Theme.dp(22), Theme.dp(22), Gravity.TOP | Gravity.END);
                gl.setMargins(0, Theme.dp(6), Theme.dp(6), 0);
                thumb.addView(badge, gl);
                row.addView(thumb, new LinearLayout.LayoutParams(Theme.dp(THUMB_W), Theme.dp(THUMB_H)));
                LinearLayout txt = new LinearLayout(c);
                txt.setOrientation(LinearLayout.VERTICAL);
                TextView t = Theme.text(c, "", Theme.T_BODY, Theme.TEXT, Theme.SEMI);
                t.setEllipsize(TextUtils.TruncateAt.END);
                TextView sub = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
                TextView d = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.REG);
                d.setSingleLine(false);
                d.setMaxLines(2);
                d.setEllipsize(TextUtils.TruncateAt.END);
                txt.addView(t);
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
                sl.topMargin = Theme.dp(3);
                txt.addView(sub, sl);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
                dl.topMargin = Theme.dp(3);
                txt.addView(d, dl);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
                tl.leftMargin = Theme.dp(12);
                row.addView(txt, tl);
                card.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, Theme.dp(THUMB_H + 14)));
                card.setTag(new View[] {thumb, img, bar, t, d, card, sub, badge});
                v = card;
            }
            View[] h = (View[]) v.getTag();
            FocusCard card = (FocusCard) h[5];
            if (card == activeCard) activeCard = null;
            card.reset();
            Media e = items.get(pos);
            h[0].setBackground(new Art(Art.STILL, e.seed, null));
            Images.load((ImageView) h[1], e.poster != null ? e.poster : series.backdrop, Theme.dp(THUMB_W), Theme.dp(THUMB_H));
            Long p = progress.get(e.skey);
            long dur = e.durationMin * 60_000L;
            boolean watched = seen.contains(e.skey);
            h[2].setVisibility(!watched && p != null && dur > 0 ? View.VISIBLE : View.GONE);
            if (p != null && dur > 0) ((Cards.Bar) h[2]).set(p / (float) dur);
            boolean isNew = !watched && fresh.contains(e.skey);
            TextView badge = (TextView) h[7];
            badge.setVisibility(watched || isNew ? View.VISIBLE : View.GONE);
            badge.setText(isNew ? "Novo" : "✓");
            badge.setTextColor(isNew ? Theme.ON_ACCENT : Theme.TEXT);
            badge.setBackground(isNew ? Theme.round(Theme.ACCENT, Theme.R_PILL) : Theme.glass(0xB3101014, Theme.RIM, Theme.R_PILL));
            badge.getLayoutParams().width = Theme.dp(isNew ? 44 : 22);
            badge.requestLayout();
            ((TextView) h[3]).setText(e.number + ". " + epTitle(e));
            StringBuilder sub = new StringBuilder();
            if (e.durationMin > 0) sub.append(Cards.duration(e.durationMin));
            if (watched) sub.append(sub.length() > 0 ? "  ·  " : "").append("✓ assistido");
            else if (p != null && dur > 0) sub.append(sub.length() > 0 ? "  ·  " : "").append("Restam ")
                    .append(Cards.duration(Math.max(1, (int) ((dur - p) / 60_000L))));
            if (com.lumen.play.util.Device.isMobile(c)) {
                com.lumen.play.util.Downloads.Info di = com.lumen.play.util.Downloads.info(c, e.skey);
                if (di != null) sub.append(sub.length() > 0 ? "  ·  " : "").append(com.lumen.play.util.Downloads.label(di));
            }
            ((TextView) h[6]).setText(sub);
            h[6].setVisibility(sub.length() == 0 ? View.GONE : View.VISIBLE);
            ((TextView) h[4]).setText(e.synopsis == null ? "" : e.synopsis);
            h[4].setVisibility(e.synopsis == null || e.synopsis.isEmpty() ? View.GONE : View.VISIBLE);
            return v;
        }
    }

    private java.util.Set<String> freshKeys(String sid) {
        java.util.Set<String> out = new java.util.HashSet<>();
        List<com.lumen.play.data.NewEps.Ep> l = com.lumen.play.data.NewEps.forActive(c).get(sid);
        if (l != null) for (com.lumen.play.data.NewEps.Ep e : l) out.add("x:episode:" + e.id);
        return out;
    }

    /** Tira o nome da série do título do episódio ("Série - S01E02 - Nome" vira "Nome"). */
    private String epTitle(Media e) {
        String t = com.lumen.play.data.Versions.episode(e.title, series.title);
        return t.isEmpty() ? "Episódio " + e.number : t;
    }

    /** Esta página é desta série (qualquer versão). */
    public boolean shows(Media o) { return series.skey != null && (series.skey.equals(o.skey) || series.title.equals(o.title)); }

    @Override public View view() { return root; }

    @Override public View defaultFocus() { return actions.play; }

    @Override
    public boolean onBack() {
        if (collapsed && root.isInTouchMode()) {
            setCollapsed(false);
            list.setSelection(0);
            return true;
        }
        if (list.hasFocus() && curSeason != null) {
            (pill.isFocusable() ? pill : actions.play).requestFocus();
            return true;
        }
        if (seasons.hasFocus()) {
            actions.play.requestFocus();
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
        final Media series = this.series;
        Bg.run(() -> {
            Db db = Db.get(c);
            final Map<String, Long> prog = new java.util.HashMap<>();
            for (String k : keys) {
                long p = db.resumePos(k);
                if (p > 0) prog.put(k, p);
            }
            final java.util.Set<String> fs = db.seenOf(keys), nw = freshKeys(series.sid);
            final String[] at = db.stoppedElsewhere(series.sid);
            Bg.ui(() -> {
                if (series != this.series) return;
                stop = at;
                progress.clear();
                progress.putAll(prog);
                seen.clear();
                seen.addAll(fs);
                fresh.clear();
                fresh.addAll(nw);
                adapter.notifyDataSetChanged();
                updatePlayLabel();
            });
        });
    }

    @Override public void onHide() { com.lumen.play.util.EpDur.unfocus(); }

    /** Página aberta e série na Minha Lista: lê primeiro os tempos da temporada escolhida e depois os das outras. */
    private void readTimes() {
        List<Media> eps = new ArrayList<>(bySeason.get(curSeason));
        for (Map.Entry<String, List<Media>> s : bySeason.entrySet()) if (!s.getKey().equals(curSeason)) eps.addAll(s.getValue());
        com.lumen.play.util.EpDur.focus(c, eps, () -> {
            summary.setText(summary(bySeason.get(curSeason)));
            adapter.notifyDataSetChanged();
        });
    }
}
