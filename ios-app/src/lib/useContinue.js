import { useEffect, useMemo, useState } from 'react';
import { seasonsOf } from './actions.js';
import { continueList } from './continue.js';
import { refreshInfo, storedInfo } from './infocache.js';
import { doneSeriesKeys } from './mylist.js';
import { isFinished } from './store.js';

const parsed = new WeakMap(); // ficha -> temporadas, para não refazer a cada mudança no histórico
const seasonsFrom = (info) => {
  if (!parsed.has(info)) parsed.set(info, seasonsOf(info));
  return parsed.get(info);
};

/**
 * Continuar Assistindo da pessoa, com o próximo episódio das séries em que o último foi terminado. Usa a ficha
 * guardada no aparelho; sem ela, busca no servidor em segundo plano. tick muda quando as fichas são atualizadas.
 * -> { cont: itens da fileira, doneSeries: Set das séries terminadas da Minha Lista ("series:7") }
 */
export function useContinue({ api, pdata, cat, tick }) {
  const [byId, setById] = useState({});
  // Só séries do catálogo visível: ocultas ou travadas pelo controle parental não voltam para a fileira.
  const ids = pdata && cat ? seriesToLoad(pdata).filter((id) => cat.byKey.has('series:' + id)).sort().join(',') : '';
  useEffect(() => {
    if (!api || !ids) return;
    let alive = true;
    (async () => {
      const all = ids.split(',');
      const got = {};
      for (const id of all) {
        const info = await storedInfo('series', id);
        if (!alive) return;
        if (info) got[id] = seasonsFrom(info);
      }
      // As fichas valem para todo mundo: ao trocar de pessoa, as que já estão aqui aparecem na hora.
      setById((cur) => ({ ...cur, ...got }));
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
  return useMemo(
    () => (pdata ? { cont: continueList(pdata, byId, isFinished), doneSeries: doneSeriesKeys(pdata, byId, isFinished) } : { cont: [], doneSeries: new Set() }),
    [pdata, byId],
  );
}

/** Séries com o último episódio terminado e as da Minha Lista com episódio só marcado como assistido. */
function seriesToLoad({ history, myList }) {
  const out = new Set();
  for (const [k, h] of Object.entries(history)) {
    if (!h || !isFinished(h)) continue;
    if (h.type === 'series' && h.epId) out.add(String(h.id));
    else if (k.startsWith('ep:') && h.series && myList.includes('series:' + h.series)) out.add(String(h.series));
  }
  return [...out];
}
