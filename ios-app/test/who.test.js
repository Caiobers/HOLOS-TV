import { test } from 'node:test';
import assert from 'node:assert/strict';
import { personStore } from '../src/lib/who.js';

const make = () => {
  const disk = { a: { myList: ['movie:1'] }, b: { myList: ['movie:8'] } };
  let screen = null;
  const S = { getPersonData: (id) => structuredClone(disk[id] || { myList: [] }), setPersonData: (id, d) => (disk[id] = structuredClone(d)) };
  return { disk, p: personStore(S, (x) => (screen = x)), screen: () => screen };
};
const add = (k) => (d) => ({ ...d, myList: [...d.myList, k] });

test('resposta que chega depois da troca vai para a dona dela', () => {
  const { disk, p, screen } = make();
  p.pick('a');
  p.pick('b');
  p.write('a', add('movie:2'));
  assert.deepEqual(disk, { a: { myList: ['movie:1', 'movie:2'] }, b: { myList: ['movie:8'] } });
  assert.deepEqual(screen(), { id: 'b', data: { myList: ['movie:8'] } });
  assert.deepEqual(p.read('a').myList, ['movie:1', 'movie:2']);
});

test('pessoa escolhida no meio da sincronização: o que chega aparece na tela e não some na próxima mudança', () => {
  const { disk, p, screen } = make();
  p.pick('');
  p.pick('a');
  p.write('a', add('movie:50'));
  assert.deepEqual(screen().data.myList, ['movie:1', 'movie:50']);
  p.write('a', add('movie:51'));
  assert.deepEqual(disk.a.myList, ['movie:1', 'movie:50', 'movie:51']);
});

test('sem ninguém na tela nada é gravado', () => {
  const { disk, p, screen } = make();
  p.pick('a');
  p.pick('');
  assert.deepEqual(screen(), { id: '', data: null });
  p.write('', add('movie:9'));
  assert.deepEqual(Object.keys(disk), ['a', 'b']);
});
