package com.lumen.play.screens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.lumen.play.design.Theme;

import java.util.List;
import java.util.function.Consumer;

/**
 * Menu das temporadas, preso à pílula da página da série: cada linha traz os episódios, o tempo total e o quanto já
 * foi visto. Lista longa rola dentro do menu, que abre na temporada atual.
 */
final class SeasonMenu implements Screen {
    static final class Row {
        /** Fora das temporadas (ex.: a ordem dos títulos): o nome da linha; season é só a chave. */
        String label;
        String season, sub;
        /** "Assistida", "4 de 10" ou null. */
        String seen;
        boolean all;
    }

    private static final int W = 380, PAD = 8, MAX_H = 384;
    private final int ROW_H; // só o nome: linha mais baixa
    private final FrameLayout root;
    private final ListView list;

    /** x, top e bottom: a pílula na tela (px). Sem espaço embaixo, abre para cima. */
    SeasonMenu(Context c, Host host, List<Row> rows, String current, int x, int top, int bottom, Consumer<String> pick) {
        ROW_H = rows.get(0).sub == null ? 48 : 58;
        int w = rows.get(0).sub == null ? 260 : W;
        root = new FrameLayout(c);
        root.setBackgroundColor(0x80000000);
        root.setOnClickListener(v -> host.closePopup());
        root.setFocusable(false);
        list = new ListView(c);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setSelector(Theme.listSelector(16));
        list.setCacheColorHint(0);
        list.setPadding(Theme.dp(PAD), Theme.dp(PAD), Theme.dp(PAD), Theme.dp(PAD));
        list.setClipToPadding(false);
        list.setBackground(Theme.glass(0xFC16161B, Theme.RIM, Theme.R_PANEL));
        list.setClipToOutline(true);
        list.setElevation(Theme.dp(16));
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int p) { return rows.get(p); }
            @Override public long getItemId(int p) { return p; }

            @Override
            public View getView(int pos, View v, ViewGroup parent) {
                if (v == null) v = row(c, ROW_H);
                TextView[] t = (TextView[]) v.getTag();
                Row r = rows.get(pos);
                t[0].setText(r.season.equals(current) ? "✓" : "");
                t[1].setText(r.label != null ? r.label : "Temporada " + r.season);
                t[2].setText(r.sub);
                t[2].setVisibility(r.sub == null ? View.GONE : View.VISIBLE);
                t[3].setText(r.seen == null ? "" : r.seen);
                t[3].setTextColor(r.all ? Theme.CURRENT : Theme.TEXT2);
                return v;
            }
        });
        list.setOnItemClickListener((p, v, pos, id) -> {
            host.closePopup();
            pick.accept(rows.get(pos).season);
        });
        int screen = c.getResources().getDisplayMetrics().heightPixels, gap = Theme.dp(10), edge = Theme.dp(24);
        int want = Math.min(Theme.dp(MAX_H), Theme.dp(ROW_H) * rows.size() + Theme.dp(PAD) * 2);
        int below = screen - bottom - gap - edge, above = top - gap - edge;
        boolean up = below < Math.min(want, Theme.dp(220)) && above > below;
        int h = Math.min(want, Math.max(Theme.dp(ROW_H) * 2, up ? above : below));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(Theme.dp(w), h, Gravity.TOP | Gravity.START);
        l.leftMargin = Math.max(edge, Math.min(x, c.getResources().getDisplayMetrics().widthPixels - Theme.dp(w) - edge));
        l.topMargin = up ? top - gap - h : bottom + gap;
        root.addView(list, l);
        // Nasce da pílula.
        list.setPivotX(Theme.dp(60));
        list.setPivotY(up ? h : 0);
        for (int i = 0; i < rows.size(); i++)
            if (rows.get(i).season.equals(current)) list.setSelectionFromTop(i, Math.max(0, (h - Theme.dp(ROW_H)) / 2 - Theme.dp(PAD)));
    }

    private static View row(Context c, int rowH) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Theme.dp(10), 0, Theme.dp(16), 0);
        TextView check = Theme.text(c, "", Theme.T_BODY, Theme.TEXT, Theme.BOLD);
        check.setGravity(Gravity.CENTER);
        r.addView(check, new LinearLayout.LayoutParams(Theme.dp(26), -2));
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView name = Theme.text(c, "", Theme.T_BODY, Theme.TEXT, Theme.BOLD);
        TextView sub = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.MED);
        tx.addView(name);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Theme.dp(3);
        tx.addView(sub, sl);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
        tl.leftMargin = Theme.dp(8);
        r.addView(tx, tl);
        TextView seen = Theme.text(c, "", Theme.T_CAPTION, Theme.TEXT2, Theme.SEMI);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.leftMargin = Theme.dp(12);
        r.addView(seen, nl);
        r.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, Theme.dp(rowH)));
        r.setTag(new TextView[] {check, name, sub, seen});
        return r;
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return list; }
    @Override public boolean onBack() { return false; }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
