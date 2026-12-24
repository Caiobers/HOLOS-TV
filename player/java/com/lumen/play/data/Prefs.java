package com.lumen.play.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;

import com.lumen.play.design.Theme;

/** Preferências da TV inteira (valem para todas as listas e pessoas): legendas, idioma e controle parental. */
public final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    // ---------- capas ----------

    /** Chave pessoal (grátis) do TMDB, opcional, como no iPad: capas e fundos largos em alta. Fica só nesta TV. */
    public static String tmdbKey(Context c) { return sp(c).getString("tmdb_key", ""); }
    public static void setTmdbKey(Context c, String k) { sp(c).edit().putString("tmdb_key", k == null ? "" : k.trim()).apply(); }

    // ---------- Filmes e Séries ----------

    /** Ordem dos títulos (Db.SORT_*), de cada pessoa, separada para filmes e séries. */
    public static int catSort(Context c, String kind) { return sp(c).getInt("cat_sort_" + kind + "_" + Users.active(c), 0); }
    public static void setCatSort(Context c, String kind, int v) { set(c, "cat_sort_" + kind + "_" + Users.active(c), v); }

    // ---------- legendas ----------

    public static final String[] SUB_COLORS = {"Branca", "Amarela", "Ciano", "Verde"};
    private static final int[] SUB_COLOR_VALUES = {0xFFFFFFFF, 0xFFFFE14D, 0xFF64E8FF, 0xFF7CFF8A};
    public static final String[] SUB_SIZES = {"Pequena", "Média", "Grande", "Muito grande"};
    private static final float[] SUB_SIZE_SP = {17, 22, 28, 35};
    public static final String[] SUB_FONTS = {"Padrão", "Inter", "Serifada", "Mono"};
    public static final String[] SUB_BGS = {"Sombra", "Caixa escura", "Nenhum"};

    public static int subColor(Context c) { return sp(c).getInt("sub_color", 0); }
    public static int subSize(Context c) { return sp(c).getInt("sub_size", 1); }
    public static int subFont(Context c) { return sp(c).getInt("sub_font", 1); }
    public static int subBg(Context c) { return sp(c).getInt("sub_bg", 1); }
    public static void set(Context c, String key, int v) { sp(c).edit().putInt(key, v).apply(); }

    public static int subColorValue(Context c) { return SUB_COLOR_VALUES[subColor(c) % SUB_COLOR_VALUES.length]; }
    public static float subSizeSp(Context c) { return SUB_SIZE_SP[subSize(c) % SUB_SIZE_SP.length]; }
    public static Typeface subTypeface(Context c) {
        switch (subFont(c)) {
            case 0: return Typeface.create("sans-serif", Typeface.BOLD);
            case 2: return Typeface.create(Typeface.SERIF, Typeface.BOLD);
            case 3: return Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            default: return Theme.SEMI;
        }
    }

    // ---------- idioma de áudio e legendas ----------

    public static final String[] LANG_NAMES = {"Português", "Inglês", "Espanhol", "Original do vídeo"};
    /** Mesmos índices de LANG_NAMES, com o texto do áudio (dublado quando houver). */
    public static final String[] AUDIO_NAMES = {"Português (dublado quando houver)", "Inglês", "Espanhol", "Original do vídeo"};
    private static final String[] LANG_CODES = {"pt", "en", "es", null};

    /** Minutos com o vídeo pausado até perguntar "Tem alguém assistindo?" (0 = desligado). Padrão 15. */
    public static int idleMinutes(Context c) { return sp(c).getInt("idle_min", 15); }
    /** Próximo episódio começa sozinho depois da contagem de 10 s. */
    public static boolean autoNext(Context c) { return sp(c).getInt("auto_next", 1) == 1; }
    /** Porcentagem vista a partir da qual filme/episódio vira "Já assistido" sozinho (0 = desligado). Padrão 91. */
    public static int seenPct(Context c) { return sp(c).getInt("seen_pct", 91); }
    /** Atualizar a lista sozinho de madrugada (por volta das 4h). */
    public static boolean nightly(Context c) { return sp(c).getInt("nightly", 1) == 1; }

    public static int audioLang(Context c) { return sp(c).getInt("audio_lang", 0); }
    public static int subLang(Context c) { return sp(c).getInt("sub_lang", 0); }
    /** null = deixar o padrão do vídeo. */
    public static String audioLangCode(Context c) { return LANG_CODES[audioLang(c) % LANG_CODES.length]; }
    public static String subLangCode(Context c) { return LANG_CODES[subLang(c) % LANG_CODES.length]; }
    /** Liga a legenda sozinha quando existe no idioma escolhido. */
    public static boolean subsAuto(Context c) { return sp(c).getBoolean("subs_auto", false); }
    public static void setSubsAuto(Context c, boolean on) { sp(c).edit().putBoolean("subs_auto", on).apply(); }

    // ---------- controle parental ----------

    private static boolean unlocked;

    public static boolean parentalOn(Context c) { return !sp(c).getString("pin", "").isEmpty(); }
    public static boolean checkPin(Context c, String pin) { return pin != null && pin.equals(sp(c).getString("pin", "")); }
    public static void setPin(Context c, String pin) {
        sp(c).edit().putString("pin", pin == null ? "" : pin).commit();
        unlocked = false;
    }
    /** Conteúdo adulto escondido agora? (controle ligado e ainda não desbloqueado nesta abertura do app). */
    public static boolean locked(Context c) { return parentalOn(c) && !unlocked; }
    public static void unlock() { unlocked = true; }
    public static void lock() { unlocked = false; }

    /** Nome de categoria que parece conteúdo adulto. */
    public static boolean adultName(String name) {
        if (name == null) return false;
        String n = " " + Db.norm(name).replaceAll("[^a-z0-9+]+", " ") + " ";
        // Mesma lista do iPad (xtream.js isAdultCat): palavras adultas e plataformas (OnlyFans, Privacy…).
        String[] parts = {"adult", "xxx", "+18", "18+", "+ 18", "18 +", "porn", "erot", "sexy", "sexo", " sex ", "playboy", "hentai",
                "onlyfans", "only fans", "privacy", "fansly", "brazzers", "bangbros", "reality kings", "naughty", "nsfw",
                "hotwife", "hot wife", "camgirl", "webcam", "milf", "xvideos", "pornhub", "redtube", "playmate", "sensual",
                "swing", "fetish", "fetiche", " hot "};
        for (String p : parts) if (n.contains(p)) return true;
        return false;
    }
}
