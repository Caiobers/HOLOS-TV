import { asVersion, mergeVersions } from './versions.js';

/** hidden: ocultos da pessoa ({kind, type:'cat'|'item', id}); somem das listas até reexibir em Ajustes. 'hero' sai só dos Destaques. */
export function indexCatalog(cat, hideAdult, isAdultCat, hidden = [], isAdultTitle = null, audioLang = '') {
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
    else if (h.type !== 'hero') for (const id of h.ids || [h.id]) hiddenItems.add(h.kind + ':' + id);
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
  const movie = mergeVersions(cat.movie.filter(ok), audioLang);
  const series = mergeVersions(cat.series.filter(ok), audioLang);
  const byKey = new Map();
  for (const it of live) byKey.set('live:' + it.id, it);
  // Cada versão continua achável pela própria chave (listas e histórico guardam o id dela).
  for (const it of [...movie, ...series]) {
    byKey.set(it.type + ':' + it.id, it);
    for (const v of it.versions || []) byKey.set(it.type + ':' + v.id, asVersion(it, v.id));
  }
  const cats = {
    live: cat.cats.live.filter((c) => !blocked.has('live' + c.id)),
    movie: cat.cats.movie.filter((c) => !blocked.has('movie' + c.id)),
    series: cat.cats.series.filter((c) => !blocked.has('series' + c.id)),
  };
  return { live, movie, series, cats, byKey, at: cat.at };
}
