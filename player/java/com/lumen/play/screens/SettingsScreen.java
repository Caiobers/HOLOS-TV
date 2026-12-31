package com.lumen.play.screens;

import android.content.Context;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Prefs;
import com.lumen.play.data.Profiles;
import com.lumen.play.data.Users;
import com.lumen.play.data.Store;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.GlassField;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;

/**
 * Ajustes em galeria (como no Notion): uma grade de cards, um por assunto (Pessoas, Servidor, Exibição…).
 * OK num card abre só aquele assunto; Voltar retorna à galeria.
 */
public final class SettingsScreen implements Screen {
    private final Context c;
    private final Host host;
    private final ScrollView root;
    private final LinearLayout col;
    private LinearLayout accountPanel, formPanel, profilesPanel;
    private boolean confirmRemove;
    private TextView accountText, countsText, status;
    private GlassButton xtreamTab, m3uTab, enter, refresh, change, fmtTs, fmtHls;
    private GlassField server, user, pass, m3u;
    private boolean xtreamMode = true;

    public SettingsScreen(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new ScrollView(c);
        root.setVerticalScrollBarEnabled(false);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setPadding(0, Theme.dp(104), 0, Theme.dp(80));
        root.setOnScrollChangeListener((v, x, y, ox, oy) -> host.setNavHidden(y > Theme.dp(24)));
        FrameLayout holder = new FrameLayout(c);
        holder.setClipChildren(false);
        root.addView(holder, new FrameLayout.LayoutParams(-1, -2));
        col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        holder.addView(col, new FrameLayout.LayoutParams(Theme.dp(760), -2, Gravity.CENTER_HORIZONTAL));

        status = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(status, lp(-1, 0));
        header = Theme.text(c, "Ajustes", Theme.T_LARGE, Theme.TEXT, Theme.BOLD);
        header.setPadding(0, 0, Theme.dp(24), Theme.dp(4));
        header.setOnClickListener(v -> { if (open != null) closeSection(); }); // toque; no controle é o Voltar
        header.setClickable(false);
        col.addView(header, lp(-2, 0));
        gallery = new LinearLayout(c);
        gallery.setOrientation(LinearLayout.VERTICAL);
        gallery.setClipChildren(false);
        gallery.setClipToPadding(false);
        col.addView(gallery, lp(-1, 14));

        section("pessoas", "Pessoas", "Criar, editar e quem pergunta ao abrir");
        buildUsers();
        section("lista", "Servidor", "Conta, atualizar, capas e trocar de servidor");
        buildAccount();
        buildProfiles();
        buildForm();
        subhead("Capas");
        buildArt();
        subhead("Pelo notebook");
        buildNotebook();
        section("exibicao", "Exibição", "Reprodução, idioma, legendas, timer e Início");
        subhead("Reprodução");
        buildPlayback();
        subhead("Timer e automático");
        buildTimer();
        subhead("Idioma e legendas");
        buildLanguage();
        buildSubtitles();
        subhead("Início");
        buildHomeLayout();
        section("historico", "Histórico", "O que foi assistido, em lista");
        buildHistory();
        section("filtro", "Filtrar conteúdo", "PIN para conteúdo adulto e itens ocultos");
        subhead("Controle parental");
        buildParental();
        subhead("Ocultos");
        buildHidden();
        section("sync", "Sincronização", "Com o iPhone e o iPad: Minha Lista e histórico iguais");
        buildLanSync();
        // Completa a última linha da galeria para os cards manterem a mesma largura.
        LinearLayout last = (LinearLayout) gallery.getChildAt(gallery.getChildCount() - 1);
        for (int k = cards.size() % 3; k > 0 && k < 3; k++) {
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, Theme.dp(124), 1f);
            sl.leftMargin = Theme.dp(18);
            last.addView(new View(c), sl);
        }
        refreshState();
    }

    // ---------- galeria ----------

    private final LinearLayout gallery;
    /** "Ajustes" na galeria; "‹ Exibição" com um assunto aberto. */
    private final TextView header;
    private final java.util.Map<String, String> titles = new java.util.HashMap<>();
    private final java.util.Map<String, LinearLayout> pages = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, View> cards = new java.util.HashMap<>();
    /** Linha de baixo de cada card: mostra o estado atual (como no iPad). */
    private final java.util.Map<String, TextView> cardSubs = new java.util.HashMap<>();
    private LinearLayout page;
    private String open;

    /** Cria o card da galeria e a página do assunto (os painéis seguintes entram nela). */
    private void section(String key, String title, String sub) {
        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setVisibility(View.GONE);
        col.addView(page, lp(-1, 14));
        pages.put(key, page);
        titles.put(key, title);

        int n = cards.size();
        LinearLayout r;
        if (n % 3 == 0) {
            r = row();
            gallery.addView(r, lp(-1, n == 0 ? 0 : 18));
        } else {
            r = (LinearLayout) gallery.getChildAt(gallery.getChildCount() - 1);
        }
        com.lumen.play.design.FocusCard card = new com.lumen.play.design.FocusCard(c, Theme.R_CARD);
        card.setFill(0x8C16161B, 0xE62A2A30);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(Theme.dp(22), Theme.dp(20), Theme.dp(22), Theme.dp(18));
        tx.addView(Theme.text(c, title, Theme.T_HEADLINE + 2, Theme.TEXT, Theme.BOLD));
        TextView st = Theme.text(c, sub, Theme.T_CAPTION + 0.5f, Theme.TEXT2, Theme.MED);
        cardSubs.put(key, st);
        st.setSingleLine(false);
        st.setMaxLines(2);
        tx.addView(st, lp(-1, 8));
        card.addView(tx, new FrameLayout.LayoutParams(-1, -1));
        card.setContentDescription(title);
        card.setOnClickListener(v -> openSection(key));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, Theme.dp(124), 1f);
        if (n % 3 > 0) cl.leftMargin = Theme.dp(18);
        r.addView(card, cl);
        cards.put(key, card);
    }

    /** Mosaico com o estado de cada assunto: quem está assistindo, automáticos, ocultos, capas. */
    private void refreshCards() {
        String me = com.lumen.play.data.Users.name(c, com.lumen.play.data.Users.active(c));
        int others = com.lumen.play.data.Users.all(c).size() - 1;
        setSub("pessoas", others <= 0 ? me : me + " e mais " + (others == 1 ? "1 pessoa" : others + " pessoas"));
        int pct = Prefs.seenPct(c);
        String disp = "Próximo episódio " + (Prefs.autoNext(c) ? "ligado" : "desligado") + " · assistido "
                + (pct > 0 ? "em " + pct + "%" : "só no fim");
        setSub("exibicao", disp);
        boolean key = !Prefs.tmdbKey(c).isEmpty();
        setSub("lista", "Conta, atualizar e trocar de servidor · capas " + (key ? "com TMDB" : "sem TMDB"));
        if (tmdbNote != null) {
            tmdbNote.setText(key ? "Ligada: capas e fundos largos em alta vêm primeiro do TMDB."
                    : "Melhora muito as capas e a imagem grande da página dos filmes. É grátis: crie em themoviedb.org › "
                    + "Configurações › API e cole a \"Chave da API\" (v3). Fica só " + here("n") + ".");
            tmdbBtn.setText(key ? "Trocar chave" : "Adicionar chave");
        }
        syncCard();
        Bg.run(() -> {
            int n = Db.get(c).hiddenList().size();
            String pin = Prefs.parentalOn(c) ? "PIN ligado" : "Conteúdo adulto";
            Bg.ui(() -> setSub("filtro", pin + " · " + (n > 0 ? n + (n == 1 ? " oculto" : " ocultos") : "itens ocultos")));
        });
    }

    private void setSub(String key, String text) {
        TextView t = cardSubs.get(key);
        if (t != null) t.setText(text);
    }

    private void openSection(String key) {
        open = key;
        if (key.equals("historico")) loadHistory();
        if (key.equals("filtro")) loadHidden();
        if (key.equals("sync")) loadLanSync();
        if (key.equals("exibicao")) loadHomeRows(null, 0);
        gallery.setVisibility(View.GONE);
        for (java.util.Map.Entry<String, LinearLayout> e : pages.entrySet())
            e.getValue().setVisibility(e.getKey().equals(key) ? View.VISIBLE : View.GONE);
        header.setText("‹ " + titles.get(key));
        header.setClickable(true);
        header.setFocusable(false);
        slide(pages.get(key), 1);
        root.scrollTo(0, 0);
        root.post(() -> {
            View f = sectionFocus();
            if (f != null) f.requestFocus();
        });
    }

    /** Engrenagem de novo: volta ao mosaico (se um assunto estiver aberto). */
    public void showGallery() {
        if (formPanel != null && Store.configured(c)) formPanel.setVisibility(View.GONE);
        if (open != null) closeSection();
    }

    private void closeSection() {
        String k = open;
        open = null;
        for (LinearLayout p : pages.values()) p.setVisibility(View.GONE);
        gallery.setVisibility(View.VISIBLE);
        header.setText("Ajustes");
        header.setClickable(false);
        slide(gallery, -1);
        root.scrollTo(0, 0);
        View card = k == null ? null : cards.get(k);
        if (card != null) root.post(card::requestFocus);
    }

    /** Entra deslizando: da direita ao abrir um assunto (1), da esquerda ao voltar (-1). */
    private void slide(View v, int dir) {
        for (View x : new View[] {header, v}) {
            x.animate().cancel();
            x.setAlpha(0f);
            x.setTranslationX(Theme.dp(28) * dir);
            x.animate().alpha(1f).translationX(0).setDuration(Theme.DUR).setInterpolator(Theme.OUT).start();
        }
    }

    /** Primeiro item com foco do assunto aberto. */
    private View sectionFocus() {
        if (open == null) return null;
        if (open.equals("lista")) return Store.configured(c) ? refresh : xtreamMode ? server : m3u;
        if (open.equals("pessoas") && firstUser != null) return firstUser;
        java.util.ArrayList<View> fs = new java.util.ArrayList<>();
        pages.get(open).addFocusables(fs, View.FOCUS_DOWN);
        return fs.isEmpty() ? null : fs.get(0);
    }

    /** Título de subseção dentro de um assunto (ex.: Exibição › Reprodução). */
    private void subhead(String title) {
        TextView t = Theme.text(c, title, Theme.T_HEADLINE + 2, Theme.TEXT, Theme.BOLD);
        t.setPadding(Theme.dp(6), 0, 0, 0);
        page.addView(t, lp(-2, page.getChildCount() == 0 ? 0 : 30));
    }

    private LinearLayout panel(String eyebrow, String title) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(Theme.dp(28), Theme.dp(24), Theme.dp(28), Theme.dp(26));
        p.setBackground(Theme.glass(0x8C16161B, Theme.RIM, Theme.R_PANEL));
        p.setClipChildren(false);
        p.setClipToPadding(false);
        // O nome do assunto já está no alto da página: não se repete em cima do painel.
        boolean named = page.getChildCount() == 0 || page.getChildAt(page.getChildCount() - 1) instanceof TextView;
        TextView eb = Theme.eyebrow(c, eyebrow);
        eb.setVisibility(named ? View.GONE : View.VISIBLE);
        p.addView(eb);
        p.addView(Theme.text(c, title, Theme.T_TITLE + 2, Theme.TEXT, Theme.BOLD), lp(-2, named ? 0 : 8));
        int prev = page.getChildCount();
        boolean afterHead = prev > 0 && !(page.getChildAt(prev - 1) instanceof LinearLayout);
        LinearLayout.LayoutParams l = lp(-1, prev == 0 ? 0 : afterHead ? 12 : 18);
        page.addView(p, l);
        return p;
    }

    private static LinearLayout.LayoutParams lp(int w, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, -2);
        l.topMargin = Theme.dp(topDp);
        return l;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setClipChildren(false);
        r.setClipToPadding(false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private void addButton(LinearLayout r, GlassButton b) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        if (r.getChildCount() > 0) l.leftMargin = Theme.dp(12);
        r.addView(b, l);
    }

    // ---------- conta ----------

    private boolean artsRunning;

    private void buildAccount() {
        accountPanel = panel("Servidor", "Conta conectada");
        accountText = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        accountText.setSingleLine(false);
        accountPanel.addView(accountText, lp(-1, 10));
        countsText = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.REG);
        accountPanel.addView(countsText, lp(-1, 6));
        LinearLayout r = row();
        refresh = new GlassButton(c, "Atualizar dados");
        change = new GlassButton(c, "Trocar servidor");
        GlassButton wipe = new GlassButton(c, "Limpar cache");
        addButton(r, refresh);
        addButton(r, change);
        addButton(r, wipe);
        // Confirmação dupla: apaga catálogo e capas guardados e baixa tudo de novo.
        wipe.setOnClickListener(v -> host.openPopup(new ConfirmScreen(c, host, "Limpar cache? Apaga as capas e o catálogo "
                + "guardados " + here("n") + ". Minha Lista, histórico e capas escolhidas à mão ficam.", "Continuar", false,
                () -> host.openPopup(new ConfirmScreen(c, host, "Tem certeza? O catálogo será baixado de novo do servidor.",
                        "Limpar cache", this::clearCache)))));
        accountPanel.addView(r, lp(-2, 20));
        refresh.setOnClickListener(v -> host.sync());
        change.setOnClickListener(v -> {
            formPanel.setVisibility(View.VISIBLE);
            (xtreamMode ? server : m3u).requestFocus();
        });
    }

    private void clearCache() {
        Bg.run(() -> {
            Db.get(c).clearCache();
            c.getSharedPreferences("wide_art", Context.MODE_PRIVATE).edit().clear().apply();
            c.getSharedPreferences("synopsis_wiki3", Context.MODE_PRIVATE).edit().clear().apply();
            deleteTree(new java.io.File(c.getCacheDir(), "img"));
            Bg.ui(() -> {
                com.lumen.play.util.Images.clearMemory();
                host.hint("Cache limpo. Baixando o catálogo de novo…");
                host.refreshAll();
                if (Store.configured(c)) host.sync();
            });
        });
    }

    private static void deleteTree(java.io.File f) {
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) deleteTree(k);
        f.delete();
    }

    // ---------- opções em pílulas ----------

    /** Linha "rótulo + pílulas"; a escolhida ganha ✓. */
    private void choice(LinearLayout p, String label, String[] options, int selected, java.util.function.IntConsumer pick) {
        TextView l = Theme.text(c, label, Theme.T_CAPTION + 1, Theme.TEXT2, Theme.SEMI);
        p.addView(l, lp(-2, 16));
        LinearLayout r = row();
        GlassButton[] bs = new GlassButton[options.length];
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            GlassButton b = chip(options[i]);
            bs[i] = b;
            b.setOnClickListener(v -> {
                for (int k = 0; k < bs.length; k++) mark(bs[k], options[k], k == idx);
                pick.accept(idx);
            });
            mark(b, options[i], i == selected);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) bl.leftMargin = Theme.dp(10);
            r.addView(b, bl);
        }
        p.addView(r, lp(-2, 8));
    }

    /** Ligar/desligar: uma pílula só, "✓ Ligado" ou "Desligado" (fosca). label null = o título do painel já diz. */
    private void toggle(LinearLayout p, String label, boolean on, java.util.function.Consumer<Boolean> set) {
        if (label != null) p.addView(Theme.text(c, label, Theme.T_CAPTION + 1, Theme.TEXT2, Theme.SEMI), lp(-2, 16));
        GlassButton b = chip("").toggle(on);
        final boolean[] st = {on};
        b.setOnClickListener(v -> {
            st[0] = !st[0];
            b.toggle(st[0]);
            set.accept(st[0]);
        });
        p.addView(b, lp(-2, label == null ? 16 : 8));
    }

    /** "nesta TV" / "desta TV"; no celular, "neste aparelho" / "deste aparelho". */
    private String here(String prep) { return prep + (com.lumen.play.util.Device.isMobile(c) ? "este aparelho" : "esta TV"); }

    private GlassButton chip(String label) {
        GlassButton b = new GlassButton(c, label);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY);
        b.setPadding(Theme.dp(18), Theme.dp(10), Theme.dp(18), Theme.dp(10));
        return b;
    }

    private static void mark(GlassButton b, String label, boolean on) {
        b.setText(on ? "\u2713\u2002" + label : label);
        b.setAlpha(on ? 1f : 0.72f);
    }

    private TextView note(LinearLayout p, String text) {
        TextView t = Theme.text(c, text, Theme.T_CAPTION + 1, Theme.TEXT3, Theme.REG);
        t.setSingleLine(false);
        t.setLineSpacing(Theme.dp(2), 1f);
        p.addView(t, lp(-1, 8));
        return t;
    }

    // ---------- pessoas ----------

    private LinearLayout usersPanel;
    private boolean confirmUserRemove;

    private void buildUsers() {
        usersPanel = panel("Quem está assistindo", "Pessoas");
        fillUsers();
    }

    private View firstUser;

    private void fillUsers() {
        while (usersPanel.getChildCount() > 2) usersPanel.removeViewAt(2);
        note(usersPanel, "Cada pessoa tem sua Minha Lista, canais favoritos e Continuar Assistindo. "
                + "OK escolhe quem está assistindo; segure OK num nome para renomear, editar ou excluir.");
        String active = Users.active(c);
        LinearLayout r = row();
        firstUser = null;
        for (String id : Users.all(c)) {
            boolean on = id.equals(active);
            GlassButton b = chip(Users.name(c, id));
            mark(b, Users.name(c, id), on);
            b.setOnClickListener(v -> {
                if (id.equals(Users.active(c))) return;
                Users.setActive(c, id);
                host.hint("Agora é " + Users.name(c, id) + " assistindo.");
                host.userChanged();
            });
            b.setOnLongClickListener(v -> {
                personMenu(id);
                return true;
            });
            addButton(r, b);
            if (firstUser == null || on) firstUser = b;
        }
        usersPanel.addView(r, lp(-2, 16));
        // Criar e editar sem precisar segurar OK.
        LinearLayout ar = row();
        GlassButton create = new GlassButton(c, "+ Criar pessoa");
        GlassButton editP = new GlassButton(c, "Editar " + Users.name(c, active));
        addButton(ar, create);
        addButton(ar, editP);
        usersPanel.addView(ar, lp(-2, 12));
        create.setOnClickListener(v -> host.openPopup(new InputScreen(c, host, "Nova pessoa", "", name -> {
            String id = Users.add(c, name);
            host.hint(Users.name(c, id) + " foi criada. OK no nome escolhe quem está assistindo.");
            fillUsers();
        })));
        editP.setOnClickListener(v -> personMenu(Users.active(c)));
        toggle(usersPanel, "Perguntar \"Quem está assistindo?\" ao abrir",
                Users.askOnStart(c) || Users.all(c).size() < 2, on -> Users.setAskOnStart(c, on));
    }

    /** Segurar OK numa pessoa: Renomear, Editar (cor) ou Excluir (com confirmação dupla). */
    private void personMenu(String id) {
        String name = Users.name(c, id);
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<Runnable> acts = new java.util.ArrayList<>();
        labels.add("Renomear");
        acts.add(() -> host.openPopup(new InputScreen(c, host, "Renomear " + name, name, v -> {
            Users.rename(c, id, v);
            host.hint("Agora é " + Users.name(c, id) + ".");
            host.refreshAll();
        })));
        labels.add("Editar cor");
        acts.add(() -> {
            String[] names = {"Azul", "Rosa", "Verde", "Laranja", "Roxo", "Ciano"};
            Runnable[] picks = new Runnable[names.length];
            for (int k = 0; k < names.length; k++) {
                final int idx = k;
                picks[k] = () -> {
                    Users.setColor(c, id, idx);
                    host.hint("Cor de " + Users.name(c, id) + ": " + names[idx].toLowerCase() + ".");
                    host.refreshAll();
                };
                if (k == Users.colorIndex(c, id)) names[k] = "\u2713\u2002" + names[k];
            }
            host.openPopup(new OptionsScreen(c, host, "Cor de " + name, "Aparece quando não há foto.", names, picks));
        });
        if (Users.all(c).size() > 1) {
            labels.add("Excluir");
            acts.add(() -> host.openPopup(new ConfirmScreen(c, host, "Excluir " + name + "?", "Excluir", () ->
                    host.openPopup(new ConfirmScreen(c, host,
                            "Tem certeza? A Minha Lista, os favoritos e o histórico de " + name + " serão apagados.",
                            "Excluir de vez", () -> {
                                Users.remove(c, id);
                                host.hint(name + " foi excluída.");
                                host.refreshAll();
                            })))));
        }
        host.openPopup(new OptionsScreen(c, host, name, null, labels.toArray(new String[0]), acts.toArray(new Runnable[0]))
                .red(labels.size() > 2 ? new int[] {2} : new int[0]));
    }

    // ---------- idioma ----------

    private void buildLanguage() {
        LinearLayout p = panel("Idioma", "Áudio e legendas");
        note(p, "O app é em português. Aqui você escolhe o idioma preferido quando o filme, a série ou o canal "
                + "tiver mais de uma faixa de áudio ou legenda.");
        choice(p, "Idioma de áudio preferido", Prefs.AUDIO_NAMES, Prefs.audioLang(c), i -> Prefs.set(c, "audio_lang", i));
        choice(p, "Legendas", Prefs.LANG_NAMES, Prefs.subLang(c), i -> Prefs.set(c, "sub_lang", i));
        toggle(p, "Ligar legendas sozinhas", Prefs.subsAuto(c), on -> Prefs.setSubsAuto(c, on));
    }

    // ---------- legendas ----------

    private TextView subSample;

    private void buildSubtitles() {
        LinearLayout p = panel("Legendas", "Aparência");
        FrameLayout box = new FrameLayout(c);
        box.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[] {0xFF2B3A55, 0xFF5B3A2E}));
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Theme.dp(14));
            }
        });
        subSample = Theme.text(c, "Assim fica a legenda no player.", Theme.T_TITLE, Theme.TEXT, Theme.SEMI);
        subSample.setGravity(Gravity.CENTER);
        subSample.setPadding(Theme.dp(10), Theme.dp(4), Theme.dp(10), Theme.dp(4));
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        sl.bottomMargin = Theme.dp(16);
        box.addView(subSample, sl);
        p.addView(box, new LinearLayout.LayoutParams(-1, Theme.dp(120)) {{ topMargin = Theme.dp(14); }});
        choice(p, "Cor", Prefs.SUB_COLORS, Prefs.subColor(c), i -> { Prefs.set(c, "sub_color", i); styleSample(); });
        choice(p, "Tamanho", Prefs.SUB_SIZES, Prefs.subSize(c), i -> { Prefs.set(c, "sub_size", i); styleSample(); });
        choice(p, "Fonte", Prefs.SUB_FONTS, Prefs.subFont(c), i -> { Prefs.set(c, "sub_font", i); styleSample(); });
        choice(p, "Fundo", Prefs.SUB_BGS, Prefs.subBg(c), i -> { Prefs.set(c, "sub_bg", i); styleSample(); });
        styleSample();
        buildOnlineSubs();
    }

    // ---------- legendas online (OpenSubtitles) ----------

    private TextView osNote;
    private GlassButton osKeyBtn, osUserBtn;

    private static final int KEY_INPUT = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;

    private void buildOnlineSubs() {
        LinearLayout k = panel("OpenSubtitles", "Legendas online");
        osNote = note(k, "");
        LinearLayout r = row();
        osKeyBtn = new GlassButton(c, "");
        osUserBtn = new GlassButton(c, "");
        GlassButton test = new GlassButton(c, "Testar");
        addButton(r, osKeyBtn);
        addButton(r, osUserBtn);
        addButton(r, test);
        k.addView(r, lp(-2, 16));
        osKeyBtn.setOnClickListener(v -> host.openPopup(new InputScreen(c, host, "Chave do OpenSubtitles (API key)",
                com.lumen.play.util.OnlineSubs.key(c), "Chave", KEY_INPUT, val -> {
            com.lumen.play.util.OnlineSubs.setKey(c, val);
            host.hint("Chave do OpenSubtitles salva. Toque em Testar para conferir.");
            refreshOnlineSubs();
        })));
        osUserBtn.setOnClickListener(v -> {
            if (com.lumen.play.util.OnlineSubs.hasLogin(c)) {
                com.lumen.play.util.OnlineSubs.clearLogin(c);
                host.hint("Conta do OpenSubtitles removida " + here("d"));
                refreshOnlineSubs();
                return;
            }
            host.openPopup(new InputScreen(c, host, "Usuário do OpenSubtitles", com.lumen.play.util.OnlineSubs.user(c), "Usuário", KEY_INPUT,
                    user -> host.openPopup(new InputScreen(c, host, "Senha do OpenSubtitles", "", "Senha",
                            android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD, pass -> {
                        com.lumen.play.util.OnlineSubs.setLogin(c, user, pass);
                        host.hint("Conta salva. Toque em Testar para conferir.");
                        refreshOnlineSubs();
                    }))));
        });
        test.setOnClickListener(v -> {
            if (!com.lumen.play.util.OnlineSubs.ready(c)) {
                host.hint("Adicione a chave primeiro.");
                return;
            }
            test.setText("Testando…");
            Bg.net(() -> {
                String err = com.lumen.play.util.OnlineSubs.test(c);
                Bg.ui(() -> {
                    test.setText("Testar");
                    host.hint(err == null ? (com.lumen.play.util.OnlineSubs.hasLogin(c) ? "Tudo certo: chave e conta funcionando."
                            : "Tudo certo: a chave funciona.") : err);
                });
            });
        });
        toggle(k, "Buscar sozinha quando o vídeo não tem legenda", com.lumen.play.util.OnlineSubs.auto(c),
                on -> com.lumen.play.util.OnlineSubs.setAuto(c, on));
        refreshOnlineSubs();
    }

    private void refreshOnlineSubs() {
        if (osNote == null) return;
        boolean key = com.lumen.play.util.OnlineSubs.ready(c), login = com.lumen.play.util.OnlineSubs.hasLogin(c);
        osNote.setText(!key ? "Para filmes e episódios sem legenda: o player busca no OpenSubtitles em português do Brasil e, se não "
                + "tiver, em inglês. É grátis: crie a conta em opensubtitles.com, abra opensubtitles.com/consumers, crie um "
                + "\"New consumer\" e cole aqui a API key. Fica só " + here("n") + "."
                : "Ligado. No player, aperte ↓ e escolha Buscar legenda online. "
                + (login ? "Com a sua conta: até 20 legendas novas por dia." : "Só com a chave: até 5 legendas novas por dia; com a conta, 20.")
                + " Legenda já baixada não conta de novo.");
        osKeyBtn.setText(key ? "Trocar chave" : "Adicionar chave");
        osUserBtn.setText(login ? "Tirar conta (" + com.lumen.play.util.OnlineSubs.user(c) + ")" : "Entrar com a conta");
    }

    private void styleSample() {
        subSample.setTextColor(Prefs.subColorValue(c));
        subSample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Prefs.subSizeSp(c));
        subSample.setTypeface(Prefs.subTypeface(c));
        int bg = Prefs.subBg(c);
        subSample.setBackground(bg == 1 ? Theme.round(0xB3000000, 8) : null);
        subSample.setShadowLayer(bg == 0 ? Theme.dp(5) : 0, 0, bg == 0 ? Theme.dp(1.5f) : 0, 0xFF000000);
    }

    // ---------- controle parental ----------

    private LinearLayout parentalPanel;

    private void buildParental() {
        parentalPanel = panel("Controle parental", "Conteúdo adulto");
        fillParental();
    }

    private void fillParental() {
        while (parentalPanel.getChildCount() > 2) parentalPanel.removeViewAt(2);
        boolean on = Prefs.parentalOn(c), locked = Prefs.locked(c);
        note(parentalPanel, !on ? "Desligado. Ao criar um PIN, categorias adultas (+18, XXX, Adultos…) somem de todas as abas, "
                + "da busca e do Início."
                : locked ? "Ligado: o conteúdo adulto está oculto."
                : "Desbloqueado até você fechar o app.");
        LinearLayout r = row();
        if (!on) {
            GlassButton create = chip("Criar PIN e ativar");
            create.setOnClickListener(v -> newPin());
            addButton(r, create);
        } else {
            GlassButton toggle = chip(locked ? "Desbloquear (até fechar o app)" : "Bloquear agora");
            toggle.setOnClickListener(v -> {
                if (!Prefs.locked(c)) {
                    Prefs.lock();
                    afterParental("Conteúdo adulto oculto.");
                    return;
                }
                host.askPin("Digite o PIN", null, pin -> {
                    if (!Prefs.checkPin(c, pin)) return false;
                    Prefs.unlock();
                    host.closePopup();
                    afterParental("Desbloqueado até fechar o app.");
                    return true;
                });
            });
            GlassButton change = chip("Trocar PIN");
            change.setOnClickListener(v -> host.askPin("PIN atual", null, pin -> {
                if (!Prefs.checkPin(c, pin)) return false;
                host.closePopup();
                newPin();
                return true;
            }));
            GlassButton off = chip("Desativar");
            off.setOnClickListener(v -> host.askPin("Digite o PIN para desativar", null, pin -> {
                if (!Prefs.checkPin(c, pin)) return false;
                Prefs.setPin(c, "");
                host.closePopup();
                afterParental("Controle parental desativado.");
                return true;
            }));
            addButton(r, toggle);
            addButton(r, change);
            addButton(r, off);
        }
        parentalPanel.addView(r, lp(-2, 16));
    }

    private void newPin() {
        final String[] first = {null};
        final PinScreen[] ref = {null};
        ref[0] = host.askPin("Crie um PIN de 4 dígitos", "Ele será pedido para ver conteúdo adulto.", pin -> {
            if (first[0] == null) {
                first[0] = pin;
                ref[0].setSubtitle("Digite de novo para confirmar.");
                return true; // fica aberto: setSubtitle limpou os dígitos
            }
            if (!first[0].equals(pin)) {
                first[0] = null;
                ref[0].setSubtitle("Os PINs não bateram. Crie de novo.");
                return true;
            }
            Prefs.setPin(c, pin);
            host.closePopup();
            afterParental("Controle parental ativado.");
            return true;
        });
    }

    private void afterParental(String msg) {
        host.hint(msg);
        fillParental();
        host.refreshAll();
        root.post(() -> {
            if (parentalPanel.getChildCount() > 3) {
                View v = ((ViewGroup) parentalPanel.getChildAt(3)).getChildAt(0);
                if (v != null) v.requestFocus();
            }
        });
    }

    // ---------- histórico ----------

    private LinearLayout histList;
    private TextView histEmpty;
    private String histKind; // null = tudo
    private final java.util.List<GlassButton> histFilters = new java.util.ArrayList<>();
    private static final String[][] HIST_KINDS = {{"Tudo", null}, {"Filmes", Db.VOD}, {"Séries", Db.EPISODE}, {"Canais", Db.LIVE}};

    private void buildHistory() {
        LinearLayout p = panel("Histórico", "O que você assistiu");
        note(p, "Histórico de quem está assistindo agora. OK abre de novo; segure OK para tirar um item da lista.");
        LinearLayout r = row();
        for (String[] o : HIST_KINDS) {
            GlassButton b = chip(o[0]);
            b.setOnClickListener(v -> {
                histKind = o[1];
                histPage = 0;
                loadHistory();
            });
            histFilters.add(b);
            addButton(r, b);
        }
        p.addView(r, lp(-2, 16));
        histList = new LinearLayout(c);
        histList.setOrientation(LinearLayout.VERTICAL);
        histList.setClipChildren(false);
        histList.setClipToPadding(false);
        p.addView(histList, lp(-1, 14));
        histEmpty = note(p, "Nada assistido por aqui ainda.");
        histEmpty.setVisibility(View.GONE);
        // Páginas de 20: Voltar / Próxima.
        histPager = row();
        histPrev = new GlassButton(c, "‹  Voltar");
        histNext = new GlassButton(c, "Próxima  ›");
        histPageText = Theme.text(c, "", Theme.T_CAPTION + 1, Theme.TEXT2, Theme.SEMI);
        addButton(histPager, histPrev);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.leftMargin = Theme.dp(16);
        histPager.addView(histPageText, pl);
        addButton(histPager, histNext);
        ((LinearLayout.LayoutParams) histNext.getLayoutParams()).leftMargin = Theme.dp(16);
        histPrev.setOnClickListener(v -> { if (histPage > 0) { histPage--; loadHistory(); } });
        histNext.setOnClickListener(v -> { histPage++; loadHistory(); });
        p.addView(histPager, lp(-2, 16));

        LinearLayout q = panel("Histórico", "Limpar histórico");
        note(q, "Apaga só o histórico de quem está assistindo agora. Favoritos e Minha Lista não mudam.");
        LinearLayout r2 = row();
        for (String[] o : HIST_KINDS) {
            GlassButton b = chip(o[0]);
            String[] kinds = o[1] == null ? new String[] {Db.VOD, Db.EPISODE, Db.LIVE} : new String[] {o[1]};
            String what = o[1] == null ? "Todo o histórico" : "O histórico de " + o[0].toLowerCase();
            b.setOnClickListener(v -> host.openPopup(new ConfirmScreen(c, host,
                    what + " de " + Users.name(c, Users.active(c)) + " vai ser apagado. Continuar?", "Apagar", () -> Bg.run(() -> {
                        Db.get(c).clearHistory(kinds);
                        Bg.ui(() -> {
                            host.hint("Histórico apagado (" + Users.name(c, Users.active(c)) + ").");
                            host.refreshAll();
                            loadHistory();
                        });
                    }))));
            addButton(r2, b);
        }
        q.addView(r2, lp(-2, 16));
    }

    private static final int HIST_PAGE = 20;
    private int histPage;
    private LinearLayout histPager;
    private GlassButton histPrev, histNext;
    private TextView histPageText;

    /** Recarrega a lista do histórico com o filtro escolhido. */
    private void loadHistory() {
        for (int i = 0; i < histFilters.size(); i++) {
            String k = HIST_KINDS[i][1];
            mark(histFilters.get(i), HIST_KINDS[i][0], k == null ? histKind == null : k.equals(histKind));
        }
        String kind = histKind;
        int page = histPage;
        Bg.run(() -> {
            java.util.List<Object[]> got = Db.get(c).history(kind, HIST_PAGE + 1, page * HIST_PAGE);
            boolean more = got.size() > HIST_PAGE;
            java.util.List<Object[]> rows = more ? got.subList(0, HIST_PAGE) : got;
            Bg.ui(() -> {
                if (rows.isEmpty() && histPage > 0) { histPage--; loadHistory(); return; }
                boolean had = histList.hasFocus() || histPager.hasFocus();
                histList.removeAllViews();
                histPrev.setVisibility(histPage > 0 ? View.VISIBLE : View.INVISIBLE);
                histNext.setVisibility(more ? View.VISIBLE : View.INVISIBLE);
                histPageText.setText("Página " + (histPage + 1));
                histPager.setVisibility(histPage > 0 || more ? View.VISIBLE : View.GONE);
                for (Object[] h : rows) histList.addView(histRow(h), lp(-1, histList.getChildCount() == 0 ? 0 : 8));
                histEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                if (had) {
                    if (histList.getChildCount() > 0) histList.getChildAt(0).requestFocus();
                    else if (!histFilters.isEmpty()) histFilters.get(0).requestFocus();
                }
            });
        });
    }

    private View histRow(Object[] h) {
        String skey = (String) h[0], kind = (String) h[1], name = (String) h[2], sub = (String) h[3];
        long pos = (Long) h[4], dur = (Long) h[5], ts = (Long) h[6];
        Long itemId = (Long) h[7];
        com.lumen.play.design.FocusCard card = new com.lumen.play.design.FocusCard(c, 14);
        card.setFill(0x14FFFFFF, 0xE62A2A30);
        card.focusScale = 1.02f;
        LinearLayout row = row();
        row.setPadding(Theme.dp(16), Theme.dp(11), Theme.dp(16), Theme.dp(11));
        String type = Db.LIVE.equals(kind) ? "CANAL" : Db.EPISODE.equals(kind) ? "SÉRIE" : "FILME";
        TextView badge = Theme.text(c, type, Theme.T_MICRO, Theme.TEXT2, Theme.BOLD);
        badge.setLetterSpacing(0.08f);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(0, Theme.dp(4), 0, Theme.dp(4));
        badge.setBackground(Theme.round(0x1FFFFFFF, 6));
        row.addView(badge, new LinearLayout.LayoutParams(Theme.dp(58), -2));
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = Theme.text(c, name == null ? "" : name, Theme.T_BODY, Theme.TEXT, Theme.SEMI);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(t);
        String meta = sub == null || sub.isEmpty() ? "" : sub;
        if (!Db.LIVE.equals(kind) && dur > 0) {
            int pct = (int) Math.min(100, pos * 100 / dur);
            meta = (meta.isEmpty() ? "" : meta + "  ·  ") + (pct >= 95 ? "Assistido" : pct + "% assistido");
        }
        if (!meta.isEmpty()) {
            TextView m = Theme.text(c, meta, Theme.T_CAPTION, Theme.TEXT3, Theme.MED);
            m.setSingleLine(true);
            m.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(m, lp(-1, 2));
        }
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
        tl.leftMargin = Theme.dp(14);
        row.addView(tx, tl);
        TextView when = Theme.text(c, ago(ts), Theme.T_CAPTION, Theme.TEXT3, Theme.MED);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
        wl.leftMargin = Theme.dp(14);
        row.addView(when, wl);
        card.addView(row, new FrameLayout.LayoutParams(-1, -2));
        card.setContentDescription(name);
        card.setOnClickListener(v -> Bg.run(() -> {
            Db db = Db.get(c);
            com.lumen.play.data.Media m = Db.LIVE.equals(kind) ? null : db.historyItem(skey);
            Bg.ui(() -> {
                if (Db.LIVE.equals(kind)) {
                    if (itemId != null) host.playChannel(Db.CAT_RECENT, itemId);
                    else host.hint("Esse canal não está mais na lista.");
                } else if (m != null) host.playVod(m);
            });
        }));
        card.setOnLongClickListener(v -> {
            host.openPopup(new ConfirmScreen(c, host, "Remover " + name + " do histórico?", "Remover", () -> Bg.run(() -> {
                Db.get(c).removeHistory(skey);
                Bg.ui(() -> {
                    host.refreshAll();
                    loadHistory();
                });
            })));
            return true;
        });
        return card;
    }

    /** "agora", "há 5 min", "há 3 h", "ontem", "12/11". */
    private static String ago(long ts) {
        long d = System.currentTimeMillis() - ts;
        if (d < 60_000) return "agora";
        if (d < 3_600_000) return "há " + d / 60_000 + " min";
        if (d < 86_400_000) return "há " + d / 3_600_000 + " h";
        if (d < 2 * 86_400_000L) return "ontem";
        return new java.text.SimpleDateFormat("dd/MM", java.util.Locale.getDefault()).format(new java.util.Date(ts));
    }

    // ---------- várias listas ----------

    private void buildProfiles() {
        profilesPanel = panel("Listas", "Suas listas " + here("n"));
        TextView t = Theme.text(c, "Cada lista guarda seus próprios favoritos e o Continuar Assistindo. Trocar é instantâneo.",
                Theme.T_CAPTION + 1, Theme.TEXT3, Theme.REG);
        t.setSingleLine(false);
        profilesPanel.addView(t, lp(-1, 8));
        String active = Profiles.active(c);
        java.util.List<String> ids = Profiles.all(c);
        LinearLayout r = null;
        int n = 0;
        for (String id : ids) {
            if (n % 2 == 0) {
                r = row();
                profilesPanel.addView(r, lp(-2, n == 0 ? 18 : 12));
            }
            boolean on = id.equals(active);
            GlassButton b = new GlassButton(c, (on ? "\u2713\u2002" : "") + Profiles.label(c, id));
            b.setAlpha(on ? 1f : 0.75f);
            b.setOnClickListener(v -> host.switchProfile(id));
            addButton(r, b);
            n++;
        }
        LinearLayout actions = row();
        GlassButton add = new GlassButton(c, "+ Adicionar outra lista");
        add.setOnClickListener(v -> host.switchProfile(null));
        addButton(actions, add);
        if (ids.size() > 1) {
            GlassButton del = new GlassButton(c, "Remover esta lista");
            del.setOnClickListener(v -> {
                if (!confirmRemove) {
                    confirmRemove = true;
                    del.setText("Toque de novo para remover");
                    host.hint("Isso apaga esta lista, os favoritos e o histórico dela " + here("d") + ".");
                    del.postDelayed(() -> {
                        confirmRemove = false;
                        del.setText("Remover esta lista");
                    }, 5000);
                    return;
                }
                host.removeProfile();
            });
            addButton(actions, del);
        }
        profilesPanel.addView(actions, lp(-2, 18));
    }

    // ---------- formulário ----------

    private void buildForm() {
        formPanel = panel("Adicionar lista", "Xtream Codes ou M3U");
        TextView help = Theme.text(c, "Os dados ficam só " + here("n") + ". Dica: dá para preencher pelo notebook com configurar-player.ps1.",
                Theme.T_CAPTION + 1, Theme.TEXT3, Theme.REG);
        help.setSingleLine(false);
        formPanel.addView(help, lp(-1, 8));

        LinearLayout seg = row();
        xtreamTab = new GlassButton(c, "Xtream Codes");
        m3uTab = new GlassButton(c, "Link M3U");
        addButton(seg, xtreamTab);
        addButton(seg, m3uTab);
        formPanel.addView(seg, lp(-2, 18));
        xtreamTab.setOnClickListener(v -> setMode(true));
        m3uTab.setOnClickListener(v -> setMode(false));

        server = new GlassField(c, "Servidor (ex.: http://servidor.com:8080)", false);
        user = new GlassField(c, "Usuário", false);
        pass = new GlassField(c, "Senha", true);
        m3u = new GlassField(c, "Link da lista M3U / M3U8", false);
        formPanel.addView(server, lp(-1, 18));
        formPanel.addView(user, lp(-1, 10));
        formPanel.addView(pass, lp(-1, 10));
        formPanel.addView(m3u, lp(-1, 18));
        server.setText(Store.server(c));
        user.setText(Store.user(c));
        m3u.setText(Store.m3u(c));

        enter = new GlassButton(c, "Entrar e baixar a lista");
        formPanel.addView(enter, lp(-2, 20));
        enter.setOnClickListener(v -> submit());
        setMode(!Store.M3U.equals(Store.type(c)));
    }

    private void setMode(boolean xtream) {
        xtreamMode = xtream;
        server.setVisibility(xtream ? View.VISIBLE : View.GONE);
        user.setVisibility(xtream ? View.VISIBLE : View.GONE);
        pass.setVisibility(xtream ? View.VISIBLE : View.GONE);
        m3u.setVisibility(xtream ? View.GONE : View.VISIBLE);
        xtreamTab.setAlpha(xtream ? 1f : 0.6f);
        m3uTab.setAlpha(xtream ? 0.6f : 1f);
    }

    private void submit() {
        if (host.syncing()) {
            host.hint("Aguarde: a lista ainda está sendo baixada.");
            return;
        }
        if (xtreamMode) {
            if (server.value().isEmpty() || user.value().isEmpty()) {
                host.hint("Preencha servidor e usuário.");
                return;
            }
            Store.saveXtream(c, server.value(), user.value(), pass.value());
        } else {
            String url = m3u.value();
            if (url.isEmpty()) {
                host.hint("Cole o link da lista M3U.");
                return;
            }
            String[] x = Store.xtreamFromM3u(url);
            if (x != null) {
                // Link do tipo get.php?username=...: usa a API Xtream, que traz capas e EPG.
                Store.saveXtream(c, x[0], x[1], x[2]);
                host.hint("Link Xtream reconhecido: usando a API completa.");
            } else {
                Store.saveM3u(c, url);
            }
        }
        pass.setText("");
        Bg.run(() -> {
            Db.get(c).clearCatalog();
            Bg.ui(host::sync);
        });
    }

    // ---------- reprodução ----------

    private void buildPlayback() {
        LinearLayout p = panel("Reprodução", "Canais ao vivo");
        TextView t = Theme.text(c, "MPEG-TS costuma abrir mais rápido. Use HLS se algum canal travar ou não abrir.",
                Theme.T_CAPTION + 1, Theme.TEXT3, Theme.REG);
        t.setSingleLine(false);
        p.addView(t, lp(-1, 8));
        LinearLayout r = row();
        fmtTs = new GlassButton(c, "MPEG-TS (.ts)");
        fmtHls = new GlassButton(c, "HLS (.m3u8)");
        addButton(r, fmtTs);
        addButton(r, fmtHls);
        p.addView(r, lp(-2, 18));
        fmtTs.setOnClickListener(v -> setFormat("ts"));
        fmtHls.setOnClickListener(v -> setFormat("m3u8"));
    }

    private void setFormat(String ext) {
        if (ext.equals(Store.liveExt(c))) return;
        Store.setLiveExt(c, ext);
        refreshState();
        if (Store.XTREAM.equals(Store.type(c))) {
            host.hint("Formato trocado. Atualizando a lista de canais…");
            host.sync();
        }
    }

    // ---------- timer e automático ----------

    /** Uma fileira de opções exclusivas gravada num int de Prefs. */
    private void choice(LinearLayout p, String key, int current, String[] labels, int[] values) {
        LinearLayout r = row();
        java.util.List<GlassButton> bs = new java.util.ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            GlassButton b = chip(labels[i]);
            mark(b, labels[i], values[i] == current);
            final int v = values[i];
            b.setOnClickListener(x -> {
                Prefs.set(c, key, v);
                for (int k = 0; k < bs.size(); k++) mark(bs.get(k), labels[k], values[k] == v);
            });
            bs.add(b);
            addButton(r, b);
        }
        p.addView(r, lp(-2, 16));
    }

    private void buildTimer() {
        LinearLayout p = panel("Timer", "Tem alguém assistindo?");
        note(p, "Com o vídeo pausado por esse tempo, aparece a pergunta. Sem resposta em 5 minutos, o vídeo fecha e a TV "
                + "fica livre para entrar em repouso.");
        choice(p, "idle_min", Prefs.idleMinutes(c), new String[] {"Desligado", "15 min", "30 min", "60 min"}, new int[] {0, 15, 30, 60});
        LinearLayout q = panel("Séries", "Próximo episódio automático");
        note(q, "No fim do episódio, o próximo começa sozinho depois de 10 segundos (OK começa na hora, Voltar cancela).");
        toggle(q, null, Prefs.autoNext(c), on -> {
            Prefs.set(c, "auto_next", on ? 1 : 0);
            refreshCards();
        });
        LinearLayout w = panel("Filmes e séries", "Marcar como assistido");
        note(w, "Depois de ver essa parte do filme ou episódio, ele fica marcado como assistido e sai do Continuar Assistindo. "
                + "Segurar OK num episódio também marca ou desmarca.");
        choice(w, "seen_pct", Prefs.seenPct(c), new String[] {"85%", "91%", "95%", "Só no fim"}, new int[] {85, 91, 95, 0});
        LinearLayout n = panel("Lista", "Atualizar de madrugada");
        note(n, "Por volta das 4h a lista é baixada de novo, para a TV já abrir com os lançamentos e o guia do dia.");
        toggle(n, null, Prefs.nightly(c), on -> {
            Prefs.set(c, "nightly", on ? 1 : 0);
            com.lumen.play.util.Nightly.schedule(c);
        });
    }

    // ---------- capas (como no iPad) ----------

    private void buildArt() {
        LinearLayout p = panel("Capas", "Pôster e imagem grande da página");
        note(p, "Sem capa ou sem imagem larga no provedor, o app procura no TMDB (com a sua chave), no TVmaze (séries), "
                + "na Wikipédia e na Apple. Para escolher uma capa à mão, segure OK num título e escolha Trocar capa; "
                + "a escolhida não é trocada pela atualização.");
        LinearLayout accountPanel = p;
        // Só as capas da Minha Lista: rápido, sem baixar a lista inteira.
        GlassButton arts = new GlassButton(c, "Atualizar capas da Minha Lista");
        LinearLayout r2 = row();
        addButton(r2, arts);
        accountPanel.addView(r2, lp(-2, 16));
        arts.setOnClickListener(v -> {
            if (artsRunning) return;
            artsRunning = true;
            arts.setText("Atualizando capas…");
            Bg.net(() -> {
                int[] res = com.lumen.play.data.Sync.refreshMyListArt(c);
                com.lumen.play.util.Images.clearMemory();
                Bg.ui(() -> {
                    artsRunning = false;
                    arts.setText("Atualizar capas da Minha Lista");
                    host.hint(res[0] == 0 ? "A Minha Lista está vazia (ou a lista não é Xtream)."
                            : res[1] + " de " + res[0] + " capas atualizadas em alta.");
                    host.refreshAll();
                });
            });
        });
        LinearLayout k = panel("TMDB", "Chave pessoal (opcional)");
        tmdbNote = note(k, "");
        GlassButton kb = new GlassButton(c, "");
        tmdbBtn = kb;
        LinearLayout r3 = row();
        addButton(r3, kb);
        k.addView(r3, lp(-2, 16));
        kb.setOnClickListener(v -> host.openPopup(new InputScreen(c, host, "Chave do TMDB (v3)", Prefs.tmdbKey(c), val -> {
            Prefs.setTmdbKey(c, val);
            host.hint(val == null || val.trim().isEmpty() ? "Chave do TMDB removida" : "Chave do TMDB salva");
            refreshState();
        })));
    }

    private TextView tmdbNote;
    private GlassButton tmdbBtn;

    // ---------- ocultos ----------

    private LinearLayout hiddenList;
    private TextView hiddenEmpty;

    private void buildHidden() {
        LinearLayout p = panel("Ocultos", "Canais e categorias ocultos");
        note(p, "Para ocultar, segure OK num canal ou numa categoria. Aqui, OK mostra o item de novo.");
        hiddenList = new LinearLayout(c);
        hiddenList.setOrientation(LinearLayout.VERTICAL);
        hiddenList.setClipChildren(false);
        hiddenList.setClipToPadding(false);
        p.addView(hiddenList, lp(-1, 14));
        hiddenEmpty = note(p, "Nada oculto.");
    }

    private void loadHidden() {
        Bg.run(() -> {
            java.util.List<String[]> rows = Db.get(c).hiddenList();
            Bg.ui(() -> {
                hiddenList.removeAllViews();
                hiddenEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                for (String[] h : rows) {
                    String type = "cat".equals(h[1]) ? "CATEGORIA" : Db.LIVE.equals(h[0]) ? "CANAL" : "TÍTULO";
                    String where = Db.LIVE.equals(h[0]) ? "TV ao Vivo" : Db.SERIES.equals(h[0]) ? "Séries" : "Filmes";
                    GlassButton b = chip(type + "  ·  " + (h[3] == null ? h[2] : h[3]) + "  ·  " + where);
                    b.setOnClickListener(v -> Bg.run(() -> {
                        Db.get(c).setHidden(h[0], h[1], h[2], h[3], false);
                        Bg.ui(() -> {
                            host.hint((h[3] == null ? "Item" : h[3]) + " voltou a aparecer.");
                            host.refreshAll();
                            boolean had = hiddenList.hasFocus();
                            loadHidden();
                            if (had) hiddenList.post(() -> {
                                if (hiddenList.getChildCount() > 0) hiddenList.getChildAt(0).requestFocus();
                                else { View f = sectionFocus(); if (f != null) f.requestFocus(); }
                            });
                        });
                    }));
                    hiddenList.addView(b, lp(-2, hiddenList.getChildCount() == 0 ? 0 : 10));
                }
            });
        });
    }

    // ---------- sincronizar com o iPad ----------

    private LinearLayout lanList;
    private TextView lanEmpty;

    private void buildLanSync() {
        LinearLayout p = panel("Sincronização com iPhone e iPad", "Listas e histórico iguais em todos");
        note(p, "Minha Lista, Já assistidos, onde parou em cada título, joinhas e canais favoritos de cada pessoa ficam "
                + "iguais no iPhone, no iPad e " + here("n") + ". Acontece sozinho quando os apps estão abertos na mesma rede Wi-Fi, só com "
                + "aparelhos pareados e com a mesma conta. As pessoas são ligadas pelo nome.");
        note(p, "Para parear: no iPhone ou iPad, Ajustes › Sincronização com TV › Parear com uma TV. O código aparece aqui na tela.");
        TextView l = Theme.text(c, "Aparelhos pareados", Theme.T_CAPTION + 1, Theme.TEXT2, Theme.SEMI);
        p.addView(l, lp(-2, 18));
        lanList = new LinearLayout(c);
        lanList.setOrientation(LinearLayout.VERTICAL);
        lanList.setClipChildren(false);
        lanList.setClipToPadding(false);
        p.addView(lanList, lp(-1, 10));
        lanEmpty = note(p, "Nenhum ainda.");
    }

    /** Card da galeria: quando cada aparelho sincronizou ("iPhone há 2 h · iPad há 3 dias"). */
    private void syncCard() {
        org.json.JSONObject d = com.lumen.play.util.LanSync.devices(c);
        java.util.List<String> ids = com.lumen.play.util.LanSync.byLast(d);
        if (ids.isEmpty()) {
            setSub("sync", "Com o iPhone e o iPad: Minha Lista e histórico iguais");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String id : ids.subList(0, Math.min(2, ids.size()))) {
            org.json.JSONObject o = d.optJSONObject(id);
            long last = o.optLong("last");
            if (sb.length() > 0) sb.append(" · ");
            sb.append(o.optString("name", "iPad")).append(' ')
                    .append(last > 0 ? com.lumen.play.util.LanSync.since(last, System.currentTimeMillis()) : "ainda não sincronizou");
        }
        if (ids.size() > 2) sb.append(" · mais ").append(ids.size() - 2);
        setSub("sync", sb.toString());
    }

    /** Um aparelho acabou de sincronizar: atualiza as horas na tela, sem mexer no foco. */
    public void lanSynced() {
        syncCard();
        if ("sync".equals(open)) loadLanSync();
    }

    private void loadLanSync() {
        org.json.JSONObject d = com.lumen.play.util.LanSync.devices(c);
        java.util.List<String> ids = com.lumen.play.util.LanSync.byLast(d);
        View f = lanList.findFocus();
        Object focused = f == null ? null : f.getTag();
        lanList.removeAllViews();
        lanEmpty.setVisibility(ids.isEmpty() ? View.VISIBLE : View.GONE);
        syncCard();
        for (String id : ids) {
            org.json.JSONObject o = d.optJSONObject(id);
            long last = o.optLong("last");
            String name = o.optString("name", "iPad");
            com.lumen.play.design.FocusCard b = new com.lumen.play.design.FocusCard(c, Theme.R_CARD);
            b.setFill(0x14FFFFFF, 0xE62A2A30);
            b.focusScale = 1.02f;
            LinearLayout r = row();
            r.setPadding(Theme.dp(20), Theme.dp(14), Theme.dp(20), Theme.dp(14));
            LinearLayout tx = new LinearLayout(c);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.addView(Theme.text(c, name, Theme.T_HEADLINE, Theme.TEXT, Theme.BOLD));
            tx.addView(Theme.text(c, last > 0 ? "Sincronizado pela última vez " + com.lumen.play.util.LanSync.since(last, System.currentTimeMillis())
                    + " · " + com.lumen.play.util.LanSync.stamp(last) : "Ainda não sincronizou", Theme.T_BODY, Theme.TEXT2, Theme.MED), lp(-2, 3));
            r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            r.addView(Theme.text(c, "OK esquece", Theme.T_CAPTION + 1, Theme.TEXT3, Theme.MED));
            b.addView(r, new FrameLayout.LayoutParams(-1, -2));
            b.setTag(id);
            b.setContentDescription(name);
            b.setOnClickListener(v -> host.openPopup(new ConfirmScreen(c, host, "Esquecer " + name + "? Para sincronizar de novo, "
                    + "pareie outra vez com um código.", "Esquecer", () -> {
                com.lumen.play.util.LanSync.forget(c, id);
                loadLanSync();
                host.hint(name + " esquecido.");
            })));
            lanList.addView(b, lp(-1, lanList.getChildCount() == 0 ? 0 : 10));
            if (id.equals(focused)) b.requestFocus();
        }
    }

    private LinearLayout homeRows;

    private void buildHomeLayout() {
        LinearLayout p = panel("Início", "Organizar as fileiras");
        note(p, "Vale para a pessoa que está usando agora. ▲ ▼ mudam a ordem; OK no nome mostra ou oculta a fileira.");
        homeRows = new LinearLayout(c);
        homeRows.setOrientation(LinearLayout.VERTICAL);
        homeRows.setClipChildren(false);
        homeRows.setClipToPadding(false);
        p.addView(homeRows, lp(-1, 14));
        GlassButton reset = new GlassButton(c, "Voltar ao padrão");
        LinearLayout r = row();
        addButton(r, reset);
        p.addView(r, lp(-2, 18));
        reset.setOnClickListener(v -> {
            com.lumen.play.data.HomeLayout.reset(c);
            loadHomeRows(null, 0);
            host.refreshAll();
            host.hint("Início voltou à ordem padrão.");
        });
        loadHomeRows(null, 0);
    }

    /** Monta a lista; focusKey/focusCol devolvem o foco ao mesmo botão depois de mover ou esconder. */
    private void loadHomeRows(String focusKey, int focusCol) {
        homeRows.removeAllViews();
        java.util.Set<String> hid = com.lumen.play.data.HomeLayout.hidden(c);
        java.util.List<String> order = com.lumen.play.data.HomeLayout.order(c);
        for (int i = 0; i < order.size(); i++) {
            final String key = order.get(i);
            boolean hidden = hid.contains(key);
            LinearLayout r = row();
            GlassButton up = chip("▲");
            GlassButton down = chip("▼");
            GlassButton name = chip((hidden ? "◌  " : "●  ") + com.lumen.play.data.HomeLayout.label(key)
                    + (hidden ? "  ·  oculta" : ""));
            name.setAlpha(hidden ? 0.6f : 1f);
            up.setEnabled(i > 0);
            up.setFocusable(i > 0);
            up.setAlpha(i > 0 ? 1f : 0.35f);
            down.setEnabled(i < order.size() - 1);
            down.setFocusable(i < order.size() - 1);
            down.setAlpha(i < order.size() - 1 ? 1f : 0.35f);
            up.setOnClickListener(v -> {
                com.lumen.play.data.HomeLayout.move(c, key, -1);
                loadHomeRows(key, 0);
                host.refreshAll();
            });
            down.setOnClickListener(v -> {
                com.lumen.play.data.HomeLayout.move(c, key, 1);
                loadHomeRows(key, 1);
                host.refreshAll();
            });
            name.setOnClickListener(v -> {
                boolean h = com.lumen.play.data.HomeLayout.toggleHidden(c, key);
                host.hint(com.lumen.play.data.HomeLayout.label(key) + (h ? " oculta no Início" : " voltou ao Início"));
                loadHomeRows(key, 2);
                host.refreshAll();
            });
            addButton(r, up);
            addButton(r, down);
            addButton(r, name);
            homeRows.addView(r, lp(-2, i == 0 ? 0 : 10));
            if (key.equals(focusKey)) {
                View target = focusCol == 0 ? up : focusCol == 1 ? down : name;
                if (!target.isEnabled()) target = name;
                final View t = target;
                homeRows.post(t::requestFocus);
            }
        }
    }

    private void buildNotebook() {
        LinearLayout p = panel("Pelo notebook", "Sem digitar no controle");
        TextView t = Theme.text(c, "Na pasta C:\\Lumen rode  .\\configurar-player.ps1  e responda servidor, usuário e senha "
                + "(ou o link M3U). O app recebe tudo pela rede local e baixa a lista sozinho.",
                Theme.T_BODY, Theme.TEXT2, Theme.REG);
        t.setSingleLine(false);
        t.setLineSpacing(Theme.dp(3), 1f);
        p.addView(t, lp(-1, 10));
    }

    // ---------- estado ----------

    private void refreshState() {
        refreshCards();
        boolean conf = Store.configured(c);
        accountPanel.setVisibility(conf ? View.VISIBLE : View.GONE);
        // Lista nova ainda sem dados: mostra as outras para poder voltar.
        profilesPanel.setVisibility(conf || Profiles.all(c).size() > 1 ? View.VISIBLE : View.GONE);
        formPanel.setVisibility(conf ? View.GONE : View.VISIBLE);
        if (conf) {
            String src = Store.XTREAM.equals(Store.type(c))
                    ? Store.user(c) + " @ " + android.net.Uri.parse(Store.server(c)).getHost()
                    : "Lista M3U";
            String acc = Store.account(c);
            long last = Store.lastSync(c);
            accountText.setText(src + (acc.isEmpty() ? "" : "\n" + acc)
                    + (last > 0 ? "\nAtualizada " + DateUtils.getRelativeTimeSpanString(last).toString().toLowerCase() : ""));
            Bg.run(() -> {
                Db db = Db.get(c);
                int live = db.count(Db.LIVE), vod = db.count(Db.VOD), ser = db.count(Db.SERIES);
                Bg.ui(() -> countsText.setText(live + " canais · " + vod + " filmes · " + ser + " séries"));
            });
        }
        boolean ts = "ts".equals(Store.liveExt(c));
        fmtTs.setAlpha(ts ? 1f : 0.6f);
        fmtHls.setAlpha(ts ? 0.6f : 1f);
        fmtTs.setText(ts ? "\u2713\u2002MPEG-TS (.ts)" : "MPEG-TS (.ts)");
        fmtHls.setText(ts ? "HLS (.m3u8)" : "\u2713\u2002HLS (.m3u8)");
    }

    @Override public View view() { return root; }

    @Override
    public View defaultFocus() {
        if (!Store.configured(c) && open == null) openSection("lista");
        if (open != null) {
            View f = sectionFocus();
            if (f != null) return f;
        }
        return cards.values().isEmpty() ? root : cards.get(pages.keySet().iterator().next());
    }

    @Override
    public boolean onBack() {
        if ("lista".equals(open) && Store.configured(c) && formPanel.getVisibility() == View.VISIBLE) {
            formPanel.setVisibility(View.GONE);
            refresh.requestFocus();
            return true;
        }
        if (open != null) {
            closeSection();
            return true;
        }
        return false;
    }

    @Override
    public void onShow() {
        refreshState();
        host.setNavHidden(root.getScrollY() > Theme.dp(24));
        onSyncProgress(host.syncStatus(), host.syncing());
    }

    @Override public void onHide() { host.setNavHidden(false); }

    @Override
    public void onCatalogChanged() {
        refreshState();
        View f = root.findFocus();
        boolean inUsers = f != null && isIn(usersPanel, f);
        fillUsers();
        if (inUsers && firstUser != null) firstUser.requestFocus();
    }

    private static boolean isIn(View parent, View v) {
        while (v != null) {
            if (v == parent) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    @Override
    public void onSyncProgress(String s, boolean running) {
        status.setText(s);
        status.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
        enter.setEnabled(!running);
        refresh.setEnabled(!running);
        enter.setAlpha(running ? 0.5f : 1f);
        refresh.setAlpha(running ? 0.5f : 1f);
    }
}
