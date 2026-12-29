/**
 * Imagem larga de cada destaque do Início, para ele sempre abrir com uma capa grande. Procura, nesta ordem: a larga
 * escolhida em Trocar capa, o fundo de cada versão do título no servidor, a larga já guardada e, por fim, as fontes
 * de capa (TMDB com a chave em Ajustes, TVmaze nas séries). Só vale a que for mesmo deitada: há servidor que manda o
 * pôster no lugar do fundo. Sem React nem Capacitor (testes em test/herowide.test.js).
 */
import { artCandidates, pickByOrder, sharper } from './art.js';
import { groupOf } from './versions.js';

const KEY = 'holos.heroWide';
const MAX = 300;
const RETRY = 3 * 864e5; // título sem imagem larga: procura de novo depois disso

/** true: deitada; false: em pé; null: não abriu. */
export function isWide(url, ms = 9000) {
  return new Promise((done) => {
    const im = new Image();
    const t = setTimeout(() => done(null), ms);
    im.onload = () => (clearTimeout(t), done(im.naturalWidth > im.naturalHeight * 1.2));
    im.onerror = () => (clearTimeout(t), done(null));
    im.src = sharper(url, true, false);
  });
}

const yearOf = (info) => String(info.releasedate || info.release_date || info.releaseDate || '').slice(0, 4);
const list = (x) => (Array.isArray(x) ? x : [x]).filter((u) => typeof u === 'string' && u);

/** Procura a imagem larga. -> { url, sure }: sure = false quando algo não respondeu (não vale guardar "não tem"). */
export async function searchWide({ api, it, art, tmdbKey = '', order, check = isWide, find = artCandidates }) {
  const tried = new Set();
  let sure = true;
  const first = async (urls) => {
    for (const u of urls) {
      if (!u || tried.has(u)) continue;
      tried.add(u);
      const ok = await check(u);
      if (ok) return u;
      if (ok === null) sure = false;
    }
    return '';
  };
  let url = await first([art && art.manual && art.wide]);
  if (url) return { url, sure };
  let year = '';
  for (const id of [it.id, ...(it.versions || []).map((v) => v.id).filter((x) => x !== it.id)]) {
    let info;
    try {
      const o = it.type === 'series' ? await api.seriesInfo(id) : await api.vodInfo(id);
      info = (o && o.info) || {};
    } catch {
      sure = false;
      continue;
    }
    year = year || yearOf(info);
    url = await first([...list(info.backdrop_path).slice(0, 2), ...list(info.cover_big), ...list(info.movie_image), ...list(info.cover)]);
    if (url) return { url, sure };
  }
  url = await first([it.backdrop, art && art.wide]);
  if (url) return { url, sure };
  const c = (await find(it.name, it.type, { year, tmdbKey }).catch(() => ((sure = false), []))).filter((x) => x.wide);
  const best = pickByOrder(c, order);
  url = await first([best && best.wide, ...c.filter((x) => x.score >= 3).map((x) => x.wide).slice(0, 3)]);
  return { url, sure };
}

const readAll = () => {
  try {
    return JSON.parse(localStorage.getItem(KEY) || '{}') || {};
  } catch {
    return {};
  }
};

/**
 * Memória das imagens largas. get(it, art): endereço, '' (não tem) ou undefined (ainda não se sabe).
 * O que não foi confirmado (sem rede, servidor fora) vale só até a próxima abertura.
 */
export function wideStore({ now = Date.now, online = () => navigator.onLine !== false, search = searchWide } = {}) {
  let saved = null;
  const unsure = new Set();
  const busy = new Map();
  const all = () => saved || (saved = readAll());
  const save = (key, e) => {
    const next = { ...all(), [key]: e };
    if (!e) delete next[key];
    const ks = Object.keys(next);
    if (ks.length > MAX) ks.sort((a, b) => next[a].at - next[b].at).slice(0, ks.length - MAX).forEach((k) => delete next[k]);
    saved = next;
    try {
      localStorage.setItem(KEY, JSON.stringify(next));
    } catch {}
  };
  const store = {
    get(it, art, tmdbKey = '') {
      const e = all()[groupOf(it)];
      const mine = (art && art.manual && art.wide) || '';
      if (e && e.u && (e.m || '') === mine) return e.u;
      if (unsure.has(groupOf(it))) return '';
      if (e && !e.u && (e.m || '') === mine && now() - e.at < RETRY && (e.k || !tmdbKey)) return '';
      return undefined;
    },
    load(o) {
      const key = groupOf(o.it);
      const got = store.get(o.it, o.art, o.tmdbKey);
      if (got !== undefined) return Promise.resolve(got);
      if (busy.has(key)) return busy.get(key);
      const p = search(o)
        .catch(() => ({ url: '', sure: false }))
        .then(({ url, sure }) => {
          if (url || (sure && online())) save(key, { u: url, at: now(), k: o.tmdbKey ? 1 : 0, m: (o.art && o.art.manual && o.art.wide) || '' });
          else unsure.add(key);
          return url;
        })
        .finally(() => busy.delete(key));
      busy.set(key, p);
      return p;
    },
    /** A imagem guardada não abre mais. */
    drop: (it) => save(groupOf(it), null),
    /** Nova abertura: tenta de novo o que ficou sem resposta. */
    retry: () => unsure.clear(),
  };
  return store;
}
