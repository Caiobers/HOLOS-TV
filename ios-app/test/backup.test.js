import { test } from 'node:test';
import assert from 'node:assert/strict';
import { applyRestore, backupName, makeBackup, planRestore, readBackup } from '../src/lib/backup.js';

const data = { myList: ['movie:1'], history: { 'movie:1': { pos: 5 } }, ratings: {}, favs: ['7'], pins: [], hidden: [], art: { 'movie:1': { img: 'a', manual: true }, 'movie:2': { img: 'b' } }, listAt: { 'movie:1': 3 } };
const prefs = { pin: '1234', osUser: 'u', osPass: 'segredo', osKey: 'k', seenPct: 95, lastPerson: 'caio' };
const make = () => makeBackup({ people: [{ id: 'caio', name: 'Caio', photo: 'data:image/png;base64,AA' }], dataOf: () => data, prefs, subs: { 'ep:1': { off: true } }, account: 'abc' });
const mem = (init = {}, limit = Infinity) => {
  const m = new Map(Object.entries(init));
  return {
    m, getItem: (k) => (m.has(k) ? m.get(k) : null), removeItem: (k) => m.delete(k),
    setItem: (k, v) => {
      if (v.length > limit) throw new Error('quota');
      m.set(k, v);
    },
  };
};

test('sem senha, PIN nem capas automáticas no arquivo', () => {
  const txt = JSON.stringify(make());
  assert.ok(!txt.includes('segredo') && !txt.includes('1234') && !txt.includes('osUser'));
  const b = readBackup(txt);
  assert.deepEqual(Object.keys(b.data.caio.art), ['movie:1']);
  assert.deepEqual(b.data.caio.listAt, { 'movie:1': 3 });
  assert.equal(b.prefs.seenPct, 95);
});

test('recusa arquivo errado, de versão nova ou vazio', () => {
  assert.throws(() => readBackup('oi'), /não é um backup/);
  assert.throws(() => readBackup('{"app":"outro"}'), /não é um backup/);
  assert.throws(() => readBackup(JSON.stringify({ ...make(), version: 2 })), /mais nova/);
  assert.throws(() => readBackup(JSON.stringify({ ...make(), data: {} })), /vazio/);
});

test('foto que não é imagem é descartada e listas quebradas viram vazias', () => {
  const b = make();
  b.people[0] = { ...b.people[0], photo: 'https://x/y.png' };
  b.data.caio = { myList: 'x' };
  const r = readBackup(JSON.stringify(b));
  assert.equal(r.people[0].photo, undefined);
  assert.deepEqual(r.data.caio.myList, []);
  assert.deepEqual(r.data.caio.history, {});
});

test('restaura as pessoas do arquivo, mantém as outras, o PIN e o login deste aparelho', () => {
  const b = readBackup(JSON.stringify(make()));
  const { set, remove } = planRestore(b, { people: [{ id: 'caio-x1', name: 'caio ' }, { id: 'luana', name: 'Luana' }], prefs: { pin: '9999', osPass: 'daqui', seenPct: 91 }, subs: {} });
  assert.deepEqual(set.people.map((p) => p.id), ['caio', 'luana']);
  assert.deepEqual(remove, ['p.caio-x1']);
  assert.equal(set.prefs.pin, '9999');
  assert.equal(set.prefs.osPass, 'daqui');
  assert.equal(set.prefs.seenPct, 95);
});

test('sem espaço, volta tudo como estava', () => {
  const s = mem({ 'holos.people': '1', 'holos.p.velho': '2' }, 10);
  assert.throws(() => applyRestore(s, { set: { people: 'ok', 'p.caio': 'x'.repeat(50) }, remove: ['p.velho'] }), /Nada mudou/);
  assert.deepEqual([...s.m].sort(), [['holos.p.velho', '2'], ['holos.people', '1']]);
});

test('nome do arquivo', () => assert.equal(backupName(new Date(2026, 11, 28, 22).getTime()), 'Holos TV 2026-12-28.json'));
