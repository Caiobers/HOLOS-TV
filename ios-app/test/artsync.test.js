import test from 'node:test';
import assert from 'node:assert/strict';
import { continueList, dismissNext, keepDur, nextToWatch } from '../src/lib/continue.js';

// lansync.js lê o localStorage ao carregar.
globalThis.localStorage = { getItem: () => null, setItem() {}, removeItem() {} };
const L = await import('../src/lib/lansync.js');

// Capas escolhidas em "Trocar capa", iguais em todos os aparelhos.
const A = 'https://image.tmdb.org/t/p/w500/a.jpg', B = 'https://image.tmdb.org/t/p/w500/b.jpg';
const person = (art = {}, del = {}) => ({ myList: [], history: {}, ratings: {}, favs: [], art, del });
const swap = (x, y) => [L.applyDoc(x, L.merge(L.toDoc(x), L.toDoc(y))), L.applyDoc(y, L.merge(L.toDoc(y), L.toDoc(x)))];

test('capa trocada vai para o outro aparelho e vale a mais nova', () => {
  const t = Date.now();
  let a = person({ 'movie:1': { img: A, wide: 'https://x/w.jpg', at: t - 1000, manual: true }, 'series:2': { img: A, wide: '', at: t } });
  let b = person({ 'movie:1': { img: 'https://x/auto.jpg', wide: 'https://x/auto-w.jpg', at: t + 5000 } });
  [a, b] = swap(a, b);
  assert.deepEqual(b.art['movie:1'], { img: A, wide: 'https://x/w.jpg', at: t - 1000, manual: true }, 'a escolhida ganha da buscada sozinha');
  assert.equal(b.art['series:2'], undefined, 'a buscada sozinha não sai do aparelho');
  assert.ok(a.art['series:2'], 'e continua no dela');
  b.art['movie:1'] = { img: B, wide: '', at: t, manual: true };
  [a, b] = swap(a, b);
  assert.deepEqual(a.art['movie:1'], { img: B, wide: '', at: t, manual: true }, 'sem herdar o fundo da antiga');
});

test('"Capa original" desfaz nos outros e uma escolha posterior volta a valer', () => {
  const t = Date.now();
  let a = person({ 'movie:1': { img: A, wide: '', at: t - 2000, manual: true } });
  let b = structuredClone(a);
  delete a.art['movie:1'];
  L.markDel(a, 'art', 'movie:1', t - 1000);
  [a, b] = swap(a, b);
  assert.equal(b.art['movie:1'], undefined);
  assert.equal(a.art['movie:1'], undefined);
  b.art['movie:1'] = { img: B, wide: '', at: t, manual: true };
  [a, b] = swap(a, b);
  assert.equal(a.art['movie:1'].img, B);
});

test('aparelho com versão antiga (sem capas) não apaga nada; link estranho é ignorado', () => {
  const p = person({ 'movie:1': { img: A, wide: '', at: 5, manual: true } });
  assert.equal(L.applyDoc(p, { list: {}, favs: {}, hist: {}, seen: {}, rate: {}, del: {} }).art['movie:1'].img, A);
  const q = L.applyDoc(p, { art: { 'movie:9': { t: 9, img: 'javascript:alert(1)' }, 'live:3': { t: 9, img: B } }, del: {} });
  assert.deepEqual(Object.keys(q.art), ['movie:1']);
});
