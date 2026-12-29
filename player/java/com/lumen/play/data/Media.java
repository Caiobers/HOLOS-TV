package com.lumen.play.data;

/** Um item de catálogo exibido nas telas (filme, série, episódio ou canal). Campos vazios são omitidos na UI. */
public final class Media {
    public static final int MOVIE = 0, SERIES = 1, EPISODE = 2, CHANNEL = 3;

    public int kind;
    public long id, seed;
    public String title, subtitle, genre, year, age, synopsis, logo;
    /** Elenco principal, separado por vírgulas (só na página do filme, se o servidor mandar). */
    public String cast;
    /** Episódio: id (Xtream) da série e o nome dela (para o próximo episódio). */
    public String parent, seriesTitle;
    /** Selos técnicos: "4K", "HDR", "Dolby Vision", "5.1"... */
    public String[] badges = new String[0];
    public int durationMin, remainingMin, number;
    /** Progresso assistido (0..1) para "Continuar Assistindo". */
    public float progress;
    /** Avaliação da pessoa: 1 gostei, -1 não gostei, 0 nada. */
    public int myRate;
    /** Série acompanhada com episódio novo ainda não visto (selo na capa). */
    public boolean isNew;
    /** Continuar Assistindo: próximo episódio de uma série em que o anterior foi terminado. */
    public boolean isNext;
    /** Episódio: extensão do arquivo no servidor. */
    public String ext;
    /** Abrir a página da série nesta temporada (null = a do próximo episódio). */
    public String goSeason;
    /** Canais: programa atual, horário e progresso da programação ao vivo. */
    public String nowTitle, nowTime, nextTitle;
    public float nowProgress;
    /** URLs reais (quando vierem da API); null = arte gerada. */
    public String poster, backdrop, url;
    /** Vindos do cache: identidade estável, id do Xtream, id do EPG, tipo no banco e nota. */
    public String skey, sid, epg, dbKind, rating;
    /** Versão ("Legendado", "Dublado · 4K") e o nome que o servidor deu a ela (Db.versions). */
    public String version, rawName;
    /** Destaque do Início: de onde veio ("Lançamento", "De Minha Lista"...). */
    public String why;
    /** Posição para retomar (ms). */
    public long resumeMs;

    public Media(int kind, long id, String title) {
        this.kind = kind;
        this.id = id;
        this.seed = id * 31 + title.hashCode();
        this.title = title;
    }
}
