import { test } from 'node:test';
import assert from 'node:assert/strict';
import { indexCatalog } from '../src/lib/catindex.js';
import { artOf, followVersion, histOf, inCategory, keysOf, oneCont, ratingOf, startVersion, uniqTitles } from '../src/lib/versions.js';

const mv = (id, name, cat = '1', x = {}) => ({ type: 'movie', id, name, cat, cats: [cat], img: id + '.jpg', added: Number(id), rating: 0, ext: 'mp4', ...x });
const raw = {
  at: 1, live: [], series: [],
  cats: { live: [], series: [], movie: [{ id: '1', name: 'Ação' }, { id: '2', name: 'Legendados' }, { id: '3', name: '4K' }, { id: '9', name: 'Adultos' }] },
  movie: [mv('1', 'Duna (2021) [L]', '2'), mv('2', 'Duna (2021)'), mv('3', 'Duna (2021) 4K', '3', { ext: 'mkv' }), mv('4', 'Cinema Paradiso'), mv('5', 'Tenet [L]', '2')],
};
const ix = (hidden = [], lang = '', r = raw) => indexCatalog(r, false, (n) => n === 'Adultos', hidden, null, lang);
const person = (x) => ({ myList: [], history: {}, ratings: {}, art: {}, listAt: {}, ...x });

test('um card por título, com o id de uma versão de verdade', () => {
  const c = ix();
  assert.deepEqual(c.movie.map((x) => [x.id, x.name]), [['2', 'Duna (2021)'], ['4', 'Cinema Paradiso'], ['5', 'Tenet']]);
  assert.deepEqual(c.movie[0].versions.map((v) => [v.id, v.label, v.raw]), [['2', 'Padrão', 'Duna (2021)'], ['3', '4K', 'Duna (2021) 4K'], ['1', 'Legendado', 'Duna (2021) [L]']]);
  assert.equal(c.movie[1].versions, undefined);
  assert.equal(ix([], 'eng').movie[0].id, '1'); // áudio em inglês: abre a legendada
  assert.equal(c.movie[0].added, 3);
});

test('a chave antiga de cada versão continua valendo', () => {
  const c = ix();
  const k = c.byKey.get('movie:3');
  assert.deepEqual([k.id, k.name, k.ext, k.img], ['3', 'Duna (2021)', 'mkv', '3.jpg']);
  assert.deepEqual(keysOf(k), ['movie:3', 'movie:2', 'movie:1']);
  assert.equal(uniqTitles(['movie:1', 'movie:3', 'movie:4'].map((x) => c.byKey.get(x))).length, 2);
});

test('categoria mostra o título na versão dela', () => {
  assert.deepEqual(inCategory(ix().movie, '2').map((x) => x.id), ['1', '5']);
  assert.deepEqual(inCategory(ix().movie, '1').map((x) => x.id), ['2', '4']);
});

test('ocultar uma versão antiga não some com o título; ocultar o card some com todas', () => {
  assert.deepEqual(ix([{ kind: 'movie', type: 'item', id: '1' }]).movie[0].versions.length, 2);
  assert.equal(ix([{ kind: 'movie', type: 'item', id: '2', ids: ['1', '2', '3'] }]).movie[0].name, 'Cinema Paradiso');
});

test('histórico, avaliação e capa valem para todas as versões', () => {
  const c = ix();
  const p = person({ history: { 'movie:1': { key: 'movie:1', id: '1', type: 'movie', at: 5, pos: 90 }, 'movie:3': { key: 'movie:3', id: '3', type: 'movie', at: 9, pos: 400 } }, ratings: { 'movie:1': -1 }, art: { 'movie:2': { img: 'a' }, 'movie:1': { img: 'm', manual: true } } });
  const it = c.byKey.get('movie:2');
  assert.equal(histOf(p, it).pos, 400);
  assert.equal(startVersion(p, it).id, '3');
  assert.equal(ratingOf(p, it), -1);
  assert.equal(artOf(p, it).img, 'm');
  assert.deepEqual(oneCont(Object.values(p.history).map((h) => ({ ...h, name: 'Duna (2021) 4K' })), p, c.byKey).map((x) => [x.key, x.name]), [['movie:3', 'Duna (2021)']]);
});

test('Minha Lista acompanha a versão que está sendo vista', () => {
  const c = ix();
  const d = person({ myList: ['movie:4', 'movie:1'], listAt: { 'movie:1': 3 } });
  assert.equal(followVersion(d, c.byKey.get('movie:3'), 7), 'movie:1');
  assert.deepEqual([d.myList, d.listAt], [['movie:4', 'movie:3'], { 'movie:3': 7 }]);
  assert.equal(followVersion(d, c.byKey.get('movie:3')), '');
  assert.equal(followVersion(d, c.byKey.get('movie:4')), '');
});

test('lista grande não trava', () => {
  const movie = Array.from({ length: 40000 }, (_, i) => mv(String(i), `Filme ${i >> 1} (2010)${i % 2 ? ' [L]' : ''}`));
  const t = Date.now();
  const c = ix([], '', { ...raw, movie });
  assert.equal(c.movie.length, 20000);
  console.log('40 mil filmes:', Date.now() - t, 'ms');
});
