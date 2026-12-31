import { groupTitles, parseTitle, versionLabel } from './titles.js';

/**
 * Um card por título. As versões do servidor (dublado, legendado, 4K) viram um item só, com a lista em
 * `versions`; o id do item é sempre o de uma versão de verdade, então Minha Lista, histórico, downloads e a
 * sincronização com a TV continuam gravados como antes. Sem React nem Capacitor (testes em test/versions.test.js).
 */

const DUBBED = ['Dublado', 'Nacional', 'Dual áudio'];
/** Versão que abre primeiro: o áudio de Ajustes (inglês pede a legendada; nos outros casos, a dublada). Cópia de cinema por último. */
function rankOf(tags, audioLang) {
  const audio = tags.some((t) => DUBBED.includes(t)) ? 0 : tags.includes('Legendado') ? 2 : 1;
  return (tags.includes('Cinema') ? 10 : 0) + (audioLang === 'eng' ? 2 - audio : audio);
}

function merge(group, audioLang) {
  const v = group
    .map((it) => ({ it, t: parseTitle(it.name) }))
    .map((x) => ({ ...x, r: rankOf(x.t.tags, audioLang) }))
    .sort((a, b) => a.r - b.r || a.t.tags.length - b.t.tags.length);
  const main = v[0].it;
  const name = (v.find((x) => x.t.year) || v[0]).t.title;
  if (v.length === 1 && name === main.name) return main; // a maioria: nada a mudar
  const used = new Map();
  const versions = v.map(({ it, t }) => {
    const l = versionLabel(t);
    const n = (used.get(l) || 0) + 1;
    used.set(l, n);
    return { id: it.id, ext: it.ext, img: it.img, cat: it.cat, label: n > 1 ? `${l} ${n}` : l, raw: it.name };
  });
  return {
    ...main,
    name,
    img: main.img || (v.find((x) => x.it.img) || v[0]).it.img,
    cats: [...new Set(group.flatMap((it) => it.cats || [it.cat]))],
    added: Math.max(...group.map((it) => it.added || 0)),
    rating: Math.max(...group.map((it) => it.rating || 0)),
    group: `${main.type}:${main.id}`,
    find: [name, ...versions.map((x) => x.raw)].join(' '),
    versions,
  };
}

/** Lista do servidor -> um item por título, na ordem em que a primeira versão aparecia. */
export function mergeVersions(list, audioLang = '') {
  const at = new Map(list.map((it, i) => [it, i]));
  return groupTitles(list)
    .map((g) => ({ i: Math.min(...g.map((it) => at.get(it))), it: merge(g, audioLang) }))
    .sort((a, b) => a.i - b.i)
    .map((x) => x.it);
}

/** O mesmo título, apontando para outra versão. */
export function asVersion(it, id) {
  const v = it.versions && it.versions.find((x) => x.id === id);
  return !v || v.id === it.id ? it : { ...it, id: v.id, ext: v.ext, img: v.img || it.img, cat: v.cat };
}

const own = (it) => `${it.type}:${it.id}`;
export const groupOf = (it) => it.group || own(it);
/** Chaves de todas as versões, a atual primeiro. */
export const keysOf = (it) => [own(it), ...(it.versions || []).map((v) => `${it.type}:${v.id}`).filter((k) => k !== own(it))];

/** Tira repetidos: a mesma lista pode ter duas versões do título. */
export function uniqTitles(items) {
  const seen = new Set();
  return items.filter((it) => !seen.has(groupOf(it)) && seen.add(groupOf(it)));
}

/** Títulos de uma categoria, já na versão que pertence a ela. */
export const inCategory = (list, cid) =>
  list.flatMap((it) => {
    if (it.cat === cid) return [it];
    const v = it.versions && it.versions.find((x) => x.cat === cid);
    return v ? [asVersion(it, v.id)] : [];
  });
export const catsOf = (it) => (it.versions ? [...new Set(it.versions.map((v) => v.cat))] : [it.cat]);

/** Último registro do histórico entre as versões, ou undefined. */
export const histOf = (pdata, it) =>
  keysOf(it).map((k) => pdata.history[k]).filter(Boolean).sort((a, b) => (b.at || 0) - (a.at || 0))[0];
export const ratingOf = (pdata, it) => pdata.ratings[keysOf(it).find((k) => pdata.ratings[k])] || 0;
/** Capa trocada, de qualquer versão; a escolhida à mão vale mais (a mais nova). */
export function artOf(pdata, it) {
  const all = keysOf(it).map((k) => pdata.art[k]).filter(Boolean);
  return all.filter((a) => a.manual).sort((a, b) => (b.at || 0) - (a.at || 0))[0] || all.find((a) => a.img || a.wide) || all[0];
}

/** Versão que a página abre: a vista por último; sem histórico, a do item. */
export function startVersion(pdata, it) {
  const h = it.versions && histOf(pdata, it);
  return h ? asVersion(it, String(h.id)) : it;
}

/** Continuar Assistindo: um por título, o da versão vista por último, com o nome limpo. */
export const oneCont = (list, pdata, byKey) =>
  list.flatMap((x) => {
    const it = byKey.get(x.key);
    if (!it || !it.versions) return [x];
    const last = histOf(pdata, it);
    return last && last.key !== x.key ? [] : [{ ...x, name: it.name }];
  });

/** Quem está na Minha Lista por outra versão passa a acompanhar a que está sendo vista. Devolve a chave trocada. */
export function followVersion(d, it, now = Date.now()) {
  const key = own(it);
  if (!it.versions || d.myList.includes(key)) return '';
  const old = keysOf(it).find((k) => d.myList.includes(k));
  if (!old) return '';
  d.myList = d.myList.map((k) => (k === old ? key : k));
  d.listAt = { ...(d.listAt || {}), [key]: now };
  delete d.listAt[old];
  return old;
}
