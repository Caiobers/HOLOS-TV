package com.lumen.play.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import com.lumen.play.util.ArtSearch;
import com.lumen.play.util.Bg;
import com.lumen.play.util.EpDur;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Recomendados para &lt;pessoa&gt;" (como no iPad, ios-app/src/lib/recs.js): junta os títulos assistidos, curtidos e da
 * Minha Lista, pergunta ao TMDB o que é parecido com cada um e cruza com o catálogo do servidor. O que aparece como
 * parecido com vários deles sobe; joinha para baixo derruba os parecidos. Só o nome do título vai na consulta, e
 * títulos adultos nunca vão. Os parecidos ficam na tabela sim; a fileira pronta de cada pessoa, nas prefs "recs".
 */
public final class Recs {
    private Recs() {}

    private static final long DAY = 86_400_000L;
    private static final int MAX_LIKES = 25, MAX_DISLIKES = 10, MAX_CACHE = 400;
    public static final int MAX_RECS = 20;
    private static final long TTL = 14 * DAY, TTL_MISS = 3 * DAY;
    private static final long RETRY_MS = 10 * 60_000L;

    // ---------- nomes ----------

    /** q: como procurar; t: título normalizado; y: ano ou 0. */
    static final class Name {
        String q, t;
        int y;
    }

    private static final Pattern YEAR = Pattern.compile("[(\\[]\\s*((?:19|20)\\d{2})\\s*[)\\]]");
    private static final Pattern YEAR_END = Pattern.compile("(\\S.*)\\s[-–|]\\s*((?:19|20)\\d{2})\\s*$");
    private static final Pattern BRACKETS = Pattern.compile("\\[[^\\]]*\\]");
    private static final Pattern TAGS = Pattern.compile("(?i)\\b(4k|uhd|fhd|hd|1080p|720p|dublado|dub|legendado|leg|nacional|dual|audio|hdr|cam|ts)\\b");
    private static final Set<String> TAG_WORDS = new HashSet<>(Arrays.asList("4k", "uhd", "fhd", "hd", "1080p", "720p", "dublado", "dub",
            "legendado", "leg", "nacional", "dual", "audio", "hdr", "cam", "ts"));
    private static final Pattern SUBBED = Pattern.compile("(?i)\\[L\\]|\\bleg(endado)?\\b");
    private static final Pattern ADULT = Pattern.compile("(?i)(\\bxxx\\b|\\bporn(o|hub)?\\b|onlyfans|only ?fans|brazzers|bangbros|hentai|nsfw"
            + "|\\[\\+?18\\]|\\(\\+?18\\)|\\+18\\b)");

    static String norm(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        return n.replaceAll("[\\u0300-\\u036f]", "").replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** O ano só conta entre parênteses ou depois de um traço, para "1917" e "Blade Runner 2049" continuarem sendo títulos. */
    static Name parse(String name) {
        Name n = new Name();
        String s = name == null ? "" : name;
        Matcher m = YEAR.matcher(s);
        if (m.find()) {
            n.y = Integer.parseInt(m.group(1));
            s = m.replaceAll(" ");
        }
        Matcher e = YEAR_END.matcher(s);
        if (e.find()) {
            if (n.y == 0) n.y = Integer.parseInt(e.group(2));
            s = e.group(1);
        }
        String q = TAGS.matcher(BRACKETS.matcher(s).replaceAll(" ")).replaceAll(" ").replaceAll("[|•·-]+\\s*$", " ").replaceAll("\\s+", " ").trim();
        n.q = q.isEmpty() ? s.trim() : q;
        n.t = norm(n.q);
        return n;
    }

    private static boolean sameYear(int a, int b) { return a == 0 || b == 0 || Math.abs(a - b) <= 1; }

    // ---------- gosto da pessoa ----------

    /** Um título de partida (assistido, curtido ou da Minha Lista). */
    static final class Seed {
        boolean series;
        String name, id;
        double w;
    }

    static final class Taste {
        List<Seed> likes = new ArrayList<>(), dislikes = new ArrayList<>();
        /** skeys que não devem aparecer (vistos, em andamento, avaliados ou já na Minha Lista). */
        final Set<String> skip = new TreeSet<>();
    }

    /** Recente vale mais: cai pela metade a cada 60 dias, sem passar de 40% (o gosto antigo ainda conta). */
    static double recency(long at, long now) {
        return Math.max(0.4, at > 0 ? Math.pow(0.5, Math.max(0, now - at) / (60.0 * DAY)) : 0);
    }

    static Seed seed(boolean series, String name, double w) {
        Seed s = new Seed();
        s.series = series;
        s.name = name;
        Name n = parse(name);
        s.id = (series ? "series|" : "movie|") + n.t + "|" + n.y;
        s.w = w;
        return s;
    }

    /** O gosto da pessoa ativa, a partir do banco. */
    static Taste taste(Db db, long now) {
        Taste t = new Taste();
        Map<String, Map<String, Double>> pts = new LinkedHashMap<>();
        List<Object[]> down = new ArrayList<>();
        // {motivo, skey, visto até o fim / joinha, quando}
        for (Object[] r : db.tasteRows()) {
            String why = (String) r[0], key = (String) r[1];
            int v = (Integer) r[2];
            long at = (Long) r[3];
            t.skip.add(key);
            if (why.equals("rate") && v < 0) down.add(new Object[] {key, at});
            else if (v > 0) {
                double base = why.equals("rate") ? 1.5 : why.equals("list") ? 0.9 : 1;
                Map<String, Double> p = pts.get(key);
                if (p == null) pts.put(key, p = new HashMap<>());
                Double old = p.get(why);
                p.put(why, Math.max(old == null ? 0 : old, base * recency(at, now)));
            }
        }
        for (Object[] d : down) pts.remove((String) d[0]);
        for (Map.Entry<String, Map<String, Double>> e : pts.entrySet()) {
            double max = 0;
            for (double w : e.getValue().values()) max = Math.max(max, w);
            add(t.likes, db, e.getKey(), max + 0.2 * (e.getValue().size() - 1));
        }
        Collections.sort(t.likes, (a, b) -> Double.compare(b.w, a.w));
        t.likes = uniq(t.likes, MAX_LIKES);
        Collections.sort(down, (a, b) -> Long.compare((Long) b[1], (Long) a[1]));
        for (Object[] d : down) add(t.dislikes, db, (String) d[0], 1);
        t.dislikes = uniq(t.dislikes, MAX_DISLIKES);
        return t;
    }

    private static void add(List<Seed> out, Db db, String skey, double w) {
        String[] it = db.nameKind(skey); // {nome, tipo, categoria adulta}
        if (it == null || "1".equals(it[2]) || ADULT.matcher(it[0]).find()) return;
        out.add(seed(Db.SERIES.equals(it[1]), it[0], w));
    }

    /** Versões do mesmo título (dublado, legendado, 4K) contam como um só ponto de partida. */
    private static List<Seed> uniq(List<Seed> l, int max) {
        Set<String> seen = new HashSet<>();
        List<Seed> out = new ArrayList<>();
        for (Seed s : l) if (out.size() < max && seen.add(s.id)) out.add(s);
        return out;
    }

    // ---------- ordem ----------

    /** Um resultado do TMDB: título em português, original e ano. */
    static final class Sim {
        long id;
        String t, o;
        int y;
    }

    private static final class Cand {
        boolean series;
        Sim r;
        double sum;
        int n, bad;

        double score() { return sum * n * Math.pow(0.4, bad); }
    }

    private static final class Item {
        String skey, name;
        int y;
        long added;
        boolean noArt, subbed;
    }

    /**
     * skeys recomendadas, melhores primeiro. Pontos = soma dos pesos × quantidade de títulos que apontam para ele,
     * então três que concordam passam na frente de um só, por mais recente que seja.
     */
    static List<String> rank(Db db, Taste taste, Map<String, List<Sim>> similar) {
        Map<String, Cand> got = new LinkedHashMap<>();
        for (Seed s : taste.likes) {
            List<Sim> l = similar.get(s.id);
            for (int i = 0; l != null && i < l.size(); i++) {
                Sim r = l.get(i);
                String k = s.series + ":" + r.id;
                Cand g = got.get(k);
                if (g == null) {
                    got.put(k, g = new Cand());
                    g.series = s.series;
                    g.r = r;
                }
                g.sum += s.w * (1 - 0.3 * i / l.size());
                g.n++;
            }
        }
        for (Seed s : taste.dislikes) {
            List<Sim> l = similar.get(s.id);
            for (int i = 0; l != null && i < l.size(); i++) {
                Cand g = got.get(s.series + ":" + l.get(i).id);
                if (g != null) g.bad++;
            }
        }
        List<String> out = new ArrayList<>();
        if (got.isEmpty()) return out;
        // Já visto / na lista / oculto vale para todas as versões do título, não só a que foi aberta.
        Map<String, List<Integer>> block = new HashMap<>();
        for (String k : taste.skip) {
            String[] it = db.nameKind(k);
            if (it != null) block(block, Db.SERIES.equals(it[1]), it[0]);
        }
        for (String[] h : db.hiddenList())
            if ("item".equals(h[1]) && h[3] != null && !Db.LIVE.equals(h[0])) block(block, Db.SERIES.equals(h[0]), h[3]);

        // Uma passada só pelo catálogo (dezenas de milhares de nomes), guardando apenas os títulos procurados.
        Set<String> want = new HashSet<>(), firsts = new HashSet<>();
        for (Cand g : got.values()) for (String t : new String[] {norm(g.r.t), norm(g.r.o)}) {
            if (t.isEmpty()) continue;
            want.add(g.series + ":" + t);
            firsts.add(first(t));
        }
        final Map<String, List<Item>> index = new HashMap<>();
        try (android.database.Cursor c = db.titles()) {
            while (c.moveToNext()) {
                String f = first(c.getString(3));
                // Filtro barato: a 1ª palavra tem de ser a de algum título procurado (marcas como "4K" e "[L]" no começo passam).
                if (!f.isEmpty() && !firsts.contains(f) && !TAG_WORDS.contains(f)) continue;
                boolean series = Db.SERIES.equals(c.getString(1));
                Name n = parse(c.getString(2));
                String k = series + ":" + n.t;
                if (!want.contains(k)) continue;
                Item it = new Item();
                it.skey = c.getString(0);
                it.name = c.getString(2);
                it.y = n.y;
                it.added = c.getLong(4);
                it.noArt = c.isNull(5);
                it.subbed = SUBBED.matcher(it.name).find();
                List<Item> l = index.get(k);
                if (l == null) index.put(k, l = new ArrayList<>());
                l.add(it);
            }
        }
        List<Cand> cands = new ArrayList<>(got.values());
        Collections.sort(cands, (a, b) -> Double.compare(b.score(), a.score()));
        Set<String> used = new HashSet<>();
        for (Cand g : cands) {
            Item it = find(index, g);
            if (it == null || used.contains(it.skey) || taste.skip.contains(it.skey)) continue;
            List<Integer> b = block.get(g.series + ":" + parse(it.name).t);
            boolean blocked = false;
            if (b != null) for (int y : b) if (sameYear(y, it.y)) blocked = true;
            if (blocked) continue;
            used.add(it.skey);
            out.add(it.skey);
            if (out.size() >= MAX_RECS) break;
        }
        return out;
    }

    private static void block(Map<String, List<Integer>> out, boolean series, String name) {
        Name n = parse(name);
        String k = series + ":" + n.t;
        List<Integer> l = out.get(k);
        if (l == null) out.put(k, l = new ArrayList<>());
        l.add(n.y);
    }

    /** Primeira palavra (letras e números) de um texto já sem acentos; "" se ele começa com outro sinal. */
    private static String first(String s) {
        int i = 0;
        while (s != null && i < s.length() && (s.charAt(i) >= 'a' && s.charAt(i) <= 'z' || s.charAt(i) >= '0' && s.charAt(i) <= '9')) i++;
        return i == 0 ? "" : s.substring(0, i);
    }

    /** Título em português ou original, com o ano batendo. Entre versões, prefere com capa, dublada e a mais nova. */
    private static Item find(Map<String, List<Item>> index, Cand g) {
        final int y = g.r.y;
        for (String name : new String[] {norm(g.r.t), norm(g.r.o)}) {
            List<Item> l = name.isEmpty() ? null : index.get(g.series + ":" + name), ok = new ArrayList<>();
            if (l != null) for (Item it : l) if (sameYear(it.y, y)) ok.add(it);
            if (ok.isEmpty()) continue;
            return Collections.min(ok, (a, b) -> {
                int d = Boolean.compare(y == 0 || a.y != y, y == 0 || b.y != y);
                if (d == 0) d = Boolean.compare(a.noArt, b.noArt);
                if (d == 0) d = Boolean.compare(a.subbed, b.subbed);
                return d != 0 ? d : Long.compare(b.added, a.added);
            });
        }
        return null;
    }

    // ---------- TMDB ----------

    /** Baixa um JSON (trocado nos testes). Exceção = falha de rede ou chave recusada. */
    interface Http { String get(String url) throws Exception; }

    static Http http = ArtSearch::get;

    private static Sim shape(JSONObject x) {
        Sim s = new Sim();
        s.id = x.optLong("id");
        s.t = x.optString("title", x.optString("name", ""));
        s.o = x.optString("original_title", x.optString("original_name", ""));
        String d = x.optString("release_date", x.optString("first_air_date", ""));
        s.y = d.matches("\\d{4}.*") ? Integer.parseInt(d.substring(0, 4)) : 0;
        return s;
    }

    /** O resultado que é mesmo o título: nome igual (em português ou original); senão, um que comece igual, se o ano confirmar. */
    static Sim match(JSONArray results, String q, int year) {
        String want = norm(q);
        List<Sim> l = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            Sim s = shape(results.optJSONObject(i));
            if (sameYear(year, s.y)) l.add(s);
        }
        for (Sim s : l) if (want.equals(norm(s.t)) || want.equals(norm(s.o))) return s;
        if (year > 0) for (Sim s : l) if (s.y > 0) for (String t : new String[] {norm(s.t), norm(s.o)})
            if (!t.isEmpty() && (t.startsWith(want + " ") || want.startsWith(t + " "))) return s;
        return null;
    }

    /** Parecidos de um título (vazio = não achado). */
    static JSONArray fetch(Seed seed, String key) throws Exception {
        Name n = parse(seed.name);
        String base = "https://api.themoviedb.org/3/", kind = seed.series ? "tv" : "movie";
        String auth = "?api_key=" + Uri.encode(key) + "&language=pt-BR";
        String search = base + "search/" + kind + auth + "&query=" + Uri.encode(n.q);
        Sim hit = match(results(search + (n.y > 0 ? (seed.series ? "&first_air_date_year=" : "&year=") + n.y : "")), n.q, n.y);
        // O ano do servidor às vezes erra por um: procura sem ele (a tolerância fica no match).
        if (hit == null && n.y > 0) hit = match(results(search), n.q, n.y);
        if (hit == null) return new JSONArray();
        for (String what : new String[] {"recommendations", "similar"}) {
            JSONArray r = results(base + kind + "/" + hit.id + "/" + what + auth), out = new JSONArray();
            for (int i = 0; i < r.length(); i++) {
                Sim s = shape(r.getJSONObject(i));
                out.put(new JSONObject().put("id", s.id).put("t", s.t).put("o", s.o).put("y", s.y));
            }
            if (out.length() > 0) return out;
        }
        return new JSONArray();
    }

    private static JSONArray results(String url) throws Exception { return new JSONObject(http.get(url)).getJSONArray("results"); }

    static List<Sim> parseSims(String json) {
        List<Sim> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Sim s = new Sim();
                s.id = o.getLong("id");
                s.t = o.optString("t");
                s.o = o.optString("o");
                s.y = o.optInt("y");
                out.add(s);
            }
        } catch (JSONException ignored) {
            // registro estragado: fica como vazio
        }
        return out;
    }

    /** Completa o que falta (3 por vez). Duas falhas seguidas (sem internet, chave errada) param a rodada. */
    private static boolean fill(Db db, List<Seed> todo, String key, AtomicInteger fails) {
        final java.util.concurrent.ConcurrentLinkedQueue<Seed> q = new java.util.concurrent.ConcurrentLinkedQueue<>(todo);
        final AtomicBoolean any = new AtomicBoolean();
        Runnable work = () -> {
            Seed s;
            while (fails.get() < 2 && !EpDur.paused && (s = q.poll()) != null) {
                try {
                    JSONArray r = fetch(s, key);
                    db.saveSim(s.id, r.toString(), r.length() == 0);
                    fails.set(0);
                    any.set(true);
                } catch (Exception e) {
                    fails.incrementAndGet();
                }
            }
        };
        Thread[] ts = new Thread[3];
        for (int i = 0; i < ts.length; i++) (ts[i] = new Thread(work, "holos-recs")).start();
        try {
            for (Thread t : ts) t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        db.trimSim(MAX_CACHE);
        return any.get();
    }

    // ---------- fileira ----------

    public static final class Row {
        public List<Media> items = new ArrayList<>();
        /** Há gosto registrado, mas falta a chave do TMDB em Ajustes. */
        public boolean needsKey;
    }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("recs", Context.MODE_PRIVATE); }

    private static String who(Context c) { return Profiles.active(c) + "|" + Users.active(c); }

    /** A última fileira pronta da pessoa ativa, já sem o que ela viu, guardou ou ocultou depois. */
    public static Row current(Context c) {
        Row row = new Row();
        Db db = Db.get(c);
        Taste t = taste(db, System.currentTimeMillis());
        if (Prefs.tmdbKey(c).isEmpty()) {
            row.needsKey = !t.likes.isEmpty();
            return row;
        }
        for (String k : sp(c).getString("keys_" + who(c), "").split("\n")) {
            if (k.isEmpty() || t.skip.contains(k)) continue;
            Media m = db.visible(k);
            if (m != null) row.items.add(m);
        }
        return row;
    }

    private static final AtomicBoolean running = new AtomicBoolean();
    private static volatile String failedKey;
    private static volatile long failedAt;

    /** Refaz a fileira da pessoa ativa em segundo plano, se algo mudou; changed roda na thread principal quando ela muda. */
    public static void refresh(Context ctx, Runnable changed) {
        final Context c = ctx.getApplicationContext();
        if (Prefs.tmdbKey(c).isEmpty() || !running.compareAndSet(false, true)) return;
        final String me = Users.active(c);
        Bg.thread(Users.pin(() -> {
            boolean any = false;
            try {
                any = update(c, () -> Bg.ui(changed));
            } catch (RuntimeException e) {
                // banco fechado no meio (troca de lista): refaz na próxima
                android.util.Log.w("HolosRecs", "interrompido: " + e);
            } finally {
                running.set(false);
            }
            // Trocaram de pessoa no meio: a fileira da nova ainda não foi conferida.
            if (!me.equals(Users.onScreen(c))) Bg.ui(() -> refresh(c, changed));
            else if (any) Bg.ui(changed);
        }));
    }

    /** O trabalho de {@link #refresh} (fora da thread principal). partial avisa quando já há uma fileira pelo que está guardado. */
    static boolean update(Context c, Runnable partial) {
        final Db db = Db.get(c);
        final String who = who(c), key = Prefs.tmdbKey(c);
        long now = System.currentTimeMillis();
        Taste t = taste(db, now);
        StringBuilder sb = new StringBuilder("1|").append(Store.lastSync(c)).append('|').append(Prefs.locked(c));
        for (Seed s : t.likes) sb.append('|').append(s.id).append(String.format(Locale.ROOT, "%.1f", s.w));
        for (Seed s : t.dislikes) sb.append("|-").append(s.id);
        for (String[] h : db.hiddenList()) sb.append("|h").append(h[2]);
        for (String k : t.skip) sb.append('|').append(k);
        String sig = Integer.toHexString(sb.toString().hashCode()) + ":" + sb.length();
        List<Seed> all = new ArrayList<>(t.likes), todo = new ArrayList<>();
        all.addAll(t.dislikes);
        Set<String> fresh = db.freshSims(now - TTL, now - TTL_MISS);
        for (Seed s : all) if (!fresh.contains(s.id)) todo.add(s);
        if (key.equals(failedKey) && now - failedAt < RETRY_MS) todo.clear();
        boolean changed = false;
        if (!sig.equals(sp(c).getString("sig_" + who, ""))) {
            changed = save(c, db, who, sig, rank(db, t, sims(db, all)));
            if (changed && !todo.isEmpty()) partial.run();
        }
        if (todo.isEmpty()) return changed;
        AtomicInteger fails = new AtomicInteger();
        boolean got = fill(db, todo, key, fails);
        if (fails.get() >= 2) {
            failedKey = key;
            failedAt = System.currentTimeMillis();
        }
        if (got && who.equals(who(c)) && Db.get(c) == db) changed = save(c, db, who, sig, rank(db, t, sims(db, all))) || changed;
        return changed;
    }

    private static Map<String, List<Sim>> sims(Db db, List<Seed> seeds) {
        Map<String, List<Sim>> out = new HashMap<>();
        for (Seed s : seeds) {
            String j = db.sim(s.id);
            if (j != null) out.put(s.id, parseSims(j));
        }
        return out;
    }

    private static boolean save(Context c, Db db, String who, String sig, List<String> keys) {
        String v = String.join("\n", keys), old = sp(c).getString("keys_" + who, "");
        sp(c).edit().putString("sig_" + who, sig).putString("keys_" + who, v).apply();
        return !v.equals(old);
    }
}
