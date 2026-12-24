package com.lumen.play.design;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ListView;

import com.lumen.play.data.Db;

import java.util.ArrayList;
import java.util.List;

/**
 * Campo "Buscar categoria" no topo da coluna de categorias. Filtra enquanto digita (sem acentos,
 * por palavras: "fil acao" acha "Filmes | Ação"). As primeiras {@code fixed} linhas (Todos, Minha Lista…)
 * ficam sempre. ↓ ou OK no teclado levam o foco para a lista.
 */
public final class CatSearch extends GlassField {
    public interface Sink { void show(List<String[]> list, boolean filtering); }

    private final ListView target;
    private final Sink sink;
    private List<String[]> all = new ArrayList<>();
    private String[] norms = new String[0];
    private int fixed;

    public CatSearch(Context c, ListView target, Sink sink) {
        super(c, "Buscar categoria", false);
        this.target = target;
        this.sink = sink;
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY - 1);
        setPadding(Theme.dp(14), Theme.dp(10), Theme.dp(14), Theme.dp(10));
        compact();
        setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable e) { apply(); }
        });
        setOnEditorActionListener((v, action, e) -> {
            target.requestFocus();
            return true;
        });
        setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN && target.getCount() > 0) {
                target.requestFocus();
                return true;
            }
            return false;
        });
    }

    /** Lista completa: {cid, nome}. */
    public void setAll(List<String[]> list, int fixed) {
        all = list;
        this.fixed = fixed;
        norms = new String[list.size()];
        for (int i = 0; i < list.size(); i++) norms[i] = Db.norm(list.get(i)[1]);
        apply();
    }

    /** A lista completa, sem o filtro. */
    public List<String[]> all() { return all; }

    public boolean filtering() { return value().length() > 0; }

    /** Voltar com texto digitado limpa a busca. true = consumido. */
    public boolean clear() {
        if (!filtering()) return false;
        setText("");
        return true;
    }

    private void apply() {
        String[] words = Db.norm(value()).split("\\s+");
        boolean any = false;
        for (String w : words) if (!w.isEmpty()) any = true;
        if (!any) {
            sink.show(all, false);
            return;
        }
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            if (i < fixed) {
                out.add(all.get(i));
                continue;
            }
            boolean ok = true;
            for (String w : words) if (!w.isEmpty() && !norms[i].contains(w)) { ok = false; break; }
            if (ok) out.add(all.get(i));
        }
        sink.show(out, true);
    }

    /** Coluna de vidro com o campo em cima e a lista embaixo. */
    public static LinearLayout column(Context c, View field, View list) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(Theme.glass(0x8C16161B, Theme.RIM, Theme.R_PANEL));
        col.setPadding(Theme.dp(4), Theme.dp(10), Theme.dp(4), Theme.dp(6));
        col.setClipChildren(true); // nada da lista passa por cima do campo de busca
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
        fl.leftMargin = fl.rightMargin = Theme.dp(8);
        fl.bottomMargin = Theme.dp(2);
        col.addView(field, fl);
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        return col;
    }
}
