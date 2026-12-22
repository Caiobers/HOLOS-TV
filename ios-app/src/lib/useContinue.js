import { useEffect, useMemo, useState } from 'react';
import { seasonsOf } from './actions.js';
import { continueList } from './continue.js';
import { refreshInfo, storedInfo } from './infocache.js';
import { isFinished } from './store.js';

const parsed = new WeakMap(); // ficha -> temporadas, para não refazer a cada mudança no histórico
const seasonsFrom = (info) => {
  if (!parsed.has(info)) parsed.set(info, seasonsOf(info));
  return parsed.get(info);
};

/**
 * Continuar Assistindo da pessoa, com o próximo episódio das séries em que o último foi terminado. Usa a ficha
 * guardada no aparelho; sem ela, busca no servidor em segundo plano. tick muda quando as fichas são atualizadas.
 */
export function useContinue({ api, pdata, cat, tick }) {
  const [byId, setById] = useState({});
  // Só séries do catálogo visível: ocultas ou travadas pelo controle parental não voltam para a fileira.
  const ids = pdata && cat
    ? Object.values(pdata.history)
        .filter((h) => h && h.type === 'series' && h.epId && isFinished(h) && cat.byKey.has('series:' + h.id))
        .map((h) => h.id)
        .sort()
        .join(',')
    : '';
  useEffect(() => {
    if (!api || !ids) return setById({});
    let alive = true;
    (async () => {
      const all = ids.split(',');
      const got = {};
      for (const id of all) {
        const info = await storedInfo('series', id);
        if (!alive) return;
        if (info) got[id] = seasonsFrom(info);
      }
      setById(got);
      let fails = 0;
      for (const id of all) {
        if (got[id]) continue;
        try {
          const info = await refreshInfo(api, 'series', id);
          if (!alive) return;
          setById((cur) => ({ ...cur, [id]: seasonsFrom(info) }));
          fails = 0;
        } catch {
          if (!alive || ++fails >= 3) return; // servidor fora do ar: tenta na próxima
        }
      }
    })();
    return () => {
      alive = false;
    };
  }, [api, ids, tick]);
  return useMemo(() => (pdata ? continueList(pdata, byId, isFinished) : []), [pdata, byId]);
}
