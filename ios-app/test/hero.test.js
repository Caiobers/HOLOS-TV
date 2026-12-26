import test from 'node:test';
import assert from 'node:assert/strict';
import { heroGroups, heroKey, heroSeeds, pickHero } from '../src/lib/hero.js';

const pool = (why, n, from = 0) => Array.from({ length: n }, (_, i) => ({ it: { type: 'movie', id: String(from + i) }, why }));
const keys = (l) => l.map((x) => heroKey(x.it));
const count = (l) => l.reduce((o, x) => ({ ...o, [x.why]: (o[x.why] || 0) + 1 }), {});
const three = () => [pool('nova', 30), pool('lista', 30, 100), pool('rec', 20, 200)];

test('12 destaques, 4 de cada grupo', () => {
  for (let s = 0; s < 50; s++) assert.deepEqual(count(pickHero(three(), 's' + s)), { nova: 4, lista: 4, rec: 4 });
});

test('mesma abertura mantém a ordem; outra abertura sorteia de novo', () => {
  assert.deepEqual(keys(pickHero(three(), 'a')), keys(pickHero(three(), 'a')));
  const firsts = new Set(Array.from({ length: 60 }, (_, s) => pickHero(three(), 's' + s)[0].why));
  assert.equal(firsts.size, 3); // qualquer grupo pode abrir
  assert.notDeepEqual(keys(pickHero(three(), 'a')), keys(pickHero(three(), 'b')));
});

test('grupo vazio ou curto é completado pelos outros', () => {
  assert.deepEqual(count(pickHero([pool('nova', 30), [], []], 'x')), { nova: 12 });
  assert.deepEqual(count(pickHero([pool('nova', 30), pool('lista', 1, 100), pool('rec', 20, 200)], 'x')), { nova: 6, lista: 1, rec: 5 });
  assert.deepEqual(pickHero([[], [], []], 'x'), []);
});

test('título em dois grupos aparece uma vez, com o motivo do primeiro', () => {
  const l = pickHero([pool('nova', 2), pool('lista', 3)], 'x');
  assert.equal(l.length, 3);
  assert.deepEqual(count(l), { nova: 2, lista: 1 });
});

test('o título da tela continua quando as recomendações chegam depois', () => {
  for (let s = 0; s < 50; s++) {
    const [a, b, c] = three();
    for (const k of keys(pickHero([a, b, []], 's' + s))) assert.ok(keys(pickHero([a, b, c], 's' + s, k)).includes(k));
  }
});

test('voltar ao app só sorteia de novo depois de 30 min fora', () => {
  let n = 0;
  const s = heroSeeds(() => ++n);
  assert.equal(s.back(5), false); // nunca saiu
  s.leave(1000);
  assert.equal(s.back(1000 + 29 * 60e3), false);
  assert.equal(s.get(), '1');
  s.leave(1000);
  assert.equal(s.back(1000 + 30 * 60e3), true);
  assert.equal(s.get(), '2');
});

test('motivo de cada título: novo episódio, Minha Lista, recomendado ou novidade', () => {
  const it = (type, id) => ({ type, id });
  const l = pickHero(
    heroGroups({
      news: [it('series', '1')],
      mine: [it('series', '1'), it('movie', '1')],
      recs: [it('movie', '2')],
      fresh: ['1', '2', '3'].map((id) => ({ it: it('movie', id), why: 'Lançamento' })),
      person: 'Caio',
    }),
    'x',
  );
  assert.deepEqual(Object.fromEntries(l.map((x) => [heroKey(x.it), x.why])), {
    'series:1': 'Novo episódio',
    'movie:1': 'De Minha Lista',
    'movie:2': 'Recomendado para Caio',
    'movie:3': 'Lançamento',
  });
});
