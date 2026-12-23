package com.lumen.play.screens;

import android.content.Context;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.lumen.play.data.Db;
import com.lumen.play.design.CatSearch;
import com.lumen.play.design.GlassButton;
import com.lumen.play.design.Theme;
import com.lumen.play.util.Bg;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Escolher categorias que viram fileiras no Início: Filmes, Séries ou TV ao Vivo; OK marca/desmarca (★). */
public final class CategoryPicker implements Screen {
    private static final String[] KINDS = {Db.VOD, Db.SERIES, Db.LIVE};
    private static final String[] LABELS = {"Filmes", "Séries", "TV ao Vivo"};

    private final Context c;
    private final Host host;
    private final FrameLayout root;
    private final ListView list;
    private final CatSearch search;
    private final Adapter adapter = new Adapter();
    private final GlassButton[] tabs = new GlassButton[3];
    private final Set<String> on = new HashSet<>();
    private String kind = Db.VOD;

    public CategoryPicker(Context ctx, Host host) {
        this.c = ctx;
        this.host = host;
        root = new FrameLayout(c);
        root.setBackgroundColor(0xF20A0A0C);
        root.setClickable(true);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(Theme.dp(Theme.EDGE), Theme.dp(40), Theme.dp(Theme.EDGE), Theme.dp(28));
        root.addView(col, new FrameLayout.LayoutParams(Theme.dp(620), -1, Gravity.CENTER_HORIZONTAL));

        col.addView(Theme.sheetHead(c, "Categorias no Início", "OK marca ★ e a categoria vira uma fileira no Início. Voltar fecha.", 480),
                new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(c);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        for (int i = 0; i < 3; i++) {
            GlassButton b = new GlassButton(c, LABELS[i]);
            final String k = KINDS[i];
            b.setOnClickListener(v -> select(k));
            b.setOnFocusChangeListener((v, f) -> { if (f) select(k); });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) bl.leftMargin = Theme.dp(10);
            row.addView(b, bl);
            tabs[i] = b;
        }
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = Theme.dp(18);
        rl.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(row, rl);

        list = new ListView(c);
        list.setDivider(null);
        list.setDividerHeight(Theme.dp(4));
        list.setVerticalScrollBarEnabled(false);
        list.setSelector(Theme.listSelector(12));
        list.setCacheColorHint(0);
        list.setPadding(Theme.dp(8), Theme.dp(8), Theme.dp(8), Theme.dp(8));
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        search = new CatSearch(c, list, (l, filtering) -> {
            adapter.set(l);
            list.setSelection(0);
        });
        LinearLayout panel = CatSearch.column(c, search, list);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, 0, 1f);
        pl.topMargin = Theme.dp(16);
        col.addView(panel, pl);

        list.setOnItemClickListener((p, v, pos, id) -> toggle(pos));
        select(Db.VOD);
    }

    private void select(String k) {
        if (k.equals(kind) && adapter.getCount() > 0) return;
        kind = k;
        for (int i = 0; i < 3; i++) tabs[i].setOn(KINDS[i].equals(k));
        Bg.run(() -> {
            Db db = Db.get(c);
            List<String[]> l = new ArrayList<>();
            try (Cursor cu = db.categories(k)) {
                while (cu.moveToNext()) l.add(new String[] {cu.getString(1), cu.getString(2)});
            }
            Set<String> f = new HashSet<>();
            for (String[] x : db.favCategories()) if (x[0].equals(k)) f.add(x[1]);
            Bg.ui(() -> {
                if (!k.equals(kind)) return;
                on.clear();
                on.addAll(f);
                search.setText("");
                search.setAll(l, 0);
            });
        });
    }

    private void toggle(int pos) {
        if (pos < 0 || pos >= adapter.getCount()) return;
        String[] it = adapter.get(pos);
        final String k = kind;
        Bg.run(() -> {
            boolean now = Db.get(c).toggleFavCat(k, it[0]);
            Bg.ui(() -> {
                if (now) on.add(it[0]);
                else on.remove(it[0]);
                adapter.notifyDataSetChanged();
                host.hint(now ? "★  " + it[1] + " no Início" : it[1] + " saiu do Início");
            });
        });
    }

    private final class Adapter extends BaseAdapter {
        private List<String[]> items = new ArrayList<>();

        void set(List<String[]> l) {
            items = l;
            notifyDataSetChanged();
        }

        String[] get(int p) { return items.get(p); }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int p) { return items.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            TextView t = (TextView) v;
            if (t == null) {
                t = Theme.text(c, "", Theme.T_BODY, Theme.TEXT2, Theme.MED);
                t.setPadding(Theme.dp(16), Theme.dp(12), Theme.dp(16), Theme.dp(12));
            }
            String[] it = items.get(pos);
            boolean f = on.contains(it[0]);
            t.setText(f ? Theme.starred(it[1]) : "☆  " + it[1]);
            t.setTextColor(f ? Theme.TEXT : Theme.TEXT2);
            t.setTypeface(f ? Theme.BOLD : Theme.MED);
            return t;
        }
    }

    @Override public View view() { return root; }
    @Override public View defaultFocus() { return tabs[0]; }
    @Override public boolean onBack() {
        if (!search.hasFocus()) return false;
        search.clear(); // limpa e recolhe para a lupa
        list.requestFocus();
        return true;
    }
    @Override public void onShow() {}
    @Override public void onHide() {}
}
