import { nextToWatch, placeOf } from './continue.js';

// Ordem da Minha Lista. Este arquivo não depende de React nem do Capacitor (testes em test/mylist.test.js).

/**
 * Série terminada: todos os episódios vistos, ou o último visto foi terminado e não sobrou nenhum depois dele
 * (quem pulou um especial ou viu o começo em outro lugar também terminou). h: entrada "series:" do histórico, se
 * houver; um episódio pela metade tira a série das terminadas. Episódio novo no servidor também.
 */
export function isSeriesDone(seasons, h, history, isFinished) {
  const all = seasons.flatMap((s) => s.eps);
  if (!all.length || (h && !isFinished(h))) return false;
  if (all.every((e) => isFinished(history['ep:' + e.id]))) return true;
  return !!h && placeOf(all, h) >= 0 && !nextToWatch(seasons, h, history, isFinished);
}

/** Chaves ("series:7") das séries da Minha Lista já terminadas. seasonsById como em continueList. */
export function doneSeriesKeys(pdata, seasonsById, isFinished) {
  const { myList, history } = pdata;
  return new Set(
    myList.filter((k) => {
      const seasons = k.startsWith('series:') && seasonsById[k.slice(7)];
      return !!seasons && isSeriesDone(seasons, history[k], history, isFinished);
    }),
  );
}

/**
 * Minha Lista em ordem de atividade: o título adicionado ou assistido mais recentemente vem primeiro.
 * Empate (títulos antigos sem data) segue a ordem em que foram adicionados.
 * keysFor: chaves de todas as versões do título; ver outra versão também conta como atividade.
 * done: séries terminadas (doneSeriesKeys); ficam na lista, mas depois de todo o resto.
 */
export function myListKeys(pdata, done = new Set(), keysFor = (k) => [k]) {
  const at = pdata.listAt || {};
  const hist = pdata.history || {};
  const act = (k) => Math.max(at[k] || 0, ...keysFor(k).map((x) => (hist[x] && hist[x].at) || 0));
  return pdata.myList
    .map((k, i) => ({ k, i, t: act(k), done: done.has(k) }))
    .sort((a, b) => a.done - b.done || b.t - a.t || a.i - b.i)
    .map((x) => x.k);
}
