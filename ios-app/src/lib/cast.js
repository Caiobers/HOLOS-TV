import { useSyncExternalStore } from 'react';
import { isTouch } from './device.js';
import { VlcPlayer, isNativeAndroid, isNativeIOS } from './player.js';
import { castable, downloadKey, getDownload, localUrl } from './downloads.js';
import { peekInfo, storedInfo } from './infocache.js';
import { castPerson } from './lansync.js';
import { castLook, followTv, nowKey, onNow, tvLook } from './castlook.js';

/**
 * Transmitir para a TV: app Holos TV da TV (ele toca com a conta dele) ou Google Cast (a TV busca o vídeo
 * pelo proxy do app na rede local). Estado único para o card de controle e a barrinha do rodapé.
 */
let state = { active: false, picker: null, devices: [], now: {}, full: false, target: null };
const subs = new Set();
const set = (p) => {
  state = { ...state, ...p };
  subs.forEach((f) => f());
};
export const useCast = () =>
  useSyncExternalStore(
    (f) => (subs.add(f), () => subs.delete(f)),
    () => state,
  );
export const castNow = () => state;

/** Título que a TV está passando por este controle: {key, paused, tv}. Só avisa quando muda, não a cada segundo. */
export function useNowOnTv() {
  const v = useSyncExternalStore(
    (f) => (subs.add(f), () => subs.delete(f)),
    () => (state.active && nowKey(state.session) ? [nowKey(state.session), (state.status || {}).state === 'paused' ? 'p' : '', (state.session.device || {}).name || 'TV'].join('|') : ''),
  );
  const [key, paused, ...tv] = v.split('|');
  return { key, paused: paused === 'p', tv: tv.join('|') };
}
/** Selo do cartão que está na TV agora, ou ''. */
export const nowBadge = (now, x) => (!now.key || now.key !== x.key ? '' : now.paused ? 'Pausado na TV' : 'Assistindo agora');

/** Este aparelho transmite: iPhone, iPad e celular ou tablet Android (a TV recebe). */
export const canCast = () => isNativeIOS() || (isNativeAndroid() && isTouch);

let wired = false;
let onProgress = null;
let personNow = () => null;
let lastSave = 0;

/**
 * Liga os eventos (uma vez). saveProgress(meta, {position, duration}, pessoa) guarda o Continuar Assistindo de quem mandou
 * o título; person() diz quem está na tela.
 */
export async function initCast(saveProgress, person = () => null) {
  onProgress = saveProgress;
  personNow = person;
  if (wired || !canCast()) return;
  wired = true;
  try {
    await VlcPlayer.addListener('castDevices', (d) => set({ devices: (d && d.devices) || [] }));
    await VlcPlayer.addListener('castState', (st) => {
      const s = state.session;
      if (!s) return;
      const f = followTv(s, st);
      if (f === 'old') return; // resposta sobre o que a TV tocava antes deste título
      if (f) set({ session: f.moved ? movedTo(f, st) : f });
      if (st.active === false) {
        save(true, st);
        set({ active: false, session: null, full: false, status: null });
        return;
      }
      set({ active: true, status: { ...state.status, ...st } });
      save(false, st);
    });
  } catch {}
}

function save(force, st) {
  const s = state.session;
  // "moved": a TV passou para outro episódio ou título; o ponto dele não é o deste (a TV guarda o dela).
  if (!s || !s.meta || s.live || s.moved || s.joined || !onProgress) return;
  const now = Date.now();
  if (!force && now - lastSave < 10000) return;
  lastSave = now;
  const position = st.position != null ? st.position : state.status && state.status.position;
  const duration = st.duration || (state.status && state.status.duration) || 0;
  if (position > 5) onProgress(s.meta, { position, duration, ended: !!st.ended }, s.who);
}

/** Abre o card "Transmitir para". req: { sources, title, startAt, live, meta, local } (local = tocar no iPad). */
export async function openCastPicker(req) {
  set({ picker: req });
  try {
    const r = await VlcPlayer.castBrowse();
    if (r && r.devices) set({ devices: r.devices });
  } catch {}
}

/** Botão do topo: escolhe a TV; o próximo título tocado vai direto para ela (com o controle remoto). */
export const openCastHub = () => openCastPicker({ hub: true });
export function armCast(device) {
  set({ target: device, picker: null });
  VlcPlayer.castStopBrowse().catch(() => {});
}
export const disarmCast = () => set({ target: null });

export function closeCastPicker() {
  set({ picker: null });
  VlcPlayer.castStopBrowse().catch(() => {});
}

const typeOf = (url, live) => {
  const p = (url || '').split('?')[0].toLowerCase();
  if (live || p.endsWith('.m3u8')) return 'application/x-mpegURL';
  if (p.endsWith('.mkv')) return 'video/x-matroska';
  if (p.endsWith('.avi')) return 'video/x-msvideo';
  if (p.endsWith('.ts')) return 'video/mp2t';
  if (p.endsWith('.webm')) return 'video/webm';
  return 'video/mp4';
};

/** Corpo do /play para o app Holos TV da TV. */
function holosBody(req) {
  const m = req.meta || {};
  const base = { title: req.title, startAt: Math.floor(req.startAt || 0), img: m.img || '' };
  if (req.live || m.type === 'live') return { ...base, kind: 'live', id: String(m.id) };
  if (m.type === 'series')
    return {
      ...base,
      kind: 'episode',
      id: String(m.epId),
      ext: m.ext || 'mp4',
      seriesId: String(m.id),
      seriesName: m.name || '',
      season: m.season || 0,
      episode: m.episode || 0,
      epTitle: m.epTitle || '',
    };
  return { ...base, kind: 'movie', id: String(m.id), ext: m.ext || 'mp4' };
}

const dlKey = (m) => (!m ? null : m.type === 'movie' ? downloadKey('movie', m.id) : m.type === 'series' && m.epId ? downloadKey('ep', m.epId) : null);

// Vídeo que o Google Cast não recebe (MKV/AVI): o App mostra "Baixar título" / "Continuar no iPad".
let compatOffer = null;
export const setCompatOffer = (fn) => (compatOffer = fn);

/** Começa a transmitir req para o aparelho device ({id, name, kind}). */
export async function castTo(device, req, api) {
  const who = personNow();
  let url = req.sources[0];
  let src = url;
  if (device.kind === 'cast' && !req.live && !castable(src)) {
    // Já baixado em MP4 (convertido): a TV busca o arquivo do iPad.
    const k = dlKey(req.meta);
    const d = k && getDownload(k);
    const local = d && d.status === 'done' && castable(d.file) ? await localUrl(k) : null;
    if (local) {
      url = src = local;
    } else {
      closeCastPicker();
      if (compatOffer) compatOffer(req, device);
      const e = new Error('Vídeo incompatível com transmissão');
      e.handled = true;
      throw e;
    }
  }
  if (device.kind === 'cast') {
    if (req.live) {
      // Ao vivo: HLS direto do provedor (o receptor do Google Cast toca m3u8, não .ts solto).
      url = api && req.meta && req.meta.id ? api.liveUrl(req.meta.id, 'm3u8') : url;
    } else {
      // Filmes/episódios: a TV busca pelo proxy do app (endereço do iPad na rede); servidores bloqueados no DNS
      // continuam funcionando e o usuário/senha não vão para a TV.
      try {
        const r = await VlcPlayer.proxy({ url, userAgent: 'VLC/3.0.20 LibVLC/3.0.20', lan: true });
        if (r && r.url) url = r.url;
      } catch {}
    }
  }
  const res = await VlcPlayer.castPlay({
    device: device.id,
    url,
    contentType: typeOf(src, req.live),
    title: req.title,
    image: req.poster || (req.meta && req.meta.img) || '',
    startAt: req.live ? 0 : req.startAt || 0,
    live: !!req.live,
    holos: { ...holosBody(req), ...castPerson(who) },
  });
  lastSave = Date.now();
  const m = req.meta || {};
  const type = m.type === 'series' ? 'series' : 'movie';
  const look = castLook(req, peekInfo(type, m.id));
  const session = { device, ...look, meta: req.meta, who: who ? who.id : '', live: !!req.live, at: Date.now() };
  // Ficha ainda não carregada nesta abertura do app: a guardada no aparelho completa a imagem, o ano e o gênero.
  if (!req.live && m.id && !peekInfo(type, m.id))
    storedInfo(type, m.id).then((i) => {
      if (i && state.session && state.session.meta === req.meta && !state.session.moved) set({ session: { ...state.session, ...castLook(req, i) } });
    });
  set({
    picker: null,
    active: true,
    full: true,
    session,
    status: { ...res, position: req.startAt || 0 },
  });
  VlcPlayer.castStopBrowse().catch(() => {});
}

// O App diz qual item do catálogo é o título que a TV está passando.
let finder = null;
export const setCastFinder = (fn) => (finder = fn);
const infoType = (st) => (st.kind === 'episode' ? 'series' : 'movie');
const lookOf = (st, info) => {
  const it = finder ? finder(st) : null;
  return tvLook(st, it, info || (it && st.kind !== 'live' ? peekInfo(infoType(st), it.id) : null));
};

const movedTo = (f, st) => {
  const { meta, ...look } = lookOf(st);
  return { ...f, ...look, nowMeta: meta };
};

/** Pergunta às TVs com Holos TV o que está passando nelas. Devolve a função que para. */
export function watchNow() {
  let alive = true;
  let timer = 0;
  const round = async () => {
    await Promise.all(
      state.devices
        .filter((d) => d.kind === 'holos')
        .map(async (d) => {
          let st = null;
          try {
            st = await VlcPlayer.syncRequest({ device: d.id, path: '/state', method: 'GET', timeout: 4 });
          } catch {}
          if (alive) set({ now: { ...state.now, [d.id]: onNow(st) ? st : null } });
        }),
    );
    if (alive) timer = setTimeout(round, 3000);
  };
  round();
  return () => {
    alive = false;
    clearTimeout(timer);
  };
}

/** Assume o controle do que a TV já está passando, no ponto em que está. */
export async function joinCast(device) {
  const before = state.now[device.id];
  const res = await VlcPlayer.castJoin({ device: device.id, image: before ? lookOf(before).poster : '' });
  // A pessoa que está vendo na TV já tem o ponto guardado lá: este aparelho não grava no histórico dele (joined).
  set({ picker: null, target: device, active: true, full: true, session: { device, ...lookOf(res), joined: true, seen: true, at: Date.now() }, status: res });
  VlcPlayer.castStopBrowse().catch(() => {});
  const it = finder && res.kind !== 'live' && finder(res);
  if (it && !peekInfo(infoType(res), it.id))
    storedInfo(infoType(res), it.id).then((i) => {
      const s = state.session;
      if (i && s && s.joined && !s.moved && s.device.id === device.id) set({ session: { ...s, ...lookOf(res, i) } });
    });
}

/** Larga o controle; a TV continua passando. */
export async function leaveCast() {
  save(true, {});
  set({ active: false, session: null, full: false, status: null, target: null });
  try {
    await VlcPlayer.castLeave();
  } catch {}
}

export const castControl = (action, value) => {
  if (action === 'seek' || action === 'volume') set({ status: { ...state.status, [action === 'seek' ? 'position' : 'volume']: value } });
  if (action === 'pause' || action === 'play') set({ status: { ...state.status, state: action === 'pause' ? 'paused' : 'playing' } });
  return VlcPlayer.castControl({ action, value }).catch(() => {});
};

export async function castStop() {
  save(true, {});
  try {
    await VlcPlayer.castEnd();
  } catch {}
  // "Parar na TV" também desconecta o botão do topo: os próximos títulos voltam a tocar no iPad.
  set({ active: false, session: null, full: false, status: null, target: null });
}

export const showCastControl = (full) => set({ full });
