package com.lumen.play.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Um card por título, como no iPad (ios-app/src/lib/titles.js e versions.js: manter as regras iguais). Separa o nome do
 * servidor em título limpo, ano e marcas (4K, Legendado…) e junta as versões do mesmo título. Na dúvida não mexe.
 * A chave (skey) de cada versão não muda: Minha Lista, histórico e sincronização continuam gravados como antes.
 */
public final class Versions {
    private Versions() {}

    /** Aumentar quando as regras dos nomes mudarem: o catálogo já baixado é refeito na próxima abertura. */
    static final int RULES = 2;

    private static final String DUB = "Dublado", LEG = "Legendado", CINE = "Cinema", NAC = "Nacional", DUAL = "Dual áudio";
    /** Claras: podem sair soltas no fim do nome. */
    private static final Map<String, String> CLEAR = new HashMap<>();
    /** Também são palavras comuns: só entre colchetes/parênteses, ou logo depois de uma clara ("Duna 4K Cinema"). */
    private static final Map<String, String> LOOSE = new HashMap<>();
    /** Só entre colchetes ou parênteses: letra sozinha e avisos do servidor ("Duna (Lançamento)", "Duna [Hybrid]"). */
    private static final Map<String, String> LETTER = new HashMap<>();
    private static final List<String> ORDER = Arrays.asList(DUB, NAC, DUAL, LEG, CINE, "4K", "HDR", "Hybrid", "Full HD", "HD", "SD");

    static {
        String[] c = {"4k", "4K", "uhd", "4K", "2160p", "4K", "fhd", "Full HD", "fullhd", "Full HD", "1080p", "Full HD", "720p", "HD",
                "hdr", "HDR", "hdr10", "HDR", "dublado", DUB, "dublada", DUB, "legendado", LEG, "legendada", LEG, "hdcam", CINE, "hdts", CINE};
        for (int i = 0; i < c.length; i += 2) CLEAR.put(c[i], c[i + 1]);
        String[] l = {"hd", "HD", "sd", "SD", "cinema", CINE, "cam", CINE, "ts", CINE, "dub", DUB, "leg", LEG, "nacional", NAC,
                "dual", DUAL, "audio", "", "áudio", ""};
        for (int i = 0; i < l.length; i += 2) LOOSE.put(l[i], l[i + 1]);
        LETTER.put("l", LEG);
        LETTER.put("d", DUB);
        for (String w : new String[] {"lançamento", "lancamento", "lançamentos", "lancamentos"}) LETTER.put(w, "");
        LETTER.put("hybrid", "Hybrid");
    }

    private static final Pattern BRACKETS = Pattern.compile("\\[([^\\]\\[]*)\\]|\\(([^()]*)\\)"),
            YEAR = Pattern.compile("^(.*\\S)\\s*[(\\[]((?:19|20)\\d{2})[)\\]]$"), DASH = Pattern.compile("^[-–|•·]+$"),
            END = Pattern.compile("[\\s|•·–-]+$"), EMPTY = Pattern.compile("^(o|a|os|as|um|uma|the|e|de|do|da|)$", Pattern.CASE_INSENSITIVE);

    /** O nome do servidor separado. title já traz o ano, quando ele veio entre parênteses; base é o que compara. */
    public static final class Name {
        public String raw, title, base, label;
        public int year;
        public Set<String> tags = new LinkedHashSet<>();
    }

    private static String low(String w) { return w.toLowerCase(java.util.Locale.ROOT); }

    private static boolean loose(String w) { return CLEAR.containsKey(low(w)) || LOOSE.containsKey(low(w)); }

    private static void take(Set<String> tags, Collection<String> words) {
        for (String w : words) {
            String k = low(w), t = CLEAR.get(k);
            if (t == null) t = LOOSE.get(k);
            if (t == null) t = LETTER.get(k);
            if (t != null && !t.isEmpty()) tags.add(t);
        }
    }

    public static Name parse(String name) {
        Name n = new Name();
        n.raw = name == null ? "" : name.trim();
        // 1. Colchetes ou parênteses em que tudo é marca, em qualquer lugar.
        String s = n.raw;
        if (s.indexOf('[') >= 0 || s.indexOf('(') >= 0) {
            Matcher m = BRACKETS.matcher(s);
            StringBuffer out = new StringBuffer();
            while (m.find()) {
                List<String> w = new ArrayList<>();
                for (String x : (m.group(1) != null ? m.group(1) : m.group(2)).split("[\\s,/|+·•_-]+")) if (!x.isEmpty()) w.add(x);
                boolean ok = !w.isEmpty() && (m.end() >= s.length() || !Character.isLetterOrDigit(s.codePointAt(m.end()))); // "[D]o" fica
                for (String x : w) if (!loose(x) && !LETTER.containsKey(low(x))) ok = false;
                if (ok) take(n.tags, w);
                m.appendReplacement(out, Matcher.quoteReplacement(ok ? " " : m.group()));
            }
            s = m.appendTail(out).toString();
        }
        s = s.replaceAll("\\s+", " ").trim();
        // 2. O ano entre parênteses no fim fica separado (é parte da identidade). 3. Marcas soltas no fim, a partir da primeira clara.
        List<String> tail = new ArrayList<>();
        for (boolean more = true; more && !s.isEmpty(); ) {
            Matcher m = YEAR.matcher(s);
            more = m.matches();
            if (more && n.year == 0) {
                n.year = Integer.parseInt(m.group(2));
                s = m.group(1);
            } else {
                more = false;
            }
            String[] p = s.split(" ");
            int i = p.length;
            while (i > 0 && (loose(p[i - 1]) || DASH.matcher(p[i - 1]).matches())) i--;
            while (i < p.length && !CLEAR.containsKey(low(p[i]))) i++;
            if (i >= p.length) continue;
            tail.addAll(Arrays.asList(p).subList(i, p.length));
            s = android.text.TextUtils.join(" ", Arrays.asList(p).subList(0, i));
            more = true;
        }
        s = END.matcher(s).replaceAll("").trim();
        if (EMPTY.matcher(s).matches()) { // sobraria um nome vazio: não era marca
            n.title = s = n.raw;
            n.year = 0;
            n.tags.clear();
        } else {
            take(n.tags, tail);
            n.title = n.year > 0 ? s + " (" + n.year + ")" : s;
        }
        n.base = Db.norm(s).replaceAll("[^a-z0-9]+", " ").trim();
        if (n.base.isEmpty()) n.base = low(n.raw);
        List<String> t = new ArrayList<>(n.tags);
        Collections.sort(t, (a, b) -> ORDER.indexOf(a) - ORDER.indexOf(b));
        n.label = t.isEmpty() ? "Padrão" : android.text.TextUtils.join(" · ", t);
        return n;
    }

    /** Uma linha do catálogo. */
    static final class Row {
        long id, added;
        String skey, art;
        Name n;
    }

    /** Mesma capa: compara o arquivo da imagem, sem o tamanho pedido ao TMDB. */
    private static String art(String logo) {
        if (logo == null) return "";
        int q = logo.indexOf('?');
        String s = q < 0 ? logo : logo.substring(0, q);
        return s.substring(s.lastIndexOf('/') + 1);
    }

    private static boolean sameArt(List<Row> g, Row r) {
        if (!r.art.isEmpty()) for (Row o : g) if (o.art.equals(r.art)) return true;
        return false;
    }

    private static boolean hasLabel(List<Row> g, Row r) {
        for (Row o : g) if (o.n.label.equals(r.n.label)) return true;
        return false;
    }

    /**
     * Junta versões: título e ano iguais. O que não tem ano só entra num grupo se não houver dúvida: um único título
     * possível e uma marca que esse grupo ainda não tem (dois "Suits" sem marca podem ser séries diferentes). A mesma
     * capa também confirma.
     */
    static List<List<Row>> group(List<Row> list) {
        Map<String, List<Row>> by = new LinkedHashMap<>();
        for (Row r : list) {
            List<Row> l = by.get(r.n.base);
            if (l == null) by.put(r.n.base, l = new ArrayList<>(1));
            l.add(r);
        }
        List<List<Row>> out = new ArrayList<>();
        for (List<Row> same : by.values()) {
            if (same.size() == 1) {
                out.add(same);
                continue;
            }
            Map<Integer, List<Row>> years = new LinkedHashMap<>();
            List<Row> undated = new ArrayList<>();
            for (Row r : same) {
                if (r.n.year == 0) {
                    undated.add(r);
                    continue;
                }
                List<Row> l = years.get(r.n.year);
                if (l == null) years.put(r.n.year, l = new ArrayList<>());
                l.add(r);
            }
            List<List<Row>> groups = new ArrayList<>(years.values());
            List<List<Row>> own = groups.size() > 1 ? new ArrayList<>() : new ArrayList<>(groups); // com dois anos possíveis, a marca não decide
            Collections.sort(undated, (a, b) -> a.n.tags.size() - b.n.tags.size());
            for (Row r : undated) {
                List<Row> to = null;
                for (List<Row> g : groups) if (to == null && sameArt(g, r)) to = g;
                if (to == null && own.size() == 1 && !hasLabel(own.get(0), r)) to = own.get(0);
                if (to == null) {
                    groups.add(to = new ArrayList<>());
                    own.add(to);
                }
                to.add(r);
            }
            out.addAll(groups);
        }
        return out;
    }

    /** Ordem das versões: o áudio pedido primeiro (sub = legendado) e a cópia de cinema por último. */
    private static int rank(Row r, boolean sub) {
        int a = r.n.tags.contains(DUB) || r.n.tags.contains(NAC) || r.n.tags.contains(DUAL) ? 0 : r.n.tags.contains(LEG) ? 2 : 1;
        return ((r.n.tags.contains(CINE) ? 10 : 0) + (sub ? 2 - a : a)) * 100 + r.n.tags.size();
    }

    /** Limpa os nomes e marca as versões de um tipo (vod ou series) na tabela dada. Só a gravação segura o banco. */
    static void apply(SQLiteDatabase db, String table, String kind) {
        List<Row> rows = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT _id, COALESCE(raw, name), logo, added, skey FROM " + table + " WHERE kind=? ORDER BY _id", new String[] {kind})) {
            while (c.moveToNext()) {
                Row r = new Row();
                r.id = c.getLong(0);
                r.n = parse(c.getString(1));
                r.art = art(c.getString(2));
                r.added = c.getLong(3);
                r.skey = c.getString(4);
                rows.add(r);
            }
        }
        List<List<Row>> groups = group(rows);
        db.beginTransaction();
        try (SQLiteStatement up = db.compileStatement("UPDATE " + table + " SET name=?, norm=?, label=?, grp=?, multi=?, rnk=?, rnkl=?, added=? WHERE _id=?")) {
            db.execSQL("UPDATE " + table + " SET raw=name WHERE kind=? AND raw IS NULL", new Object[] {kind});
            for (List<Row> g : groups) {
                boolean multi = g.size() > 1;
                if (!multi && g.get(0).n.title.equals(g.get(0).n.raw)) continue; // a maioria: nada a mudar
                Collections.sort(g, (a, b) -> Integer.compare(rank(a, false), rank(b, false)));
                String title = null;
                long added = 0;
                StringBuilder all = new StringBuilder();
                for (Row r : g) {
                    if (title == null || r.n.year > 0 && !title.endsWith(")")) title = r.n.title;
                    added = Math.max(added, r.added);
                    all.append(" | ").append(r.n.raw);
                }
                String norm = Db.norm(title + all); // a busca acha pelo título e pelo nome do servidor
                Map<String, Integer> used = new HashMap<>();
                for (Row r : g) {
                    Integer k = used.get(r.n.label);
                    used.put(r.n.label, k = k == null ? 1 : k + 1);
                    up.bindString(1, title);
                    up.bindString(2, norm);
                    up.bindString(3, k > 1 ? r.n.label + " " + k : r.n.label);
                    up.bindString(4, g.get(0).skey);
                    up.bindLong(5, multi ? 1 : 0);
                    up.bindLong(6, rank(r, false));
                    up.bindLong(7, rank(r, true));
                    up.bindLong(8, added);
                    up.bindLong(9, r.id);
                    up.executeUpdateDelete();
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static final Pattern EP_HEAD = Pattern.compile("^.*?\\b[st]\\d+\\s*[ex]\\d+\\b|^(?:\\s*\\[[^\\]]*\\])+", Pattern.CASE_INSENSITIVE);

    /** Título do episódio sem o nome da série: o servidor o repete com as marcas ("Hotel [L] - S01E02 - A carta"). */
    public static String episode(String title, String series) {
        String t = title == null ? "" : title;
        if (series != null && !series.isEmpty() && t.startsWith(series)) t = EP_HEAD.matcher(t.substring(series.length())).replaceFirst("");
        return t.replaceFirst("^[\\s\\-–:|]+", "").replaceFirst("^[Ss]\\d+\\s*[Ee]\\d+[\\s\\-–:|]*", "").trim();
    }
}
