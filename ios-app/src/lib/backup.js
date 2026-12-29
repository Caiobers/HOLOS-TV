/**
 * Backup em arquivo (Ajustes › Servidor): pessoas, listas, histórico, joinhas, favoritos, capas escolhidas à mão,
 * categorias fixadas, itens ocultos e ajustes. Ficam de fora a conta do servidor, o PIN, o login das legendas, o
 * pareamento com a TV e os downloads: o arquivo pode ir por mensagem sem levar senha.
 * Este arquivo não depende de React nem do Capacitor (testes em test/backup.test.js).
 */
export const BACKUP_VERSION = 1;
const PRIVATE = ['pin', 'osUser', 'osPass', 'lastPerson', 'expWarned', 'backupAt'];
const LISTS = ['myList', 'favs', 'pins', 'hidden'];
const MAPS = ['history', 'ratings', 'art'];

const isObj = (x) => !!x && typeof x === 'object' && !Array.isArray(x);
const omit = (o, keys) => Object.fromEntries(Object.entries(o || {}).filter(([k]) => !keys.includes(k)));
const same = (a, b) => String(a).trim().toLowerCase() === String(b).trim().toLowerCase();

/** people: [{id, name, …}]; dataOf(id): dados da pessoa; account: marca da conta (hash), só para avisar se mudou. */
export function makeBackup({ people, dataOf, prefs, subs, account, device = '', now = Date.now() }) {
  const data = {};
  for (const p of people) {
    const d = dataOf(p.id);
    // Capas automáticas voltam sozinhas; só as escolhidas à mão entram.
    data[p.id] = { ...d, art: Object.fromEntries(Object.entries(d.art || {}).filter(([, a]) => a && a.manual)) };
  }
  return { app: 'holos-tv', version: BACKUP_VERSION, at: now, device, account, people, prefs: omit(prefs, PRIVATE), subs: subs || {}, data };
}

/** Texto do arquivo -> backup conferido. Erro com a mensagem para a tela. */
export function readBackup(text) {
  let b = null;
  try {
    b = JSON.parse(text);
  } catch {}
  if (!isObj(b) || b.app !== 'holos-tv' || !Array.isArray(b.people) || !isObj(b.data)) throw new Error('Este arquivo não é um backup do Holos TV.');
  if (!(b.version <= BACKUP_VERSION)) throw new Error('Este backup é de uma versão mais nova do Holos TV. Atualize o app e tente de novo.');
  const people = b.people
    .filter((p) => isObj(p) && typeof p.id === 'string' && p.id && typeof p.name === 'string' && p.name.trim() && isObj(b.data[p.id]))
    .map((p) => ({ ...p, photo: typeof p.photo === 'string' && p.photo.startsWith('data:image/') ? p.photo : undefined }));
  if (!people.length) throw new Error('O backup está vazio ou incompleto.');
  const data = {};
  for (const p of people) {
    const d = { ...b.data[p.id] };
    for (const k of LISTS) d[k] = Array.isArray(d[k]) ? d[k] : [];
    for (const k of MAPS) d[k] = isObj(d[k]) ? d[k] : {};
    data[p.id] = d;
  }
  return { ...b, people, data, prefs: omit(isObj(b.prefs) ? b.prefs : {}, PRIVATE), subs: isObj(b.subs) ? b.subs : {} };
}

/**
 * O que gravar para restaurar: { set: {chave: valor}, remove: [chaves] } (chaves sem o prefixo "holos.").
 * As pessoas do backup voltam ao que estava nele; as que só existem aqui continuam. Mesmo nome é a mesma pessoa,
 * mesmo criada de novo depois de reinstalar.
 */
export function planRestore(b, { people, prefs, subs }) {
  const inFile = (p) => b.people.some((x) => x.id === p.id || same(x.name, p.name));
  const ids = new Set(b.people.map((p) => p.id));
  const set = {
    people: [...b.people, ...people.filter((p) => !inFile(p))],
    prefs: { ...prefs, ...b.prefs, lastPerson: '' },
    subs: { ...(subs || {}), ...b.subs },
  };
  for (const p of b.people) set['p.' + p.id] = b.data[p.id];
  return { set, remove: people.filter((p) => inFile(p) && !ids.has(p.id)).map((p) => 'p.' + p.id) };
}

/** Grava tudo ou nada: se faltar espaço no meio, o que havia antes volta. */
export function applyRestore(storage, { set, remove }, prefix = 'holos.') {
  const keys = [...Object.keys(set), ...remove].map((k) => prefix + k);
  const old = keys.map((k) => [k, storage.getItem(k)]);
  try {
    for (const k of remove) storage.removeItem(prefix + k);
    for (const [k, v] of Object.entries(set)) storage.setItem(prefix + k, JSON.stringify(v));
  } catch {
    for (const k of keys) storage.removeItem(k);
    for (const [k, v] of old) if (v != null) storage.setItem(k, v);
    throw new Error('Não houve espaço para restaurar. Nada mudou.');
  }
}

export const backupName = (now = Date.now()) => {
  const d = new Date(now);
  const p = (n) => String(n).padStart(2, '0');
  return `Holos TV ${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}.json`;
};
