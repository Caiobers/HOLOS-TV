import { refreshInfo } from './infocache.js';
import { seasonsOf } from './actions.js';
import { accountKey, isFinished } from './store.js';

// Novos episódios. A cada atualização da lista, consulta as séries acompanhadas (Minha Lista ou no
// histórico, de qualquer pessoa) e compara com os episódios já conhecidos. A primeira consulta de cada
// série só registra o que existe. Guardado por aparelho e por conta:
// { acc, s: { [seriesId]: { at, known: ['1x2', …], found: [{k, id, n, season, episode, title, ext, img, at}], since: {pessoa: ts} } } }
// "since" é quando a pessoa passou a acompanhar: só conta como novo para ela o que surgiu depois.
const KEY = 'holos.eps';
const MAX_FOUND = 60;
let mem = null;

function load(account) {
  const acc = accountKey(account);
  if (!mem) {
    try {
      mem = JSON.parse(localStorage.getItem(KEY) || 'null');
    } catch {}
  }
  if (!mem || mem.acc !== acc || !mem.s) mem = { acc, s: {} };
  return mem;
}
function save() {
  try {
    localStorage.setItem(KEY, JSON.stringify(mem));
  } catch {}
}

/** Temporada × episódio: não muda quando o provedor troca o arquivo (e o id) do mesmo episódio. */
const epKey = (e, n) => (e.episode > 0 ? `${n}x${e.episode}` : '#' + e.id);

const follows = (d, id) => d.myList.includes('series:' + id) || !!d.history['series:' + id];

/** Ids das séries que a pessoa acompanha. */
export function followedSeries(d) {
  const out = new Set();
  for (const k of d.myList) if (k.startsWith('series:')) out.add(k.slice(7));
  for (const k of Object.keys(d.history)) if (k.startsWith('series:')) out.add(k.slice(7));
  return [...out];
}

/** Atualiza o registro de uma série com os episódios de agora. */
export function mergeEpisodes(rec, info, now) {
  const eps = seasonsOf(info).flatMap((s) => s.eps.map((e) => ({ k: epKey(e, s.n), n: s.n, ...e })));
  if (!eps.length) return false; // resposta vazia do servidor: não conclui nada
  const first = !rec.known;
  const known = new Set(rec.known || []);
  const cur = new Map(eps.map((e) => [e.k, e]));
  // was: ids antigos do mesmo episódio (o provedor trocou o arquivo); visto por um deles continua visto.
  const pick = (e, at, was = []) => ({ was, k: e.k, id: e.id, n: e.n, season: e.season, episode: e.episode, title: e.title, ext: e.ext, img: e.img, at });
  // Os já achados seguem com o arquivo atual; o que saiu do servidor deixa de ser anunciado (e volta como novo se reaparecer).
  const found = [];
  for (const f of rec.found || []) {
    const e = cur.get(f.k);
    if (e) found.push(pick(e, f.at, e.id === f.id ? f.was : [...(f.was || []), f.id].filter((x) => x !== e.id)));
    else known.delete(f.k);
  }
  for (const [k, e] of cur) {
    if (known.has(k)) continue;
    known.add(k);
    if (!first) found.push(pick(e, now));
  }
  rec.known = [...known];
  rec.found = found.slice(-MAX_FOUND);
  rec.at = now;
  return true;
}

/**
 * Consulta as séries acompanhadas que ainda não foram vistas desde a última atualização da lista (cat.at).
 * people: [{id, data}]; exists(id): a série está no catálogo; alive(): false interrompe.
 */
export async function checkNewEpisodes({ api, account, catAt, people, exists, alive, onChange }) {
  const st = load(account);
  const now = Date.now();
  const all = new Set();
  for (const p of people) for (const id of followedSeries(p.data)) all.add(id);
  for (const id of Object.keys(st.s)) if (!all.has(id)) delete st.s[id];
  for (const id of all) {
    const rec = (st.s[id] = st.s[id] || { at: 0 });
    const since = {};
    for (const p of people) if (follows(p.data, id)) since[p.id] = (rec.since && rec.since[p.id]) || now;
    rec.since = since;
  }
  save();
  onChange();
  let fails = 0;
  for (const id of all) {
    if (st.s[id].at >= catAt || !exists(id)) continue;
    let info = null;
    try {
      info = await refreshInfo(api, 'series', id);
      fails = 0;
    } catch {
      if (++fails >= 3) return; // servidor fora do ar: tenta na próxima
    }
    if (!alive() || mem !== st) return;
    if (info && st.s[id] && mergeEpisodes(st.s[id], info, Date.now())) {
      save();
      onChange();
    }
  }
}

/** Novos ainda não assistidos pela pessoa: { [seriesId]: [episódios] }. */
export function newEpisodesFor(account, personId, d) {
  const out = {};
  const { s } = load(account);
  for (const id of Object.keys(s)) {
    const since = s[id].since && s[id].since[personId];
    if (!since || !follows(d, id)) continue;
    const eps = (s[id].found || []).filter((f) => f.at >= since && ![f.id, ...(f.was || [])].some((x) => isFinished(d.history['ep:' + x])));
    if (eps.length) out[id] = eps;
  }
  return out;
}
