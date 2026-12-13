package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.design.Cards;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.ArtSearch;
import com.lumen.play.util.Bg;

import java.util.List;

/**
 * "Trocar capa" (como no iPad): procura capas do título em outras fontes e mostra uma grade para escolher
 * pelo controle. A escolhida vale na Minha Lista, no destaque do Início e na página do título, e a
 * atualização automática não a troca. "Capa original" volta à do provedor.
 */
final class ArtPicker implements Screen {
    private static final int COLS = 5;
    private final FrameLayout root;
    private final LinearLayout grid;
    private final TextView status;
    private final GlassButton reset;
    private View first;

    ArtPicker(Context c, Host host, Media m) {
        root = new FrameLayout(c);
        root.setBackgroundColor(0xFF0A0A0C);
        root.setClickable(true);
        root.setFocusable(true); // segura o foco enquanto procura (Voltar fecha)
        root.setDefaultFocusHighlightEnabled(false);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(Theme.dp(Theme.EDGE), Theme.dp(40), Theme.dp(Theme.EDGE), 0);
        col.addView(Theme.eyebrow(c, "TROCAR CAPA"));
        TextView t = Theme.text(c, m.title, Theme.T_LARGE, Theme.TEXT, Theme.BOLD);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Theme.dp(6);
        col.addView(t, tl);
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setClipChildren(false);
        status = Theme.text(c, "Procurando capas…", Theme.T_BODY, Theme.TEXT2, Theme.MED);
        head.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));
        reset = new GlassButton(c, "Capa original");
        reset.setVisibility(View.GONE);
        reset.setOnClickListener(v -> Bg.run(() -> {
            Db.get(c).clearManualArt(m.skey);
            com.lumen.play.data.Sync.fillArt(c, 1);
            Bg.ui(() -> done(host, "Capa original de volta"));
        }));
        head.addView(reset, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Theme.dp(10);
        col.addView(head, hl);

        ScrollView sv = new ScrollView(c);
        sv.setClipChildren(false);
        sv.setClipToPadding(false);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPadding(0, Theme.dp(18), 0, Theme.dp(60));
        grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        sv.addView(grid, new FrameLayout.LayoutParams(-1, -2));
        col.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        final boolean series = Db.SERIES.equals(TitleMenu.favKind(m));
        Bg.net(() -> {
            boolean manual = Db.get(c).manualArt(m.skey) != null;
            List<ArtSearch.Cand> list = ArtSearch.candidates(m.title, series, m.year, com.lumen.play.data.Prefs.tmdbKey(c));
            Bg.ui(() -> show(c, host, m, list, manual));
        });
    }

    /** Monta a grade com as capas achadas. */
    void show(Context c, Host host, Media m, List<ArtSearch.Cand> list, boolean manual) {
        {
            {
                if (manual) reset.setVisibility(View.VISIBLE);
                if (list.isEmpty()) {
                    status.setText("Nenhuma capa encontrada em outras fontes.");
                    if (manual) reset.requestFocus();
                    return;
                }
                status.setText(list.size() + (list.size() == 1 ? " capa encontrada" : " capas encontradas") + ". Escolha uma com OK.");
                LinearLayout row = null;
                for (int i = 0; i < list.size(); i++) {
                    ArtSearch.Cand a = list.get(i);
                    if (i % COLS == 0) {
                        row = new LinearLayout(c);
                        row.setClipChildren(false);
                        row.setClipToPadding(false);
                        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
                        if (i > 0) rl.topMargin = Theme.dp(8);
                        grid.addView(row, rl);
                    }
                    Media fake = new Media(Media.MOVIE, a.img.hashCode(), a.src + (a.wide != null ? " · com fundo" : ""));
                    fake.poster = a.img;
                    Cards.Slot s = Cards.poster(c, fake);
                    s.card.setOnClickListener(v -> Bg.run(() -> {
                        Db.get(c).setManualArt(m.skey, a.img, a.wide);
                        Bg.ui(() -> done(host, "Capa trocada"));
                    }));
                    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
                    if (i % COLS > 0) sl.leftMargin = Theme.dp(34);
                    row.addView(s, sl);
                    if (first == null) {
                        first = s.card;
                        first.requestFocus();
                    }
                }
            }
        }
    }

    private void done(Host host, String msg) {
        host.closePopup();
        host.hint(msg);
        host.refreshAll();
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return first != null ? first : reset.getVisibility() == View.VISIBLE ? reset : root; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
