package com.lumen.play.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pessoas da casa ("Quem está assistindo?"). Cada uma tem sua Minha Lista, canais favoritos
 * e Continuar Assistindo, em todas as listas IPTV. Valem para a TV inteira.
 */
public final class Users {
    private Users() {}

    /** Criados na primeira abertura; dá para renomear, adicionar e remover em Ajustes. */
    private static final String[] DEFAULTS = {"Caio", "Luana"};
    public static final int[] COLORS = {0xFF0A84FF, 0xFFFF375F, 0xFF30D158, 0xFFFF9F0A, 0xFFBF5AF2, 0xFF64D2FF};

    private static Boolean generic;

    /**
     * Versão "solta" (build-player.ps1 -Solto): sem pessoas pré-criadas. O APK traz o arquivo assets/edition/solto
     * e, no primeiro acesso, o app pede o nome de quem vai usar.
     */
    public static boolean generic(Context c) {
        if (generic == null) {
            boolean g;
            try (java.io.InputStream in = c.getAssets().open("edition/solto")) {
                g = true;
            } catch (java.io.IOException e) {
                g = false;
            }
            generic = g;
        }
        return generic;
    }

    private static SharedPreferences sp(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences("users", Context.MODE_PRIVATE);
        if (!p.contains("ids")) {
            SharedPreferences.Editor e = p.edit();
            String[] names = generic(c) ? new String[] {""} : DEFAULTS;
            StringBuilder ids = new StringBuilder();
            for (int i = 0; i < names.length; i++) {
                String id = "u" + (i + 1);
                if (ids.length() > 0) ids.append(',');
                ids.append(id);
                e.putString("name_" + id, names[i]).putInt("color_" + id, i % COLORS.length);
            }
            if (generic(c)) e.putBoolean("needs_name", true);
            e.putString("ids", ids.toString()).putInt("next", names.length + 1).putString("active", "u1").commit();
        }
        return p;
    }

    /** Primeiro acesso da versão solta: ainda falta dar nome à primeira pessoa. */
    public static boolean needsName(Context c) { return sp(c).getBoolean("needs_name", false); }

    public static List<String> all(Context c) {
        return new ArrayList<>(Arrays.asList(sp(c).getString("ids", "u1").split(",")));
    }

    /** Pessoa fixada na thread: um trabalho em segundo plano é inteiro de quem o começou, mesmo que troquem de pessoa no meio. */
    private static final ThreadLocal<String> PINNED = new ThreadLocal<>();
    private static volatile String now;

    /** Quem está assistindo; dentro de um trabalho de {@link com.lumen.play.util.Bg}, quem estava quando ele foi pedido. */
    public static String active(Context c) {
        String p = PINNED.get();
        return p != null ? p : onScreen(c);
    }

    /** Quem está na tela agora, também dentro de um trabalho em segundo plano. */
    public static String onScreen(Context c) { return now = sp(c).getString("active", "u1"); }

    /** O mesmo trabalho, fixado em quem o pede agora. */
    public static Runnable pin(Runnable r) {
        String p = PINNED.get();
        return as(p != null ? p : now, r);
    }

    /** O trabalho em nome da pessoa id (null = quem estiver ativa na hora). */
    public static Runnable as(String id, Runnable r) {
        return () -> {
            String old = PINNED.get();
            PINNED.set(id);
            try {
                r.run();
            } finally {
                if (old == null) PINNED.remove();
                else PINNED.set(old);
            }
        };
    }

    /**
     * De quem é o título que o celular mandou (person: {name, users: {id desta TV: pessoa}}). Vale o par escolhido em "Parear
     * usuários"; sem ele, o nome. "" = ninguém daqui; null = o celular não disse (versão antiga).
     */
    public static String from(Context c, org.json.JSONObject person, String tvId) {
        if (person == null) return null;
        org.json.JSONObject users = person.optJSONObject("users");
        if (users != null && users.has(tvId)) {
            String id = users.optString(tvId);
            return all(c).contains(id) ? id : "";
        }
        String n = plain(person.optString("name"));
        for (String id : all(c)) if (plain(name(c, id)).equals(n)) return id;
        return "";
    }

    private static String plain(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim().toLowerCase(java.util.Locale.ROOT);
    }

    public static void setActive(Context c, String id) {
        sp(c).edit().putString("active", id).commit();
        now = id;
        com.lumen.play.util.ContinueProvider.changed(c);
    }

    public static String name(Context c, String id) {
        String n = sp(c).getString("name_" + id, "");
        return n.isEmpty() ? "Você" : n;
    }

    public static int color(Context c, String id) { return COLORS[sp(c).getInt("color_" + id, 0) % COLORS.length]; }

    public static int colorIndex(Context c, String id) { return sp(c).getInt("color_" + id, 0) % COLORS.length; }

    public static void setColor(Context c, String id, int index) {
        sp(c).edit().putInt("color_" + id, ((index % COLORS.length) + COLORS.length) % COLORS.length).commit();
    }

    public static void rename(Context c, String id, String name) {
        if (name == null || name.trim().isEmpty()) return;
        sp(c).edit().putString("name_" + id, name.trim()).putBoolean("needs_name", false).commit();
    }

    public static String add(Context c, String name) {
        SharedPreferences p = sp(c);
        int next = p.getInt("next", 3);
        String id = "u" + next;
        List<String> ids = all(c);
        ids.add(id);
        p.edit().putInt("next", next + 1).putString("ids", join(ids))
                .putString("name_" + id, name == null || name.trim().isEmpty() ? "Pessoa " + next : name.trim())
                .putInt("color_" + id, (next - 1) % COLORS.length).commit();
        return id;
    }

    // ---------- foto de perfil (vem do iPhone/iPad pela sincronização) ----------

    /** Quando a foto foi trocada ou removida; 0 = nunca, vale a embutida no app. */
    public static long photoAt(Context c, String id) { return sp(c).getLong("photo_at_" + id, 0); }

    public static java.io.File photoFile(Context c, String id) {
        return new java.io.File(new java.io.File(c.getFilesDir(), "avatars"), id.replaceAll("[^A-Za-z0-9_-]", "") + ".img");
    }

    /** bytes null = foto removida. */
    public static void setPhoto(Context c, String id, byte[] bytes, long at) throws java.io.IOException {
        java.io.File f = photoFile(c, id);
        if (bytes == null) f.delete();
        else {
            f.getParentFile().mkdirs();
            java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) { o.write(bytes); }
            if (!tmp.renameTo(f)) throw new java.io.IOException("foto");
        }
        sp(c).edit().putLong("photo_at_" + id, at).commit();
    }

    /** Remove a pessoa (e os favoritos/histórico dela na lista ativa). Sempre sobra pelo menos uma. */
    public static void remove(Context c, String id) {
        List<String> ids = all(c);
        if (ids.size() <= 1 || !ids.remove(id)) return;
        SharedPreferences.Editor e = sp(c).edit().putString("ids", join(ids)).remove("name_" + id).remove("color_" + id).remove("photo_at_" + id);
        photoFile(c, id).delete();
        if (id.equals(onScreen(c))) e.putString("active", ids.get(0));
        e.commit();
        onScreen(c);
        Db.get(c).clearUser(id);
    }

    /** Pergunta "Quem está assistindo?" ao abrir (padrão: sim, se houver mais de uma pessoa). */
    public static boolean askOnStart(Context c) { return sp(c).getBoolean("ask", true) && all(c).size() > 1; }

    public static void setAskOnStart(Context c, boolean on) { sp(c).edit().putBoolean("ask", on).apply(); }

    private static String join(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String s : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }
}
