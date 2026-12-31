import { useSyncExternalStore } from 'react';
import { deviceName } from './device.js';
import { VlcPlayer, isNativeIOS } from './player.js';

/**
 * Sincroniza com o Holos TV da TV pela rede de casa: Minha Lista, Já assistidos, histórico/retomada,
 * joinhas e canais favoritos de cada pessoa. Sem nuvem. Só com TV pareada por PIN e com a mesma conta
 * (a chave da dupla sai do usuário+senha, que nunca trafegam). Protocolo e regra de merge iguais ao
 * util/LanSync.java da TV; descrição em /mnt/project-files/dev/holos-sync-protocolo.md.
 *
 * Entre iPhone e iPad vale o mesmo protocolo, sem a TV: cada aparelho pede (syncNow) e também atende
 * (answer, com o servidor de HolosSync.swift). Os dois ficam em state.tvs, com kind 'ios'.
 */

// ---------- SHA-256 / HMAC (puro JS: não depende do crypto.subtle do WebView) ----------

const K256 = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01,
  0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc,
  0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147,
  0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08,
  0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
  0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

function sha256Bytes(bytes) {
  const len = bytes.length;
  const total = ((len + 9 + 63) >> 6) << 6;
  const m = new Uint8Array(total);
  m.set(bytes);
  m[len] = 0x80;
  const bits = len * 8;
  const dv = new DataView(m.buffer);
  dv.setUint32(total - 8, Math.floor(bits / 0x100000000));
  dv.setUint32(total - 4, bits >>> 0);
  const h = new Uint32Array([0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]);
  const w = new Uint32Array(64);
  const rot = (x, n) => (x >>> n) | (x << (32 - n));
  for (let off = 0; off < total; off += 64) {
    for (let i = 0; i < 16; i++) w[i] = dv.getUint32(off + i * 4);
    for (let i = 16; i < 64; i++) {
      const s0 = rot(w[i - 15], 7) ^ rot(w[i - 15], 18) ^ (w[i - 15] >>> 3);
      const s1 = rot(w[i - 2], 17) ^ rot(w[i - 2], 19) ^ (w[i - 2] >>> 10);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
    }
    let [a, b, c, d, e, f, g, hh] = h;
    for (let i = 0; i < 64; i++) {
      const t1 = (hh + (rot(e, 6) ^ rot(e, 11) ^ rot(e, 25)) + ((e & f) ^ (~e & g)) + K256[i] + w[i]) >>> 0;
      const t2 = ((rot(a, 2) ^ rot(a, 13) ^ rot(a, 22)) + ((a & b) ^ (a & c) ^ (b & c))) >>> 0;
      hh = g;
      g = f;
      f = e;
      e = (d + t1) >>> 0;
      d = c;
      c = b;
      b = a;
      a = (t1 + t2) >>> 0;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
  }
  const out = new Uint8Array(32);
  const ov = new DataView(out.buffer);
  for (let i = 0; i < 8; i++) ov.setUint32(i * 4, h[i]);
  return out;
}

const utf8 = (s) => new TextEncoder().encode(s);
const hex = (b) => Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
export const sha256 = (s) => hex(sha256Bytes(utf8(s)));

/** HMAC-SHA256 em hex; a chave é o texto (UTF-8), igual à TV. */
export function hmac(key, msg) {
  let k = utf8(key);
  if (k.length > 64) k = sha256Bytes(k);
  const ipad = new Uint8Array(64 + 0);
  const opad = new Uint8Array(64);
  for (let i = 0; i < 64; i++) {
    ipad[i] = (k[i] || 0) ^ 0x36;
    opad[i] = (k[i] || 0) ^ 0x5c;
  }
  const m = utf8(msg);
  const inner = new Uint8Array(64 + m.length);
  inner.set(ipad);
  inner.set(m, 64);
  const ih = sha256Bytes(inner);
  const outer = new Uint8Array(96);
  outer.set(opad);
  outer.set(ih, 64);
  return hex(sha256Bytes(outer));
}

/** Conta Xtream em hash (usuário + senha). Nunca sai do aparelho: só serve de chave. */
export const acctHash = (acc) => sha256('holos-sync|' + String(acc.user || '').trim().toLowerCase() + '|' + String(acc.pass || '').trim());

// ---------- documento de cada pessoa e merge (igual ao LanSync.java) ----------

const CATS = ['list', 'favs', 'hist', 'seen', 'rate', 'art'];
const KEEP_DEL = 90 * 864e5;
const T = (x) => Math.max(1, Math.round(Number(x) || 0));
const when = (v) => (v == null ? 0 : Array.isArray(v) ? v[1] || 0 : typeof v === 'object' ? v.t || 0 : Number(v) || 0);
const isVod = (k) => k.startsWith('movie:') || k.startsWith('series:');
const META = ['name', 'img', 'ext', 'series', 's', 'e', 'epTitle'];

/** Junta dois documentos: em cada chave vale o evento mais recente (item mais novo ou remoção mais nova). */
export function merge(a, b) {
  a = a || {};
  b = b || {};
  const old = Date.now() - KEEP_DEL;
  const del = {};
  for (const src of [a.del || {}, b.del || {}])
    for (const [k, t] of Object.entries(src)) if (t > old && t > (del[k] || 0)) del[k] = t;
  const out = {};
  for (const cat of CATS) {
    const x = a[cat] || {};
    const y = b[cat] || {};
    const o = {};
    for (const k of new Set([...Object.keys(x), ...Object.keys(y)])) {
      const vx = x[k];
      const vy = y[k];
      const tx = when(vx);
      const ty = when(vy);
      let best = ty > tx ? vy : vx;
      const other = best === vx ? vy : vx;
      if (best == null || Math.max(tx, ty) <= (del[cat + '|' + k] || 0)) continue;
      if (best && other && typeof best === 'object' && !Array.isArray(best) && typeof other === 'object') {
        best = { ...best };
        for (const [f, v] of Object.entries(other)) if (!(f in best)) best[f] = v;
      }
      o[k] = best;
    }
    out[cat] = o;
  }
  out.del = {};
  for (const [k, t] of Object.entries(del)) {
    const bar = k.indexOf('|');
    if (bar < 0) continue;
    if (out[k.slice(0, bar)] && k.slice(bar + 1) in out[k.slice(0, bar)]) continue;
    out.del[k] = t;
  }
  return out;
}

/**
 * Foto de perfil: vale a trocada (ou removida) por último. Foto de antes da sincronização não tem data e conta como 2;
 * a que vem embutida no app da TV conta como 1, então a escolhida à mão ganha dela. Empate com fotos diferentes: fica a
 * mesma nos dois lados (a maior na ordem do texto). Igual ao LanSync.java.
 */
const okPhoto = (d) => typeof d === 'string' && (d === '' || (/^data:image\/(jpeg|png|webp);base64,/.test(d) && d.length < 400000));
export const photoDoc = (p) => ({ at: p.photoAt || (p.photo ? 2 : 0), data: p.photo || '' });
export function newerPhoto(mine, theirs) {
  if (!theirs || !okPhoto(theirs.data) || !(theirs.at > 0) || theirs.data === mine.data) return false;
  return theirs.at > mine.at || (theirs.at === mine.at && theirs.data > mine.data);
}
/** Guarda a foto que chegou, se for a mais nova. Relógio adiantado no outro lado não pode travar a foto no futuro. */
function takePhoto(host, id, theirs) {
  const me = host.people.find((x) => x.id === id);
  if (!host.setPhoto || !me || !newerPhoto(photoDoc(me), theirs)) return false;
  host.setPhoto(id, theirs.data, Math.min(theirs.at, Date.now()));
  return true;
}

const isUrl = (u) => typeof u === 'string' && /^https?:\/\//.test(u) && u.length < 2000;
const okArt = (a) => !!a && a.manual === true && isUrl(a.img);

/** Dados da pessoa no iPad → documento de sincronização. */
export function toDoc(p) {
  const list = {};
  const favs = {};
  const hist = {};
  const seen = {};
  const rate = {};
  const del = { ...(p.del || {}) };
  const listAt = p.listAt || {};
  for (const k of p.myList || []) if (isVod(k)) list[k] = T(listAt[k]);
  const favAt = p.favAt || {};
  for (const id of p.favs || []) favs['live:' + id] = T(favAt[id]);
  const rateAt = p.rateAt || {};
  for (const [k, v] of Object.entries(p.ratings || {})) if (v) rate[k] = [v, T(rateAt[k])];
  const h = p.history || {};
  for (const [k, e] of Object.entries(h)) {
    if (!e) continue;
    if (k.startsWith('live:')) hist[k] = { t: T(e.at), name: e.name || '', img: e.img || '' };
    else if (k.startsWith('movie:')) {
      if (e.pos > 0 || e.dur > 0) hist[k] = { t: T(e.at), pos: e.pos || 0, dur: e.dur || 0, name: e.name || '', img: e.img || '', ext: e.ext || '' };
    } else if (k.startsWith('ep:')) {
      if (e.pos > 0 || e.dur > 0) {
        const x = { t: T(e.at), pos: e.pos || 0, dur: e.dur || 0 };
        for (const f of META) if (e[f] != null && e[f] !== '') x[f] = e[f];
        hist[k] = x;
      }
    }
    if ((k.startsWith('movie:') || k.startsWith('ep:')) && e.done === true) seen[k] = T(e.doneAt);
  }
  // O "Continuar" de cada série (series:ID) guarda o episódio atual: completa o histórico desse episódio.
  for (const [k, e] of Object.entries(h)) {
    if (!k.startsWith('series:') || !e || !e.epId) continue;
    const ek = 'ep:' + e.epId;
    const meta = { series: String(e.id || k.slice(7)), name: e.name, img: e.img, s: e.season, e: e.episode, epTitle: e.epTitle, ext: e.ext };
    if (!hist[ek] && (e.pos > 0 || e.dur > 0)) hist[ek] = { t: T(e.at), pos: e.pos || 0, dur: e.dur || 0 };
    if (hist[ek]) for (const [f, v] of Object.entries(meta)) if (v != null && v !== '' && hist[ek][f] == null) hist[ek][f] = v;
    if (e.done === true && !seen[ek]) seen[ek] = T(e.doneAt);
  }
  // Capas escolhidas em "Trocar capa" (as buscadas sozinhas não vão). wide vai sempre, mesmo vazio: senão a junção
  // completaria a capa nova com o fundo da antiga.
  const art = {};
  for (const [k, a] of Object.entries(p.art || {})) if (isVod(k) && okArt(a)) art[k] = { t: T(a.at), img: a.img, wide: a.wide || '' };
  const old = Date.now() - KEEP_DEL;
  for (const [k, t] of Object.entries(del)) if (t < old) delete del[k];
  return { list, favs, hist, seen, rate, art, del };
}

/** Aplica um documento já juntado nos dados da pessoa (devolve uma cópia nova). */
export function applyDoc(p, doc) {
  const d = structuredClone(p);
  d.history = d.history || {};
  // Minha Lista: entram os novos (mais recentes primeiro), saem os removidos; o resto mantém a ordem.
  const want = doc.list || {};
  const kept = (d.myList || []).filter((k) => !isVod(k) || want[k]);
  const added = Object.keys(want)
    .filter((k) => !kept.includes(k))
    .sort((x, y) => want[y] - want[x]);
  d.myList = [...added, ...kept];
  d.listAt = {};
  for (const [k, t] of Object.entries(want)) d.listAt[k] = t;
  // Canais favoritos
  const wf = doc.favs || {};
  const keptF = (d.favs || []).filter((id) => wf['live:' + id]);
  const addedF = Object.keys(wf)
    .map((k) => k.slice(5))
    .filter((id) => !keptF.includes(id))
    .sort((x, y) => wf['live:' + y] - wf['live:' + x]);
  d.favs = [...addedF, ...keptF];
  d.favAt = {};
  for (const [k, t] of Object.entries(wf)) d.favAt[k.slice(5)] = t;
  // Joinhas
  d.ratings = {};
  d.rateAt = {};
  for (const [k, [v, t]] of Object.entries(doc.rate || {})) {
    d.ratings[k] = v;
    d.rateAt[k] = t;
  }
  // Capas escolhidas à mão: vale a troca mais nova; "Capa original" em um aparelho desfaz nos outros.
  const da = doc.del || {};
  d.art = { ...d.art };
  for (const [k, a] of Object.entries(d.art)) if (a && a.manual && (da['art|' + k] || 0) >= (a.at || 1)) delete d.art[k];
  for (const [k, x] of Object.entries(doc.art || {})) {
    const cur = d.art[k];
    if (!isVod(k) || !x || !isUrl(x.img) || (cur && cur.manual && (cur.at || 0) >= x.t)) continue;
    d.art[k] = { img: x.img, wide: isUrl(x.wide) ? x.wide : '', at: x.t, manual: true };
  }
  // Histórico: o que foi tirado (remoção mais nova que o item) sai daqui também.
  const dl = doc.del || {};
  for (const [k, e] of Object.entries(d.history)) {
    if (!e) continue;
    if (k.startsWith('series:')) {
      if (e.epId && (dl['hist|ep:' + e.epId] || 0) >= (e.at || 0)) delete d.history[k];
    } else if ((dl['hist|' + k] || 0) >= (e.at || 0) && (dl['hist|' + k] || 0) > 0) delete d.history[k];
  }
  for (const [k, x] of Object.entries(doc.hist || {})) {
    const cur = d.history[k];
    const id = k.slice(k.indexOf(':') + 1);
    if (cur && (cur.at || 0) >= x.t) {
      for (const f of META) if (cur[f] == null && x[f] != null) cur[f] = x[f];
      continue;
    }
    if (k.startsWith('live:')) {
      d.history[k] = { ...(cur || {}), key: k, type: 'live', id, name: (cur && cur.name) || x.name || '', img: (cur && cur.img) || x.img || '', at: x.t };
    } else if (k.startsWith('movie:')) {
      d.history[k] = {
        ...(cur || {}),
        key: k,
        type: 'movie',
        id,
        name: x.name || (cur && cur.name) || '',
        img: (cur && cur.img) || x.img || '',
        wide: (cur && cur.wide) || '',
        ext: x.ext || (cur && cur.ext) || 'mp4',
        pos: x.pos || 0,
        dur: x.dur || 0,
        at: x.t,
      };
    } else if (k.startsWith('ep:')) {
      const e = { ...(cur || {}), pos: x.pos || 0, dur: x.dur || 0, at: x.t };
      for (const f of META) if (x[f] != null) e[f] = x[f];
      d.history[k] = e;
      // A série passa a continuar deste episódio, se ele é o mais recente.
      if (x.series) {
        const sk = 'series:' + x.series;
        const sc = d.history[sk];
        if (!sc || (sc.at || 0) < x.t) {
          const s = Number(x.s) || 0;
          const n = Number(x.e) || 0;
          d.history[sk] = {
            ...(sc || {}),
            key: sk,
            type: 'series',
            id: String(x.series),
            name: x.name || (sc && sc.name) || '',
            img: (sc && sc.img) || x.img || '',
            wide: (sc && sc.wide) || '',
            epId: id,
            epLabel: `T${s}E${n}`,
            epTitle: x.epTitle || '',
            ext: x.ext || 'mp4',
            season: s,
            episode: n,
            pos: x.pos || 0,
            dur: x.dur || 0,
            at: x.t,
            done: e.done,
          };
          if (e.done == null) delete d.history[sk].done;
        }
      }
    }
  }
  // Assistidos
  for (const [k, t] of Object.entries(doc.seen || {})) {
    let e = d.history[k];
    if (!e && k.startsWith('ep:')) e = d.history[k] = { pos: 0, dur: 0, at: t };
    if (!e) continue;
    if (e.done !== true) {
      e.done = true;
      e.doneAt = t;
    }
  }
  for (const [k, t] of Object.entries(dl)) {
    if (!k.startsWith('seen|')) continue;
    const e = d.history[k.slice(5)];
    if (e && e.done === true && (e.doneAt || 0) <= t) {
      e.done = false;
      e.doneAt = t;
    }
  }
  for (const [k, e] of Object.entries(d.history)) {
    if (!k.startsWith('series:') || !e || !e.epId) continue;
    const ep = d.history['ep:' + e.epId];
    if (ep && ep.done != null) e.done = ep.done;
  }
  d.del = { ...dl };
  return d;
}

/** Anota uma remoção (para a TV também tirar). what: list, favs, hist, seen, rate. */
export function markDel(d, what, key, t = Date.now()) {
  d.del = { ...(d.del || {}), [what + '|' + key]: t };
  return d;
}

// ---------- estado (TVs, iPhones e iPads pareados) ----------

const SK = 'holos.sync';
function load() {
  try {
    const v = JSON.parse(localStorage.getItem(SK) || 'null');
    if (v && v.device) return { auto: true, tvs: {}, ...v };
  } catch {}
  const id = Array.from(crypto.getRandomValues ? crypto.getRandomValues(new Uint8Array(8)) : [Date.now() & 255], (x) => x.toString(16).padStart(2, '0')).join('');
  const v = { device: 'ios-' + id + Date.now().toString(36), auto: true, tvs: {} };
  localStorage.setItem(SK, JSON.stringify(v));
  return v;
}
let state = { ...load(), busy: false, msg: '', ok: false };
const subs = new Set();
function set(p, persist = true) {
  state = { ...state, ...p };
  if (persist) {
    const { busy, msg, ok, ...keep } = state;
    localStorage.setItem(SK, JSON.stringify(keep));
  }
  subs.forEach((f) => f());
  if (p.tvs) refreshServer();
}
export const useLanSync = () =>
  useSyncExternalStore(
    (f) => (subs.add(f), () => subs.delete(f)),
    () => state,
  );
export const lanState = () => state;
/** Hora da última sincronização que deu certo, com qualquer aparelho pareado (0 = nunca). */
export const lastSync = (tvs) => Math.max(0, ...Object.values(tvs || {}).map((t) => t.last || 0));
export const setAuto = (on) => set({ auto: !!on });
export function forgetTv(tvId) {
  const tvs = { ...state.tvs };
  delete tvs[tvId];
  set({ tvs });
}
/** Par de uma pessoa do iPad na TV: '' = não sincroniza; undefined = automático (pelo nome). */
export function setPersonMap(tvId, personId, tvUser) {
  const tv = state.tvs[tvId];
  if (!tv) return;
  const map = { ...(tv.map || {}) };
  if (tvUser === undefined) delete map[personId];
  else map[personId] = tvUser;
  set({ tvs: { ...state.tvs, [tvId]: { ...tv, map } } });
}

const norm = (s) =>
  String(s || '')
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .trim()
    .toLowerCase();

/** Pessoa da TV que corresponde a esta pessoa do iPad (null = nenhuma). */
export function tvUserFor(tv, person) {
  const map = tv.map || {};
  if (person.id in map) return map[person.id] || null;
  const m = (tv.people || []).find((x) => norm(x.name) === norm(person.name));
  return m ? m.id : null;
}

/**
 * De quem é o título mandado para a TV: ela guarda o ponto no histórico dessa pessoa, e não no de quem está ativo lá.
 * users: par em cada TV pareada ('' = nenhum); em TV não pareada vale o nome.
 */
export function castPerson(p) {
  if (!p) return {};
  const users = {};
  for (const [tvId, tv] of Object.entries(state.tvs)) if (!isPeer(tv)) users[tvId] = tvUserFor(tv, p) || '';
  return { person: { name: p.name, users } };
}

/** Outro iPhone ou iPad (e não uma TV). */
export const isPeer = (tv) => !!tv && tv.kind === 'ios';
/** As mensagens da rede dizem sempre "TV": com outro iPhone/iPad, mostra o nome dele. */
const about = (tv, m) =>
  !isPeer(tv)
    ? String(m)
    : String(m)
        .replace(/\bA TV\b/g, 'O ' + tv.name)
        .replace(/\ba TV\b/g, 'o ' + tv.name)
        .replace(/\b([dn])a TV\b/g, '$1o ' + tv.name);
/** As mensagens que vêm da TV dizem sempre "iPad": mostra o nome deste aparelho. */
const tvError = (r, tv) =>
  isPeer(tv) ? about(tv, (r && r.error) || 'A TV não respondeu') : String((r && r.error) || 'A TV não respondeu').replace(/\biPad\b/g, deviceName);
/** "a TV", "o iPad", ou "os aparelhos" quando há mais de um tipo. */
function pairedNoun() {
  const all = Object.values(state.tvs);
  if (!all.some(isPeer)) return { it: 'a TV', on: 'nela' };
  return all.length === 1 ? { it: 'o ' + all[0].name, on: 'nele' } : { it: 'os outros aparelhos', on: 'neles' };
}

// ---------- rede ----------

const req = (device, path, body, method = 'POST', timeout = 15) => VlcPlayer.syncRequest({ device, path, method, body, timeout });

/** TVs, iPhones e iPads com o Holos TV aberto na rede: [{device, tvId, name, paired, kind}]. */
export async function findTvs(wait = 2.5) {
  if (!isNativeIOS()) return [];
  const r = await VlcPlayer.syncFind({ wait });
  const out = [];
  for (const d of (r && r.devices) || []) {
    try {
      const info = await req(d.id, '/info', null, 'GET', 4);
      if (!info || info.app !== 'holos' || !info.sync || !info.id || info.id === state.device) continue; // o próprio aparelho também se anuncia
      if (out.some((x) => x.tvId === info.id)) continue;
      out.push({ device: d.id, tvId: info.id, name: info.name || d.name, paired: !!state.tvs[info.id], ...(d.kind === 'peer' ? { kind: 'ios' } : {}) });
    } catch {}
  }
  return out;
}

/** Pede o código: a TV (ou o outro iPhone/iPad) mostra 6 dígitos na tela. */
export async function pairStart(tv) {
  const r = await req(tv.device, '/sync/pair/start', { device: state.device, name: deviceName }).catch((e) => {
    throw new Error(about(tv, e.message || e));
  });
  if (!r || !r.ok) throw new Error(tvError(r, tv));
  return r;
}

/** Dois iPhones em casa: o segundo aparece como "iPhone 2". */
function freeName(name, id) {
  const used = Object.entries(state.tvs).filter(([k]) => k !== id).map(([, t]) => t.name);
  let n = name;
  for (let i = 2; used.includes(n); i++) n = `${name} ${i}`;
  return n;
}

/** Confere o código digitado e guarda o aparelho. people: pessoas daqui, para o outro iPhone/iPad casar pelo nome. */
export async function pairFinish(tv, pin, account, people = []) {
  const code = String(pin || '').replace(/\D/g, '');
  const r = await req(tv.device, '/sync/pair', {
    device: state.device,
    name: deviceName,
    pin: code,
    proof: hmac(acctHash(account), 'pair|' + code),
    ...(isPeer(tv) ? { people: people.map((p) => ({ id: p.id, name: p.name })) } : {}),
  }).catch((e) => {
    throw new Error(about(tv, e.message || e));
  });
  if (!r || !r.ok) throw new Error(tvError(r, tv));
  const name = r.name || tv.name;
  set({
    tvs: {
      ...state.tvs,
      [r.tv]: { name: isPeer(tv) ? freeName(name, r.tv) : name, seed: r.seed, people: r.people || [], map: {}, last: 0, err: '', ...(isPeer(tv) ? { kind: 'ios' } : {}) },
    },
  });
  return r;
}

// ---------- atender outro iPhone/iPad (o papel da TV, feito por este aparelho) ----------

const SKEW = 30 * 60000;
const fail = (error) => ({ ok: false, error });
let getHost = () => null; // mesmo host do syncNow
let ui = {}; // { onPin(código, nome) | onPin(null), onPaired(nome) }
let pending = null; // código na tela: { pin, device, until, tries }

const peopleOf = (host) => host.people.map((p) => ({ id: p.id, name: p.name }));
const randomHex = (n) => hex(crypto.getRandomValues(new Uint8Array(n)));
function randomPin() {
  const b = new Uint32Array(1);
  do crypto.getRandomValues(b);
  while (b[0] >= 4294000000); // sem viés no resto da divisão
  return String(b[0] % 1000000).padStart(6, '0');
}

/** Fechou o aviso do código: ele deixa de valer. */
export const cancelPin = () => (pending = null);

/** Responde um pedido de outro iPhone/iPad. busy: há um vídeo por cima do app (o código não apareceria). */
export function answer(path, body, { busy = false } = {}) {
  if (path === '/info') return { app: 'holos', id: state.device, name: deviceName, sync: 1 };
  const host = getHost();
  if (!host || !host.account) return fail(`Entre na sua conta no ${deviceName} primeiro.`);
  const dev = String((body && body.device) || '');
  if (!dev || dev === state.device) return fail('faltou o aparelho');
  const who = String(body.name || 'iPhone').slice(0, 40);
  if (path === '/sync/pair/start') {
    if (busy) return fail(`Feche o vídeo no ${deviceName} para parear.`);
    pending = { pin: randomPin(), device: dev, until: Date.now() + 3 * 60000, tries: 0 };
    ui.onPin && ui.onPin(pending.pin, who);
    return { ok: true, tv: state.device, name: deviceName };
  }
  if (path === '/sync/pair') {
    if (!pending || Date.now() > pending.until || pending.device !== dev) return fail('O código venceu. Peça outro.');
    const end = () => {
      pending = null;
      ui.onPin && ui.onPin(null);
    };
    if (++pending.tries > 5) {
      end();
      return fail('Muitas tentativas. Peça outro código.');
    }
    if (String(body.pin || '') !== pending.pin) return fail('Código errado.');
    const same = hmac(acctHash(host.account), 'pair|' + pending.pin) === body.proof;
    end();
    if (!same) return fail(`O ${who} e o ${deviceName} estão com contas diferentes.`);
    const seed = randomHex(32);
    const name = freeName(who, dev);
    set({ tvs: { ...state.tvs, [dev]: { kind: 'ios', name, seed, people: Array.isArray(body.people) ? body.people : [], map: {}, last: 0, err: '' } } });
    ui.onPaired && ui.onPaired(name);
    return { ok: true, tv: state.device, name: deviceName, seed, people: peopleOf(host) };
  }
  if (path !== '/sync') return fail('rota desconhecida');
  const peer = state.tvs[dev];
  if (!isPeer(peer)) return fail('unpaired');
  const key = hmac(acctHash(host.account), peer.seed);
  if (hmac(key, body.ts + '\n' + body.payload) !== body.sig) return fail('sig');
  if (!(Math.abs(Date.now() - body.ts) <= SKEW)) return fail('O relógio dos dois aparelhos está muito diferente.');
  const inp = JSON.parse(body.payload);
  // "Sincronizar sozinho" desligado aqui: só atende quem tocou em "Sincronizar agora".
  if (!state.auto && !inp.manual) return fail('auto-off');
  const people = [];
  for (const p of inp.people || []) {
    const mine = host.people.find((x) => x.id === p.tv);
    if (!mine || (peer.map || {})[mine.id] === '') continue; // desligada aqui em "Parear usuários"
    // A foto só volta se a daqui for a mais nova; versão antiga do app não manda nem recebe.
    const photo = p.photo && newerPhoto(p.photo, photoDoc(mine)) ? { photo: photoDoc(mine) } : {};
    people.push({ tv: mine.id, doc: merge(toDoc(host.read(mine.id)), p.doc), ...photo });
    if (p.photo) takePhoto(host, mine.id, p.photo);
    host.write(mine.id, (cur) => applyDoc(cur, merge(toDoc(cur), p.doc)));
  }
  set({ tvs: { ...state.tvs, [dev]: { ...peer, people: inp.from || peer.people, err: '', last: people.length ? Date.now() : peer.last } } });
  const payload = JSON.stringify({ people, tvPeople: peopleOf(host), name: deviceName });
  const ts = Date.now();
  return { ok: true, ts, payload, sig: hmac(key, ts + '\n' + payload) };
}

let serving = false; // o app já pode atender (serveSync)
let looking = 0; // telas de Sincronização abertas: visível para parear mesmo sem nada pareado
let serverOn = false;

/** No ar só com algo pareado ou com a tela de Sincronização aberta: sem isso, o iOS pediria a "Rede local" sem motivo. */
function refreshServer() {
  const on = serving && (looking > 0 || Object.keys(state.tvs).length > 0);
  if (on === serverOn || !isNativeIOS()) return;
  serverOn = on;
  VlcPlayer.syncServe({ on, name: `Holos TV ${deviceName} ${state.device.slice(4, 8)}` }).catch(() => {});
}

/** Deixa este aparelho visível para parear enquanto a tela de Sincronização está aberta. Devolve a função que desfaz. */
export function showForPairing() {
  looking++;
  refreshServer();
  return () => {
    looking--;
    refreshServer();
  };
}

/** Começa a atender outros iPhones/iPads. Devolve a função que para. */
export function serveSync(host, screen = {}) {
  if (!isNativeIOS()) return () => {};
  getHost = host;
  ui = screen;
  serving = true;
  const sub = VlcPlayer.addListener('syncServe', (q) => {
    let body;
    try {
      body = answer(q.path, q.body || {}, { busy: q.busy });
    } catch (e) {
      body = fail('Não deu para sincronizar: ' + (e.message || e));
    }
    VlcPlayer.syncReply({ id: q.id, body }).catch(() => {});
  });
  refreshServer();
  return () => {
    serving = false;
    refreshServer();
    Promise.resolve(sub).then((s) => s && s.remove && s.remove());
  };
}

let running = null;

/**
 * Sincroniza com as TVs, iPhones e iPads pareados que estão na rede agora. host: { account, people, read(id), write(id, fn) }.
 * manual: mostra o resultado mesmo sem mudança. Devolve { synced: [nomes], errors: [texto], none: bool }.
 */
export function syncNow(host, { manual = false } = {}) {
  if (running) return running;
  const run = (async () => {
    const res = { synced: [], errors: [], none: false };
    if (!isNativeIOS() || !host || !host.account || !Object.keys(state.tvs).length) {
      if (manual)
        set({ msg: !Object.keys(state.tvs).length ? 'Nenhum aparelho pareado ainda. Use "Localizar aparelho" logo abaixo.' : `A sincronização só funciona no app do ${deviceName}.` }, false);
      return { ...res, none: true };
    }
    const noun = pairedNoun();
    set({ busy: true, ok: false, msg: manual ? `Procurando ${noun.it}…` : '' }, false);
    try {
      const found = (await findTvs(manual ? 3 : 2.5)).filter((t) => state.tvs[t.tvId]);
      if (!found.length) {
        res.none = true;
        if (manual) set({ msg: `Não achei ${noun.it}. Abra o Holos TV ${noun.on}, no mesmo Wi-Fi, e confira se a "Rede local" está permitida em Ajustes do ${deviceName} › Holos TV.` }, false);
        return res;
      }
      const acct = acctHash(host.account);
      for (const f of found) {
        const tv = state.tvs[f.tvId];
        const key = hmac(acct, tv.seed);
        const people = [];
        const used = new Set();
        for (const p of host.people) {
          const u = tvUserFor(tv, p);
          if (!u || used.has(u)) continue;
          used.add(u);
          people.push({ tv: u, name: p.name, pid: p.id, doc: toDoc(host.read(p.id)), photo: photoDoc(p) });
        }
        if (manual) set({ msg: 'Sincronizando com ' + tv.name + '…' }, false);
        const payload = JSON.stringify({ people: people.map(({ pid, ...x }) => x), ...(isPeer(tv) ? { from: peopleOf(host), manual } : {}) });
        const ts = Date.now();
        let r;
        try {
          r = await req(f.device, '/sync', { device: state.device, ts, payload, sig: hmac(key, ts + '\n' + payload) }, 'POST', 25);
        } catch (e) {
          res.errors.push(tv.name + ': ' + about(tv, e.message || e));
          continue;
        }
        if (!state.tvs[f.tvId]) continue; // esquecido enquanto respondia
        const now = { ...state.tvs[f.tvId] };
        if (r && r.error === 'auto-off') continue;
        if (!r || !r.ok) {
          const e = tvError(r, tv);
          now.err = about(
            tv,
            e === 'unpaired' ? `A TV esqueceu este ${deviceName}. Pareie de novo.` : e === 'sig' ? 'A TV está com outra conta (usuário ou senha diferentes).' : e,
          );
          set({ tvs: { ...state.tvs, [f.tvId]: now } });
          res.errors.push(tv.name + ': ' + now.err);
          continue;
        }
        if (hmac(key, r.ts + '\n' + r.payload) !== r.sig) {
          res.errors.push(tv.name + ': resposta não confere');
          continue;
        }
        const out = JSON.parse(r.payload);
        for (const o of out.people || []) {
          const mine = people.find((x) => x.tv === o.tv);
          if (!mine) continue;
          // Junta de novo com o que mudou aqui enquanto o outro respondia.
          host.write(mine.pid, (cur) => applyDoc(cur, merge(toDoc(cur), o.doc)));
          if (o.photo) takePhoto(host, mine.pid, o.photo);
        }
        if (people.length) now.last = Date.now();
        now.err = '';
        now.people = out.tvPeople || now.people;
        if (!isPeer(tv)) now.name = out.name || now.name;
        set({ tvs: { ...state.tvs, [f.tvId]: now } });
        // Ninguém daqui tem par na TV (nomes diferentes): nada foi trocado, então não é "Sincronizado".
        if (people.length) res.synced.push(now.name);
        else res.errors.push(`Nenhuma pessoa deste ${deviceName} tem o mesmo nome ${isPeer(tv) ? 'no' : 'na'} ${now.name}. Toque em ⋯ ao lado do aparelho e escolha "Parear usuários".`);
      }
      if (manual) set({ ok: !!res.synced.length, msg: res.synced.length ? 'Sincronizado com ' + res.synced.join(' e ') + '.' : res.errors.join(' · ') }, false);
      return res;
    } catch (e) {
      if (manual) set({ msg: 'Não deu para sincronizar: ' + (e.message || e) }, false);
      res.errors.push(String(e.message || e));
      return res;
    } finally {
      set({ busy: false }, false);
    }
  })();
  // Libera em qualquer saída. Antes, a tentativa sozinha ao abrir o app sem TV pareada saía mais cedo e deixava
  // "running" preso: depois de parear, nada mais sincronizava até fechar o app.
  running = run.finally(() => (running = null));
  return running;
}
