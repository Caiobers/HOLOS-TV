package com.lumen.play.screens;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lumen.play.data.Media;
import com.lumen.play.data.Db;
import com.lumen.play.design.NavBar;
import com.lumen.play.data.Mock;
import com.lumen.play.data.Store;
import com.lumen.play.data.Sync;
import com.lumen.play.util.Bg;
import com.lumen.play.util.Images;
import com.lumen.play.design.Art;
import com.lumen.play.design.Cards;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Shelf;
import com.lumen.play.design.Theme;

import java.util.ArrayList;
import java.util.List;

/**
 * Tela Inicial estilo Apple TV:
 * - Top Shelf: arte em tela cheia, destaque ocupando ~70% da altura, título, selos, sinopse e botões de vidro.
 *   Troca sozinho a cada 8 s; OK abre o título; ← no primeiro botão volta, → no "Minha Lista" avança.
 * - Fileiras: Continuar Assistindo (16:9 + progresso), Canais Favoritos (logotipos), Adicionados Recentemente
 *   e Séries em Alta (pôsteres 2:3).
 * - Ao descer, a página rola com ease-out, a arte escurece com parallax e a barra de abas some.
 */
public final class HomeScreen implements Screen {
    private static final long ROTATE_MS = 8000;

    private final Context c;
    private final Host host;
    private final FrameLayout root;
    private final android.widget.ImageView[] backs = new android.widget.ImageView[2];
    private int front;
    private final FrameLayout heroBg;
    private final Page page;
    private final LinearLayout info;
    private final TextView eyebrow, title, synopsis;
    private final LinearLayout meta, dots;
    private final GlassButton play, list;
    private List<Media> featured = Mock.featured();
    /** true quando os dados vêm da lista do usuário (false = exemplo). */
    private boolean real;
    private LinearLayout content;
    private final java.util.Map<String, Shelf> shelves = new java.util.HashMap<>();
    private final java.util.Map<String, String> signatures = new java.util.HashMap<>();
    private final List<String> order = new ArrayList<>();
    /** Itens de mentira só para desenhar um card de ação na fileira. */
    private static final List<Media> ADD_CAT = java.util.Collections.singletonList(new Media(Media.MOVIE, -1, "+"));
    private static final List<Media> EMPTY_SER = java.util.Collections.singletonList(new Media(Media.SERIES, -2, "+"));
    private static final List<Media> EMPTY_VOD = java.util.Collections.singletonList(new Media(Media.MOVIE, -3, "+"));
    private static final List<Media> NEED_KEY = java.util.Collections.singletonList(new Media(Media.MOVIE, -4, "+"));
    private boolean loading, again;
    /** Cards de Novos Episódios na tela, pela chave da série. */
    private final java.util.Map<String, com.lumen.play.data.NewEps.Row> newsRows = new java.util.HashMap<>();
    /** Destaques que estão na Minha Lista da pessoa ativa. */
    private final java.util.Set<String> myList = new java.util.HashSet<>();
    private int heroIndex;
    private int heroH;
    private boolean shown, artRunning;

    private final Runnable rotate = new Runnable() {
        @Override
        public void run() {
            if (shown && page.getScrollY() == 0 && !root.isInTouchMode()) showHero(heroIndex + 1, 1);
            root.postDelayed(this, ROTATE_MS);
        }
    };

    public HomeScreen(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new FrameLayout(c);
        root.setClipChildren(false);
        int screenH = c.getResources().getDisplayMetrics().heightPixels;
        heroH = Math.round(screenH * 0.70f);

        // 1) Destaque de fundo: arte em tela cheia (duas camadas para o crossfade) + véus de leitura.
        //    Ao rolar, a camada inteira esmaece e o fundo ambiente (cor da arte) aparece atrás das fileiras.
        heroBg = new FrameLayout(c);
        root.addView(heroBg, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout arts = new FrameLayout(c);
        heroBg.addView(arts, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < 2; i++) {
            backs[i] = new android.widget.ImageView(c);
            backs[i].setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            backs[i].setAlpha(i == 0 ? 1f : 0f);
            arts.addView(backs[i], new FrameLayout.LayoutParams(-1, -1));
        }
        // 2) Véus: base escurecendo até o fundo, lateral esquerda (texto) e topo (barra de abas).
        heroBg.addView(scrim(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x00000000, 0x4D0A0A0C, 0xE60A0A0C, 0xF20A0A0C}),
                new FrameLayout.LayoutParams(-1, -1));
        heroBg.addView(scrim(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0xD90A0A0C, 0x730A0A0C, 0x000A0A0C}),
                new FrameLayout.LayoutParams(Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.62f), -1));
        heroBg.addView(scrim(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x990A0A0C, 0x000A0A0C}),
                new FrameLayout.LayoutParams(-1, Theme.dp(120)));

        // 4) Conteúdo rolável.
        page = new Page(c);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setPadding(0, 0, 0, Math.round(screenH * 0.45f));
        page.addView(content, new ViewGroup.LayoutParams(-1, -2));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        // Bloco do destaque
        FrameLayout hero = new FrameLayout(c);
        hero.setClipChildren(false);
        content.addView(hero, new LinearLayout.LayoutParams(-1, heroH));
        info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        info.setClipToPadding(false);
        info.setPadding(Theme.dp(Theme.EDGE), 0, Theme.dp(Theme.EDGE), Theme.dp(26));
        hero.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        eyebrow = Theme.eyebrow(c, "");
        info.addView(eyebrow);
        title = Theme.text(c, "", Theme.T_HERO, Theme.TEXT, Theme.HEAVY);
        title.setShadowLayer(Theme.dp(12), 0, Theme.dp(2), 0x66000000);
        info.addView(title, lp(-2, -2, 10));
        meta = new LinearLayout(c);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        info.addView(meta, lp(-2, -2, 14));
        synopsis = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        synopsis.setSingleLine(false);
        synopsis.setMaxLines(2);
        synopsis.setEllipsize(TextUtils.TruncateAt.END);
        synopsis.setLineSpacing(Theme.dp(3), 1f);
        info.addView(synopsis, lp(Theme.dp(520), -2, 14));

        LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setClipChildren(false);
        // Como no iPad: "Assistir" (abre o título) e o botão redondo da Minha Lista.
        play = new GlassButton(c, "Assistir").icon(com.lumen.play.design.Icons.PLAY, 22);
        list = new GlassButton(c, "").icon(com.lumen.play.design.Icons.ADD, 22);
        list.setContentDescription("Minha Lista");
        buttons.addView(play);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.leftMargin = Theme.dp(14);
        buttons.addView(list, blp);
        dots = new LinearLayout(c);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = Theme.dp(28);
        dlp.gravity = Gravity.CENTER_VERTICAL;
        buttons.addView(dots, dlp);
        info.addView(buttons, lp(-2, -2, 22));

        play.setOnClickListener(v -> {
            if (featured.isEmpty()) {
                host.openTab(host.syncing() ? NavBar.SETTINGS : NavBar.LIVE);
                return;
            }
            if (!real) {
                host.hint("Exemplo: cadastre sua lista em Ajustes para assistir.");
                return;
            }
            // OK no destaque abre a página do título (lá ficam Assistir e Minha Lista).
            Media fm = featured.get(heroIndex);
            if (fm.kind == Media.SERIES) host.openSeries(fm);
            else host.openMovie(fm);
        });
        list.setOnClickListener(v -> {
            if (featured.isEmpty()) return;
            Media m = featured.get(heroIndex);
            if (!real) {
                host.hint("“" + m.title + "” adicionado à Minha Lista (exemplo).");
                return;
            }
            Bg.run(() -> {
                boolean on = Db.get(c).toggleFav(m.skey, m.kind == Media.SERIES ? Db.SERIES : Db.VOD);
                Bg.ui(() -> {
                    if (on) myList.add(m.skey);
                    else myList.remove(m.skey);
                    if (featured.get(heroIndex) == m) bindInfo(m);
                    host.hint(on ? "＋  " + m.title + " na Minha Lista" : m.title + " saiu da Minha Lista");
                });
            });
        });
        play.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && e.getAction() == KeyEvent.ACTION_DOWN) {
                showHero(heroIndex - 1, -1);
                return true;
            }
            return false;
        });
        list.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e.getAction() == KeyEvent.ACTION_DOWN) {
                showHero(heroIndex + 1, 1);
                return true;
            }
            return false;
        });

        if (Store.configured(c)) {
            featured = new ArrayList<>();
            showHeroEmpty();
            reload();
        } else {
            buildMock();
            buildDots();
            showHero(0, 0);
        }
    }

    // ---------- dados ----------

    private void buildMock() {
        Shelf cw = new Shelf(c, "Continuar Assistindo");
        for (Media m : Mock.continueWatching()) cw.add(click(Cards.wide(c, m), "Retomando “" + m.title + "” (exemplo)."));
        content.addView(cw, shelfLp(true));

        Shelf ch = new Shelf(c, "Canais Favoritos");
        for (Media m : Mock.channels()) ch.add(click(Cards.channel(c, m), m.title + " · " + m.nowTitle + " (exemplo)."));
        content.addView(ch, shelfLp(false));

        Shelf recent = new Shelf(c, "Adicionados Recentemente");
        for (Media m : Mock.recentlyAdded()) recent.add(click(Cards.poster(c, m), m.title + " · " + m.genre + " (exemplo)."));
        content.addView(recent, shelfLp(false));

        Shelf series = new Shelf(c, "Séries em Alta");
        for (Media m : Mock.trendingSeries()) series.add(click(Cards.poster(c, m), m.title + " · " + m.subtitle + " (exemplo)."));
        content.addView(series, shelfLp(false));
    }

    /** Lê as fileiras do banco (em segundo plano) e só refaz as que mudaram. */
    private void reload() {
        if (!Store.configured(c)) return;
        if (loading) {
            again = true; // algo mudou no meio da leitura: lê de novo ao terminar
            return;
        }
        loading = true;
        Bg.run(() -> {
            Db db = Db.get(c);
            List<Media> cw = db.continueWatching(15);
            List<Media> mySer = db.list(db.favorites(Db.SERIES, 20));
            List<Media> myVod = db.list(db.favorites(Db.VOD, 20));
            List<Media> recent = db.list(db.recent(Db.VOD, 20));
            List<Media> ser = db.list(db.recent(Db.SERIES, 20));
            // Categorias que a pessoa marcou como favoritas (Filmes, Séries ou TV ao Vivo).
            List<String[]> cats = db.favCategories();
            java.util.Map<String, List<Media>> catItems = new java.util.LinkedHashMap<>();
            for (String[] k : cats) catItems.put("cat:" + k[0] + ":" + k[1], db.list(db.recentIn(k[0], k[1], 20)));
            // Canais: só os favoritos e os vistos por último.
            List<Media> chans = db.list(db.recentChannels(20));
            List<Media> others = db.list(db.favorites(Db.LIVE, 30));
            // Destaques: Minha Lista (filmes e séries) e os recém-chegados em "Lançamentos".
            List<Media> feat = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Media m : db.list(db.favorites(Db.VOD, 5))) if (seen.add(m.skey)) feat.add(m);
            for (Media m : db.list(db.favorites(Db.SERIES, 3))) if (seen.add(m.skey)) feat.add(m);
            List<Media> rel = db.list(db.releases(Db.VOD, 8));
            if (rel.isEmpty()) rel = recent;
            for (Media m : rel) if (feat.size() < 12 && seen.add(m.skey)) feat.add(m);
            final java.util.Set<String> mine = new java.util.HashSet<>();
            for (Media m : feat) if (db.isFav(m.skey)) mine.add(m.skey);
            final List<Media> fchans = chans;
            java.util.Set<String> hide = com.lumen.play.data.HomeLayout.hidden(c);
            // Séries acompanhadas com episódio novo: fileira própria e selo nas capas.
            java.util.Map<String, List<com.lumen.play.data.NewEps.Ep>> fresh = com.lumen.play.data.NewEps.forActive(c);
            final List<com.lumen.play.data.NewEps.Row> news = com.lumen.play.data.NewEps.rows(c, fresh);
            List<Media> newCards = new ArrayList<>();
            for (com.lumen.play.data.NewEps.Row r : news) newCards.add(r.card);
            com.lumen.play.data.NewEps.mark(mySer, fresh.keySet());
            com.lumen.play.data.NewEps.mark(ser, fresh.keySet());
            for (List<Media> l : catItems.values()) com.lumen.play.data.NewEps.mark(l, fresh.keySet());
            final com.lumen.play.data.Recs.Row recs = hide.contains("recs") ? new com.lumen.play.data.Recs.Row() : com.lumen.play.data.Recs.current(c);
            final String who = com.lumen.play.data.Users.name(c, com.lumen.play.data.Users.active(c));
            com.lumen.play.data.NewEps.mark(recs.items, fresh.keySet());
            Bg.ui(() -> {
                loading = false;
                myList.clear();
                myList.addAll(mine);
                real = !(cw.isEmpty() && fchans.isEmpty() && others.isEmpty() && recent.isEmpty() && ser.isEmpty());
                // Ordem e fileiras escondidas: Ajustes › Início (por pessoa).
                order.clear();
                java.util.Set<String> hid = com.lumen.play.data.HomeLayout.hidden(c);
                for (String k : com.lumen.play.data.HomeLayout.order(c)) {
                    if (k.equals("cats")) {
                        order.addAll(catItems.keySet());
                        order.add("addcat");
                    } else {
                        order.add(k);
                    }
                }
                final java.util.List<Media> none = new ArrayList<>();
                for (String k : new ArrayList<>(shelves.keySet())) {
                    if (k.startsWith("cat:") && !catItems.containsKey(k)) setShelf(k, "", new ArrayList<>(), 0, null);
                }
                boolean hc = hid.contains("cats");
                setShelf("cw", "Continuar Assistindo", hid.contains("cw") ? none : cw, 0, null);
                newsRows.clear();
                for (com.lumen.play.data.NewEps.Row r : news) newsRows.put(r.card.skey, r);
                setShelf("news", "Novos Episódios", hid.contains("news") ? none : newCards, 8, null);
                setShelf("recs", "Recomendados para " + who, hid.contains("recs") ? none : recs.needsKey ? NEED_KEY : recs.items,
                        recs.needsKey ? 9 : 10, null);
                setShelf("myser", "Minhas Séries", hid.contains("myser") ? none : mySer.isEmpty() ? EMPTY_SER : mySer, mySer.isEmpty() ? 6 : 4, null);
                setShelf("myvod", "Meus Filmes", hid.contains("myvod") ? none : myVod.isEmpty() ? EMPTY_VOD : myVod, myVod.isEmpty() ? 7 : 3, null);
                setShelf("vod", "Filmes Adicionados Recentemente", hid.contains("vod") ? none : recent, 3, null);
                setShelf("ser", "Séries Adicionadas Recentemente", hid.contains("ser") ? none : ser, 4, null);
                for (String[] k : cats) {
                    String key = "cat:" + k[0] + ":" + k[1];
                    int kind = Db.LIVE.equals(k[0]) ? 2 : Db.SERIES.equals(k[0]) ? 4 : 3;
                    setShelf(key, "★ " + k[2], hc ? none : catItems.get(key), kind, k[1]);
                }
                setShelf("addcat", cats.isEmpty() ? "Suas categorias" : "Mais categorias", hc ? none : ADD_CAT, 5, null);
                setShelf("ch", "Canais Assistidos Recentemente", hid.contains("ch") ? none : fchans, 2, Db.CAT_RECENT);
                setShelf("other", "Canais Favoritos", hid.contains("other") ? none : others, 2, Db.CAT_FAV);
                if (!sameKeys(featured, feat) && !feat.isEmpty()) {
                    featured = feat;
                    buildDots();
                    showHero(0, 0);
                    enrichFeatured();
                } else if (feat.isEmpty() && featured.isEmpty()) {
                    showHeroEmpty();
                }
                com.lumen.play.data.NextEps.refresh(c, this::reload);
                if (!hid.contains("recs")) com.lumen.play.data.Recs.refresh(c, this::reload);
                if (again) {
                    again = false;
                    reload();
                }
            });
        });
    }

    private static boolean sameKeys(List<Media> a, List<Media> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!String.valueOf(a.get(i).skey).equals(b.get(i).skey)) return false;
        return true;
    }

    /** Busca sinopse, gênero, ano e arte larga dos destaques (get_vod_info), um por vez. */
    private void enrichFeatured() {
        final List<Media> list = featured;
        Bg.net(() -> {
            for (Media m : list) {
                if (m.synopsis != null && m.backdrop != null) continue;
                try {
                    // Séries também ganham sinopse e o fundo largo (get_series_info).
                    if (m.kind == Media.SERIES) Sync.seriesInfo(c, m);
                    else Sync.vodInfo(c, m);
                } catch (Exception ignored) {
                    // segue sem detalhes
                }
                Bg.ui(() -> {
                    if (featured != list || featured.get(heroIndex) != m) return;
                    bindInfo(m);
                    loadHeroArt(m, backs[front]);
                });
            }
            // Destaque sem imagem larga fica borrado esticado na tela toda: com pelo menos 2 que têm, roda só esses.
            List<Media> wide = new ArrayList<>();
            for (Media m : list) if (m.backdrop != null && !Images.portrait(m.backdrop)) wide.add(m);
            if (wide.size() >= 2 && wide.size() < list.size()) {
                Bg.ui(() -> {
                    if (featured != list) return;
                    featured = wide;
                    buildDots();
                    showHero(0, 0);
                });
            }
        });
    }

    /** kind: 0 continuar, 2 canais (cid = lista para o zapping), 3 filmes, 4 séries. Refaz só se o conteúdo mudou. */
    private void setShelf(String key, String title, List<Media> items, int kind, String cid) {
        StringBuilder sig = new StringBuilder(title);
        for (Media m : items) sig.append('|').append(m.skey).append(':').append(Math.round(m.progress * 50)).append(':').append(m.myRate).append(':').append(m.poster).append(m.isNew || m.isNext ? ":n" + m.subtitle : "");
        if (sig.toString().equals(signatures.get(key))) return;
        signatures.put(key, sig.toString());
        Shelf old = shelves.remove(key);
        int at = -1;
        int focusIndex = -1;
        if (old != null) {
            at = content.indexOfChild(old);
            if (old.hasFocus()) {
                View f = old.findFocus();
                for (int i = 0; i < old.row.getChildCount(); i++) if (old.row.getChildAt(i).findFocus() == f) focusIndex = i;
            }
            content.removeView(old);
        }
        if (items.isEmpty()) return;
        Shelf s = new Shelf(c, title);
        for (Media m : items) {
            Cards.Slot slot;
            if (kind == 5) {
                slot = Cards.action(c, "Adicionar categoria", "Fixe uma categoria no Início", false);
                slot.card.setOnClickListener(v -> host.openPopup(new CategoryPicker(c, host)));
                s.add(slot);
                continue;
            }
            if (kind == 6 || kind == 7) {
                slot = Cards.action(c, kind == 6 ? "Adicionar séries" : "Adicionar filmes", "Use + Minha Lista na página do título", false);
                slot.card.setOnClickListener(v -> host.openTab(kind == 6 ? NavBar.SERIES : NavBar.MOVIES));
                s.add(slot);
                continue;
            }
            if (kind == 9) {
                slot = Cards.action(c, "Ligar recomendações", "Adicione a chave do TMDB em Ajustes › Servidor › Capas", true);
                slot.card.setOnClickListener(v -> host.openTab(NavBar.SETTINGS));
                s.add(slot);
                continue;
            }
            if (kind == 8) {
                slot = Cards.wide(c, m);
                // Lê a novidade na hora do clique: ela pode ter mudado sem o card mudar.
                slot.card.setOnClickListener(v -> {
                    com.lumen.play.data.NewEps.Row r = newsRows.get(m.skey);
                    if (r != null) host.openSeries(r.series);
                });
                slot.card.setOnLongClickListener(v -> {
                    com.lumen.play.data.NewEps.Row r = newsRows.get(m.skey);
                    if (r != null) newsMenu(r);
                    return true;
                });
                s.add(slot);
                continue;
            }
            if (kind == 0) slot = Cards.wide(c, m);
            else if (kind == 1 || kind == 2) slot = Cards.channel(c, m);
            else slot = Cards.poster(c, m);
            final Media fm = m;
            slot.card.setOnClickListener(v -> {
                if (kind == 0) host.playVod(fm);
                else if (kind == 3 || (kind == 10 && fm.kind != Media.SERIES)) host.openMovie(fm);
                else if (kind == 4 || kind == 10) host.openSeries(fm);
                else host.playChannel(cid == null ? Db.CAT_ALL : cid, fm.id);
            });
            if (kind == 2 && Db.CAT_FAV.equals(cid)) slot.card.setOnLongClickListener(v -> {
                host.openPopup(new ConfirmScreen(c, host, "Deseja remover " + fm.title + " dos Favoritos?", "Remover", () ->
                        Bg.run(() -> {
                            if (Db.get(c).isFav(fm.skey)) Db.get(c).toggleFav(fm.skey, Db.LIVE);
                            Bg.ui(() -> {
                                host.hint(fm.title + " saiu dos Favoritos");
                                reload();
                            });
                        })));
                return true;
            });
            if (kind == 2 && Db.CAT_RECENT.equals(cid)) slot.card.setOnLongClickListener(v -> {
                boolean fav = Db.get(c).isFav(fm.skey);
                host.openPopup(new OptionsScreen(c, host, fm.title, null,
                        new String[] {"Remover do Histórico", fav ? "Remover dos Favoritos" : "Favoritar"},
                        new Runnable[] {
                            () -> Bg.run(() -> {
                                Db.get(c).removeHistory(fm.skey);
                                Bg.ui(() -> {
                                    host.hint(fm.title + " saiu do histórico");
                                    reload();
                                });
                            }),
                            () -> Bg.run(() -> {
                                boolean on = Db.get(c).toggleFav(fm.skey, Db.LIVE);
                                Bg.ui(() -> {
                                    host.hint(on ? "★  " + fm.title + " nos Favoritos" : fm.title + " saiu dos Favoritos");
                                    reload();
                                });
                            })
                        }));
                return true;
            });
            if (kind == 0) slot.card.setOnLongClickListener(v -> {
                TitleMenu.continuing(c, host, fm, this::reload);
                return true;
            });
            if (kind == 3 || kind == 4 || kind == 10) slot.card.setOnLongClickListener(v -> {
                TitleMenu.list(c, host, fm, this::reload);
                return true;
            });
            s.add(slot);
        }
        // Filmes/séries: termina com a moldura "Ver todos", que abre a aba já na categoria.
        if ((kind == 3 || kind == 4) && (key.equals("vod") || key.equals("ser") || key.startsWith("cat:"))) {
            String what = kind == 4 ? "Ver todas as séries" : "Ver todos os filmes";
            if (cid != null) what = (kind == 4 ? "Ver todas em " : "Ver todos em ") + title.replace("★ ", "");
            Cards.Slot more = Cards.seeAll(c, what);
            final String k = kind == 4 ? Db.SERIES : Db.VOD;
            more.card.setOnClickListener(v -> host.openCatalog(k, cid));
            s.add(more);
        }
        // Mantém a ordem das fileiras (lista montada no reload).
        int pos = 1;
        for (String k : order) {
            if (k.equals(key)) break;
            if (shelves.containsKey(k)) pos = content.indexOfChild(shelves.get(k)) + 1;
        }
        content.addView(s, at >= 0 ? at : pos, shelfLp(pos == 1));
        shelves.put(key, s);
        if (focusIndex >= 0) {
            View target = s.row.getChildAt(Math.min(focusIndex, s.row.getChildCount() - 1));
            if (target instanceof Cards.Slot) ((Cards.Slot) target).card.requestFocus();
        }
    }

    /** Segurar OK num card de Novos Episódios. */
    private void newsMenu(com.lumen.play.data.NewEps.Row r) {
        int n = r.skeys.size();
        host.openPopup(new OptionsScreen(c, host, r.series.title, r.card.subtitle,
                new String[] {"Ir para Episódios", n == 1 ? "Marcar como assistido" : "Marcar os " + n + " como assistidos"},
                new Runnable[] {
                    () -> host.openSeries(r.series),
                    () -> Bg.run(() -> {
                        Db.get(c).setSeen(r.skeys, true);
                        Bg.ui(() -> {
                            host.hint("Marcado como assistido");
                            host.refreshAll();
                        });
                    })
                }));
    }

    @Override public void onNewEpisodes() { reload(); }

    private void buildDots() {
        dots.removeAllViews();
        if (featured.size() < 2) return;
        for (int i = 0; i < featured.size(); i++) {
            View d = new View(c);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Theme.dp(6), Theme.dp(6));
            l.leftMargin = i == 0 ? 0 : Theme.dp(6);
            dots.addView(d, l);
        }
    }

    private void showHeroEmpty() {
        eyebrow.setText(host.syncing() ? "BAIXANDO SUA LISTA" : "HOLOS TV");
        title.setText(host.syncing() ? "Quase lá…" : "Bem-vindo");
        synopsis.setText(host.syncing() ? host.syncStatus()
                : "Seus filmes recentes aparecem aqui em destaque assim que a lista terminar de baixar.");
        meta.removeAllViews();
        backs[front].setBackground(new Art(Art.BACKDROP, 7, null));
        backs[front].setImageDrawable(null);
    }

    private void loadHeroArt(Media m, android.widget.ImageView target) {
        if (Images.portrait(m.backdrop)) m.backdrop = null;
        String url = m.backdrop != null ? m.backdrop : m.poster;
        if (url == null) return;
        // Fundo do destaque na resolução da tela: pede a imagem original do TMDB e decodifica na largura da TV (1920).
        int w = Images.FULL, h = Images.FULL * 9 / 16;
        if (m.backdrop == null) {
            // Só tem a capa (em pé): pede no tamanho de capa do TMDB (w780), que existe para pôsteres.
            w = 780;
            h = 1170;
        }
        Images.get(c, url, w, h, bmp -> {
            if (bmp == null || featured.isEmpty() || featured.get(heroIndex) != m) return;
            // Só a capa em pé: inteira à direita, na altura da tela, em vez de esticada e borrada na tela toda.
            target.setScaleType(m.backdrop == null && bmp.getHeight() > bmp.getWidth()
                    ? android.widget.ImageView.ScaleType.FIT_END : android.widget.ImageView.ScaleType.CENTER_CROP);
            target.setImageBitmap(bmp);
            target.setAlpha(target == backs[front] ? target.getAlpha() : target.getAlpha());
            host.setAmbient(Images.ambient(bmp));
        });
    }

    @Override
    public void onCatalogChanged() {
        if (!Store.configured(c)) return;
        if (!real && shelves.isEmpty()) {
            // Saindo do modo exemplo: limpa as fileiras fictícias.
            while (content.getChildCount() > 1) content.removeViewAt(1);
            featured = new ArrayList<>();
            dots.removeAllViews();
        }
        signatures.clear();
        reload();
    }

    @Override
    public void onSyncProgress(String status, boolean running) {
        if (featured.isEmpty()) showHeroEmpty();
    }

    private Cards.Slot click(Cards.Slot s, String msg) {
        s.card.setOnClickListener(v -> host.hint(msg));
        return s;
    }

    private static LinearLayout.LayoutParams lp(int w, int h, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    private static LinearLayout.LayoutParams shelfLp(boolean first) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Theme.dp(first ? 2 : 12);
        return l;
    }

    private View scrim(GradientDrawable.Orientation o, int[] colors) {
        View v = new View(c);
        v.setBackground(new GradientDrawable(o, colors));
        return v;
    }

    // ---------- destaque ----------

    private void showHero(int index, int dir) {
        int n = featured.size();
        if (n == 0) return;
        heroIndex = ((index % n) + n) % n;
        Media m = featured.get(heroIndex);
        Art art = new Art(Art.BACKDROP, m.seed, null);

        if (dir == 0) {
            backs[front].setBackground(art);
            backs[front].setImageDrawable(null);
            bindInfo(m);
            if (real) loadHeroArt(m, backs[front]);
        } else {
            int back = 1 - front;
            backs[back].setBackground(art);
            backs[back].setImageDrawable(null);
            if (real) loadHeroArt(m, backs[back]);
            backs[back].setAlpha(0f);
            backs[back].setScaleX(1.04f);
            backs[back].setScaleY(1.04f);
            backs[back].bringToFront();
            backs[back].animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700).setInterpolator(Theme.OUT).start();
            front = back;
            float dx = Theme.dp(18) * dir;
            info.animate().alpha(0f).translationX(-dx).setDuration(160).setInterpolator(Theme.OUT).withEndAction(() -> {
                bindInfo(m);
                info.setTranslationX(dx);
                info.animate().alpha(1f).translationX(0).setDuration(Theme.DUR_SLOW).setInterpolator(Theme.OUT).start();
            }).start();
        }
        host.setAmbient(art.ambient());
        for (int i = 0; i < dots.getChildCount(); i++) {
            View d = dots.getChildAt(i);
            boolean on = i == heroIndex;
            d.setBackground(Theme.round(on ? 0xFFFFFFFF : 0x59FFFFFF, Theme.R_PILL));
            d.getLayoutParams().width = Theme.dp(on ? 18 : 6);
            d.requestLayout();
        }
        root.removeCallbacks(rotate);
        root.postDelayed(rotate, ROTATE_MS);
    }

    private void bindInfo(Media m) {
        boolean mine = real && myList.contains(m.skey);
        eyebrow.setText(!real ? "EXEMPLO · CADASTRE SUA LISTA EM AJUSTES"
                : mine ? "DE MINHA LISTA"
                : m.kind == Media.SERIES ? "SÉRIE EM DESTAQUE" : "ADICIONADO RECENTEMENTE");
        list.setCompoundDrawablesRelative(null, null, null, null);
        list.icon(mine ? com.lumen.play.design.Icons.CHECK : com.lumen.play.design.Icons.ADD, 22);
        list.setOn(mine);
        title.setText(m.title);
        synopsis.setText(m.synopsis == null ? "" : m.synopsis);
        if (real && m.rating != null && m.badges.length == 0) m.badges = new String[] {"★ " + m.rating};
        meta.removeAllViews();
        for (String b : m.badges) meta.addView(badge(b), badgeLp());
        if (m.age != null) meta.addView(age(m.age), badgeLp());
        StringBuilder sb = new StringBuilder();
        if (m.year != null) sb.append(m.year);
        if (m.genre != null) sb.append(sb.length() > 0 ? "  ·  " : "").append(m.genre);
        if (m.durationMin > 0) sb.append(sb.length() > 0 ? "  ·  " : "").append(Cards.duration(m.durationMin));
        else if (m.subtitle != null) sb.append("  ·  ").append(m.subtitle);
        TextView t = Theme.text(c, sb, Theme.T_CAPTION + 1, Theme.TEXT2, Theme.MED);
        LinearLayout.LayoutParams l = badgeLp();
        l.leftMargin = Theme.dp(6);
        meta.addView(t, l);
    }

    private TextView badge(String s) {
        TextView t = Theme.text(c, s, Theme.T_MICRO, Theme.TEXT, Theme.BOLD);
        t.setLetterSpacing(0.04f);
        t.setPadding(Theme.dp(8), Theme.dp(4), Theme.dp(8), Theme.dp(4));
        t.setBackground(Theme.glass(0x2EFFFFFF, 0x40FFFFFF, 6));
        return t;
    }

    private TextView age(String s) {
        TextView t = Theme.text(c, s, Theme.T_MICRO, Theme.ON_LIGHT, Theme.HEAVY);
        int col = "L".equals(s) ? 0xFF30D158 : "10".equals(s) ? 0xFF64D2FF : "12".equals(s) ? 0xFFFFD60A
                : "14".equals(s) ? 0xFFFF9F0A : "16".equals(s) ? 0xFFFF453A : 0xFF1C1C1E;
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(Theme.dp(22));
        t.setPadding(Theme.dp(6), Theme.dp(4), Theme.dp(6), Theme.dp(4));
        t.setBackground(Theme.round(col, 6));
        if (col == 0xFF1C1C1E) t.setTextColor(Theme.TEXT);
        return t;
    }

    private LinearLayout.LayoutParams badgeLp() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        l.rightMargin = Theme.dp(8);
        return l;
    }

    // ---------- rolagem vertical ----------

    private void onScroll(int y) {
        float t = Math.min(1f, y / (float) heroH);
        heroBg.setAlpha(1f - Math.min(0.92f, t * 1.2f));
        heroBg.setTranslationY(-y * 0.25f);
        host.setNavHidden(y > Theme.dp(24));
    }

    /** ScrollView que leva a fileira focada para logo abaixo do topo, com ease-out; o destaque fica no 0. */
    private final class Page extends ScrollView {
        private ObjectAnimator anim;

        Page(Context c) {
            super(c);
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipChildren(false);
            setClipToPadding(false);
            setSmoothScrollingEnabled(false);
        }

        @Override
        protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) { return 0; }

        @Override
        public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            ViewGroup content = (ViewGroup) getChildAt(0);
            View section = focused;
            while (section != null && section.getParent() != content) section = (View) section.getParent();
            if (section == null) return;
            int target = content.indexOfChild(section) == 0 ? 0 : Math.max(0, section.getTop() - Theme.dp(34));
            if (target == getScrollY()) return;
            if (anim != null) anim.cancel();
            anim = ObjectAnimator.ofInt(this, "scrollY", getScrollY(), target);
            anim.setDuration(Theme.DUR_SLOW + 60);
            anim.setInterpolator(Theme.OUT);
            anim.start();
        }

        @Override
        protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            onScroll(t);
        }
    }

    // ---------- Screen ----------

    @Override public View view() { return root; }

    @Override public View defaultFocus() { return play; }

    @Override
    public boolean onBack() {
        if (page.getScrollY() > 0) {
            play.requestFocus();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        shown = true;
        if (Store.configured(c)) {
            reload();
            if (!artRunning) {
                artRunning = true;
                Bg.net(() -> {
                    boolean any = com.lumen.play.data.Sync.fillArt(c, 12);
                    Bg.ui(() -> {
                        artRunning = false;
                        if (any) reload();
                    });
                });
            }
        }
        if (!featured.isEmpty()) host.setAmbient(new Art(Art.BACKDROP, featured.get(heroIndex).seed, null).ambient());
        root.removeCallbacks(rotate);
        root.postDelayed(rotate, ROTATE_MS);
    }

    @Override
    public void onHide() {
        shown = false;
        root.removeCallbacks(rotate);
        host.setNavHidden(false);
    }
}
