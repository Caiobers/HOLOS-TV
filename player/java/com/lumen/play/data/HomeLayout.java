package com.lumen.play.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Ordem das fileiras do Início e quais ficam escondidas, por pessoa. "cats" = categorias favoritas. */
public final class HomeLayout {
    private HomeLayout() {}

    public static final String[] DEFAULT = {"cw", "news", "myser", "myvod", "recs", "vod", "ser", "cats", "other", "ch"};

    public static String label(String key) {
        switch (key) {
            case "cw": return "Continuar Assistindo";
            case "news": return "Novos Episódios";
            case "recs": return "Recomendados";
            case "myser": return "Minhas Séries";
            case "myvod": return "Meus Filmes";
            case "vod": return "Filmes Adicionados Recentemente";
            case "ser": return "Séries Adicionadas Recentemente";
            case "cats": return "Categorias favoritas";
            case "other": return "Canais Favoritos";
            case "ch": return "Canais Assistidos Recentemente";
            default: return key;
        }
    }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("home_layout", Context.MODE_PRIVATE); }

    public static List<String> order(Context c) {
        String s = sp(c).getString("order_" + Users.active(c), null);
        List<String> out = new ArrayList<>();
        if (s != null) for (String k : s.split(",")) if (Arrays.asList(DEFAULT).contains(k) && !out.contains(k)) out.add(k);
        // Fileira nova (de uma versão mais recente do app): entra logo depois da vizinha dela na ordem padrão.
        for (int i = 0; i < DEFAULT.length; i++) {
            if (!out.contains(DEFAULT[i])) out.add(i == 0 ? 0 : out.indexOf(DEFAULT[i - 1]) + 1, DEFAULT[i]);
        }
        return out;
    }

    public static void move(Context c, String key, int delta) {
        List<String> o = order(c);
        int i = o.indexOf(key), j = i + delta;
        if (i < 0 || j < 0 || j >= o.size()) return;
        o.remove(i);
        o.add(j, key);
        sp(c).edit().putString("order_" + Users.active(c), String.join(",", o)).apply();
    }

    public static Set<String> hidden(Context c) {
        return new HashSet<>(sp(c).getStringSet("hidden_" + Users.active(c), new HashSet<>()));
    }

    public static boolean toggleHidden(Context c, String key) {
        Set<String> h = hidden(c);
        boolean nowHidden = !h.remove(key);
        if (nowHidden) h.add(key);
        sp(c).edit().putStringSet("hidden_" + Users.active(c), h).apply();
        return nowHidden;
    }

    public static void reset(Context c) {
        sp(c).edit().remove("order_" + Users.active(c)).remove("hidden_" + Users.active(c)).apply();
    }
}
