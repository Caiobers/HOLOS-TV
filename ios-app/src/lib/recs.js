/**
 * "Recomendados para <pessoa>" (Início): junta os títulos assistidos, curtidos e da Minha Lista da pessoa,
 * pergunta ao TMDB o que é parecido com cada um e cruza com o catálogo do servidor. O que aparece como
 * parecido com vários deles sobe; joinha para baixo derruba os parecidos.
 * Este arquivo não depende de React nem do Capacitor (testes em test/recs.test.js).
 */
import { cleanName, getJson, norm } from './art.js';

const DAY = 864e5;
const MAX_LIKES = 25;
const MAX_DISLIKES = 10;
export const MAX_RECS = 20;
const TTL = 14 * DAY; // parecidos de um título mudam pouco
const TTL_MISS = 3 * DAY; // título não achado no TMDB
const MAX_CACHE = 400;

// ---------- nomes ----------

const parsed = new Map();
/** Nome do servidor -> {t: título normalizado, y: ano ou 0}. O ano só conta entre parênteses ou depois de um
 *  traço, para "1917" e "Blade Runner 2049" continuarem sendo títulos. */
export function parseName(name) {
  const hit = parsed.get(name);
  if (hit) return hit;
  let s = String(name || '');
  let y = 0;
  const m = s.match(/[([]\s*((?:19|20)\d{2})\s*[)\]]/) || s.match(/\S.*\s[-–|]\s*((?:19|20)\d{2})\s*$/);
  if (m) {
    y = Number(m[1]);
    s = s.replace(/[([]\s*(?:19|20)\d{2}\s*[)\]]/g, ' ').replace(/\s[-–|]\s*(?:19|20)\d{2}\s*$/, ' ');
  }
  const q = cleanName(s) || s.trim();
  const out = { q, t: norm(q), y };
  parsed.set(name, out);
  return out;
}

const sameYear = (a, b) => !a || !b || Math.abs(a - b) <= 1;

const indexes = new WeakMap();
/** Catálogo por título normalizado (separado em filmes e séries). */
function titleIndex(cat) {
  let ix = indexes.get(cat);
  if (ix) return ix;
  ix = { movie: new Map(), series: new Map() };
  for (const kind of ['movie', 'series'])
    for (const it of cat[kind]) {
      const { t } = parseName(it.name);
      if (!t) continue;
      const l = ix[kind].get(t);
      l ? l.push(it) : ix[kind].set(t, [it]);
    }
  indexes.set(cat, ix);
  return ix;
}

const isSubbed = (name) => /\[L\]|\bleg(endado)?\b/i.test(name || '');

/** Item do catálogo para um resultado do TMDB: título em português ou original, com o ano batendo.
 *  Entre versões do mesmo título, prefere com capa, dublada e a mais nova. */
export function findInCatalog(cat, kind, r) {
  const ix = titleIndex(cat)[kind];
  for (const name of [r.t, r.o]) {
    const t = norm(name);
    if (!t) continue;
    const ok = (ix.get(t) || []).filter((it) => sameYear(parseName(it.name).y, r.y));
    if (!ok.length) continue;
    const exact = (it) => (r.y && parseName(it.name).y === r.y ? 0 : 1);
    return ok.sort((a, b) => exact(a) - exact(b) || !a.img - !b.img || isSubbed(a.name) - isSubbed(b.name) || b.added - a.added)[0];
  }
  return null;
}

// ---------- gosto da pessoa ----------

/** Recente vale mais: cai pela metade a cada 60 dias, sem passar de 40% (o gosto antigo ainda conta). */
const recency = (at, now) => Math.max(0.4, at ? Math.pow(0.5, Math.max(0, now - at) / (60 * DAY)) : 0);

/**
 * Pontos de partida de uma pessoa. isFinished vem de store.js; isAdultItem evita mandar títulos adultos ao TMDB.
 * -> { likes: [{kind, name, w}], dislikes: [{kind, name}], skip: Set de chaves que não devem aparecer }
 */
export function tasteOf(pdata, cat, { isFinished, isAdultItem = () => false, now = Date.now() }) {
  const pts = new Map(); // chave -> {watched, liked, list} (peso de cada motivo)
  const down = [];
  const skip = new Set();
  const add = (key, why, base, at) => {
    const p = pts.get(key) || {};
    p[why] = Math.max(p[why] || 0, base * recency(at, now));
    pts.set(key, p);
  };
  for (const [k, h] of Object.entries(pdata.history || {})) {
    if (!h) continue;
    if (k.startsWith('movie:') || k.startsWith('series:')) {
      skip.add(k); // já visto ou em Continuar Assistindo
      if (isFinished(h)) add(k, 'watched', 1, h.at);
    } else if (k.startsWith('ep:') && h.series) {
      // Série conta como assistida a partir do primeiro episódio visto.
      skip.add('series:' + h.series);
      if (isFinished(h)) add('series:' + h.series, 'watched', 1, h.at);
    }
  }
  const rateAt = pdata.rateAt || {};
  for (const [k, v] of Object.entries(pdata.ratings || {})) {
    if (!v) continue;
    skip.add(k);
    if (v > 0) add(k, 'liked', 1.5, rateAt[k]);
    else down.push({ key: k, at: rateAt[k] || 0 });
  }
  const listAt = pdata.listAt || {};
  for (const k of pdata.myList || []) {
    skip.add(k);
    add(k, 'list', 0.9, listAt[k]);
  }
  const hated = new Set(down.map((x) => x.key));
  const seed = (key) => {
    const it = cat.byKey.get(key);
    return it && (it.type === 'movie' || it.type === 'series') && !isAdultItem(it) ? { key, kind: it.type, name: it.name } : null;
  };
  // Versões do mesmo título (dublado, legendado, 4K) contam como um só ponto de partida.
  const uniq = (list) => {
    const seen = new Set();
    return list.filter((s) => {
      const id = seedId(s);
      return !seen.has(id) && seen.add(id);
    });
  };
  const likes = uniq(
    [...pts]
      .filter(([k]) => !hated.has(k))
      .map(([k, p]) => {
        const w = Object.values(p).sort((a, b) => b - a);
        const s = seed(k);
        return s && { ...s, w: w[0] + 0.2 * (w.length - 1) };
      })
      .filter(Boolean)
      .sort((a, b) => b.w - a.w),
  ).slice(0, MAX_LIKES);
  const dislikes = uniq(down.sort((a, b) => b.at - a.at).map((x) => seed(x.key)).filter(Boolean)).slice(0, MAX_DISLIKES);
  return { likes, dislikes, skip };
}

export const seedId = (s) => {
  const p = parseName(s.name);
  return `${s.kind}|${p.t}|${p.y}`;
};

/**
 * Ordena os recomendados. similar: { [seedId]: {r: [{id, t, o, y}]} } (cache do TMDB).
 * Pontos = soma dos pesos × quantidade de títulos que apontam para ele, então três que concordam
 * passam na frente de um só, por mais recente que seja.
 */
export function rank(taste, similar, cat, hidden = []) {
  const got = new Map(); // tmdb kind:id -> {kind, r, sum, n, bad}
  const each = (seeds, fn) => {
    for (const s of seeds) {
      const e = similar[seedId(s)];
      ((e && e.r) || []).forEach((r, i, all) => fn(s, r, 1 - (0.3 * i) / Math.max(1, all.length)));
    }
  };
  each(taste.likes, (s, r, pos) => {
    const k = s.kind + ':' + r.id;
    const g = got.get(k) || { kind: s.kind, r, sum: 0, n: 0, bad: 0 };
    g.sum += s.w * pos;
    g.n++;
    got.set(k, g);
  });
  each(taste.dislikes, (s, r) => {
    const g = got.get(s.kind + ':' + r.id);
    if (g) g.bad++;
  });
  // Já visto / na lista / oculto vale para todas as versões do título, não só a que foi aberta.
  const out = { movie: [], series: [] };
  const block = (kind, name) => name && out[kind] && out[kind].push(parseName(name));
  for (const k of taste.skip) {
    const it = cat.byKey.get(k);
    if (it) block(it.type, it.name);
  }
  for (const h of hidden) if (h.type === 'item') block(h.kind, h.name);
  const blocked = (it) => {
    const p = parseName(it.name);
    return out[it.type].some((b) => b.t === p.t && sameYear(b.y, p.y));
  };
  const used = new Set();
  const res = [];
  const score = (g) => g.sum * g.n * Math.pow(0.4, g.bad);
  for (const g of [...got.values()].sort((a, b) => score(b) - score(a))) {
    const it = findInCatalog(cat, g.kind, g.r);
    if (!it) continue;
    const key = it.type + ':' + it.id;
    if (used.has(key) || taste.skip.has(key) || blocked(it)) continue;
    used.add(key);
    res.push(it);
    if (res.length >= MAX_RECS) break;
  }
  return res;
}

// ---------- TMDB ----------

const API = 'https://api.themoviedb.org/3';
const yearIn = (d) => Number(String(d || '').slice(0, 4)) || 0;
const shape = (x) => ({ id: x.id, t: x.title || x.name || '', o: x.original_title || x.original_name || '', y: yearIn(x.release_date || x.first_air_date) });

/** Resultado da busca que é mesmo o título: nome igual (em português ou original); senão, um que o contenha
 *  como começo ("Duna" / "Duna: Parte 1"), desde que o ano confirme. */
export function pickMatch(results, q, year) {
  const want = norm(q);
  const list = results.map(shape).filter((r) => sameYear(year, r.y));
  const names = (r) => [norm(r.t), norm(r.o)].filter(Boolean);
  return (
    list.find((r) => names(r).includes(want)) ||
    (year ? list.find((r) => r.y && names(r).some((t) => t.startsWith(want + ' ') || want.startsWith(t + ' '))) : null) ||
    null
  );
}

/** Parecidos de um título. null = falha de rede ou chave recusada (não guarda; tenta de novo depois). */
export async function fetchSimilar(seed, key, get = getJson) {
  const { q, y } = parseName(seed.name);
  const kind = seed.kind === 'movie' ? 'movie' : 'tv';
  const auth = `api_key=${encodeURIComponent(key)}&language=pt-BR`;
  const search = async (year) => {
    const j = await get(`${API}/search/${kind}?${auth}&query=${encodeURIComponent(q)}${year ? `&${kind === 'movie' ? 'year' : 'first_air_date_year'}=${year}` : ''}`);
    return j && Array.isArray(j.results) ? j.results : null;
  };
  let found = await search(y);
  if (!found) return null;
  let hit = pickMatch(found, q, y);
  if (!hit && y) {
    // O ano do servidor às vezes erra por um: procura sem ele (a tolerância fica no pickMatch).
    found = await search(0);
    if (!found) return null;
    hit = pickMatch(found, q, y);
  }
  if (!hit) return { at: Date.now(), r: [] };
  for (const what of ['recommendations', 'similar']) {
    const j = await get(`${API}/${kind}/${hit.id}/${what}?${auth}`);
    if (!j || !Array.isArray(j.results)) return null;
    if (j.results.length) return { at: Date.now(), r: j.results.map(shape) };
  }
  return { at: Date.now(), r: [] };
}

export const isStale = (e, now = Date.now()) => !e || now - e.at > (e.r.length ? TTL : TTL_MISS);

/** Completa o cache com os títulos que faltam (4 por vez). Devolve true se algo mudou.
 *  Duas falhas seguidas (sem internet, chave errada) param a rodada. */
export async function fillSimilar(cache, seeds, key, { get = getJson, alive = () => true } = {}) {
  const todo = seeds.filter((s) => isStale(cache[seedId(s)]));
  let changed = false;
  let fails = 0;
  const worker = async () => {
    while (todo.length && alive() && fails < 2) {
      const s = todo.shift();
      const e = await fetchSimilar(s, key, get);
      if (!e) {
        fails++;
        continue;
      }
      fails = 0;
      cache[seedId(s)] = e;
      changed = true;
    }
  };
  await Promise.all([worker(), worker(), worker(), worker()]);
  const keys = Object.keys(cache);
  if (keys.length > MAX_CACHE) keys.sort((a, b) => cache[a].at - cache[b].at).slice(0, keys.length - MAX_CACHE).forEach((k) => delete cache[k]);
  return changed;
}
