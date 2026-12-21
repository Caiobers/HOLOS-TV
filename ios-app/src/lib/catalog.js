import { idbGet, idbSet } from './idb.js';
import { accountKey } from './store.js';
import { shapeCat, shapeLive, shapeSeries, shapeVod } from './xtream.js';

const MAX_AGE = 12 * 3600 * 1000;
// v2: itens guardam todas as categorias (cats); cache antigo é baixado de novo.
const VERSION = 2;

/** Catálogo guardado (de qualquer idade) para abrir o app na hora; null se não houver. */
export async function cachedCatalog(account) {
  const c = await idbGet('catalog:' + accountKey(account)).catch(() => null);
  return c && c.v === VERSION ? c : null;
}

/** Carrega o catálogo do cache; baixa de novo se não existir, se for velho ou se force=true. */
export async function loadCatalog(api, account, { force = false, onStep, maxAge = MAX_AGE } = {}) {
  const key = 'catalog:' + accountKey(account);
  if (!force) {
    const cached = await idbGet(key).catch(() => null);
    if (cached && cached.v === VERSION && Date.now() - cached.at < maxAge) return cached;
  }
  const step = (s) => onStep && onStep(s);
  step('Canais ao vivo');
  const [liveCats, live] = await Promise.all([api.categories('live'), api.streams('live')]);
  step('Filmes');
  const [vodCats, vod] = await Promise.all([api.categories('vod'), api.streams('vod')]);
  step('Séries');
  const [seriesCats, series] = await Promise.all([api.categories('series'), api.streams('series')]);
  const cat = {
    v: VERSION,
    at: Date.now(),
    cats: { live: liveCats.map(shapeCat), movie: vodCats.map(shapeCat), series: seriesCats.map(shapeCat) },
    live: live.map(shapeLive).sort((a, b) => a.num - b.num),
    movie: vod.map(shapeVod),
    series: series.map(shapeSeries),
  };
  await idbSet(key, cat).catch(() => {});
  return cat;
}

/** hidden: ocultos da pessoa ({kind, type:'cat'|'item', id}); somem das listas até reexibir em Ajustes. */
export function indexCatalog(cat, hideAdult, isAdultCat, hidden = [], isAdultTitle = null) {
  const blocked = new Set();
  const adult = new Set();
  const hiddenItems = new Set();
  if (hideAdult) {
    for (const k of ['live', 'movie', 'series'])
      for (const c of cat.cats[k])
        if (isAdultCat(c.name)) {
          blocked.add(k + c.id);
          adult.add(k + c.id);
        }
  }
  for (const h of hidden) {
    if (h.type === 'cat') blocked.add(h.kind + h.id);
    else hiddenItems.add(h.kind + ':' + h.id);
  }
  const k = (it) => (it.type === 'live' ? 'live' : it.type);
  // Com o controle ligado, some também o filme adulto que o provedor repete em "Lançamentos"/"Todos"
  // e o que tem título claramente adulto.
  const ok = (it) => {
    if (hiddenItems.has(it.type + ':' + it.id)) return false;
    if (blocked.has(k(it) + it.cat)) return false;
    // Categoria adulta em qualquer uma das categorias do item (oculta à mão vale só para a principal).
    if (adult.size && it.cats) for (const id of it.cats) if (adult.has(k(it) + id)) return false;
    if (hideAdult && isAdultTitle && isAdultTitle(it.name)) return false;
    return true;
  };
  const live = cat.live.filter(ok);
  const movie = cat.movie.filter(ok);
  const series = cat.series.filter(ok);
  const byKey = new Map();
  for (const it of live) byKey.set('live:' + it.id, it);
  for (const it of movie) byKey.set('movie:' + it.id, it);
  for (const it of series) byKey.set('series:' + it.id, it);
  const cats = {
    live: cat.cats.live.filter((c) => !blocked.has('live' + c.id)),
    movie: cat.cats.movie.filter((c) => !blocked.has('movie' + c.id)),
    series: cat.cats.series.filter((c) => !blocked.has('series' + c.id)),
  };
  return { live, movie, series, cats, byKey, at: cat.at };
}
