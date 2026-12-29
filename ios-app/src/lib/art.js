/**
 * Capas dos títulos da Minha Lista: primeiro as do provedor (get_vod_info / get_series_info);
 * se o provedor não tiver pôster, procura no catálogo da Apple (iTunes Search, sem chave) pelo nome
 * e ano, em 600×900. Usado pela atualização automática e pelo botão em Ajustes.
 */
export const norm = (s) =>
  (s || '')
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();

/** Tira marcas do provedor: "[L]", "4K", "(2019)", "Dublado", "| 1080p"... */
export function cleanName(name) {
  return (name || '')
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(/\((19|20)\d{2}\)/g, ' ')
    .replace(/\b(4k|uhd|fhd|hd|1080p|720p|dublado|dub|legendado|leg|nacional|dual|audio|hdr|cam|ts)\b/gi, ' ')
    .replace(/[|•·-]+\s*$/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

const yearOf = (name) => {
  const m = (name || '').match(/\b(19|20)\d{2}\b/);
  return m ? m[0] : '';
};

/** Capa do TMDB num tamanho melhor (as listas costumam mandar w185/w300). */
export function sharper(url, wide = false, hq = false) {
  if (!url) return url;
  const m = url.match(/image\.tmdb\.org\/t\/p\/([^/]+)\//);
  if (!m) return url;
  const pick = hq ? 'original' : wide ? 'w780' : 'w500';
  const cur = m[1];
  if (cur === 'original') return url;
  const cw = parseInt(cur.slice(1), 10);
  if (!hq && cw >= parseInt(pick.slice(1), 10)) return url;
  return url.replace('/t/p/' + cur + '/', '/t/p/' + pick + '/');
}

export const getJson = async (url, ms = 9000) => {
  const c = new AbortController();
  const t = setTimeout(() => c.abort(), ms);
  try {
    const r = await fetch(url, { signal: c.signal, headers: { Accept: 'application/json' } });
    return r.ok ? await r.json() : null;
  } catch {
    return null;
  } finally {
    clearTimeout(t);
  }
};

const scorer = (q, year) => {
  const want = norm(q);
  return (title, date) => {
    const t = norm(title);
    let s = 0;
    if (t === want) s += 3;
    else if (t.startsWith(want) || want.startsWith(t)) s += 2;
    else if (t.includes(want) || want.includes(t)) s += 1;
    if (year && (date || '').startsWith(year)) s += 2;
    return s;
  };
};

/** Mesmo arquivo de imagem no TMDB, em qualquer tamanho ("/abc.jpg"). */
const tmdbFile = (u) => (String(u || '').match(/\/([^/?]+\.(?:jpg|png|webp))$/i) || [])[1] || '';

/**
 * Resultados da busca do TMDB, o mais provável primeiro. Há títulos com o mesmo nome (Suits, americana e
 * coreana): vale o nome em português ou o original, a imagem que o servidor já usa decide e, no empate,
 * fica o mais votado.
 */
export function rankTmdb(results, q, year = '', imgs = []) {
  const score = scorer(q, year);
  const files = new Set(imgs.map(tmdbFile).filter(Boolean));
  return (results || [])
    .map((x) => {
      const date = x.release_date || x.first_air_date;
      const name = Math.max(score(x.title || x.name || '', ''), score(x.original_title || x.original_name || '', ''));
      const same = [x.backdrop_path, x.poster_path].some((p) => p && files.has(tmdbFile(p)));
      return { x, name, s: name + (year && (date || '').startsWith(year) ? 2 : 0) + (same ? 10 : 0) };
    })
    .sort((a, b) => b.s - a.s || (b.x.vote_count || 0) - (a.x.vote_count || 0));
}

/** Catálogo da Apple: vários resultados (pôster 600×900 para filmes, 600×600 para séries). */
async function appleList(q, type, year) {
  const score = scorer(q, year);
  const out = [];
  for (const country of ['br', 'us']) {
    const j = await getJson(
      `https://itunes.apple.com/search?term=${encodeURIComponent(q)}&media=${type === 'movie' ? 'movie' : 'tvShow'}&entity=${type === 'movie' ? 'movie' : 'tvSeason'}&limit=12&country=${country}`,
    );
    for (const x of (j && j.results) || []) {
      if (!x.artworkUrl100) continue;
      out.push({
        img: x.artworkUrl100.replace(/\/\d+x\d+(bb|cc)?\.(jpg|png|webp)$/i, type === 'movie' ? '/1000x1500bb.jpg' : '/1000x1000bb.jpg'),
        title: x.trackName || x.collectionName || '',
        src: 'Apple',
        score: score(x.trackName || x.collectionName || '', x.releaseDate),
      });
    }
    if (out.some((x) => x.score >= 3)) break;
  }
  return out;
}

/** TVmaze (séries, sem chave): pôster original. */
async function tvmazeList(q, year) {
  const score = scorer(q, year);
  const j = await getJson(`https://api.tvmaze.com/search/shows?q=${encodeURIComponent(q)}`);
  const shows = ((j || []).map((x) => x.show).filter((x) => x && x.image && x.image.original) || []).slice(0, 6);
  // Fundo largo (destaque do Início e página do título) dos dois primeiros resultados.
  const backs = await Promise.all(
    shows.slice(0, 2).map(async (x) => {
      const imgs = (await getJson(`https://api.tvmaze.com/shows/${x.id}/images`)) || [];
      const b = imgs.find((i) => i.type === 'background' && i.main) || imgs.find((i) => i.type === 'background');
      return (b && b.resolutions && (b.resolutions.original || {}).url) || '';
    }),
  );
  return shows.map((x, i) => ({
    img: x.image.original,
    wide: backs[i] || '',
    title: x.name,
    src: 'TVmaze',
    score: score(x.name, x.premiered),
  }));
}

/** Wikipédia (pt e en): imagem principal do artigo do filme/série, em tamanho original. */
async function wikiList(q, type, year) {
  const score = scorer(q, year);
  const out = [];
  for (const [lang, word] of [
    ['pt', type === 'movie' ? 'filme' : 'série'],
    ['en', type === 'movie' ? 'film' : 'TV series'],
  ]) {
    const j = await getJson(
      `https://${lang}.wikipedia.org/w/api.php?action=query&format=json&origin=*&generator=search&gsrlimit=4&gsrsearch=${encodeURIComponent(`${q} ${year || ''} ${word}`)}&prop=pageimages&piprop=original`,
    );
    const pages = Object.values((j && j.query && j.query.pages) || {}).sort((a, b) => a.index - b.index);
    for (const p of pages) {
      const o = p.original;
      if (!o || !o.source || /\.svg$/i.test(o.source) || (o.width && o.height && o.height < o.width)) continue;
      const t = p.title.replace(/\s*\(.*\)$/, '');
      out.push({ img: o.source, title: p.title, src: 'Wikipédia', score: score(t, '') - 0.5 });
    }
  }
  return out;
}

/** TMDB (só com a chave pessoal em Ajustes): pôster w780 e fundo original. */
async function tmdbList(q, type, year, key) {
  if (!key) return [];
  const kind = type === 'movie' ? 'movie' : 'tv';
  const j = await getJson(
    `https://api.themoviedb.org/3/search/${kind}?api_key=${encodeURIComponent(key)}&language=pt-BR&query=${encodeURIComponent(q)}${year ? `&${type === 'movie' ? 'year' : 'first_air_date_year'}=${year}` : ''}`,
  );
  return rankTmdb(j && j.results, q, year)
    .filter(({ x }) => x.poster_path)
    .slice(0, 10)
    .map(({ x, s }) => ({
      img: 'https://image.tmdb.org/t/p/w780' + x.poster_path,
      wide: x.backdrop_path ? 'https://image.tmdb.org/t/p/original' + x.backdrop_path : '',
      title: x.title || x.name || '',
      src: 'TMDB',
      score: s + 0.5,
    }));
}

/** Todas as capas possíveis para um nome, das fontes que respondem, melhores primeiro (sem repetidas). */
export async function artCandidates(name, type, { year = '', tmdbKey = '' } = {}) {
  const q = cleanName(name);
  if (!q) return [];
  year = year || yearOf(name);
  const lists = await Promise.all([
    tmdbList(q, type, year, tmdbKey),
    appleList(q, type, year),
    type === 'series' ? tvmazeList(q, year) : Promise.resolve([]),
    wikiList(q, type, year),
  ]);
  const seen = new Set();
  return lists
    .flat()
    .sort((a, b) => b.score - a.score)
    .filter((x) => !seen.has(x.img) && seen.add(x.img));
}

export async function applePoster(name, type, year = '') {
  const q = cleanName(name);
  if (!q) return '';
  const entity = type === 'movie' ? 'movie' : 'tvSeason';
  const url = `https://itunes.apple.com/search?term=${encodeURIComponent(q)}&media=${type === 'movie' ? 'movie' : 'tvShow'}&entity=${entity}&limit=10&country=br`;
  try {
    const r = await fetch(url);
    const j = await r.json();
    const list = (j && j.results) || [];
    const want = norm(q);
    const score = (x) => {
      const t = norm(x.trackName || x.collectionName || x.artistName || '');
      let s = 0;
      if (t === want) s += 3;
      else if (t.startsWith(want) || want.startsWith(t)) s += 2;
      else if (t.includes(want)) s += 1;
      if (year && (x.releaseDate || '').startsWith(year)) s += 2;
      return s;
    };
    const best = list.map((x) => [score(x), x]).sort((a, b) => b[0] - a[0])[0];
    if (!best || best[0] < 1 || !best[1].artworkUrl100) return '';
    return best[1].artworkUrl100.replace(/\/\d+x\d+(bb|cc)?\.(jpg|png|webp)$/i, type === 'movie' ? '/600x900bb.jpg' : '/600x600bb.jpg');
  } catch {
    return '';
  }
}

/** Ordem padrão das fontes de capa: TMDB é o mais completo (filmes e séries, pôster em português e fundo largo);
 *  TVmaze só tem séries; Apple tem pôster bom mas sem fundo; Wikipédia é o último recurso. */
export const ART_SOURCES = ['TMDB', 'TVmaze', 'Apple', 'Wikipédia'];

/** Melhor candidato respeitando a ordem de preferência das fontes (só os que batem com o nome: score ≥ 2). */
export function pickByOrder(cands, order = ART_SOURCES) {
  const ok = cands.filter((x) => x.score >= 2);
  for (const src of order) {
    const hit = ok.filter((x) => x.src === src).sort((a, b) => b.score - a.score)[0];
    if (hit) return hit;
  }
  return ok[0] || null;
}

/** {img, wide} para um item da Minha Lista ("movie:12" / "series:34"). Sem pôster no provedor (ou com
 *  always: sempre), usa a primeira fonte da ordem de preferência que tenha o título. */
export async function findArt(api, key, name, tmdbKey = '', { order = ART_SOURCES, always = false } = {}) {
  const [type, id] = key.split(':');
  let img = '';
  let wide = '';
  let year = yearOf(name);
  try {
    const o = type === 'movie' ? await api.vodInfo(id) : await api.seriesInfo(id);
    const info = (o && o.info) || {};
    const back = Array.isArray(info.backdrop_path) ? info.backdrop_path[0] : info.backdrop_path;
    img = (type === 'movie' ? info.movie_image || info.cover_big : info.cover || info.cover_big) || '';
    wide = back || '';
    year = year || (info.releasedate || info.release_date || info.releaseDate || '').slice(0, 4);
  } catch {}
  if (always || !img || (!wide && tmdbKey)) {
    const cands = await artCandidates(name, type, { year, tmdbKey });
    const best = pickByOrder(cands, order);
    if (best) {
      if (always || !img) img = best.img;
      if (best.wide && (always || !wide)) wide = best.wide;
      // Fundo largo: se a fonte escolhida não tem, aproveita o de outra que bata com o nome.
      if (!wide) {
        const w = pickByOrder(cands.filter((x) => x.wide), order);
        if (w) wide = w.wide;
      }
    }
  }
  return { img, wide };
}

/**
 * Sinopse em português pelo TMDB quando o servidor não manda (comum nas séries). Precisa da chave em Ajustes.
 * Guarda no aparelho (holos.syn, até 400 títulos); "" também fica guardado por 3 dias para não perguntar sempre.
 */
const SYN_KEY = 'holos.syn2'; // 2: a primeira versão podia guardar a sinopse de outro título com o mesmo nome
try {
  localStorage.removeItem('holos.syn');
} catch {}
const readSyn = () => {
  try {
    return JSON.parse(localStorage.getItem(SYN_KEY) || '{}') || {};
  } catch {
    return {};
  }
};
export function cachedSynopsis(key) {
  const e = readSyn()[key];
  return e && e.t ? e.t : '';
}
export async function findSynopsis(key, name, type, { tmdbKey = '', tmdbId = '', year = '', seasons = 0, imgs = [] } = {}) {
  const all = readSyn();
  const hit = all[key];
  if (hit && (hit.t || Date.now() - hit.at < 3 * 864e5)) return hit.t || '';
  if (!tmdbKey) return '';
  const kind = type === 'movie' ? 'movie' : 'tv';
  const k = encodeURIComponent(tmdbKey);
  let text = '';
  // Resumo pelo id: em português ou, sem ele, no original (inglês).
  const overview = async (tid, langs = ['pt-BR', 'en-US']) => {
    for (const lang of langs) {
      const j = await getJson(`https://api.themoviedb.org/3/${kind}/${tid}?api_key=${k}&language=${lang}`);
      if (j && j.overview) return j.overview;
    }
    return '';
  };
  let id = String(tmdbId || '').replace(/\D/g, '');
  if (id && id !== '0') text = await overview(id);
  if (!text) {
    const q = cleanName(name);
    const y = year || (String(name).match(/\((\d{4})\)/) || [])[1] || '';
    const j = await getJson(
      `https://api.themoviedb.org/3/search/${kind}?api_key=${k}&language=pt-BR&query=${encodeURIComponent(q)}${y ? `&${kind === 'movie' ? 'year' : 'first_air_date_year'}=${y}` : ''}`,
    );
    let ranked = rankTmdb(j && j.results, q, y, imgs).filter((r) => r.name >= 1);
    // Séries com o mesmo nome: descarta a que tem menos temporadas do que o servidor mostra.
    const tied = ranked.filter((r) => r.s === ranked[0].s).slice(0, 4);
    if (kind === 'tv' && seasons > 1 && tied.length > 1) {
      for (const r of tied) {
        const d = await getJson(`https://api.themoviedb.org/3/tv/${r.x.id}?api_key=${k}&language=pt-BR`);
        if (d && d.number_of_seasons >= seasons) {
          ranked = [r];
          break;
        }
      }
    }
    const best = ranked[0];
    if (best) text = best.x.overview || (best.x.id ? await overview(best.x.id, ['en-US']) : '');
  }
  const fresh = readSyn();
  fresh[key] = { t: text, at: Date.now() };
  const keys = Object.keys(fresh);
  if (keys.length > 400) keys.sort((a, b) => fresh[a].at - fresh[b].at).slice(0, keys.length - 400).forEach((x) => delete fresh[x]);
  try {
    localStorage.setItem(SYN_KEY, JSON.stringify(fresh));
  } catch {}
  return text;
}
