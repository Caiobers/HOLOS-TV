import test from 'node:test';
import assert from 'node:assert/strict';
import { fetchSimilar, fillSimilar, findInCatalog, parseName, pickMatch, rank, seedId, tasteOf } from '../src/lib/recs.js';

const NOW = Date.parse('2026-12-22');
const DAY = 864e5;
let n = 0;
const item = (type, name, extra = {}) => ({ type, id: String(++n), name, img: 'x', added: 1, cat: '1', cats: ['1'], ...extra });
const catalog = (...items) => ({
  movie: items.filter((x) => x.type === 'movie'),
  series: items.filter((x) => x.type === 'series'),
  byKey: new Map(items.map((x) => [x.type + ':' + x.id, x])),
});
const key = (it) => it.type + ':' + it.id;
const person = (o) => ({ history: {}, ratings: {}, myList: [], ...o });
const isFinished = (h) => !!h.done;
const taste = (p, cat, o) => tasteOf(person(p), cat, { isFinished, now: NOW, ...o });
const rec = (id, t, y = 0, o = '') => ({ id, t, o, y });
const names = (l) => l.map((x) => x.name);

test('ano só entre parênteses ou depois de traço', () => {
  assert.deepEqual([parseName('1917').t, parseName('1917').y], ['1917', 0]);
  assert.deepEqual([parseName('Blade Runner 2049 [L]').t, parseName('Blade Runner 2049 [L]').y], ['blade runner 2049', 0]);
  assert.deepEqual([parseName('Duna (2021) 4K').t, parseName('Duna (2021) 4K').y], ['duna', 2021]);
  assert.deepEqual([parseName('Duna - 2021').t, parseName('Duna - 2021').y], ['duna', 2021]);
});

test('Dark, Stranger Things e 1899 apontam para a mesma série: ela vem primeiro', () => {
  const [dark, st, s1899, hit, solo] = ['Dark', 'Stranger Things', '1899', 'The OA', 'Outra'].map((x) => item('series', x));
  const fav = item('series', 'Favorita');
  const cat = catalog(dark, st, s1899, hit, solo, fav);
  const old = NOW - 400 * DAY;
  // Um só, recente e com todos os motivos, contra três antigos e com o motivo mais fraco (Minha Lista).
  const t = taste(
    { myList: [dark, st, s1899, fav].map(key), listAt: { [key(dark)]: old, [key(st)]: old, [key(s1899)]: old, [key(fav)]: NOW }, ratings: { [key(fav)]: 1 }, rateAt: { [key(fav)]: NOW }, history: { [key(fav)]: { done: true, at: NOW } } },
    cat,
  );
  const sim = { [seedId(t.likes[0])]: { r: [rec(9, 'Outra')] } };
  assert.equal(t.likes[0].name, 'Favorita');
  for (const s of t.likes.slice(1)) sim[seedId(s)] = { r: [rec(100 + s.w, 'Nada'), rec(5, 'The OA')] };
  assert.deepEqual(names(rank(t, sim, cat)), ['The OA', 'Outra']);
});

test('recente pesa mais que antigo', () => {
  const a = item('movie', 'Antigo'), b = item('movie', 'Novo'), x = item('movie', 'X'), y = item('movie', 'Y');
  const cat = catalog(a, b, x, y);
  const t = taste({ history: { [key(a)]: { done: true, at: NOW - 300 * DAY }, [key(b)]: { done: true, at: NOW } } }, cat);
  const sim = { [seedId({ kind: 'movie', name: 'Antigo' })]: { r: [rec(1, 'X')] }, [seedId({ kind: 'movie', name: 'Novo' })]: { r: [rec(2, 'Y')] } };
  assert.deepEqual(names(rank(t, sim, cat)), ['Y', 'X']);
});

test('joinha para baixo derruba os parecidos e não serve de ponto de partida', () => {
  const a = item('movie', 'Bom'), b = item('movie', 'Ruim'), x = item('movie', 'X'), y = item('movie', 'Y');
  const cat = catalog(a, b, x, y);
  const t = taste({ ratings: { [key(a)]: 1, [key(b)]: -1 }, history: { [key(b)]: { done: true, at: NOW } } }, cat);
  assert.deepEqual(names(t.likes), ['Bom']);
  const sim = { [seedId(t.likes[0])]: { r: [rec(1, 'X'), rec(2, 'Y')] }, [seedId(t.dislikes[0])]: { r: [rec(1, 'X')] } };
  assert.deepEqual(names(rank(t, sim, cat)), ['Y', 'X']);
});

test('fora: vistos, em andamento, Minha Lista, ocultos (em qualquer versão) e o que não está no catálogo', () => {
  const seed = item('movie', 'Base');
  const seen = item('movie', 'Visto (2020)'), seenL = item('movie', 'Visto [L]');
  const going = item('movie', 'Andamento'), list = item('movie', 'Lista'), hidL = item('movie', 'Oculto 4K'), ok = item('movie', 'Livre');
  const cat = catalog(seed, seen, seenL, going, list, hidL, ok);
  const t = taste({ ratings: { [key(seed)]: 1 }, history: { [key(seen)]: { done: true, at: NOW }, [key(going)]: { at: NOW } }, myList: [key(list)] }, cat);
  const sim = { [seedId({ kind: 'movie', name: 'Base' })]: { r: ['Visto', 'Andamento', 'Lista', 'Oculto', 'Inexistente', 'Livre', 'Base'].map((x, i) => rec(i, x)) } };
  assert.deepEqual(names(rank(t, sim, cat, [{ kind: 'movie', type: 'item', id: '999', name: 'Oculto' }])), ['Livre']);
});

test('episódio visto conta a série; título adulto não vira ponto de partida', () => {
  const s = item('series', 'Serie'), adult = item('movie', 'Coisa');
  const cat = catalog(s, adult);
  const t = taste({ history: { 'ep:1': { done: true, at: NOW, series: s.id }, [key(adult)]: { done: true, at: NOW } } }, cat, { isAdultItem: (it) => it === adult });
  assert.deepEqual(names(t.likes), ['Serie']);
  assert.ok(t.skip.has(key(s)));
});

test('catálogo: título original, ano e versão dublada', () => {
  const old = item('movie', 'Duna (1984)'), leg = item('movie', 'Duna (2021) [L]'), dub = item('movie', 'Duna (2021)'), orig = item('movie', 'The Thing');
  const cat = catalog(old, leg, dub, orig);
  assert.equal(findInCatalog(cat, 'movie', rec(1, 'Duna', 2021, 'Dune')), dub);
  assert.equal(findInCatalog(cat, 'movie', rec(2, 'O Enigma de Outro Mundo', 1982, 'The Thing')), orig);
  assert.equal(findInCatalog(cat, 'movie', rec(3, 'Duna', 2000)), null);
  assert.equal(findInCatalog(cat, 'series', rec(1, 'Duna', 2021)), null);
});

test('busca no TMDB: nome igual ganha; começo parecido só com o ano', () => {
  const res = [{ id: 1, title: 'It: A Coisa', release_date: '2017-09-06' }, { id: 2, title: 'It', release_date: '1990-01-01' }];
  assert.equal(pickMatch(res, 'It', 0).id, 2);
  assert.equal(pickMatch(res, 'It', 2017).id, 1);
  assert.equal(pickMatch([res[0]], 'It', 0), null);
});

test('fetchSimilar: falha não é guardada; sem recommendations usa similar', async () => {
  const seed = { kind: 'series', name: 'Dark (2017)' };
  assert.equal(await fetchSimilar(seed, 'k', async () => null), null);
  const urls = [];
  const get = async (u) => {
    urls.push(u);
    if (u.includes('/search/')) return { results: [{ id: 70523, name: 'Dark', first_air_date: '2017-12-01' }] };
    return { results: u.includes('/similar') ? [{ id: 1, name: '1899', original_name: '1899', first_air_date: '2022-11-17' }] : [] };
  };
  const e = await fetchSimilar(seed, 'k', get);
  assert.deepEqual(e.r, [{ id: 1, t: '1899', o: '1899', y: 2022 }]);
  assert.match(urls[0], /search\/tv\?.*query=Dark&first_air_date_year=2017$/);
});

test('fillSimilar: só busca o que falta e para quando a chave é recusada', async () => {
  const seeds = Array.from({ length: 25 }, (_, i) => ({ kind: 'movie', name: 'Filme ' + i }));
  let calls = 0;
  const cache = {};
  assert.equal(await fillSimilar(cache, seeds, 'k', { get: async () => (calls++, null) }), false);
  assert.ok(calls <= 5, String(calls));
  assert.deepEqual(cache, {});
  const get = async (u) => (calls++, { results: u.includes('/search/') ? [] : [] });
  await fillSimilar(cache, seeds, 'k', { get });
  assert.equal(Object.keys(cache).length, 25);
  calls = 0;
  assert.equal(await fillSimilar(cache, seeds, 'k', { get }), false);
  assert.equal(calls, 0);
});
