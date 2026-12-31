package com.lumen.play.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.util.ArrayList;
import java.util.List;

/**
 * Cache local em SQLite: categorias, canais/filmes/séries, favoritos e histórico.
 * As telas leem direto por Cursor (só as linhas visíveis ficam na memória),
 * então listas com dezenas de milhares de itens não pesam na RAM.
 */
public final class Db extends SQLiteOpenHelper {
    public static final String LIVE = "live", VOD = "vod", SERIES = "series", EPISODE = "episode";
    /** Categoria virtual de favoritos (usada pelas listas e pelo player). */
    public static final String CAT_FAV = "\u0001fav", CAT_ALL = "\u0001all", CAT_RECENT = "\u0001recent";

    private static Db inst;
    private static String instProfile;
    private Context app;

    /**
     * Controle parental: com o PIN ativo e ainda não desbloqueado, some tudo de categorias adultas.
     * a = prefixo da tabela item na consulta ("item." ou "i."). Sempre qualificado: sem prefixo,
     * "kind"/"cid" dentro da subconsulta seriam as colunas de cat e tudo sumiria.
     */
    private String safe(String a) {
        // Ocultos (canais/títulos e categorias inteiras) nunca aparecem.
        String hidden = " AND NOT EXISTS (SELECT 1 FROM hide hx WHERE (hx.what='item' AND hx.id=" + a + "skey) "
                + "OR (hx.what='cat' AND hx.kind=" + a + "kind AND hx.id=" + a + "cid))";
        if (app == null || !Prefs.locked(app)) return hidden;
        return hidden + " AND NOT EXISTS (SELECT 1 FROM cat k WHERE k.kind=" + a + "kind AND k.cid=" + a + "cid AND k.adult=1)";
    }

    /** Pessoa ativa (favoritos e histórico são de cada uma). */
    private String u() { return Users.active(app); }

    /** Banco da lista ativa (cada lista/perfil tem o seu). */
    public static synchronized Db get(Context c) {
        String p = Profiles.active(c);
        if (inst == null || !p.equals(instProfile)) {
            if (inst != null) inst.close();
            inst = new Db(c.getApplicationContext(), Profiles.dbName(p));
            inst.app = c.getApplicationContext();
            instProfile = p;
        }
        return inst;
    }

    static synchronized void closeAll() {
        if (inst != null) inst.close();
        inst = null;
        instProfile = null;
    }

    private Db(Context c, String name) { super(c, name, null, 14); }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.enableWriteAheadLogging();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE cat (kind TEXT NOT NULL, cid TEXT NOT NULL, name TEXT NOT NULL, pos INTEGER, adult INTEGER DEFAULT 0, "
                + "PRIMARY KEY (kind, cid))");
        // skey: identidade estável do item (id do Xtream ou URL da M3U), usada por favoritos e histórico.
        // sid: id do Xtream (para get_vod_info / get_series_info / get_short_epg).
        db.execSQL("CREATE TABLE item (_id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, cid TEXT, "
                + "skey TEXT NOT NULL, name TEXT NOT NULL, num INTEGER, logo TEXT, url TEXT NOT NULL, epg TEXT, "
                + "rating TEXT, added INTEGER, sid TEXT, norm TEXT)");
        db.execSQL("CREATE INDEX item_cat ON item (kind, cid, num)");
        db.execSQL("CREATE INDEX item_key ON item (skey)");
        db.execSQL("CREATE INDEX item_added ON item (kind, added)");
        createProg(db);
        createUserTables(db);
        createRate(db);
        createArt(db);
        createV8(db);
        createV9(db);
        createV10(db);
        createV12(db);
        createV13(db);
        createV14(db);
    }

    /**
     * v14: um card por título (Versions). name passa a ser o título limpo e raw guarda o nome do servidor; label é a
     * versão, grp a chave comum das versões (multi=1 quando há mais de uma) e rnk/rnkl a ordem delas para dublado ou
     * legendado primeiro. Num catálogo antigo, raw nulo quer dizer que falta agrupar (mergePending).
     */
    private static void createV14(SQLiteDatabase db) {
        for (String col : new String[] {"raw TEXT", "label TEXT", "grp TEXT", "multi INTEGER DEFAULT 0", "rnk INTEGER DEFAULT 0", "rnkl INTEGER DEFAULT 0"})
            db.execSQL("ALTER TABLE item ADD COLUMN " + col);
        db.execSQL("CREATE INDEX IF NOT EXISTS item_grp ON item (grp)");
        db.execSQL("CREATE INDEX IF NOT EXISTS eplist_sid ON eplist (sid)");
    }

    /** Agrupa o catálogo baixado antes da v14. Demora alguns segundos na TV: chamar fora da tela. Devolve true se mudou. */
    public boolean mergePending() {
        SQLiteDatabase db = getWritableDatabase();
        boolean any = false;
        android.content.SharedPreferences sp = app.getSharedPreferences("title_rules", Context.MODE_PRIVATE);
        final boolean rules = sp.getInt(getDatabaseName(), 1) < Versions.RULES; // os nomes passaram a ser limpos de outro jeito
        for (String kind : new String[] {VOD, SERIES}) {
            db.beginTransactionNonExclusive();
            try {
                boolean old;
                try (Cursor c = db.rawQuery("SELECT 1 FROM item WHERE kind=?" + (rules ? "" : " AND raw IS NULL") + " LIMIT 1", new String[] {kind})) {
                    old = c.moveToFirst();
                }
                if (old) Versions.apply(db, "item", kind);
                any |= old;
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (rules) sp.edit().putInt(getDatabaseName(), Versions.RULES).apply();
        return any;
    }

    /**
     * Só uma versão de cada título: a melhor entre as visíveis do recorte. scope limita o recorte (categoria, Minha
     * Lista) e usa o prefixo "j.". Para consultas em "item" sem apelido.
     */
    private String one(String scope) {
        return " AND (item.multi=0 OR item._id=(SELECT j._id FROM item j WHERE j.grp=item.grp AND +j.kind=item.kind" + scope + safe("j.")
                + " ORDER BY j." + (app != null && Prefs.audioLang(app) == 1 ? "rnkl" : "rnk") + ", j._id LIMIT 1))";
    }

    /** O "+" impede o SQLite de percorrer a categoria inteira para cada título: a busca tem de ser pelo grp. */
    private static String inCat(String cid) { return " AND +j.cid=" + android.database.DatabaseUtils.sqlEscapeString(cid); }

    /** Todas as versões do título, a própria primeiro. */
    private List<String> keys(String skey) {
        List<String> out = new ArrayList<>();
        out.add(skey);
        if (skey == null) return out;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT j.skey FROM item i JOIN item j ON j.grp=i.grp AND j.kind=i.kind "
                + "WHERE i.skey=? AND i.multi=1", new String[] {skey})) {
            while (c.moveToNext()) if (!out.contains(c.getString(0))) out.add(c.getString(0));
        }
        return out;
    }

    /** Chaves do mesmo título: as versões de um filme ou os episódios já conhecidos da série de um episódio. */
    public List<String> sameTitle(String skey) {
        String sid = seriesOf(skey);
        if (sid == null) return keys(skey);
        List<String> out = new ArrayList<>();
        out.add(skey);
        for (String k : keys("x:series:" + sid)) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT skey FROM epi WHERE series=?", new String[] {k.substring(k.lastIndexOf(':') + 1)})) {
                while (c.moveToNext()) out.add(c.getString(0));
            }
        }
        return out;
    }

    /** O filme, a série ou o canal que a TV diz estar passando (chave do filme, episódio ou canal), ou null. */
    public Media titleOf(String skey, String name) {
        if (!skey.startsWith("x:episode:")) return itemByKey(skey);
        String sid = seriesOf(skey);
        Media m = sid == null ? null : seriesBySid(sid);
        if (m != null || name == null || name.isEmpty()) return m;
        // Série nunca aberta neste aparelho: acha pelo nome.
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind='series' AND name=? LIMIT 1", new String[] {name})) {
            return c.moveToFirst() ? media(c) : null;
        }
    }

    /** O que identifica o título, igual em todas as versões. */
    String titleKey(String skey) {
        List<String> k = keys(skey);
        return java.util.Collections.min(k);
    }

    /** "(?,?)" para as chaves e os argumentos com a pessoa ativa na frente. */
    private static String marks(List<String> keys) { return "(" + android.text.TextUtils.join(",", java.util.Collections.nCopies(keys.size(), "?")) + ")"; }

    private String[] withUser(List<String> keys) {
        List<String> a = new ArrayList<>(keys);
        a.add(0, u());
        return a.toArray(new String[0]);
    }

    /** O que está na lista da pessoa, por qualquer versão: o ✓ vale para o card, seja qual for a versão dele. */
    public java.util.Set<String> favKeys(String kind) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT i.skey FROM fav f JOIN item i ON i.skey=f.skey WHERE f.usr=?1 AND +i.kind=?2 "
                + "UNION SELECT j.skey FROM fav f JOIN item i ON i.skey=f.skey AND i.multi=1 JOIN item j ON j.grp=i.grp AND j.kind=i.kind "
                + "WHERE f.usr=?1 AND +i.kind=?2", new String[] {u(), kind})) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    public int favCount(String kind) {
        try (Cursor c = favorites(kind, -1, SORT_AZ)) { // a ordem não importa aqui
            return c.getCount();
        }
    }

    /** Ids das séries pedidas e das outras versões delas. */
    java.util.Set<String> allVersions(java.util.Collection<String> sids) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String s : sids) for (String k : keys("x:series:" + s)) out.add(k.substring(9));
        return out;
    }

    /** Versões visíveis do título de m, na ordem do menu: title limpo, version ("Legendado") e rawName (nome do servidor). */
    public List<Media> versions(String skey) {
        List<Media> out = new ArrayList<>();
        List<String> k = keys(skey);
        java.util.Set<String> seen = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + ", label, raw FROM item WHERE label IS NOT NULL AND skey IN " + marks(k)
                + safe("item.") + " ORDER BY " + (app != null && Prefs.audioLang(app) == 1 ? "rnkl" : "rnk") + ", _id", k.toArray(new String[0]))) {
            while (c.moveToNext()) {
                Media m = media(c);
                if (!seen.add(m.skey)) continue;
                m.version = c.getString(10);
                m.rawName = c.getString(11);
                out.add(m);
            }
        }
        return out;
    }

    /** A versão vista por último (filme ou série), ou null se a pessoa ainda não viu nenhuma. */
    public String lastVersion(String skey) {
        List<String> k = keys(skey);
        if (k.size() < 2) return null;
        if (skey.startsWith("x:series:")) {
            for (Last l : lastEpisodes()) if (k.contains("x:series:" + l.series)) return "x:series:" + l.series;
            return null;
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT skey FROM hist WHERE usr=? AND skey IN " + marks(k) + " ORDER BY ts DESC LIMIT 1", withUser(k))) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** Se a pessoa parou em outra versão da série: {temporada, número, "1" se terminou o episódio}; senão null. */
    public String[] stoppedElsewhere(String series) {
        String last = lastVersion("x:series:" + series);
        if (last == null || last.equals("x:series:" + series)) return null;
        Last l = last(last.substring(9));
        java.util.regex.Matcher m = l == null || l.sub == null ? null : EP_NUM.matcher(l.sub);
        return m == null || !m.find() ? null : new String[] {m.group(1), m.group(2), l.done ? "1" : "0"};
    }

    /** Quem tem o título na Minha Lista por outra versão passa a acompanhar a que está vendo. */
    private void followVersion(SQLiteDatabase db, String skey) {
        List<String> k = keys(skey);
        if (k.size() < 2) return;
        String old = null;
        try (Cursor c = db.rawQuery("SELECT skey FROM fav WHERE usr=? AND skey IN " + marks(k), withUser(k))) {
            while (c.moveToNext()) {
                if (c.getString(0).equals(skey)) return;
                old = c.getString(0);
            }
        }
        if (old == null) return;
        ContentValues v = new ContentValues();
        v.put("skey", skey);
        v.put("ts", System.currentTimeMillis());
        db.updateWithOnConflict("fav", v, "usr=? AND skey=?", new String[] {u(), old}, SQLiteDatabase.CONFLICT_REPLACE);
        tomb(db, u(), "list", old);
    }

    /**
     * v13: episódios de cada série na ordem, para o próximo entrar no Continuar Assistindo sem consultar o servidor
     * (só o que é público: o link é montado na hora), e as séries cujo próximo episódio a pessoa tirou da fileira.
     */
    private static void createV13(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS eplist (series TEXT NOT NULL, ord INTEGER NOT NULL, sid TEXT NOT NULL, season TEXT, "
                + "num INTEGER, title TEXT, img TEXT, ext TEXT, PRIMARY KEY (series, ord))");
        // skey: o episódio terminado quando a pessoa tirou o card. Terminou outro, a série volta.
        db.execSQL("CREATE TABLE IF NOT EXISTS nextoff (usr TEXT NOT NULL, series TEXT NOT NULL, skey TEXT NOT NULL, PRIMARY KEY (usr, series))");
    }

    /** v12: episódios conhecidos das séries acompanhadas (NewEps) e parecidos do TMDB por título (Recs). */
    private static void createV12(SQLiteDatabase db) {
        // n: quantos episódios achados há no registro (evita ler o JSON das séries sem novidade).
        db.execSQL("CREATE TABLE IF NOT EXISTS neweps (sid TEXT PRIMARY KEY, acc TEXT, n INTEGER DEFAULT 0, rec TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS sim (id TEXT PRIMARY KEY, ts INTEGER, miss INTEGER DEFAULT 0, r TEXT)");
    }

    /**
     * v10: remoções recentes (Minha Lista, histórico, assistidos, joinhas, favoritos) de cada pessoa, para a
     * sincronização com o iPad saber que algo saiu de propósito (util/LanSync). what: list, favs, hist, seen, rate.
     */
    private static void createV10(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tomb (usr TEXT NOT NULL, what TEXT NOT NULL, skey TEXT NOT NULL, ts INTEGER, "
                + "PRIMARY KEY (usr, what, skey))");
    }

    /** Anota que skey saiu de "what" agora (só itens do Xtream, os únicos que sincronizam). */
    private void tomb(SQLiteDatabase db, String usr, String what, String skey) {
        if (skey == null || !skey.startsWith("x:")) return;
        ContentValues v = new ContentValues();
        v.put("usr", usr);
        v.put("what", what);
        v.put("skey", skey);
        v.put("ts", System.currentTimeMillis());
        db.insertWithOnConflict("tomb", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** v8: ocultos, episódios já assistidos (por pessoa) e a série de cada episódio (próximo episódio). */
    private static void createV8(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS hide (kind TEXT NOT NULL, what TEXT NOT NULL, id TEXT NOT NULL, name TEXT, ts INTEGER, "
                + "PRIMARY KEY (kind, what, id))");
        db.execSQL("CREATE TABLE IF NOT EXISTS seen (usr TEXT NOT NULL, skey TEXT NOT NULL, ts INTEGER, PRIMARY KEY (usr, skey))");
        db.execSQL("CREATE TABLE IF NOT EXISTS epi (skey TEXT PRIMARY KEY, series TEXT NOT NULL)");
    }

    /** v9: capa escolhida à mão (Trocar capa): a atualização automática não sobrescreve. */
    private static void createV9(SQLiteDatabase db) {
        try {
            db.execSQL("ALTER TABLE art ADD COLUMN manual INTEGER DEFAULT 0");
        } catch (android.database.SQLException ignored) {
            // coluna já existe
        }
    }

    /** v7: capas e fundos em resolução maior (ficha get_vod_info/get_series_info) dos itens da Minha Lista. */
    private static void createArt(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS art (skey TEXT PRIMARY KEY, poster TEXT, backdrop TEXT, ts INTEGER)");
    }

    /** v6: Gostei (1) / Não gostei (-1) de cada pessoa. */
    private static void createRate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS rate (usr TEXT NOT NULL, skey TEXT NOT NULL, val INTEGER, ts INTEGER, PRIMARY KEY (usr, skey))");
    }

    /** v4: favoritos e histórico por pessoa (usr). */
    private static void createUserTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE fav (usr TEXT NOT NULL, skey TEXT NOT NULL, kind TEXT, ts INTEGER, PRIMARY KEY (usr, skey))");
        db.execSQL("CREATE TABLE hist (usr TEXT NOT NULL, skey TEXT NOT NULL, kind TEXT, name TEXT, sub TEXT, logo TEXT, url TEXT, "
                + "pos INTEGER, dur INTEGER, ts INTEGER, PRIMARY KEY (usr, skey))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) {
            // v2: nome sem acentos para a Busca. Preenchido de novo na próxima sincronização.
            db.execSQL("ALTER TABLE item ADD COLUMN norm TEXT");
            db.execSQL("UPDATE item SET norm=lower(name)");
        }
        if (oldV < 3) createProg(db);
        if (oldV < 4) {
            // Favoritos e histórico antigos ficam com a primeira pessoa (u1).
            db.execSQL("ALTER TABLE fav RENAME TO fav_old");
            db.execSQL("ALTER TABLE hist RENAME TO hist_old");
            createUserTables(db);
            db.execSQL("INSERT INTO fav SELECT 'u1', skey, kind, ts FROM fav_old");
            db.execSQL("INSERT INTO hist SELECT 'u1', skey, kind, name, sub, logo, url, pos, dur, ts FROM hist_old");
            db.execSQL("DROP TABLE fav_old");
            db.execSQL("DROP TABLE hist_old");
        }
        if (oldV < 5) {
            // v5: categorias adultas marcadas (controle parental).
            db.execSQL("ALTER TABLE cat ADD COLUMN adult INTEGER DEFAULT 0");
            try (Cursor c = db.rawQuery("SELECT rowid, name FROM cat", null)) {
                while (c.moveToNext()) {
                    if (Prefs.adultName(c.getString(1))) db.execSQL("UPDATE cat SET adult=1 WHERE rowid=" + c.getLong(0));
                }
            }
        }
        if (oldV < 6) createRate(db);
        if (oldV < 7) createArt(db);
        if (oldV < 8) createV8(db);
        if (oldV < 9) createV9(db);
        if (oldV < 10) createV10(db);
        if (oldV < 12) createV12(db);
        if (oldV < 13) createV13(db);
        if (oldV < 14) createV14(db);
        if (oldV < 11) {
            // v11: lista de nomes adultos maior (OnlyFans, Privacy…): remarca as categorias já baixadas.
            try (Cursor c = db.rawQuery("SELECT rowid, name FROM cat", null)) {
                while (c.moveToNext()) {
                    db.execSQL("UPDATE cat SET adult=" + (Prefs.adultName(c.getString(1)) ? 1 : 0) + " WHERE rowid=" + c.getLong(0));
                }
            }
        }
    }

    /** Guia de programação (XMLTV): só dos canais da lista e de poucas horas atrás até ~1 dia e meio à frente. */
    private static void createProg(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS prog (ch TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, "
                + "title TEXT, descr TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS prog_ch ON prog (ch, stop)");
    }

    /** Minúsculas e sem acentos ("Ação" → "acao"), para buscar com o teclado simples. */
    public static String norm(String s) {
        if (s == null) return "";
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (Character.getType(ch) == Character.NON_SPACING_MARK) continue;
            sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    /** Apaga o catálogo (ao trocar de lista). Favoritos e histórico ficam. */
    public void clearCatalog() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("item", null, null);
        db.delete("cat", null, null);
        db.delete("prog", null, null);
        db.delete("eplist", null, null); // volta sozinha (NextEps) ou ao abrir a série
    }

    /** Limpar cache: catálogo e capas buscadas. Minha Lista, histórico e capas escolhidas à mão ficam. */
    public void clearCache() {
        clearCatalog();
        getWritableDatabase().delete("art", "COALESCE(manual, 0)=0", null);
        getWritableDatabase().delete("sim", null, null);
    }

    // ---------- leitura ----------

    /** Categorias de um tipo, na ordem do provedor, só as que têm itens. Colunas: _id, cid, name. */
    public Cursor categories(String kind) {
        return getReadableDatabase().rawQuery(
                "SELECT rowid AS _id, cid, name FROM cat WHERE kind=?" + (app != null && Prefs.locked(app) ? " AND adult=0" : "")
                        + " AND NOT EXISTS (SELECT 1 FROM hide hx WHERE hx.what='cat' AND hx.kind=cat.kind AND hx.id=cat.cid) AND EXISTS "
                        + "(SELECT 1 FROM item WHERE item.kind=cat.kind AND item.cid=cat.cid) ORDER BY pos",
                new String[] {kind});
    }

    public static final String ITEM_COLS = "_id, name, num, logo, url, skey, epg, rating, sid, kind";
    public static final int C_ID = 0, C_NAME = 1, C_NUM = 2, C_LOGO = 3, C_URL = 4, C_KEY = 5, C_EPG = 6, C_RATING = 7,
            C_SID = 8, C_KIND = 9;

    /** Itens de uma categoria; cid = {@link #CAT_ALL} para todos e {@link #CAT_FAV} para favoritos. */
    public Cursor items(String kind, String cid) {
        if (CAT_FAV.equals(cid)) return favorites(kind, -1);
        if (CAT_RECENT.equals(cid)) return recentChannels(50);
        String order = LIVE.equals(kind) ? " ORDER BY num, _id" : " ORDER BY _id";
        if (cid == null || CAT_ALL.equals(cid)) {
            return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=?" + safe("item.") + (LIVE.equals(kind) ? "" : one("")) + order,
                    new String[] {kind});
        }
        return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=? AND cid=?" + safe("item.") + (LIVE.equals(kind) ? "" : one(inCat(cid))) + order,
                new String[] {kind, cid});
    }

    /**
     * Títulos da categoria que batem com a busca (sem acentos, palavra por palavra: "home ara" acha "Homem-Aranha").
     * Busca vazia = {@link #items}.
     */
    public Cursor items(String kind, String cid, String q) {
        List<String> args = new ArrayList<>();
        String sql = filtered(kind, cid, q, args);
        if (sql == null) return items(kind, cid);
        return getReadableDatabase().rawQuery(sql, args.toArray(new String[0]));
    }

    /** Ordem dos títulos em Filmes e Séries (Prefs.catSort). */
    public static final int SORT_NEW = 0, SORT_AZ = 1, SORT_ZA = 2, SORT_RATING = 3;

    /** p = apelido da tabela ("i."). A nota vem de 0 a 10 ou de 0 a 100; sem nota vai para o fim. */
    private static String sortBy(int sort, String p) {
        switch (sort) {
            case SORT_AZ: return p + "norm, " + p + "_id";
            case SORT_ZA: return p + "norm DESC, " + p + "_id";
            case SORT_RATING:
                String r = "CAST(" + p + "rating AS REAL)";
                return "CASE WHEN " + r + " > 10 THEN " + r + " / 10 ELSE " + r + " END DESC, " + p + "norm, " + p + "_id";
            default: return p + "added DESC, " + p + "_id";
        }
    }

    /** Títulos de Filmes ou Séries na ordem escolhida. Na Minha Lista, "novidades" = o que foi guardado ou visto por último. */
    public Cursor titles(String kind, String cid, String q, int sort) {
        List<String> args = new ArrayList<>();
        String sql = filtered(kind, cid, q, args);
        if (sql == null) {
            if (CAT_FAV.equals(cid)) return favorites(kind, -1, sort);
            boolean all = cid == null || CAT_ALL.equals(cid);
            args.add(kind);
            if (!all) args.add(cid);
            sql = "SELECT " + ITEM_COLS + " FROM item WHERE kind=?" + (all ? "" : " AND cid=?") + safe("item.") + one(all ? "" : inCat(cid)) + " ORDER BY _id";
        }
        sql = sql.substring(0, sql.lastIndexOf(" ORDER BY ")) + " ORDER BY " + sortBy(sort, "");
        return getReadableDatabase().rawQuery(sql, args.toArray(new String[0]));
    }

    /** Quantos títulos visíveis há em cada categoria: cid → total. */
    public java.util.Map<String, Integer> countByCat(String kind) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT cid, COUNT(DISTINCT CASE WHEN multi=1 THEN grp ELSE _id END) FROM item WHERE kind=?" + safe("item.") + " GROUP BY cid",
                new String[] {kind})) {
            while (c.moveToNext()) if (c.getString(0) != null) out.put(c.getString(0), c.getInt(1));
        }
        // Filmes e séries: o total não é a soma, porque as versões de um título podem estar em categorias diferentes.
        if (!LIVE.equals(kind)) try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(DISTINCT CASE WHEN multi=1 THEN grp ELSE _id END) FROM item WHERE kind=?"
                + safe("item."), new String[] {kind})) {
            if (c.moveToFirst()) out.put(CAT_ALL, c.getInt(0));
        }
        return out;
    }

    /** SQL de itens da categoria filtrados pelo texto; null se a busca estiver vazia. */
    private String filtered(String kind, String cid, String q, List<String> args) {
        String n = q == null ? "" : norm(q).replace("%", "").replace("_", "").trim();
        if (n.isEmpty()) return null;
        String scope = ""; // o mesmo recorte, para escolher a versão que aparece (one)
        StringBuilder w = new StringBuilder(" WHERE kind=?");
        args.add(kind);
        if (CAT_FAV.equals(cid)) {
            w.append(" AND skey IN (SELECT skey FROM fav WHERE usr=?)");
            scope = " AND +j.skey IN (SELECT skey FROM fav WHERE usr=" + android.database.DatabaseUtils.sqlEscapeString(u()) + ")";
            args.add(u());
        } else if (CAT_RECENT.equals(cid)) {
            w.append(" AND skey IN (SELECT skey FROM hist WHERE usr=?)");
            args.add(u());
        } else if (cid != null && !CAT_ALL.equals(cid)) {
            w.append(" AND cid=?");
            scope = inCat(cid);
            args.add(cid);
        }
        for (String word : n.split("\\s+")) {
            if (word.isEmpty()) continue;
            w.append(" AND norm LIKE ?");
            args.add("%" + word + "%");
        }
        return "SELECT " + ITEM_COLS + " FROM item" + w + safe("item.") + (LIVE.equals(kind) ? "" : one(scope)) + (LIVE.equals(kind) ? " ORDER BY num, _id" : " ORDER BY _id");
    }

    public Cursor liveItems(String cid, String q) {
        List<String> args = new ArrayList<>();
        String sql = filtered(LIVE, cid, q, args);
        if (sql == null) return liveItems(cid);
        return withNow(sql, args.toArray(new String[0]));
    }

    private Cursor withNow(String inner, String[] args) {
        long now = System.currentTimeMillis();
        String p = "(SELECT %s FROM prog WHERE ch=x.epg AND stop>" + now + " AND start<=" + now + " ORDER BY start DESC LIMIT 1)";
        // Coluna 13: título do próximo programa (a lista mostra "21:30 · Próximo", como no iPad).
        String nx = "(SELECT title FROM prog WHERE ch=x.epg AND start>" + now + " ORDER BY start LIMIT 1)";
        return getReadableDatabase().rawQuery("SELECT x.*, " + String.format(p, "title") + ", " + String.format(p, "start")
                + ", " + String.format(p, "stop") + ", " + nx + " FROM (" + inner + ") x", args);
    }

    /** Como {@link #items}, mais o programa atual de cada canal: colunas 10 título, 11 início, 12 fim (ms). */
    public Cursor liveItems(String cid) {
        String inner;
        String[] args;
        if (CAT_RECENT.equals(cid)) {
            inner = "SELECT " + prefixed("i") + " FROM item i JOIN hist h ON h.skey=i.skey AND h.usr=? "
                    + "WHERE +i.kind='live' AND h.kind='live'" + safe("i.") + " GROUP BY i.skey ORDER BY h.ts DESC LIMIT 50";
            args = new String[] {u()};
        } else if (CAT_FAV.equals(cid)) {
            inner = "SELECT " + prefixed("i") + " FROM item i JOIN fav f ON f.skey=i.skey AND f.usr=? WHERE +i.kind='live'" + safe("i.") + " "
                    + "GROUP BY i.skey ORDER BY f.ts DESC";
            args = new String[] {u()};
        } else if (cid == null || CAT_ALL.equals(cid)) {
            inner = "SELECT " + ITEM_COLS + " FROM item WHERE kind='live'" + safe("item.") + " ORDER BY num, _id";
            args = new String[0];
        } else {
            inner = "SELECT " + ITEM_COLS + " FROM item WHERE kind='live' AND cid=?" + safe("item.") + " ORDER BY num, _id";
            args = new String[] {cid};
        }
        return withNow(inner, args);
    }

    public static final int C_NOW = 10, C_NOW_START = 11, C_NOW_STOP = 12, C_NEXT = 13;

    /** Próximos programas de um canal (a partir do atual). Cada item: {título, início, fim, descrição}. */
    public List<String[]> programs(String ch, int limit) {
        List<String[]> out = new ArrayList<>();
        if (ch == null || ch.isEmpty()) return out;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT title, start, stop, descr FROM prog WHERE ch=? AND stop>? "
                + "ORDER BY start LIMIT " + limit, new String[] {ch, String.valueOf(System.currentTimeMillis())})) {
            while (c.moveToNext()) out.add(new String[] {c.getString(0), c.getString(1), c.getString(2), c.getString(3)});
        }
        return out;
    }

    public boolean hasGuide() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM prog LIMIT 1", null)) {
            return c.moveToFirst();
        }
    }

    /** Ids de guia (tvg-id / epg_channel_id) dos canais da lista. */
    public java.util.Set<String> guideIds() {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT epg FROM item WHERE kind='live' AND epg IS NOT NULL", null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    /**
     * Minha Lista (filmes e séries): o que foi adicionado ou assistido por último vem primeiro (a série conta o
     * episódio assistido mais recente). Empate: ordem de adição. Séries terminadas ficam depois de todo o resto.
     */
    private static final String RECENT = "MAX(f.ts, COALESCE(own.t, 0), COALESCE(ver.t, 0))";

    /**
     * O que a pessoa viu e quando: o próprio título (own) e, juntando as versões, o grupo dele (ver). Sai do histórico,
     * que é pequeno, uma vez só: procurar por título relia todos os episódios conhecidos a cada série da lista e levava
     * segundos na TV. CROSS JOIN fixa a ordem da leitura e o "+" em i.kind faz a busca pela chave, não pelo catálogo inteiro.
     */
    private static final String ACTS = "(SELECT h.skey AS k, h.ts AS t FROM hist h WHERE h.usr=?1 UNION ALL "
            + "SELECT 'x:series:' || e.series, h.ts FROM hist h CROSS JOIN epi e ON e.skey=h.skey WHERE h.usr=?1)";
    private static final String LAST_ACT = "LEFT JOIN (SELECT k, MAX(t) AS t FROM " + ACTS + " GROUP BY k) own ON own.k=i.skey "
            + "LEFT JOIN (SELECT j.grp AS g, MAX(x.t) AS t FROM " + ACTS + " x CROSS JOIN item j ON j.skey=x.k WHERE j.grp IS NOT NULL "
            + "GROUP BY j.grp) ver ON i.multi=1 AND ver.g=i.grp ";

    public Cursor favorites(String kind, int limit) { return favorites(kind, limit, SORT_NEW); }

    private Cursor favorites(String kind, int limit, int sort) {
        boolean live = LIVE.equals(kind), recent = !live && sort == SORT_NEW;
        StringBuilder last = new StringBuilder();
        if (recent && SERIES.equals(kind))
            for (String sid : doneSeries()) last.append(last.length() == 0 ? "" : ",").append(android.database.DatabaseUtils.sqlEscapeString(sid));
        // MAX(f.ts): com duas versões do título na lista, vale a que foi guardada por último.
        return getReadableDatabase().rawQuery("SELECT " + prefixed("i").replace("i.logo", "COALESCE(a.poster, i.logo) AS logo")
                + ", MAX(f.ts) FROM fav f CROSS JOIN item i ON i.skey=f.skey LEFT JOIN art a ON a.skey=i.skey " + (recent ? LAST_ACT : "")
                + "WHERE f.usr=?1 AND +i.kind=?2" + safe("i.") + " GROUP BY CASE WHEN i.multi=1 THEN i.grp ELSE i.skey END ORDER BY "
                + (live ? "f.ts DESC" : recent ? (last.length() == 0 ? "" : "i.sid IN (" + last + "), ") + RECENT + " DESC, f.ts DESC" : sortBy(sort, "i."))
                + (limit > 0 ? " LIMIT " + limit : ""), new String[] {u(), kind});
    }

    // ---------- capas melhores e "Já assistidos" ----------

    /**
     * Itens da Minha Lista (de qualquer pessoa) sem a capa grande, ou com ela vencida: {skey, sid, kind}.
     * Revalida a cada 30 dias (o provedor troca capas) e tenta de novo em 3 dias o que veio sem capa.
     */
    public List<String[]> needArt(int limit) {
        List<String[]> out = new ArrayList<>();
        // Minha Lista e filmes começados (Continuar Assistindo).
        try (Cursor c = getReadableDatabase().rawQuery("SELECT i.skey, i.sid, i.kind FROM (SELECT skey FROM fav UNION "
                + "SELECT skey FROM hist WHERE kind='vod' AND pos > 30000) f JOIN item i ON i.skey=f.skey "
                + "LEFT JOIN art a ON a.skey=i.skey WHERE i.kind IN ('vod','series') AND i.sid IS NOT NULL AND COALESCE(a.manual, 0)=0 AND (a.skey IS NULL "
                + "OR a.ts < ? OR (a.poster IS NULL AND a.ts < ?)) GROUP BY i.skey ORDER BY a.ts LIMIT " + limit,
                new String[] {String.valueOf(System.currentTimeMillis() - 30L * 86_400_000L),
                        String.valueOf(System.currentTimeMillis() - 3L * 86_400_000L)})) {
            while (c.moveToNext()) out.add(new String[] {c.getString(0), c.getString(1), c.getString(2)});
        }
        return out;
    }

    /**
     * Diagnóstico (logcat "HolosArt"): de onde vêm as capas e em que tamanho do TMDB. Só servidor e tamanho,
     * nunca o caminho completo do link.
     */
    public String artReport() {
        java.util.Map<String, Integer> n = new java.util.TreeMap<>();
        String[] qs = {"SELECT logo FROM item WHERE kind IN ('vod','series') AND logo IS NOT NULL ORDER BY added DESC LIMIT 400",
                "SELECT poster FROM art WHERE poster IS NOT NULL LIMIT 200", "SELECT backdrop FROM art WHERE backdrop IS NOT NULL LIMIT 200"};
        String[] tag = {"capa", "minhalista", "fundo"};
        for (int q = 0; q < qs.length; q++) {
            try (Cursor c = getReadableDatabase().rawQuery(qs[q], null)) {
                while (c.moveToNext()) {
                    String u = c.getString(0);
                    android.net.Uri uri = android.net.Uri.parse(u);
                    String host = uri.getHost() == null ? "?" : uri.getHost();
                    String size = "";
                    int i = u.indexOf("/t/p/");
                    if (i >= 0) {
                        int e = u.indexOf('/', i + 5);
                        if (e > 0) size = " " + u.substring(i + 5, e);
                    }
                    String k = tag[q] + " " + host + size;
                    Integer v = n.get(k);
                    n.put(k, v == null ? 1 : v + 1);
                }
            } catch (RuntimeException ignored) {
                // coluna/tabela ausente em lista M3U
            }
        }
        return n.toString();
    }

    /** Marca as capas da Minha Lista para buscar de novo (Ajustes e atualização da madrugada). Devolve quantos. */
    public int staleMyListArt() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE art SET ts=0 WHERE skey IN (SELECT skey FROM fav) AND COALESCE(manual, 0)=0");
        try (Cursor c = db.rawQuery("SELECT COUNT(DISTINCT f.skey) FROM fav f JOIN item i ON i.skey=f.skey "
                + "WHERE i.kind IN ('vod','series')", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** Dono das remoções de capa: na TV a capa trocada vale para todas as pessoas. */
    public static final String ALL = "*";

    /** A sincronização trocou alguma capa. */
    public static void artChanged() { artRev++; }

    private static volatile int artRev;

    /** Muda sempre que uma capa escolhida à mão entra ou sai. */
    public static int artRev() { return artRev; }

    /** Capa escolhida à mão em "Trocar capa" (wide pode ser null: aí a capa faz as vezes de fundo). */
    public void setManualArt(String skey, String poster, String wide) {
        long now = System.currentTimeMillis();
        for (String k : keys(skey)) {
            ContentValues v = new ContentValues();
            v.put("skey", k);
            v.put("poster", poster);
            v.put("backdrop", wide);
            v.put("ts", now);
            v.put("manual", 1);
            getWritableDatabase().insertWithOnConflict("art", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
        artRev++;
    }

    /** Volta à capa do provedor (a próxima atualização busca de novo). */
    public void clearManualArt(String skey) {
        SQLiteDatabase db = getWritableDatabase();
        for (String k : keys(skey)) {
            db.delete("art", "skey=? AND manual=1", new String[] {k});
            tomb(db, ALL, "art", k); // desfaz também no iPhone e no iPad
        }
        artRev++;
    }

    /** {_id} de um canal pela chave (transmissão do iPad), ou null. */
    public long[] liveRef(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT _id FROM item WHERE skey=? AND kind='live' LIMIT 1", new String[] {skey})) {
            return c.moveToFirst() ? new long[] {c.getLong(0)} : null;
        }
    }

    public String liveCid(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT cid FROM item WHERE skey=? LIMIT 1", new String[] {skey})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    public Media itemByKey(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE skey=? LIMIT 1", new String[] {skey})) {
            return c.moveToFirst() ? media(c) : null;
        }
    }

    public String nameOf(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name FROM item WHERE skey=? LIMIT 1", new String[] {skey})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** {poster, backdrop} guardados (automáticos ou à mão), ou null. */
    public String[] artOf(String skey) {
        if (skey == null) return null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT poster, backdrop FROM art WHERE skey=?", new String[] {skey})) {
            return c.moveToFirst() ? new String[] {c.getString(0), c.getString(1)} : null;
        }
    }

    /** {poster, backdrop} escolhidos à mão, ou null. */
    public String[] manualArt(String skey) {
        if (skey == null) return null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT poster, backdrop FROM art WHERE skey=? AND manual=1",
                new String[] {skey})) {
            return c.moveToFirst() ? new String[] {c.getString(0), c.getString(1)} : null;
        }
    }

    public void putArt(String skey, String poster, String backdrop) {
        ContentValues v = new ContentValues();
        v.put("skey", skey);
        v.put("poster", poster);
        v.put("backdrop", backdrop);
        v.put("ts", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("art", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * "Já assistidos" da pessoa ativa: filmes vistos até o fim e filmes/séries avaliados, mais recentes primeiro.
     * Media.myRate = 1 (👍), -1 (👎) ou 0.
     */
    public List<Media> watched(int limit) {
        List<Media> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String cols = prefixed("i").replace("i.logo", "COALESCE(a.poster, i.logo) AS logo");
        String sql = "SELECT " + cols + ", r.val, MAX(COALESCE(h.ts, 0), COALESCE(r.ts, 0)) AS t, CASE WHEN i.multi=1 THEN i.grp ELSE i.skey END FROM item i "
                + "LEFT JOIN hist h ON h.skey=i.skey AND h.usr=? LEFT JOIN rate r ON r.skey=i.skey AND r.usr=? "
                + "LEFT JOIN art a ON a.skey=i.skey "
                + "WHERE i.kind IN ('vod','series') AND (r.val IS NOT NULL OR (i.kind='vod' AND " + done("h.") + "))"
                + safe("i.") + " GROUP BY i.skey ORDER BY t DESC LIMIT " + limit * 3;
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[] {u(), u()})) {
            while (c.moveToNext()) {
                Media m = media(c);
                if (out.size() >= limit) break;
                if (!seen.add(c.getString(12))) continue; // outra versão do mesmo título
                m.myRate = rating(m.skey);
                out.add(m);
            }
        }
        return out;
    }

    // ---------- categorias favoritas (viram fileiras no Início) ----------

    private static String catKey(String kind, String cid) { return "cat:" + kind + ":" + cid; }

    public boolean isFavCat(String kind, String cid) { return isFav(catKey(kind, cid)); }

    public boolean toggleFavCat(String kind, String cid) { return toggleFav(catKey(kind, cid), "cat"); }

    /** Categorias favoritas da pessoa ativa, na ordem em que foram marcadas: {kind, cid, name}. */
    public List<String[]> favCategories() {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT k.kind, k.cid, k.name FROM fav f JOIN cat k ON f.skey = 'cat:' || k.kind || ':' || k.cid "
                + "WHERE f.usr=? AND f.kind='cat'" + (app != null && Prefs.locked(app) ? " AND k.adult=0" : "") + " ORDER BY f.ts", new String[] {u()})) {
            while (c.moveToNext()) out.add(new String[] {c.getString(0), c.getString(1), c.getString(2)});
        }
        return out;
    }

    /** Itens mais novos de uma categoria (para as fileiras do Início). */
    public Cursor recentIn(String kind, String cid, int limit) {
        String order = LIVE.equals(kind) ? " ORDER BY num, _id" : " ORDER BY (logo IS NULL), added DESC, _id DESC";
        return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=? AND cid=?" + safe("item.") + (LIVE.equals(kind) ? "" : one(inCat(cid))) + order
                + " LIMIT " + limit, new String[] {kind, cid});
    }

    /** Adicionados recentemente na(s) categoria(s) "Lançamentos" do provedor. */
    public Cursor releases(String kind, int limit) {
        String cats = "cid IN (SELECT cid FROM cat WHERE kind='" + kind + "' "
                + "AND (name LIKE '%lan_amento%' OR name LIKE '%estreia%' OR name LIKE '%estréia%' OR name LIKE '%new release%'))";
        return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=? AND " + cats + safe("item.") + one(" AND +j." + cats) + " ORDER BY (logo IS NULL), added DESC, _id DESC LIMIT " + limit, new String[] {kind});
    }

    public Cursor recent(String kind, int limit) {
        return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=?" + safe("item.") + one("") + " "
                + "ORDER BY (logo IS NULL), added DESC, _id DESC LIMIT " + limit, new String[] {kind});
    }

    /** Busca por trecho do nome (sem acento/maiúscula). Quem começa com o termo vem primeiro. */
    public Cursor search(String kind, String q, int limit) {
        String n = norm(q).replace("%", "").replace("_", "").trim();
        return getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind=? AND norm LIKE ?" + safe("item.") + (LIVE.equals(kind) ? "" : one("")) + " "
                + "ORDER BY (norm NOT LIKE ?), (norm NOT LIKE ?), length(name), _id LIMIT " + limit,
                new String[] {kind, "%" + n + "%", n + "%", "% " + n + "%"});
    }

    public int count(String kind) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(DISTINCT CASE WHEN multi=1 THEN grp ELSE _id END) FROM item WHERE kind=?", new String[] {kind})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private static String prefixed(String p) {
        StringBuilder sb = new StringBuilder();
        for (String col : ITEM_COLS.split(", ")) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(p).append('.').append(col);
        }
        return sb.toString();
    }

    /** Lê a linha atual de um cursor com {@link #ITEM_COLS} para um {@link Media}. */
    public static Media media(Cursor c) {
        String kind = c.getString(C_KIND);
        int k = LIVE.equals(kind) ? Media.CHANNEL : SERIES.equals(kind) ? Media.SERIES : Media.MOVIE;
        Media m = new Media(k, c.getLong(C_ID), c.getString(C_NAME));
        m.number = c.getInt(C_NUM);
        m.poster = c.getString(C_LOGO);
        m.url = c.getString(C_URL);
        m.skey = c.getString(C_KEY);
        m.epg = c.getString(C_EPG);
        m.sid = c.getString(C_SID);
        m.dbKind = kind;
        String r = c.getString(C_RATING);
        if (r != null && !r.isEmpty() && !"0".equals(r)) m.rating = r;
        return m;
    }

    public List<Media> list(Cursor c) {
        List<Media> out = new ArrayList<>();
        try {
            while (c.moveToNext()) out.add(media(c));
        } finally {
            c.close();
        }
        return out;
    }

    public Media item(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE _id=?",
                new String[] {String.valueOf(id)})) {
            return c.moveToFirst() ? media(c) : null;
        }
    }

    // ---------- favoritos e histórico ----------

    public boolean isFav(String skey) {
        List<String> k = keys(skey);
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM fav WHERE usr=? AND skey IN " + marks(k), withUser(k))) {
            return c.moveToFirst();
        }
    }

    /** Alterna o favorito; devolve true se ficou favoritado. */
    public boolean toggleFav(String skey, String kind) {
        SQLiteDatabase db = getWritableDatabase();
        if (isFav(skey)) {
            for (String k : keys(skey)) {
                if (db.delete("fav", "usr=? AND skey=?", new String[] {u(), k}) > 0) tomb(db, u(), k.startsWith("x:live:") ? "favs" : "list", k);
            }
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("usr", u());
        v.put("skey", skey);
        v.put("kind", kind);
        v.put("ts", System.currentTimeMillis());
        db.insertWithOnConflict("fav", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        return true;
    }

    /**
     * Terminou de ver: passou da porcentagem de Ajustes (padrão 91%) ou está nos últimos 90 s (créditos).
     * Com a marcação automática desligada, vale só a regra dos créditos.
     */
    public static boolean isDone(Context c, long pos, long dur) {
        if (dur <= 0) return false;
        int pct = c == null ? 91 : Prefs.seenPct(c);
        return pos >= dur - 90_000 || (pct > 0 && pos * 100 >= dur * pct);
    }

    /** A mesma regra de {@link #isDone} em SQL, para a tabela hist com o prefixo dado ("" ou "h."). */
    private String done(String a) {
        int pct = app == null ? 91 : Prefs.seenPct(app);
        return "(" + a + "dur > 0 AND (" + a + "pos >= " + a + "dur - 90000"
                + (pct > 0 ? " OR " + a + "pos * 100 >= " + a + "dur * " + pct : "") + "))";
    }

    public void saveHistory(String skey, String kind, String name, String sub, String logo, String url, long pos, long dur) {
        if (u().isEmpty()) return; // mandado por alguém que não existe nesta TV: o celular guarda o dele
        ContentValues v = new ContentValues();
        v.put("usr", u());
        v.put("skey", skey);
        v.put("kind", kind);
        v.put("name", name);
        v.put("sub", sub);
        v.put("logo", logo);
        v.put("url", url);
        v.put("pos", pos);
        v.put("dur", dur);
        v.put("ts", System.currentTimeMillis());
        SQLiteDatabase db = getWritableDatabase();
        db.insertWithOnConflict("hist", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        db.execSQL("DELETE FROM hist WHERE usr=? AND skey NOT IN (SELECT skey FROM hist WHERE usr=? ORDER BY ts DESC LIMIT 300)",
                new Object[] {u(), u()});
        String series = EPISODE.equals(kind) ? seriesOf(skey) : null;
        if (VOD.equals(kind) || series != null) followVersion(db, series == null ? skey : "x:series:" + series);
        // Já assistido automático: ao passar da porcentagem escolhida, fica marcado de vez (sobrevive à limpeza do histórico).
        if ((VOD.equals(kind) || EPISODE.equals(kind)) && app != null && Prefs.seenPct(app) > 0
                && dur > 0 && pos * 100 >= dur * Prefs.seenPct(app)) {
            ContentValues sv = new ContentValues();
            sv.put("usr", u());
            sv.put("skey", skey);
            sv.put("ts", System.currentTimeMillis());
            db.insertWithOnConflict("seen", null, sv, SQLiteDatabase.CONFLICT_IGNORE);
        }
        if (app != null && (VOD.equals(kind) || EPISODE.equals(kind))) {
            // Tela inicial da TV: só de quem está na tela.
            if (u().equals(Users.onScreen(app))) com.lumen.play.util.WatchNext.publish(app, u(), skey, EPISODE.equals(kind), name, sub, logo, pos, dur);
            com.lumen.play.util.ContinueProvider.changed(app);
        }
    }

    public void removeHistory(String skey) {
        getWritableDatabase().delete("hist", "usr=? AND skey=?", new String[] {u(), skey});
        tomb(getWritableDatabase(), u(), "hist", skey);
        if (app != null) {
            com.lumen.play.util.WatchNext.remove(app, skey);
            com.lumen.play.util.ContinueProvider.changed(app);
        }
    }

    /** Tira do Watch Next da TV os itens do histórico que vão ser apagados. */
    private void unpublish(String where, String[] args) {
        if (app == null) return;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT skey FROM hist WHERE " + where, args)) {
            while (c.moveToNext()) com.lumen.play.util.WatchNext.remove(app, c.getString(0));
        }
    }

    /** Posição salva (ms) de um filme/episódio, ou 0 se não vale retomar. */
    public long resumePos(String skey) {
        List<String> k = keys(skey);
        // Vale o que foi visto por último em qualquer versão: trocar de dublado para legendado não perde o ponto.
        if (skey != null && skey.startsWith("x:episode:")) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT 'x:episode:' || l2.sid FROM eplist l JOIN item i ON i.skey='x:series:' || l.series AND i.multi=1 "
                    + "JOIN item j ON j.grp=i.grp AND j.kind=i.kind JOIN eplist l2 ON l2.series=j.sid AND l2.season=l.season AND l2.num=l.num "
                    + "WHERE l.sid=? AND l.num > 0", new String[] {skey.substring(10)})) {
                while (c.moveToNext()) if (!k.contains(c.getString(0))) k.add(c.getString(0));
            }
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pos, dur FROM hist WHERE usr=? AND skey IN " + marks(k) + " ORDER BY ts DESC LIMIT 1", withUser(k))) {
            if (!c.moveToFirst()) return 0;
            long pos = c.getLong(0), dur = c.getLong(1);
            if (pos < 30_000 || isDone(app, pos, dur)) return 0;
            return pos;
        }
    }

    /** Uma linha do Continuar Assistindo. */
    private static final class Cw {
        String skey, kind, name, sub, logo, url, backdrop, artPoster;
        boolean manual, next;
        long pos, dur, ts;
    }

    /** O último episódio que a pessoa viu de uma série (começou de verdade ou terminou). */
    private static final class Last {
        String series, skey, name, sub;
        boolean done;
        long ts;
    }

    /** O último episódio visto de cada série, da mais recente para a mais antiga. Aberto por menos de 30 s não conta. */
    private List<Last> lastEpisodes() {
        List<Last> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String d = "(" + done("h.") + " OR EXISTS (SELECT 1 FROM seen s WHERE s.usr=h.usr AND s.skey=h.skey))";
        try (Cursor c = getReadableDatabase().rawQuery("SELECT e.series, h.skey, h.name, h.sub, h.ts, " + d + ", COALESCE((SELECT i.grp FROM item i "
                + "WHERE i.skey='x:series:' || e.series AND i.multi=1 LIMIT 1), e.series) FROM hist h "
                + "JOIN epi e ON e.skey=h.skey WHERE h.usr=? AND h.kind='episode' AND (h.pos > 30000 OR " + d + ") ORDER BY h.ts DESC",
                new String[] {u()})) {
            while (c.moveToNext()) {
                if (!seen.add(c.getString(6))) continue; // a mesma série em outra versão conta como uma só
                Last l = new Last();
                l.series = c.getString(0);
                l.skey = c.getString(1);
                l.name = c.getString(2);
                l.sub = c.getString(3);
                l.ts = c.getLong(4);
                l.done = c.getInt(5) == 1;
                out.add(l);
            }
        }
        return out;
    }

    private boolean nextOff(Last l) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM nextoff WHERE usr=? AND series=? AND skey=?",
                new String[] {u(), l.series, l.skey})) {
            return c.moveToFirst();
        }
    }

    private static final java.util.regex.Pattern EP_NUM = java.util.regex.Pattern.compile("^T(\\d+) · E(\\d+)");

    /** Onde um episódio está na lista da série. */
    private static final class Place {
        long ord = -1;
        String season;
        int num;
    }

    /** O lugar de l na lista de episódios, ou null (sem a lista, ou o episódio saiu dela). */
    private Place place(Last l) {
        SQLiteDatabase db = getReadableDatabase();
        Place p = new Place();
        try (Cursor c = db.rawQuery("SELECT ord, season, num FROM eplist WHERE series=? AND 'x:episode:' || sid = ?", new String[] {l.series, l.skey})) {
            if (c.moveToFirst()) {
                p.ord = c.getLong(0);
                p.season = c.getString(1);
                p.num = c.getInt(2);
            }
        }
        java.util.regex.Matcher m = EP_NUM.matcher(l.sub == null ? "" : l.sub);
        if (p.ord < 0 && m.find()) {
            // O provedor trocou o arquivo (e o id) do episódio: acha o lugar por temporada e número.
            try (Cursor c = db.rawQuery("SELECT MAX(ord) FROM eplist WHERE series=? AND season=? AND num=" + Long.parseLong(m.group(2)),
                    new String[] {l.series, m.group(1)})) {
                if (c.moveToFirst() && !c.isNull(0)) p.ord = c.getLong(0);
            }
        }
        return p.ord < 0 ? null : p;
    }

    /** O primeiro episódio ainda não visto depois de p: {sid, season, num, title, img, ext, pos, dur}, ou vazio. */
    private Cursor unseenAfter(String series, Place p) {
        // O mesmo episódio pode vir repetido (dublado e legendado): o repetido não é o próximo.
        String same = p.num > 0 ? " AND NOT (l.season=?3 AND l.num=" + p.num + ")" : "";
        String[] args = p.num > 0 ? new String[] {u(), series, p.season} : new String[] {u(), series};
        return getReadableDatabase().rawQuery("SELECT l.sid, l.season, l.num, l.title, l.img, l.ext, h.pos, h.dur FROM eplist l "
                + "LEFT JOIN hist h ON h.usr=?1 AND h.skey='x:episode:' || l.sid WHERE l.series=?2 AND l.ord>" + p.ord + same
                + " AND NOT " + SEEN + " AND (h.skey IS NULL OR NOT " + done("h.") + ") ORDER BY l.ord LIMIT 1", args);
    }

    /** Episódio l (eplist) marcado como assistido pela pessoa ?1. */
    private static final String SEEN = "EXISTS (SELECT 1 FROM seen s WHERE s.usr=?1 AND s.skey='x:episode:' || l.sid)";

    /**
     * Séries da Minha Lista já terminadas (sid), como no iPad (isSeriesDone, em ios-app/src/lib/continue.js): todos os
     * episódios vistos, ou o último visto foi terminado e não sobrou nenhum depois dele. Um episódio pela metade ou um
     * novo no servidor tira a série daqui.
     */
    private java.util.Set<String> doneSeries() {
        java.util.Set<String> out = new java.util.HashSet<>(), listed = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT substr(skey, 10) FROM fav WHERE usr=? AND skey LIKE 'x:series:%'", new String[] {u()})) {
            while (c.moveToNext()) listed.add(c.getString(0));
        }
        if (listed.isEmpty()) return out;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT l.series FROM eplist l LEFT JOIN hist h ON h.usr=?1 AND h.skey='x:episode:' || l.sid "
                + "WHERE l.series IN (SELECT substr(skey, 10) FROM fav WHERE usr=?1 AND skey LIKE 'x:series:%') "
                + "GROUP BY l.series HAVING MIN(" + SEEN + " OR (h.skey IS NOT NULL AND " + done("h.") + "))=1", new String[] {u()})) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        for (Last l : lastEpisodes()) {
            if (!listed.contains(l.series)) continue;
            if (!l.done) {
                out.remove(l.series);
                continue;
            }
            Place p = out.contains(l.series) ? null : place(l);
            if (p == null) continue;
            try (Cursor c = unseenAfter(l.series, p)) {
                if (!c.moveToFirst()) out.add(l.series);
            }
        }
        return out;
    }

    /** O episódio a ver depois de l (pula os já vistos), ou null: acabou a série, sem a lista de episódios ou série fora do catálogo. */
    private Cw nextOf(Last l) {
        Place p = place(l);
        Media s = p == null ? null : visible("x:series:" + l.series);
        if (s == null) return null;
        try (Cursor c = unseenAfter(l.series, p)) {
            if (!c.moveToFirst()) return null;
            Cw w = new Cw();
            w.next = true;
            w.skey = "x:episode:" + c.getString(0);
            w.kind = EPISODE;
            w.name = s.title;
            String t = NewEps.name(c.getString(3), s.title);
            w.sub = "T" + c.getString(1) + " · E" + c.getInt(2) + (t.isEmpty() ? "" : "  " + t);
            String img = c.getString(4);
            w.logo = img != null ? img : s.poster;
            w.backdrop = img != null ? img : s.backdrop;
            w.url = Sync.episodeUrl(app, c.getString(0), c.getString(5));
            if (c.getLong(6) > 30_000) {
                w.pos = c.getLong(6);
                w.dur = c.getLong(7);
            }
            w.ts = l.ts;
            return w;
        }
    }

    /**
     * Continuar Assistindo da pessoa ativa, mais recentes primeiro: o que ficou pela metade e, nas séries em que o
     * último episódio foi terminado, o próximo (mesmo nunca iniciado), como no iPad (ios-app/src/lib/continue.js).
     * O próximo é calculado na hora e não entra no histórico, então não vai para a sincronização.
     */
    private List<Cw> continueRows(int limit) {
        List<Cw> out = new ArrayList<>();
        java.util.Set<String> moved = new java.util.HashSet<>(); // séries que já passaram do episódio pela metade
        java.util.Set<String> current = new java.util.HashSet<>(); // a versão de cada série vista por último
        int found = 0;
        for (Last l : lastEpisodes()) {
            current.add(l.series);
            if (!l.done || found >= limit) continue;
            boolean off = nextOff(l);
            Cw w = off ? null : nextOf(l);
            if (w != null) {
                out.add(w);
                found++;
            }
            if (off || w != null) moved.add(l.series);
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT h.skey, h.kind, COALESCE((SELECT i.name FROM item i "
                + "WHERE i.skey=CASE WHEN h.kind='vod' THEN h.skey ELSE 'x:series:' || e.series END LIMIT 1), h.name), h.sub, h.logo, h.url, h.pos, h.dur, h.ts, "
                + "a.backdrop, a.manual, a.poster, e.series FROM hist h LEFT JOIN art a ON a.skey=h.skey LEFT JOIN epi e ON e.skey=h.skey "
                + "WHERE h.usr=? AND h.kind IN ('vod','episode') AND h.pos > 30000 AND NOT " + done("h.") + " "
                + "AND h.skey NOT IN (SELECT skey FROM seen WHERE usr=h.usr) "
                // Filme: só a versão vista por último (se ela terminou, a outra não volta).
                + "AND NOT EXISTS (SELECT 1 FROM item i JOIN item j ON j.grp=i.grp AND j.kind=i.kind JOIN hist h2 ON h2.skey=j.skey AND h2.usr=h.usr "
                + "WHERE i.skey=h.skey AND i.multi=1 AND h2.ts > h.ts) "
                + (app != null && Prefs.locked(app) ? "AND h.skey NOT IN (SELECT i.skey FROM item i JOIN cat k ON k.kind=i.kind "
                        + "AND k.cid=i.cid AND k.adult=1) " : "")
                + "ORDER BY h.ts DESC", new String[] {u()})) {
            for (int n = 0; n < limit && c.moveToNext(); ) {
                if (!c.isNull(12) && (moved.contains(c.getString(12)) || !current.contains(c.getString(12)))) continue;
                Cw w = new Cw();
                w.skey = c.getString(0);
                w.kind = c.getString(1);
                w.name = c.getString(2);
                w.sub = c.getString(3);
                w.logo = c.getString(4);
                w.url = c.getString(5);
                w.pos = c.getLong(6);
                w.dur = c.getLong(7);
                w.ts = c.getLong(8);
                w.backdrop = c.getString(9);
                w.manual = !c.isNull(10) && c.getInt(10) == 1;
                w.artPoster = c.getString(11);
                out.add(w);
                n++;
            }
        }
        java.util.Collections.sort(out, (a, b) -> Long.compare(b.ts, a.ts));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    private static Media media(Cw w) {
        Media m = new Media(EPISODE.equals(w.kind) ? Media.EPISODE : Media.MOVIE, w.skey.hashCode(), w.name);
        m.skey = w.skey;
        m.dbKind = w.kind;
        m.subtitle = w.sub;
        m.poster = w.manual && w.artPoster != null ? w.artPoster : w.logo; // capa trocada à mão
        m.url = w.url;
        if (w.dur > 0) {
            m.progress = w.pos / (float) w.dur;
            m.remainingMin = (int) Math.max(1, (w.dur - w.pos) / 60000);
        }
        m.resumeMs = w.pos;
        // Card largo: fundo 16:9 do filme (tabela art) quando existe; a capa em pé fica cortada numa faixa.
        m.backdrop = w.backdrop;
        m.isNext = w.next;
        return m;
    }

    /** "Continuar Assistindo" das telas do app. */
    public List<Media> continueWatching(int limit) {
        List<Media> out = new ArrayList<>();
        for (Cw w : continueRows(limit)) out.add(media(w));
        return out;
    }

    /**
     * Continuar Assistindo para a tela inicial da TV (ContinueProvider).
     * Cada linha: {skey, kind, name, sub, logo, backdrop, pos, dur, ts}.
     */
    public List<Object[]> continueForHome(int limit) {
        List<Object[]> out = new ArrayList<>();
        for (Cw w : continueRows(limit)) {
            out.add(new Object[] {w.skey, w.kind, w.name, w.sub, w.artPoster != null ? w.artPoster : w.logo, w.backdrop, w.pos, w.dur, w.ts});
        }
        return out;
    }

    /**
     * Item clicado na tela inicial da TV, ou null se saiu da lista. A tela inicial pode estar com um card antigo:
     * se aquele episódio já terminou, devolve o próximo da série.
     */
    public Media resumeItem(String skey) {
        Media h = historyItem(skey);
        String sid = seriesOf(skey);
        for (Last l : sid == null ? new ArrayList<Last>() : lastEpisodes()) {
            if (!l.series.equals(sid) || !l.done) continue;
            if (h != null && !l.skey.equals(skey)) break;
            Cw w = nextOf(l);
            if (w != null) return media(w);
        }
        return h;
    }

    /**
     * Tira um card do Continuar Assistindo. Se for o próximo episódio, o histórico fica como está e a série só volta
     * quando outro episódio terminar; se for um pela metade, ele sai do histórico e a série também não volta no lugar.
     */
    public void removeContinue(String skey) {
        String sid = seriesOf(skey);
        Last l = sid == null ? null : last(sid);
        Cw n = l == null || !l.done ? null : nextOf(l);
        if (n == null || !n.skey.equals(skey)) {
            for (String k : keys(skey)) if (k.equals(skey) || historyItem(k) != null) removeHistory(k); // senão a outra versão apareceria no lugar
            l = sid == null ? null : last(sid);
            n = l == null || !l.done ? null : nextOf(l);
        }
        if (l != null && l.done && (n != null || !hasEpisodes(sid))) {
            ContentValues v = new ContentValues();
            v.put("usr", u());
            v.put("series", sid);
            v.put("skey", l.skey);
            getWritableDatabase().insertWithOnConflict("nextoff", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
        if (app != null) com.lumen.play.util.ContinueProvider.changed(app);
    }

    private Last last(String series) {
        for (Last l : lastEpisodes()) if (l.series.equals(series)) return l;
        return null;
    }

    /** Séries com o último episódio terminado e ainda sem a lista de episódios guardada (NextEps busca). */
    List<String> missingEpisodes() {
        List<String> out = new ArrayList<>();
        for (Last l : lastEpisodes()) {
            if (!l.done || nextOff(l) || visible("x:series:" + l.series) == null) continue;
            if (!hasEpisodes(l.series)) out.add(l.series);
        }
        return out;
    }

    private boolean hasEpisodes(String series) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM eplist WHERE series=? LIMIT 1", new String[] {series})) {
            return c.moveToFirst();
        }
    }

    /**
     * Histórico da pessoa ativa, mais recente primeiro. kind null = tudo.
     * Cada linha: {skey, kind, name, sub, pos, dur, ts, itemId (Long ou null)}.
     */
    public List<Object[]> history(String kind, int limit) { return history(kind, limit, 0); }

    /** Uma página do histórico: limit itens a partir de offset. */
    public List<Object[]> history(String kind, int limit, int offset) {
        List<Object[]> out = new ArrayList<>();
        String[] args = kind == null ? new String[] {u()} : new String[] {u(), kind};
        try (Cursor c = getReadableDatabase().rawQuery("SELECT h.skey, h.kind, h.name, h.sub, h.pos, h.dur, h.ts, "
                + "(SELECT MIN(i._id) FROM item i WHERE i.skey=h.skey) FROM hist h WHERE h.usr=? "
                + (kind == null ? "" : "AND h.kind=? ")
                + (app != null && Prefs.locked(app) ? "AND h.skey NOT IN (SELECT i.skey FROM item i JOIN cat k ON k.kind=i.kind "
                        + "AND k.cid=i.cid AND k.adult=1) " : "")
                + "ORDER BY h.ts DESC LIMIT " + limit + " OFFSET " + offset, args)) {
            while (c.moveToNext()) {
                out.add(new Object[] {c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4),
                        c.getLong(5), c.getLong(6), c.isNull(7) ? null : c.getLong(7)});
            }
        }
        return out;
    }

    // ---------- novos episódios (NewEps) ----------

    /** Séries acompanhadas: id da série -> pessoas (na Minha Lista delas ou com episódio no histórico). */
    public java.util.Map<String, java.util.Set<String>> followedSeries() {
        java.util.Map<String, java.util.Set<String>> out = new java.util.LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT usr, substr(skey, 10) FROM fav WHERE skey LIKE 'x:series:%' "
                + "UNION SELECT h.usr, e.series FROM hist h JOIN epi e ON e.skey=h.skey WHERE h.kind='episode'", null)) {
            while (c.moveToNext()) {
                java.util.Set<String> s = out.get(c.getString(1));
                if (s == null) out.put(c.getString(1), s = new java.util.HashSet<>());
                s.add(c.getString(0));
            }
        }
        return out;
    }

    java.util.Map<String, org.json.JSONObject> loadEps(String acc) { return eps(acc, ""); }

    /** Só os registros com episódio novo. */
    java.util.Map<String, org.json.JSONObject> loadFoundEps(String acc) { return eps(acc, " AND n>0"); }

    private java.util.Map<String, org.json.JSONObject> eps(String acc, String where) {
        java.util.Map<String, org.json.JSONObject> out = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT sid, rec FROM neweps WHERE acc=?" + where, new String[] {acc})) {
            while (c.moveToNext()) {
                try {
                    out.put(c.getString(0), new org.json.JSONObject(c.getString(1)));
                } catch (org.json.JSONException ignored) {
                    // registro estragado: começa de novo
                }
            }
        }
        return out;
    }

    /** rec null apaga. */
    void saveEps(String sid, String acc, org.json.JSONObject rec) {
        if (rec == null) {
            getWritableDatabase().delete("neweps", "sid=?", new String[] {sid});
            return;
        }
        ContentValues v = new ContentValues();
        v.put("sid", sid);
        v.put("acc", acc);
        v.put("n", rec.optJSONArray("found") == null ? 0 : rec.optJSONArray("found").length());
        v.put("rec", rec.toString());
        getWritableDatabase().insertWithOnConflict("neweps", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Item pela chave com a capa e o fundo melhores, ou null se saiu da lista, está oculto ou bloqueado. */
    public Media visible(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + prefixed("i").replace("i.logo", "COALESCE(a.poster, i.logo) AS logo")
                + ", a.backdrop FROM item i LEFT JOIN art a ON a.skey=i.skey WHERE i.skey=?" + safe("i.") + " LIMIT 1", new String[] {skey})) {
            if (!c.moveToFirst()) return null;
            Media m = media(c);
            m.backdrop = c.getString(10);
            return m;
        }
    }

    // ---------- recomendados (Recs) ----------

    /**
     * O que diz o gosto da pessoa ativa: {motivo (watched, rate, list), skey do filme/série, valor, quando}.
     * watched: 1 = visto até o fim, 0 = começado; o episódio conta para a série dele. rate: 1 ou -1.
     */
    List<Object[]> tasteRows() {
        List<Object[]> out = new ArrayList<>();
        String title = "CASE WHEN %1$s.skey LIKE 'x:episode:%%' THEN 'x:series:' || e.series ELSE %1$s.skey END";
        String sql = "SELECT 'watched', " + String.format(title, "h") + ", CASE WHEN " + done("h.") + " THEN 1 ELSE 0 END, h.ts "
                + "FROM hist h LEFT JOIN epi e ON e.skey=h.skey WHERE h.usr=?1 AND h.kind IN ('vod','episode') "
                + "UNION ALL SELECT 'watched', " + String.format(title, "s") + ", 1, s.ts FROM seen s LEFT JOIN epi e ON e.skey=s.skey WHERE s.usr=?1 "
                + "UNION ALL SELECT 'rate', skey, val, ts FROM rate WHERE usr=?1 "
                + "UNION ALL SELECT 'list', skey, 1, ts FROM fav WHERE usr=?1 AND kind IN ('vod','series')";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[] {u()})) {
            while (c.moveToNext()) {
                if (c.isNull(1)) continue; // episódio de série desconhecida
                out.add(new Object[] {c.getString(0), c.getString(1), c.getInt(2), c.getLong(3)});
            }
        }
        return out;
    }

    /** {nome, tipo, "1" se a categoria é adulta} de um item da lista, ou null. */
    String[] nameKind(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT i.name, i.kind, k.adult FROM item i LEFT JOIN cat k ON k.kind=i.kind AND k.cid=i.cid "
                + "WHERE i.skey=? AND i.kind IN ('vod','series') ORDER BY k.adult DESC LIMIT 1", new String[] {skey})) {
            return c.moveToFirst() ? new String[] {c.getString(0), c.getString(1), c.getString(2)} : null;
        }
    }

    /** Todos os filmes e séries visíveis: skey, tipo, nome, nome sem acentos, quando entrou, capa. */
    Cursor titles() {
        return getReadableDatabase().rawQuery("SELECT skey, kind, name, norm, added, logo FROM item WHERE kind IN ('vod','series')" + safe("item.") + one(""), null);
    }

    String sim(String id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT r FROM sim WHERE id=?", new String[] {id})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** Títulos consultados depois de "since" (ou de "missSince", os que o TMDB não achou). */
    java.util.Set<String> freshSims(long since, long missSince) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id FROM sim WHERE ts > CASE WHEN miss=1 THEN " + missSince + " ELSE " + since + " END", null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    void saveSim(String id, String json, boolean miss) {
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("ts", System.currentTimeMillis());
        v.put("miss", miss ? 1 : 0);
        v.put("r", json);
        getWritableDatabase().insertWithOnConflict("sim", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void trimSim(int max) {
        getWritableDatabase().execSQL("DELETE FROM sim WHERE id NOT IN (SELECT id FROM sim ORDER BY ts DESC LIMIT " + max + ")");
    }

    // ---------- ocultos ----------

    /** Oculta (ou mostra de novo) um canal/título (what "item", id = skey) ou categoria (what "cat", id = cid). */
    public void setHidden(String kind, String what, String id, String name, boolean hide) {
        SQLiteDatabase db = getWritableDatabase();
        if (!hide) {
            db.delete("hide", "kind=? AND what=? AND id=?", new String[] {kind, what, id});
            return;
        }
        ContentValues v = new ContentValues();
        v.put("kind", kind);
        v.put("what", what);
        v.put("id", id);
        v.put("name", name);
        v.put("ts", System.currentTimeMillis());
        db.insertWithOnConflict("hide", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Tudo o que está oculto: {kind, what, id, name}, mais recente primeiro. */
    public List<String[]> hiddenList() {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT kind, what, id, name FROM hide ORDER BY ts DESC", null)) {
            while (c.moveToNext()) out.add(new String[] {c.getString(0), c.getString(1), c.getString(2), c.getString(3)});
        }
        return out;
    }

    // ---------- já assistido e próximo episódio ----------

    /** Marca/desmarca como assistidos (pessoa ativa). */
    public void setSeen(java.util.Collection<String> skeys, boolean seen) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String k : skeys) {
                if (seen) {
                    ContentValues v = new ContentValues();
                    v.put("usr", u());
                    v.put("skey", k);
                    v.put("ts", System.currentTimeMillis());
                    db.insertWithOnConflict("seen", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                } else {
                    db.delete("seen", "usr=? AND skey=?", new String[] {u(), k});
                    tomb(db, u(), "seen", k);
                    // Desmarcar também zera o "terminou" do histórico, senão continuaria contando como visto.
                    if (db.delete("hist", "usr=? AND skey=? AND " + done(""), new String[] {u(), k}) > 0) tomb(db, u(), "hist", k);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (app != null) com.lumen.play.util.ContinueProvider.changed(app);
    }

    /** Dos skeys dados, os que a pessoa ativa já viu (marcados ou terminados no player). */
    public java.util.Set<String> seenOf(java.util.Collection<String> skeys) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT skey FROM seen WHERE usr=? UNION "
                + "SELECT skey FROM hist WHERE usr=? AND " + done(""), new String[] {u(), u()})) {
            while (c.moveToNext()) if (skeys.contains(c.getString(0))) out.add(c.getString(0));
        }
        return out;
    }

    /** Guarda de qual série é cada episódio (para o player achar o próximo) e a ordem deles (Continuar Assistindo). */
    public void putEpisodes(String seriesSid, java.util.List<Media> eps) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("eplist", "series=?", new String[] {seriesSid});
            int ord = 0;
            for (Media e : eps) {
                ContentValues v = new ContentValues();
                v.put("skey", e.skey);
                v.put("series", seriesSid);
                db.insertWithOnConflict("epi", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                ContentValues l = new ContentValues();
                l.put("series", seriesSid);
                l.put("ord", ord++);
                l.put("sid", e.sid);
                l.put("season", e.year);
                l.put("num", e.number);
                l.put("title", e.title);
                l.put("img", e.poster);
                l.put("ext", e.ext);
                db.insertWithOnConflict("eplist", null, l, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** A série (item da lista) pelo id do Xtream, ou null. */
    public Media seriesBySid(String sid) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ITEM_COLS + " FROM item WHERE kind='series' AND sid=? LIMIT 1",
                new String[] {sid})) {
            return c.moveToFirst() ? media(c) : null;
        }
    }

    /** Id (Xtream) da série de um episódio, ou null. */
    public String seriesOf(String episodeKey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT series FROM epi WHERE skey=?", new String[] {episodeKey})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** Um item do histórico da pessoa ativa como Media (para retomar pelo Watch Next), ou null. */
    public Media historyItem(String skey) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT skey, kind, name, sub, logo, url, pos, dur FROM hist WHERE usr=? AND skey=?",
                new String[] {u(), skey})) {
            if (!c.moveToFirst()) return null;
            Media m = new Media(EPISODE.equals(c.getString(1)) ? Media.EPISODE : Media.MOVIE, skey.hashCode(), c.getString(2));
            m.skey = skey;
            m.dbKind = c.getString(1);
            m.subtitle = c.getString(3);
            m.poster = c.getString(4);
            m.url = c.getString(5);
            m.resumeMs = c.getLong(6);
            return m;
        }
    }

    /** Apaga o histórico da pessoa ativa: kinds = "vod", "episode", "live". */
    public void clearHistory(String... kinds) {
        for (String k : kinds) {
            unpublish("usr=? AND kind=?", new String[] {u(), k});
            try (Cursor c = getReadableDatabase().rawQuery("SELECT skey FROM hist WHERE usr=? AND kind=?", new String[] {u(), k})) {
                while (c.moveToNext()) tomb(getWritableDatabase(), u(), "hist", c.getString(0));
            }
            getWritableDatabase().delete("hist", "usr=? AND kind=?", new String[] {u(), k});
        }
        if (app != null) com.lumen.play.util.ContinueProvider.changed(app);
    }

    /** Avaliação da pessoa ativa: 1 gostei, -1 não gostei, 0 nada. */
    public int rating(String skey) {
        List<String> k = keys(skey);
        try (Cursor c = getReadableDatabase().rawQuery("SELECT val FROM rate WHERE usr=? AND skey IN " + marks(k) + " ORDER BY ts DESC LIMIT 1", withUser(k))) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** Grava a avaliação (0 apaga). */
    public void setRating(String skey, int val) {
        SQLiteDatabase db = getWritableDatabase();
        for (String k : keys(skey))
            if (db.delete("rate", "usr=? AND skey=?", new String[] {u(), k}) > 0 && !k.equals(skey)) tomb(db, u(), "rate", k);
        if (val == 0) {
            tomb(db, u(), "rate", skey);
            return;
        }
        ContentValues v = new ContentValues();
        v.put("usr", u());
        v.put("skey", skey);
        v.put("val", val);
        v.put("ts", System.currentTimeMillis());
        db.insert("rate", null, v);
    }

    void clearUser(String usr) {
        unpublish("usr=?", new String[] {usr});
        getWritableDatabase().delete("hist", "usr=?", new String[] {usr});
        getWritableDatabase().delete("rate", "usr=?", new String[] {usr});
        getWritableDatabase().delete("fav", "usr=?", new String[] {usr});
        getWritableDatabase().delete("tomb", "usr=?", new String[] {usr});
        getWritableDatabase().delete("nextoff", "usr=?", new String[] {usr});
    }

    /** Canais vistos por último (mais recente primeiro), para a categoria "Recentes" da TV ao Vivo. */
    public Cursor recentChannels(int limit) {
        return getReadableDatabase().rawQuery("SELECT " + prefixed("i") + " FROM item i JOIN hist h ON h.skey=i.skey AND h.usr=? "
                + "WHERE +i.kind='live' AND h.kind='live'" + safe("i.") + " GROUP BY i.skey ORDER BY h.ts DESC LIMIT " + limit, new String[] {u()});
    }

    // ---------- escrita em lote (sincronização) ----------

    /**
     * Grava um catálogo inteiro; os dados antigos só somem se tudo der certo. O que chega da rede vai em blocos curtos
     * para uma tabela à parte, e só a troca final segura o banco: a sincronização com o iPhone/iPad e os favoritos não
     * esperam o download.
     */
    public final class Writer implements AutoCloseable {
        private static final String COLS = "kind, cid, skey, name, num, logo, url, epg, rating, added, sid, norm, raw, label, grp, multi, rnk, rnkl";
        private static final int BLOCK = 400;

        private final SQLiteDatabase db = getWritableDatabase();
        private final String[] kinds;
        private final List<Object[]> rows = new ArrayList<>(BLOCK), cats = new ArrayList<>();

        Writer(String... kinds) {
            this.kinds = kinds;
            db.execSQL("DROP TABLE IF EXISTS item_new");
            db.execSQL("CREATE TABLE item_new (_id INTEGER PRIMARY KEY, kind TEXT, cid TEXT, skey TEXT, name TEXT, num INTEGER, logo TEXT, "
                    + "url TEXT, epg TEXT, rating TEXT, added INTEGER, sid TEXT, norm TEXT, raw TEXT, label TEXT, grp TEXT, "
                    + "multi INTEGER DEFAULT 0, rnk INTEGER DEFAULT 0, rnkl INTEGER DEFAULT 0)");
        }

        void cat(String kind, String cid, String name) {
            cats.add(new Object[] {kind, cid, name == null || name.isEmpty() ? "Sem categoria" : name, cats.size(), Prefs.adultName(name) ? 1 : 0});
        }

        void item(String kind, String cid, String skey, String name, long num, String logo, String url,
                  String epg, String rating, long added, String sid) {
            rows.add(new Object[] {kind, cid, skey, name, num, logo, url == null ? "" : url, epg, rating, added, sid, norm(name)});
            if (rows.size() >= BLOCK) flush();
        }

        private void flush() {
            if (rows.isEmpty()) return;
            db.beginTransaction();
            try (SQLiteStatement ins = db.compileStatement("INSERT INTO item_new (kind, cid, skey, name, num, logo, url, epg, rating, added, sid, norm) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (Object[] r : rows) {
                    ins.clearBindings();
                    for (int i = 0; i < r.length; i++) {
                        if (r[i] instanceof Long) ins.bindLong(i + 1, (Long) r[i]);
                        // Vazio vira nulo, menos no que a tabela exige (tipo, chave, nome, link e o nome da busca).
                        else if (r[i] != null && (!((String) r[i]).isEmpty() || i == 0 || i == 2 || i == 3 || i == 6 || i == 11)) ins.bindString(i + 1, (String) r[i]);
                    }
                    ins.executeInsert();
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            rows.clear();
        }

        void commit() {
            flush();
            for (String k : kinds) if (!LIVE.equals(k)) Versions.apply(db, "item_new", k);
            db.beginTransaction();
            try {
                for (String kind : kinds) {
                    db.delete("item", "kind=?", new String[] {kind});
                    db.delete("cat", "kind=?", new String[] {kind});
                }
                for (Object[] k : cats) db.execSQL("INSERT OR IGNORE INTO cat (kind, cid, name, pos, adult) VALUES (?,?,?,?,?)", k);
                db.execSQL("INSERT INTO item (" + COLS + ") SELECT " + COLS + " FROM item_new ORDER BY _id");
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }

        @Override
        public void close() {
            rows.clear();
            db.execSQL("DROP TABLE IF EXISTS item_new");
        }
    }
}
