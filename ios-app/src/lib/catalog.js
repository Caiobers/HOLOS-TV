import { idbGet, idbSet } from './idb.js';
import { accountKey } from './store.js';
import { shapeCat, shapeLive, shapeSeries, shapeVod } from './xtream.js';
export { indexCatalog } from './catindex.js';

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
