package com.lumen.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class Prefs {
    static final String K_BAR = "bar_pos", K_WALL = "wallpaper", K_WALL_STAMP = "wallpaper_stamp",
            K_HDMI = "ps_input", K_CONT = "continue_show", K_FAV = "favorites", K_HIDDEN = "hidden",
            K_IPTV = "iptv_pkg", K_INIT = "initialized", K_SAVER = "screensaver", K_SAVER_4K = "screensaver_4k", K_SPOTIFY = "spotify_widget";

    /** Token do card do PlayStation dentro da lista de favoritos do Dock. */
    static final String PS_TOKEN = "@playstation";

    static final int BAR_RIGHT = 0, BAR_LEFT = 1, BAR_CENTER = 2;
    /** Imagem escolhida no seletor (copiada para files/custom_wallpaper). */
    static final int WALL_FILE = 100;
    /** Imagem enviada via ADB para Android/data/<pacote>/files/wallpaper.jpg. */
    static final int WALL_ADB = 101;
    /** Fundo "Aurora" animado (padrão). */
    static final int WALL_AURORA = 102;

    final SharedPreferences sp;

    Prefs(Context c) { sp = c.getSharedPreferences("lumen", Context.MODE_PRIVATE); }

    int barPos() { return sp.getInt(K_BAR, BAR_RIGHT); }

    void setBarPos(int v) { sp.edit().putInt(K_BAR, v).apply(); }

    int wallpaper() { return sp.getInt(K_WALL, WALL_AURORA); }

    void setWallpaper(int v) {
        sp.edit().putInt(K_WALL, v).putLong(K_WALL_STAMP, System.currentTimeMillis()).apply();
    }

    String hdmiInput() { return sp.getString(K_HDMI, null); }

    void setHdmiInput(String id) { sp.edit().putString(K_HDMI, id).apply(); }

    boolean showContinue() { return sp.getBoolean(K_CONT, true); }

    void setShowContinue(boolean v) { sp.edit().putBoolean(K_CONT, v).apply(); }

    /** "" = detectar automaticamente, "-" = nenhum, senão o pacote escolhido. */
    String iptvRaw() { return sp.getString(K_IPTV, ""); }

    void setIptvRaw(String v) { sp.edit().putString(K_IPTV, v).apply(); }

    String iptv() {
        String raw = iptvRaw();
        if ("-".equals(raw)) return null;
        if (raw.isEmpty()) return ContinueRepo.detectIptv();
        return raw;
    }

    List<String> favorites() {
        List<String> l = new ArrayList<>();
        for (String p : sp.getString(K_FAV, "").split("\\|")) if (!p.isEmpty()) l.add(p);
        return l;
    }

    void setFavorites(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) {
            if (sb.length() > 0) sb.append('|');
            sb.append(s);
        }
        sp.edit().putString(K_FAV, sb.toString()).putBoolean(K_INIT, true).apply();
    }

    Set<String> hidden() { return new HashSet<>(sp.getStringSet(K_HIDDEN, Collections.<String>emptySet())); }

    void setHidden(Set<String> s) { sp.edit().putStringSet(K_HIDDEN, new HashSet<>(s)).apply(); }

    /** Proteção de tela Aerial após 3 min sem uso (padrão: ligada). */
    boolean screensaver() { return sp.getBoolean(K_SAVER, true); }

    void setScreensaver(boolean v) { sp.edit().putBoolean(K_SAVER, v).apply(); }

    /** 4K SDR (HEVC) em vez de 1080p H.264 (padrão: 4K; com falha cai para 1080p). */
    boolean screensaver4k() { return sp.getBoolean(K_SAVER_4K, true); }

    void setScreensaver4k(boolean v) { sp.edit().putBoolean(K_SAVER_4K, v).apply(); }

    /** Widget "Tocando agora" do Spotify fixo acima do Dock (padrão: ligado). */
    boolean spotifyWidget() { return sp.getBoolean(K_SPOTIFY, true); }

    void setSpotifyWidget(boolean v) { sp.edit().putBoolean(K_SPOTIFY, v).apply(); }

    boolean initialized() { return sp.getBoolean(K_INIT, false); }
}
