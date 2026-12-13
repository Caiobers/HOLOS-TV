package com.lumen.play.util;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import android.net.Uri;

/**
 * Capas de outras fontes (como no iPad), sem chave: TVmaze (séries, pôster e fundo), Wikipédia pt/en
 * (imagem principal do artigo) e o catálogo da Apple. Só o nome do título vai nas consultas.
 * Chamar fora da thread principal.
 */
public final class ArtSearch {
    private ArtSearch() {}

    public static final class Cand {
        public final String img, wide, title, src;
        final double score;

        public Cand(String img, String wide, String title, String src, double score) {
            this.img = img;
            this.wide = wide;
            this.title = title;
            this.src = src;
            this.score = score;
        }
    }

    /** Tira marcas do provedor: "[L]", "4K", "(2019)", "Dublado", "| 1080p"... */
    public static String clean(String name) {
        if (name == null) return "";
        return name.replaceAll("\\[[^\\]]*\\]", " ").replaceAll("\\((19|20)\\d{2}\\)", " ")
                .replaceAll("(?i)\\b(4k|uhd|fhd|hd|1080p|720p|dublado|dub|legendado|leg|nacional|dual|audio|hdr|cam|ts)\\b", " ")
                .replaceAll("^[A-Z]{2,3}\\s*[:|-]\\s*", "").replaceAll("[|•·\\-:]+\\s*$", " ").replaceAll("\\s+", " ").trim();
    }

    public static String yearOf(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(19|20)\\d{2}\\b").matcher(name == null ? "" : name);
        return m.find() ? m.group() : null;
    }

    static String norm(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static double score(String want, String title, String date, String year) {
        String t = norm(title);
        double s = 0;
        if (t.equals(want)) s += 3;
        else if (t.startsWith(want) || want.startsWith(t)) s += 2;
        else if (t.contains(want) || want.contains(t)) s += 1;
        if (year != null && date != null && date.startsWith(year)) s += 2;
        return s;
    }

    /** Todas as capas achadas para o nome, melhores primeiro, sem repetidas (no máximo 18). */
    public static List<Cand> candidates(String name, boolean series, String year) { return candidates(name, series, year, null); }

    /** tmdbKey: chave pessoal do TMDB (opcional); com ela vêm pôster w780 e fundo original do TMDB. */
    public static List<Cand> candidates(String name, boolean series, String year, String tmdbKey) {
        String q = clean(name);
        List<Cand> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        if (year == null) year = yearOf(name);
        String want = norm(q);
        if (tmdbKey != null && !tmdbKey.isEmpty()) {
            try { tmdb(q, want, series, year, tmdbKey, out); } catch (Exception e) { android.util.Log.w("HolosArt", "tmdb " + e.getMessage()); }
        }
        if (series) {
            try { tvmaze(q, want, year, out); } catch (Exception ignored) { }
        }
        try { wiki(q, want, series, year, out); } catch (Exception ignored) { }
        try { apple(q, want, series, year, out); } catch (Exception ignored) { }
        Collections.sort(out, (a, b) -> Double.compare(b.score, a.score));
        Set<String> seen = new HashSet<>();
        List<Cand> uniq = new ArrayList<>();
        for (Cand c : out) if (seen.add(c.img) && uniq.size() < 18) uniq.add(c);
        return uniq;
    }

    /** A melhor capa que bate bem com o nome (pontuação ≥ 2), ou null. */
    public static Cand best(String name, boolean series, String year) {
        for (Cand c : candidates(name, series, year)) if (c.score >= 2) return c;
        return null;
    }

    /** {pôster, fundo largo} que batem bem com o nome (cada um pode faltar), da lista já buscada. */
    public static String[] pick(List<Cand> l) {
        String img = null, wide = null, src = null, wsrc = null;
        for (Cand c : l) {
            if (c.score < 2) continue;
            if (img == null) { img = c.img; src = c.src; }
            if (wide == null && c.wide != null) { wide = c.wide; wsrc = c.src; }
        }
        return new String[] {img, wide, src, wsrc};
    }

    private static void tmdb(String q, String want, boolean series, String year, String key, List<Cand> out) throws Exception {
        String kind = series ? "tv" : "movie";
        String url = "https://api.themoviedb.org/3/search/" + kind + "?language=pt-BR&api_key=" + Uri.encode(key) + "&query=" + Uri.encode(q)
                + (year != null ? (series ? "&first_air_date_year=" : "&year=") + year : "");
        org.json.JSONArray r = new org.json.JSONObject(get(url)).optJSONArray("results");
        for (int i = 0; r != null && i < r.length() && i < 10; i++) {
            org.json.JSONObject x = r.getJSONObject(i);
            String pp = x.optString("poster_path", "");
            if (pp.isEmpty() || "null".equals(pp)) continue;
            String bp = x.optString("backdrop_path", "");
            String name = x.optString(series ? "name" : "title", "");
            String date = x.optString(series ? "first_air_date" : "release_date", null);
            double sc = Math.max(score(want, name, date, year), score(want, x.optString(series ? "original_name" : "original_title", ""), date, year));
            out.add(new Cand("https://image.tmdb.org/t/p/w780" + pp, bp.isEmpty() || "null".equals(bp) ? null : "https://image.tmdb.org/t/p/original" + bp,
                    name, "TMDB", sc + 0.5));
        }
    }

    private static void tvmaze(String q, String want, String year, List<Cand> out) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray(get("https://api.tvmaze.com/search/shows?q=" + Uri.encode(q)));
        int backs = 0;
        for (int i = 0; i < a.length() && i < 6; i++) {
            org.json.JSONObject show = a.getJSONObject(i).optJSONObject("show");
            if (show == null) continue;
            org.json.JSONObject im = show.optJSONObject("image");
            String img = im == null ? null : im.optString("original", null);
            if (img == null) continue;
            String wide = null;
            if (backs++ < 2) {
                try {
                    org.json.JSONArray imgs = new org.json.JSONArray(get("https://api.tvmaze.com/shows/" + show.optInt("id") + "/images"));
                    for (int k = 0; k < imgs.length() && wide == null; k++) {
                        org.json.JSONObject x = imgs.getJSONObject(k);
                        if (!"background".equals(x.optString("type"))) continue;
                        org.json.JSONObject r = x.optJSONObject("resolutions");
                        org.json.JSONObject o = r == null ? null : r.optJSONObject("original");
                        if (o != null) wide = o.optString("url", null);
                    }
                } catch (Exception ignored) { }
            }
            String name = show.optString("name", "");
            out.add(new Cand(img, wide, name, "TVmaze", score(want, name, show.optString("premiered", null), year)));
        }
    }

    private static void wiki(String q, String want, boolean series, String year, List<Cand> out) throws Exception {
        String[][] langs = {{"pt", series ? "série" : "filme"}, {"en", series ? "TV series" : "film"}};
        for (String[] l : langs) {
            String term = q + " " + (year == null ? "" : year + " ") + l[1];
            org.json.JSONObject j = new org.json.JSONObject(get("https://" + l[0] + ".wikipedia.org/w/api.php?action=query&format=json"
                    + "&generator=search&gsrlimit=4&prop=pageimages&piprop=original&gsrsearch=" + Uri.encode(term)));
            org.json.JSONObject pages = j.optJSONObject("query") == null ? null : j.optJSONObject("query").optJSONObject("pages");
            if (pages == null) continue;
            for (java.util.Iterator<String> it = pages.keys(); it.hasNext(); ) {
                org.json.JSONObject p = pages.getJSONObject(it.next());
                org.json.JSONObject o = p.optJSONObject("original");
                if (o == null) continue;
                String src = o.optString("source", "");
                int w = o.optInt("width"), h = o.optInt("height");
                if (src.isEmpty() || src.toLowerCase(Locale.ROOT).endsWith(".svg") || (w > 0 && h > 0 && h < w)) continue;
                String t = p.optString("title", "").replaceAll("\\s*\\(.*\\)$", "");
                out.add(new Cand(src, null, p.optString("title", ""), "Wikipédia", score(want, t, null, null) - 0.5 - p.optInt("index") * 0.01));
            }
        }
    }

    private static void apple(String q, String want, boolean series, String year, List<Cand> out) throws Exception {
        org.json.JSONObject j = new org.json.JSONObject(get("https://itunes.apple.com/search?country=br&limit=10&media="
                + (series ? "tvShow&entity=tvSeason" : "movie&entity=movie") + "&term=" + Uri.encode(q)));
        org.json.JSONArray r = j.optJSONArray("results");
        for (int i = 0; r != null && i < r.length(); i++) {
            org.json.JSONObject x = r.getJSONObject(i);
            String a = x.optString("artworkUrl100", "");
            if (a.isEmpty()) continue;
            String img = a.replaceAll("/\\d+x\\d+(bb|cc)?\\.(jpg|png|webp)$", series ? "/1000x1000bb.jpg" : "/1000x1500bb.jpg");
            String name = x.optString("trackName", x.optString("collectionName", ""));
            out.add(new Cand(img, null, name, "Apple", score(want, name, x.optString("releaseDate", null), year)));
        }
    }

    private static String get(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(9000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent", "HolosTV/1.0 (Android TV player)");
        conn.setRequestProperty("Accept", "application/json");
        try {
            if (conn.getResponseCode() >= 400) throw new IOException("HTTP " + conn.getResponseCode());
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int k;
                while ((k = in.read(buf)) > 0) {
                    bo.write(buf, 0, k);
                    if (bo.size() > 2 * 1024 * 1024) throw new IOException("grande demais");
                }
                return new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }
}
