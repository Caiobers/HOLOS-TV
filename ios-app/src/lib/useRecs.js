import { useEffect, useMemo, useState } from 'react';
import { idbGet, idbSet } from './idb.js';
import { fillSimilar, rank, seedId, tasteOf } from './recs.js';
import { accountKey, isFinished } from './store.js';
import { isAdultCat, isAdultTitle } from './xtream.js';

// Parecidos já consultados no TMDB, por título: servem para todas as pessoas do aparelho.
const STORE = 'recs:v1';
let cache = null;
const loadCache = async () => (cache = cache || (await idbGet(STORE).catch(() => null)) || {});

// Última fileira de cada pessoa, para voltar ao Início sem a fileira sumir e aparecer de novo.
const last = new Map();

/**
 * Recomendados da pessoa atual. Mostra na hora o que o cache já permite e completa pelo TMDB em segundo plano.
 * needsKey: há gosto registrado, mas falta a chave do TMDB em Ajustes.
 */
export function useRecs(ctx) {
  const { cat, pdata, person, account } = ctx;
  const key = (ctx.prefs.tmdbKey || '').trim();
  const who = accountKey(account) + '|' + person.id;
  const [, bump] = useState(0);

  const adultCats = useMemo(() => new Set(['movie', 'series'].flatMap((k) => cat.cats[k].filter((c) => isAdultCat(c.name)).map((c) => k + c.id))), [cat]);
  const taste = useMemo(
    () =>
      tasteOf(pdata, cat, {
        isFinished,
        isAdultItem: (it) => isAdultTitle(it.name) || [it.cat, ...(it.cats || [])].some((c) => adultCats.has(it.type + c)),
      }),
    [pdata.history, pdata.ratings, pdata.myList, cat, adultCats],
  );
  // O progresso do vídeo muda pdata a cada poucos segundos: só refaz quando o gosto muda de verdade.
  const sig = useMemo(
    () => JSON.stringify([taste.likes.map((s) => [seedId(s), s.w.toFixed(1)]), taste.dislikes.map(seedId), [...taste.skip].sort()]),
    [taste],
  );

  useEffect(() => {
    if (!key) return;
    let alive = true;
    (async () => {
      const c = await loadCache();
      const show = () => {
        if (!alive) return;
        last.set(who, rank(taste, c, cat, pdata.hidden).map((it) => it.type + ':' + it.id));
        bump((n) => n + 1);
      };
      show();
      if (await fillSimilar(c, [...taste.likes, ...taste.dislikes], key, { alive: () => alive })) {
        idbSet(STORE, c).catch(() => {});
        show();
      }
    })();
    return () => {
      alive = false;
    };
  }, [who, sig, cat, key]);

  // Confere no catálogo atual (ocultos e controle parental) e tira na hora o que acabou de entrar na lista.
  const items = key ? (last.get(who) || []).filter((k) => !taste.skip.has(k)).map((k) => cat.byKey.get(k)).filter(Boolean) : [];
  return { items, needsKey: !key && taste.likes.length > 0 };
}
