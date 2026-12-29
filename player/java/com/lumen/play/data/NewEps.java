package com.lumen.play.data;

import android.content.Context;

import com.lumen.play.util.EpDur;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Novos episódios (como no iPad, ios-app/src/lib/newEps.js). A cada atualização da lista, consulta as séries
 * acompanhadas (Minha Lista ou com episódio no histórico, de qualquer pessoa) e compara com os episódios já
 * conhecidos. A primeira consulta de cada série só registra o que existe.
 * Registro por série (tabela neweps): { at, known: ["1x2", …], found: [{k, id, s, n, title, img, at, was}], since: {pessoa: ts} }.
 * "since" é quando a pessoa passou a acompanhar: só conta como novo para ela o que surgiu depois.
 */
public final class NewEps {
    private NewEps() {}

    private static final int MAX_FOUND = 60;
    private static final AtomicBoolean running = new AtomicBoolean();

    /** Um episódio novo ainda não visto. */
    public static final class Ep {
        public String id, season, title, img;
        public int number;
        public long at;
    }

    /** Temporada × episódio: não muda quando o provedor troca o arquivo (e o id) do mesmo episódio. */
    private static String key(Media e) { return e.number > 0 ? e.year + "x" + e.number : "#" + e.sid; }

    /** Atualiza o registro de uma série com os episódios de agora. false = resposta vazia, não conclui nada. */
    static boolean merge(JSONObject rec, List<Media> eps, long now) throws JSONException {
        if (eps.isEmpty()) return false;
        JSONArray kn = rec.optJSONArray("known"), fo = rec.optJSONArray("found");
        boolean first = kn == null;
        Set<String> known = new java.util.LinkedHashSet<>();
        for (int i = 0; kn != null && i < kn.length(); i++) known.add(kn.getString(i));
        Map<String, Media> cur = new LinkedHashMap<>();
        for (Media e : eps) cur.put(key(e), e);
        // Os já achados seguem com o arquivo atual; o que saiu do servidor deixa de ser anunciado (e volta como novo se reaparecer).
        List<JSONObject> found = new ArrayList<>();
        for (int i = 0; fo != null && i < fo.length(); i++) {
            JSONObject f = fo.getJSONObject(i);
            Media e = cur.get(f.getString("k"));
            if (e == null) {
                known.remove(f.getString("k"));
                continue;
            }
            // was: ids antigos do mesmo episódio; visto por um deles continua visto.
            JSONArray was = new JSONArray(), old = f.optJSONArray("was");
            for (int j = 0; old != null && j < old.length(); j++) if (!e.sid.equals(old.getString(j))) was.put(old.getString(j));
            if (!e.sid.equals(f.getString("id"))) was.put(f.getString("id"));
            found.add(pick(f.getString("k"), e, f.getLong("at"), was));
        }
        for (Map.Entry<String, Media> en : cur.entrySet()) {
            if (known.add(en.getKey()) && !first) found.add(pick(en.getKey(), en.getValue(), now, new JSONArray()));
        }
        if (found.size() > MAX_FOUND) found = found.subList(found.size() - MAX_FOUND, found.size());
        rec.put("known", new JSONArray(known)).put("found", new JSONArray(found)).put("at", now);
        return true;
    }

    private static JSONObject pick(String k, Media e, long at, JSONArray was) throws JSONException {
        return new JSONObject().put("k", k).put("id", e.sid).put("s", e.year).put("n", e.number)
                .put("title", e.title == null ? "" : e.title).put("img", e.poster == null ? "" : e.poster).put("at", at).put("was", was);
    }

    private static String account(Context c) { return Integer.toHexString((Store.server(c) + "|" + Store.user(c)).hashCode()); }

    /**
     * Consulta, uma por vez, as séries acompanhadas ainda não vistas desde a última atualização da lista.
     * Chamar fora da thread principal. Devolve true se mudou algo que aparece na tela.
     */
    public static boolean check(Context c) {
        if (!Store.configured(c) || !Store.XTREAM.equals(Store.type(c)) || !running.compareAndSet(false, true)) return false;
        boolean changed = false;
        try {
            final Db db = Db.get(c);
            final String acc = account(c);
            final long catAt = Store.lastSync(c), now = System.currentTimeMillis();
            Map<String, Set<String>> people = db.followedSeries(); // série -> pessoas
            Map<String, JSONObject> recs = db.loadEps(acc);
            for (String sid : recs.keySet()) if (!people.containsKey(sid)) db.saveEps(sid, acc, null);
            for (Map.Entry<String, Set<String>> e : people.entrySet()) {
                JSONObject rec = recs.get(e.getKey());
                if (rec == null) recs.put(e.getKey(), rec = new JSONObject());
                JSONObject old = rec.optJSONObject("since"), since = new JSONObject();
                for (String u : e.getValue()) since.put(u, old != null && old.has(u) ? old.getLong(u) : now);
                if (old != null && old.length() == since.length() && covers(old, since)) continue;
                rec.put("since", since);
                db.saveEps(e.getKey(), acc, rec);
            }
            int fails = 0;
            for (String sid : people.keySet()) {
                JSONObject rec = recs.get(sid);
                if (rec.optLong("at") >= catAt || db.seriesBySid(sid) == null) continue;
                // Vídeo tocando: a conexão é dele; continua na volta. Lista trocada ou atualizada: recomeça depois.
                if (EpDur.paused || Db.get(c) != db || Store.lastSync(c) != catAt || !acc.equals(account(c))) break;
                List<Media> eps;
                try {
                    eps = Sync.episodes(c, sid);
                    fails = 0;
                } catch (java.io.IOException ex) {
                    if (++fails >= 3) break; // servidor fora do ar: tenta na próxima
                    continue;
                }
                if (Db.get(c) != db || !acc.equals(account(c))) break;
                String before = shown(rec);
                if (!merge(rec, eps, System.currentTimeMillis())) continue;
                db.saveEps(sid, acc, rec);
                if (!before.equals(shown(rec))) changed = true;
            }
        } catch (JSONException | RuntimeException e) {
            // banco fechado no meio (troca de lista) ou registro estragado: tenta na próxima
            android.util.Log.w("HolosEps", "checagem interrompida: " + e);
        } finally {
            running.set(false);
        }
        // Série em dia que ganhou episódio volta para o Continuar Assistindo da tela inicial da TV.
        if (changed) com.lumen.play.util.ContinueProvider.changed(c);
        return changed;
    }

    private static String shown(JSONObject rec) {
        JSONArray f = rec.optJSONArray("found");
        return f == null || f.length() == 0 ? "" : f.toString();
    }

    private static boolean covers(JSONObject a, JSONObject b) {
        for (java.util.Iterator<String> it = b.keys(); it.hasNext(); ) if (!a.has(it.next())) return false;
        return true;
    }

    /** Novos que a pessoa ativa ainda não viu: id da série -> episódios, a série com a novidade mais recente primeiro. */
    public static Map<String, List<Ep>> forActive(Context c) {
        Map<String, List<Ep>> out = new LinkedHashMap<>();
        if (!Store.XTREAM.equals(Store.type(c))) return out;
        Db db = Db.get(c);
        Map<String, JSONObject> recs = db.loadFoundEps(account(c));
        if (recs.isEmpty()) return out;
        String me = Users.active(c);
        Map<String, Set<String>> people = db.followedSeries();
        final Map<String, List<Ep>> all = new HashMap<>();
        Set<String> keys = new HashSet<>();
        for (JSONObject r : recs.values()) {
            JSONArray f = r.optJSONArray("found");
            for (int i = 0; f != null && i < f.length(); i++) keys.addAll(ids(f.optJSONObject(i)));
        }
        Set<String> seen = db.seenOf(keys);
        for (Map.Entry<String, JSONObject> en : recs.entrySet()) {
            JSONObject since = en.getValue().optJSONObject("since");
            Set<String> who = people.get(en.getKey());
            if (since == null || !since.has(me) || who == null || !who.contains(me)) continue;
            long from = since.optLong(me);
            List<Ep> eps = new ArrayList<>();
            JSONArray f = en.getValue().optJSONArray("found");
            for (int i = 0; f != null && i < f.length(); i++) {
                JSONObject o = f.optJSONObject(i);
                if (o.optLong("at") < from || !Collections.disjoint(ids(o), seen)) continue;
                Ep e = new Ep();
                e.id = o.optString("id");
                e.season = o.optString("s");
                e.number = o.optInt("n");
                e.title = o.optString("title");
                e.img = o.optString("img").isEmpty() ? null : o.optString("img");
                e.at = o.optLong("at");
                eps.add(e);
            }
            if (!eps.isEmpty()) all.put(en.getKey(), eps);
        }
        List<String> order = new ArrayList<>(all.keySet());
        Collections.sort(order, (a, b) -> Long.compare(last(all.get(b)), last(all.get(a))));
        for (String s : order) out.put(s, all.get(s));
        return out;
    }

    private static long last(List<Ep> l) {
        long t = 0;
        for (Ep e : l) t = Math.max(t, e.at);
        return t;
    }

    /** Chaves (skey) do episódio, incluindo as dos arquivos antigos dele. */
    private static List<String> ids(JSONObject f) {
        List<String> out = new ArrayList<>();
        out.add("x:episode:" + f.optString("id"));
        JSONArray w = f.optJSONArray("was");
        for (int i = 0; w != null && i < w.length(); i++) out.add("x:episode:" + w.optString(i));
        return out;
    }

    /** As séries com novidade em qualquer versão: o card pode mostrar outra que não a acompanhada. */
    public static Set<String> badges(Context c, Collection<String> sids) { return Db.get(c).allVersions(sids); }

    /** Liga o selo "Novo episódio" nas capas das séries que têm novidade. */
    public static void mark(Collection<Media> list, Set<String> sids) {
        for (Media m : list) m.isNew = m.kind == Media.SERIES && m.sid != null && sids.contains(m.sid);
    }

    /** Nome do episódio sem o da série nem "S01E02" ("" quando não sobra nada). */
    public static String name(String title, String series) {
        String t = Versions.episode(title, series);
        return t.matches("(?i)epis[oó]dio \\d+") ? "" : t;
    }

    /** Um card da fileira Novos Episódios. */
    public static final class Row {
        /** card = o que aparece; series = o que abre (na temporada da novidade). */
        public Media card, series;
        public final List<String> skeys = new ArrayList<>();
    }

    public static List<Row> rows(Context c, Map<String, List<Ep>> news) {
        List<Row> out = new ArrayList<>();
        Set<String> titles = new java.util.HashSet<>();
        Db db = Db.get(c);
        for (Map.Entry<String, List<Ep>> en : news.entrySet()) {
            Media s = db.visible("x:series:" + en.getKey());
            if (s == null || !titles.add(db.titleKey(s.skey))) continue; // saiu da lista, oculta ou bloqueada; ou outra versão da mesma série
            List<Ep> eps = en.getValue();
            Ep e = eps.get(0);
            Row r = new Row();
            r.series = s;
            s.goSeason = e.season;
            Media m = r.card = new Media(Media.SERIES, s.id, s.title);
            m.skey = s.skey;
            m.sid = s.sid;
            m.dbKind = Db.SERIES;
            m.isNew = true;
            m.poster = s.poster;
            m.backdrop = e.img != null ? e.img : s.backdrop;
            String nm = name(e.title, s.title);
            m.subtitle = eps.size() > 1 ? eps.size() + " novos episódios" : "T" + e.season + " · E" + e.number + (nm.isEmpty() ? "" : "  " + nm);
            for (Ep x : eps) r.skeys.add("x:episode:" + x.id);
            out.add(r);
        }
        return out;
    }
}
