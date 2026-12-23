import { liveSources } from './player.js';
import { isFinished } from './store.js';

/** opts.cast: abre o card "Transmitir para" em vez de tocar no iPad. */
export function playMovie(ctx, m, startAt = 0, opts = {}) {
  ctx.play({
    ...opts,
    sources: [ctx.api.movieUrl(m.id, m.ext)],
    title: m.name,
    startAt,
    meta: { key: 'movie:' + m.id, type: 'movie', id: m.id, name: m.name, img: m.img, wide: m.wide || '', ext: m.ext },
  });
}

/** Duração do servidor: "00:42:10"; vazia ou zerada, usa duration_secs. */
const epDur = (info) => {
  if (!info) return '';
  if (/[1-9]/.test(info.duration || '')) return info.duration;
  const s = Math.round(Number(info.duration_secs)) || 0;
  return s > 0 ? [s / 3600, (s / 60) % 60, s % 60].map((x) => String(Math.floor(x)).padStart(2, '0')).join(':') : '';
};

/** Temporadas e episódios de um get_series_info, já em ordem. */
export function seasonsOf(data) {
  const eps = (data && data.episodes) || {};
  return Object.keys(eps)
    .sort((a, b) => Number(a) - Number(b))
    .map((s) => ({
      n: s,
      eps: (Array.isArray(eps[s]) ? eps[s] : Object.values(eps[s]))
        .map((e) => ({
          id: String(e.id),
          title: e.title || '',
          season: Number(e.season || s),
          episode: Number(e.episode_num) || 0,
          ext: e.container_extension || 'mp4',
          img: (e.info && e.info.movie_image) || '',
          plot: (e.info && e.info.plot) || '',
          dur: epDur(e.info),
        }))
        .sort((a, b) => a.episode - b.episode),
    }));
}

/** Título do episódio sem repetir o nome da série. */
export const epName = (e, seriesName) => (e.title || '').replace(seriesName || '', '').replace(/^[\s\-–:]+/, '');

/** Episódio seguinte ao epId (pula para a próxima temporada no fim), ou null. */
export function nextEpisodeOf(seasons, epId) {
  const all = seasons.flatMap((s) => s.eps);
  const i = all.findIndex((e) => e.id === String(epId));
  return i >= 0 && i + 1 < all.length ? all[i + 1] : null;
}

/** ep: {id, title, season, episode, ext}; series: item da lista. */
export function playEpisode(ctx, series, ep, startAt = 0, opts = {}) {
  const label = `T${ep.season}E${ep.episode}`;
  ctx.play({
    ...opts,
    sources: [ctx.api.episodeUrl(ep.id, ep.ext)],
    title: `${series.name} · ${label}${ep.title ? ' · ' + ep.title : ''}`,
    startAt,
    meta: {
      key: 'series:' + series.id,
      type: 'series',
      id: series.id,
      name: series.name,
      img: series.img,
      wide: ep.img || series.wide || '',
      epId: ep.id,
      epLabel: label,
      epTitle: ep.title || '',
      ext: ep.ext,
      season: ep.season,
      episode: ep.episode,
    },
  });
}

export function playLive(ctx, ch, opts = {}) {
  ctx.markLive(ch);
  return ctx.play({ ...opts, sources: liveSources(ctx.api, ch.id, ctx.prefs.liveFormat), title: ch.name, live: true, meta: { type: 'live', id: ch.id, name: ch.name, img: ch.img || ch.logo || '' } });
}

/** Retoma um item do histórico (Continuar Assistindo). */
export function resume(ctx, h) {
  if (h.type === 'movie') return playMovie(ctx, h, h.pos);
  if (h.type === 'series' && h.epId)
    return playEpisode(ctx, h, { id: h.epId, title: h.epTitle, season: h.season, episode: h.episode, ext: h.ext }, h.pos);
}

/** Títulos terminados, do mais recente para o mais antigo (o Continuar Assistindo fica em continue.js). */
export const finishedList = (pdata) =>
  Object.entries(pdata.history)
    .filter(([k, h]) => !k.startsWith('ep:') && !k.startsWith('live:') && isFinished(h))
    .map(([, v]) => v)
    .sort((a, b) => b.at - a.at);

/** Canais vistos por último (mais recente primeiro). */
export function recentChannels(pdata, cat, limit = 30) {
  return Object.entries(pdata.history)
    .filter(([k]) => k.startsWith('live:'))
    .map(([k, v]) => ({ h: v, ch: cat.byKey.get(k) }))
    .filter((x) => x.ch)
    .sort((a, b) => b.h.at - a.h.at)
    .slice(0, limit)
    .map((x) => x.ch);
}

/** Ordem de "adicionados recentemente" do Android: com capa primeiro, depois os mais novos. */
export const byRecent = (a, b) => (!a.img - !b.img) || b.added - a.added;

/**
 * Minha Lista em ordem de atividade: o título adicionado ou assistido mais recentemente vem primeiro.
 * Empate (títulos antigos sem data) segue a ordem em que foram adicionados.
 */
export function myListKeys(pdata) {
  const at = pdata.listAt || {};
  const hist = pdata.history || {};
  const act = (k) => Math.max(at[k] || 0, (hist[k] && hist[k].at) || 0);
  return pdata.myList
    .map((k, i) => ({ k, i, t: act(k) }))
    .sort((a, b) => b.t - a.t || a.i - b.i)
    .map((x) => x.k);
}
