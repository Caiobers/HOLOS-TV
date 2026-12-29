// Estado local: conta Xtream, pessoas (Caio/Luana) e, por pessoa, Minha Lista, histórico
// (Continuar Assistindo / Já assistidos), joinhas e canais favoritos. Espelha Users/Db do Android.
import { fmtDur } from './durations.js';

const K = 'holos.';

const read = (k, def) => {
  try {
    const v = localStorage.getItem(K + k);
    return v ? JSON.parse(v) : def;
  } catch {
    return def;
  }
};
const write = (k, v) => localStorage.setItem(K + k, JSON.stringify(v));

export const getAccount = () => read('account', null);
export const setAccount = (a) => (a ? write('account', a) : localStorage.removeItem(K + 'account'));
export const accountKey = (a) => (a ? `${a.server}|${a.user}` : '');

export const COLORS = ['#F5C542', '#FF6B8B', '#5AC8FA', '#34C759', '#AF52DE', '#FF9F0A', '#FF453A', '#64D2FF'];
/** Versão "solta" (build com VITE_EDITION=solto): sem Caio/Luana; o primeiro acesso pede o nome. */
export const SOLTO = import.meta.env.VITE_EDITION === 'solto';
export const getPeople = () =>
  read(
    'people',
    SOLTO
      ? []
      : [
          { id: 'caio', name: 'Caio', color: COLORS[0] },
          { id: 'luana', name: 'Luana', color: COLORS[1] },
        ],
  );
export function newPerson(people, name) {
  const base = name.toLowerCase().normalize('NFD').replace(/[^a-z0-9]+/g, '') || 'pessoa';
  return { id: `${base}-${Date.now().toString(36)}`, name: name.trim(), color: COLORS[people.length % COLORS.length] };
}
export const setPeople = (p) => write('people', p);

// autoDl: baixar o próximo episódio sozinho ('off' | 'wifi' | 'any'; lib/autodl.js); backupAt: último backup salvo.
// autoNext: próximo episódio sozinho (10 s); seenPct: % que marca "Já assistido" (0 = só no fim);
// idleMin: minutos pausado até "Tem alguém assistindo?" (0 = desligado); expWarned: dia do último aviso de vencimento.
const PREF_DEFAULTS = { engine: 'native', liveFormat: 'm3u8', pin: '', lastPerson: '', autoNext: true, upNextSec: 10, seenPct: 91, idleMin: 15, expWarned: '', subSize: 'm', subColor: 'white', audioLang: '', autoDl: 'wifi' };
export const getPrefs = () => ({ ...PREF_DEFAULTS, ...read('prefs', {}) });
let seenPct = getPrefs().seenPct;
export const setPrefs = (p) => {
  seenPct = p.seenPct;
  write('prefs', p);
};

// pins: categorias fixadas no Início [{kind:'movie'|'series'|'live', id, name}]
// hidden: ocultos [{kind:'movie'|'series'|'live', type:'cat'|'item', id, name}]
// art: capas melhores da Minha Lista { 'movie:1': {img, wide, at} }
const blank = () => ({ myList: [], history: {}, ratings: {}, favs: [], pins: [], hidden: [], art: {} });
export const getPersonData = (id) => ({ ...blank(), ...read('p.' + id, {}) });
export const setPersonData = (id, d) => write('p.' + id, d);

export const itemKey = (it) => `${it.type}:${it.id}`;

/**
 * "Já assistido" como no Android: marcado à mão (done), ou passou da % escolhida em Ajustes
 * (padrão 91%), ou está nos últimos 90 s.
 */
export function isFinished(h) {
  if (!h) return false;
  if (h.done != null) return !!h.done;
  if (!h.dur) return false;
  return (seenPct > 0 && (h.pos / h.dur) * 100 >= seenPct) || h.dur - h.pos < 90;
}

/** Capa do TMDB num tamanho melhor (as listas costumam mandar w185/w300). */
export function sharper(url, wide = false, hq = false) {
  if (!url) return url;
  const m = url.match(/image\.tmdb\.org\/t\/p\/([^/]+)\//);
  if (!m) return url;
  const pick = hq ? 'original' : wide ? 'w780' : 'w500';
  const cur = m[1];
  if (cur === 'original') return url;
  const cw = parseInt(cur.slice(1), 10);
  if (!hq && cw >= parseInt(pick.slice(1), 10)) return url;
  return url.replace('/t/p/' + cur + '/', '/t/p/' + pick + '/');
}

export function fmtLeft(h) {
  if (!h || !h.dur) return '';
  return `Restam ${fmtDur(Math.max(60, h.dur - h.pos))}`;
}

export function fmtAgo(t) {
  const m = Math.round((Date.now() - t) / 60000);
  if (m < 2) return 'agora';
  if (m < 60) return `há ${m} min`;
  const h = Math.round(m / 60);
  if (h < 24) return `há ${h} h`;
  const d = Math.round(h / 24);
  return d === 1 ? 'ontem' : `há ${d} dias`;
}

/** "Atualizar a cada" (Ajustes › Servidor): horas entre atualizações automáticas da lista; 0 = só no botão. */
export const REFRESH_CHOICES = [[6, '6 h'], [12, '12 h'], [24, '1 dia'], [72, '3 dias'], [168, '7 dias'], [0, 'Só no botão']];
export function catMaxAge(prefs) {
  const h = prefs && prefs.refreshHours != null ? prefs.refreshHours : 12;
  return h > 0 ? h * 3600 * 1000 : Infinity;
}
