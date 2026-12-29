import { deviceName } from './device.js';
import { useSyncExternalStore } from 'react';
import { VlcPlayer, isNativeIOS } from './player.js';
import { dialog } from '../components/ui.jsx';
import { createAutoDl } from './autodl.js';

/**
 * Downloads para ver offline. Ficam neste iPad (não por pessoa) e aparecem em Minha Lista › Baixados.
 * Cada entrada: { key ('movie:12' | 'ep:345'), kind ('movie'|'ep'), id, ext, name, img, file,
 *   auto (próximo episódio pedido sozinho, lib/autodl.js), status ('waiting'|'queued'|'downloading'|'converting'|'paused'|'done'|'error'), progress, bytes, error, at,
 *   compat (pedido em formato compatível com transmissão), converted, convertError,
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

/** Há download em andamento ou na fila? */
export const downloading = () => Object.values(state).some((d) => d && ['downloading', 'queued', 'converting'].includes(d.status));
export const getDownload = (key) => state[key] || null;

/** Liga os eventos do plugin e confere o que existe de verdade no iPad (chamado uma vez ao abrir). */
export async function initDownloads(api) {
  apiRef = api;
  if (ready || !isNativeIOS()) return;
  ready = true;
  try {
    await VlcPlayer.addListener('download', (ev) => {
      const d = state[ev.key];
      // Aviso atrasado de um download que acabou de voltar para a espera.
      if (!d || d.status === 'waiting') return;
      if (ev.status === 'done') {
        const file = ev.file || d.file;
        patch(ev.key, {
          status: 'done', progress: 1, bytes: ev.bytes || d.bytes || 0, error: '', file,
          ext: (file.split('.').pop() || d.ext).toLowerCase(), converted: !!ev.converted || d.converted, convertError: ev.convertError || '',
        });
      } else if (ev.status === 'converting') patch(ev.key, { status: 'converting', progress: ev.progress || 0, error: '' });
      else if (ev.status === 'error') patch(ev.key, { status: 'error', error: ev.error || 'Falhou' });
      else patch(ev.key, { status: 'downloading', progress: ev.progress || 0, bytes: ev.total || d.bytes || 0 });
      if (ev.status === 'done' || ev.status === 'error') pump();
      autoDl.tick();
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
      } else if (d.status === 'converting' && !active.has(k)) {
        // O app fechou no meio da conversão: o arquivo original continua lá.
        next[k] = { ...d, status: 'done', progress: 1, convertError: 'A conversão foi interrompida (o app fechou).' };
        changed = true;
      } else if ((d.status === 'downloading' || (d.auto && d.status === 'queued')) && !active.has(k)) {
        next[k] = { ...d, status: d.auto ? 'waiting' : 'paused', progress: 0 };
        changed = true;
      }
    }
    if (changed) {
      state = next;
      save();
    }
    pump();
  } catch {}
  // O que ficou esperando rede (ou o app reabrir) começa quando der.
  const kick = () => !document.hidden && autoDl.kick();
  kick();
  setInterval(kick, 60000);
  window.addEventListener('online', kick);
  document.addEventListener('visibilitychange', kick);
}

// ---------- próximo episódio sozinho (lib/autodl.js) ----------

let autoMode = () => 'off';
let autoFree = () => true;
/** mode(): ajuste atual; free(): a conta aguenta mais uma conexão agora? */
export function setAutoDl({ mode, free }) {
  autoMode = mode;
  autoFree = free;
}

export const autoDl = createAutoDl({
  mode: () => autoMode(),
  free: () => autoFree(),
  wifi: async () => !!((await VlcPlayer.network()) || {}).wifi,
  store: {
    all: () => state,
    add: (e) => {
      state = { ...state, [e.key]: newEntry(e, 'waiting') };
      save();
    },
    start: (key) => (patch(key, { status: 'queued', progress: 0, error: '' }), pump()),
    wait: (key) => {
      patch(key, { status: 'waiting', progress: 0 });
      VlcPlayer.cancelDownload({ key }).catch(() => {});
    },
    drop: (key) => removeDownload(key),
  },
});

function newEntry(entry, status) {
  const key = downloadKey(entry.kind, entry.id);
  const ext = (entry.ext || 'mp4').replace(/[^a-z0-9]/gi, '') || 'mp4';
  return { ...entry, compat: !!entry.compat && !castable('x.' + ext), key, ext, file: key.replace(':', '_') + '.' + ext, status, progress: 0, bytes: 0, error: '', at: Date.now() };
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
    VlcPlayer.download({ key: d.key, file: d.file, url, userAgent: 'VLC/3.0.20 LibVLC/3.0.20', compat: !!d.compat }).catch((e) =>
      patch(d.key, { status: 'error', error: (e && e.message) || 'Falhou' }),
    );
  }
}

/** entry: { kind, id, ext, name, img, ...dados da série } */
export function queueDownload(api, entry) {
  apiRef = api;
  const key = downloadKey(entry.kind, entry.id);
  const cur = state[key];
  if (cur && cur.status === 'done' && entry.compat && !castable(cur.file)) return convertDownload(key);
  if (cur && (cur.status === 'done' || cur.status === 'downloading' || cur.status === 'queued' || cur.status === 'converting')) return;
  // Pedido à mão: baixa agora, em qualquer rede.
  state = { ...state, [key]: newEntry({ ...entry, auto: false }, 'queued') };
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

/** O AirPlay e o Google Cast recebem este arquivo/endereço sem conversão? (MKV, AVI etc. não) */
export const castable = (nameOrUrl) => /\.(mp4|m4v|mov|m3u8)$/i.test(String(nameOrUrl || '').split('?')[0]);
export const extLabel = (nameOrUrl) => (String(nameOrUrl || '').split('?')[0].split('.').pop() || '').toUpperCase();

/** Converte um download já feito para MP4 (compatível com transmissão). */
export async function convertDownload(key) {
  const d = state[key];
  if (!d || d.status !== 'done' || castable(d.file)) return;
  patch(key, { status: 'converting', progress: 0, compat: true, convertError: '' });
  try {
    await VlcPlayer.convertDownload({ key, file: d.file });
  } catch (e) {
    patch(key, { status: 'done', convertError: (e && e.message) || 'Falhou' });
  }
}

/**
 * Botão Download: se o formato original não vai por transmissão (MKV/AVI…), pergunta se baixa no original
 * ou em formato compatível (MP4, convertido no iPad depois de baixar). entries: uma ou várias (temporada).
 * Resolve true se começou.
 */
export async function askDownload(api, entries) {
  const list = Array.isArray(entries) ? entries : [entries];
  const odd = list.filter((e) => !castable('x.' + (e.ext || 'mp4')));
  let compat = false;
  if (odd.length) {
    const ext = (odd[0].ext || '').toUpperCase();
    const pick = await dialog.choose('Em qual formato baixar?', {
      sub: `${list.length > 1 ? 'Estes episódios estão' : 'Este título está'} em ${ext}, que toca no ${deviceName} mas não vai por AirPlay nem Google Cast.`,
      options: [
        { label: `Formato original (${ext})`, value: 'orig' },
        { label: 'Compatível com transmissão (MP4)', value: 'compat' },
      ],
    });
    if (!pick) return false;
    compat = pick === 'compat';
  }
  list.forEach((e) => queueDownload(api, { ...e, compat }));
  return true;
}
