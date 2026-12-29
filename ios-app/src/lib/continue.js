/**
 * Fileira "Continuar Assistindo": o que ficou pela metade e, nas séries em que o último episódio foi
 * terminado, o próximo episódio (mesmo nunca iniciado). O próximo é calculado na hora, a partir da ficha
 * da série: nada disso é gravado no histórico, então não vai para a TV na sincronização e um episódio
 * terminado na TV também traz o próximo aqui.
 * Este arquivo não depende de React nem do Capacitor (testes em test/continue.test.js).
 */

/**
 * Próximo episódio a ver depois do último assistido (h), ou null. Pula os já vistos. Se o provedor trocou o
 * id do episódio, acha o lugar por temporada e número.
 */
export function nextToWatch(seasons, h, history, isFinished) {
  const all = seasons.flatMap((s) => s.eps);
  const i = placeOf(all, h);
  if (i < 0) return null;
  return all.slice(i + 1).find((e) => !isFinished(history['ep:' + e.id])) || null;
}

/** Lugar do último assistido (h) entre os episódios, ou -1. */
export function placeOf(all, h) {
  const i = all.findIndex((e) => e.id === String(h.epId));
  return i >= 0 ? i : all.findIndex((e) => e.season === Number(h.season) && e.episode === Number(h.episode));
}

/** Itens da fileira, do mais recente para o mais antigo. seasonsById: { [seriesId]: temporadas (seasonsOf) }. */
export function continueList(pdata, seasonsById, isFinished) {
  const { history } = pdata;
  const out = [];
  for (const [k, h] of Object.entries(history)) {
    if (k.startsWith('ep:') || k.startsWith('live:')) continue;
    if (!isFinished(h)) {
      out.push(h);
      continue;
    }
    const seasons = h.type === 'series' && h.epId && h.nextOff !== h.epId && seasonsById[h.id];
    const e = seasons && nextToWatch(seasons, h, history, isFinished);
    if (!e) continue;
    const eh = history['ep:' + e.id] || {};
    out.push({
      key: h.key, type: 'series', id: h.id, name: h.name, img: h.img, wide: e.img || h.wide || '', at: h.at,
      epId: e.id, epLabel: `T${e.season}E${e.episode}`, epTitle: e.title, season: e.season, episode: e.episode, ext: e.ext,
      pos: eh.pos || 0, dur: eh.dur || 0, next: true,
    });
  }
  return out.sort((a, b) => b.at - a.at);
}

/** Duração a gravar: se o player saiu sem saber (0, vídeo travado), mantém a já conhecida do mesmo filme ou episódio. */
export function keepDur(history, meta, dur) {
  if (dur > 0) return dur;
  const ep = meta.epId && history['ep:' + meta.epId];
  if (ep && ep.dur > 0) return ep.dur;
  const h = history[meta.key];
  return (h && String(h.epId || '') === String(meta.epId || '') && h.dur) || 0;
}

/** Tira o próximo episódio da fileira sem mexer no que já foi visto. A série volta quando outro episódio terminar. */
export function dismissNext(d, key) {
  const h = d.history[key];
  if (h) h.nextOff = h.epId;
  return d;
}
