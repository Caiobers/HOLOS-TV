import { idbGet, idbSet } from './idb.js';

// Ficha do título (get_vod_info / get_series_info) guardada no aparelho: a página abre na hora com a
// última ficha (capa grande, sinopse, episódios) e atualiza em segundo plano quando o servidor responde.
const mem = new Map();
const IDX = 'holos.infoIdx';
const MAX = 300;

function touch(key) {
  let idx;
  try {
    idx = JSON.parse(localStorage.getItem(IDX) || '[]');
  } catch {
    idx = [];
  }
  idx = [key, ...idx.filter((k) => k !== key)];
  const drop = idx.slice(MAX);
  idx = idx.slice(0, MAX);
  try {
    localStorage.setItem(IDX, JSON.stringify(idx));
  } catch {}
  for (const k of drop) {
    mem.delete(k);
    idbSet(k, null).catch(() => {});
  }
}

/** onData é chamado com a ficha guardada (se houver) e de novo com a do servidor. */
export function loadInfo(api, type, id, onData, onError) {
  const key = 'info:' + type + ':' + id;
  let fresh = false;
  let alive = true;
  const hit = mem.get(key);
  if (hit) onData(hit, true);
  else
    idbGet(key)
      .then((c) => {
        if (c && alive && !fresh) {
          mem.set(key, c);
          onData(c, true);
        }
      })
      .catch(() => {});
  (type === 'movie' ? api.vodInfo(id) : api.seriesInfo(id))
    .then((o) => {
      fresh = true;
      if (!o || typeof o !== 'object') throw new Error('Sem resposta do servidor');
      mem.set(key, o);
      idbSet(key, o).catch(() => {});
      touch(key);
      if (alive) onData(o, false);
    })
    .catch((e) => {
      fresh = true;
      if (alive && !mem.get(key)) onError && onError(e);
    });
  return () => {
    alive = false;
  };
}

/** Busca a ficha no servidor e guarda (sem tela): usada na checagem de novos episódios. Ficha vazia não substitui a guardada. */
export async function refreshInfo(api, type, id) {
  const key = 'info:' + type + ':' + id;
  const o = await (type === 'movie' ? api.vodInfo(id) : api.seriesInfo(id));
  if (!o || typeof o !== 'object') throw new Error('Sem resposta do servidor');
  if (type === 'series' && !Object.keys(o.episodes || {}).length) return o;
  mem.set(key, o);
  await idbSet(key, o).catch(() => {});
  touch(key);
  return o;
}

/** Ficha já carregada nesta abertura do app (sem rede), ou null. */
export function peekInfo(type, id) {
  return mem.get('info:' + type + ':' + id) || null;
}

/** Ficha guardada (memória ou aparelho), sem rede. */
export async function storedInfo(type, id) {
  const key = 'info:' + type + ':' + id;
  if (mem.has(key)) return mem.get(key);
  const c = await idbGet(key).catch(() => null);
  if (c) mem.set(key, c);
  return c || null;
}
