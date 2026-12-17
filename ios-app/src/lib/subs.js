import { cleanName } from './art.js';

/**
 * Legendas: chave do OpenSubtitles (Ajustes › Legendas, só neste aparelho) e a escolha guardada por título
 * (arquivo baixado, faixa embutida ou "off", e a sincronia em ms). A escolha fica neste iPad, em holos.subs.
 */
const STORE = 'holos.subs';
const load = () => {
  try {
    return JSON.parse(localStorage.getItem(STORE) || '{}');
  } catch {
    return {};
  }
};
const keyOf = (meta) => (!meta ? '' : meta.epId ? 'ep:' + meta.epId : meta.key || '');
const yearIn = (s) => (String(s || '').match(/\b(19|20)\d{2}\b/) || [''])[0];

/** Opções de legenda para o player VLC (VlcPlayer.play({ subs })). */
export function subsOpts(prefs, meta, title) {
  if (!meta || meta.type === 'live') return undefined;
  const saved = load()[keyOf(meta)] || {};
  const series = meta.type === 'series';
  const name = meta.name || title || '';
  return {
    key: prefs.osKey || '',
    user: prefs.osUser || '',
    pass: prefs.osPass || '',
    auto: !!prefs.osAuto,
    query: cleanName(name) || name,
    year: series ? '' : yearIn(name),
    season: series ? Number(meta.season) || 0 : 0,
    episode: series ? Number(meta.episode) || 0 : 0,
    tmdbId: meta.tmdbId ? String(meta.tmdbId) : '',
    file: saved.file || '',
    track: saved.track || '',
    delay: Number(saved.delay) || 0,
  };
}

/** Guarda a escolha que voltou do player (res.subs). */
export function saveSubChoice(meta, s) {
  const k = keyOf(meta);
  if (!k || !s) return;
  const all = load();
  all[k] = { file: s.file || '', track: s.track || '', delay: Number(s.delay) || 0, at: Date.now() };
  // Guarda só os 400 mais recentes.
  const keys = Object.keys(all);
  if (keys.length > 400) keys.sort((a, b) => (all[a].at || 0) - (all[b].at || 0)).slice(0, keys.length - 400).forEach((x) => delete all[x]);
  localStorage.setItem(STORE, JSON.stringify(all));
}
