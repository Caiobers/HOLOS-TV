import { useSyncExternalStore } from 'react';
import { VlcPlayer, isNativeIOS } from './player.js';

/**
 * Downloads para ver offline. Ficam neste iPad (não por pessoa) e aparecem em Minha Lista › Baixados.
 * Cada entrada: { key ('movie:12' | 'ep:345'), kind ('movie'|'ep'), id, ext, name, img, file,
 *   status ('queued'|'downloading'|'paused'|'done'|'error'), progress, bytes, error, at,
 *   série: seriesId, seriesName, seriesImg, season, episode, epTitle, epImg }
 * O arquivo é baixado pelo plugin nativo (pelo proxy do app) e apagado sozinho quando é assistido até o fim.
 */
const STORE = 'holos.downloads';
const MAX_PARALLEL = 2;

let state = load();
const subs = new Set();
let ready = false;
let apiRef = null;

function load() {
  try {
    return JSON.parse(localStorage.getItem(STORE) || '{}');
  } catch {
    return {};
  }
}

function save() {
  localStorage.setItem(STORE, JSON.stringify(state));
  subs.forEach((f) => f());
}

function patch(key, p) {
  if (!state[key] && !p.key) return;
  state = { ...state, [key]: { ...state[key], ...p } };
  save();
}

export const downloadKey = (kind, id) => (kind === 'movie' ? 'movie:' + id : 'ep:' + id);

export function useDownloads() {
  return useSyncExternalStore(
    (f) => (subs.add(f), () => subs.delete(f)),
    () => state,
  );
}

export const getDownload = (key) => state[key] || null;

/** Liga os eventos do plugin e confere o que existe de verdade no iPad (chamado uma vez ao abrir). */
export async function initDownloads(api) {
  apiRef = api;
  if (ready || !isNativeIOS()) return;
  ready = true;
  try {
    await VlcPlayer.addListener('download', (ev) => {
      const d = state[ev.key];
      if (!d) return;
      if (ev.status === 'done') patch(ev.key, { status: 'done', progress: 1, bytes: ev.bytes || 0, error: '' });
      else if (ev.status === 'error') patch(ev.key, { status: 'error', error: ev.error || 'Falhou' });
      else patch(ev.key, { status: 'downloading', progress: ev.progress || 0, bytes: ev.total || d.bytes || 0 });
      if (ev.status === 'done' || ev.status === 'error') pump();
    });
    const r = await VlcPlayer.listDownloads();
    const files = new Map(((r && r.files) || []).map((f) => [f.file, f.bytes]));
    const active = new Set((r && r.active) || []);
    let changed = false;
    const next = { ...state };
    for (const [k, d] of Object.entries(next)) {
      if (d.status === 'done' && !files.has(d.file)) {
        delete next[k];
        changed = true;
      } else if (d.status === 'downloading' && !active.has(k)) {
        next[k] = { ...d, status: 'paused', progress: 0 };
        changed = true;
      }
    }
    if (changed) {
      state = next;
      save();
    }
    pump();
  } catch {}
}

/** Começa os que estão na fila, até 2 ao mesmo tempo. */
function pump() {
  if (!apiRef) return;
  const list = Object.values(state);
  let running = list.filter((d) => d.status === 'downloading').length;
  for (const d of list.filter((x) => x.status === 'queued').sort((a, b) => a.at - b.at)) {
    if (running >= MAX_PARALLEL) break;
    running++;
    const url = d.kind === 'movie' ? apiRef.movieUrl(d.id, d.ext) : apiRef.episodeUrl(d.id, d.ext);
    patch(d.key, { status: 'downloading', progress: 0, error: '' });
    VlcPlayer.download({ key: d.key, file: d.file, url, userAgent: 'VLC/3.0.20 LibVLC/3.0.20' }).catch((e) =>
      patch(d.key, { status: 'error', error: (e && e.message) || 'Falhou' }),
    );
  }
}

/** entry: { kind, id, ext, name, img, ...dados da série } */
export function queueDownload(api, entry) {
  apiRef = api;
  const key = downloadKey(entry.kind, entry.id);
  const cur = state[key];
  if (cur && (cur.status === 'done' || cur.status === 'downloading' || cur.status === 'queued')) return;
  const ext = (entry.ext || 'mp4').replace(/[^a-z0-9]/gi, '') || 'mp4';
  state = {
    ...state,
    [key]: { ...entry, key, ext, file: key.replace(':', '_') + '.' + ext, status: 'queued', progress: 0, bytes: 0, error: '', at: Date.now() },
  };
  save();
  pump();
}

export async function removeDownload(key) {
  const d = state[key];
  if (!d) return;
  try {
    await VlcPlayer.cancelDownload({ key });
    if (d.file) await VlcPlayer.removeDownload({ file: d.file });
  } catch {}
  const next = { ...state };
  delete next[key];
  state = next;
  save();
  pump();
}

/** Endereço file:// do arquivo baixado, ou null. */
export async function localUrl(key) {
  const d = state[key];
  if (!d || d.status !== 'done' || !isNativeIOS()) return null;
  try {
    const r = await VlcPlayer.fileUrl({ file: d.file });
    return r && r.exists ? r.url : null;
  } catch {
    return null;
  }
}

export const fmtBytes = (b) => (b >= 1e9 ? (b / 1e9).toFixed(1).replace('.', ',') + ' GB' : b >= 1e6 ? Math.round(b / 1e6) + ' MB' : '');
