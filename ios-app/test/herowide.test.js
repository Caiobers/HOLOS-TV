import test from 'node:test';
import assert from 'node:assert/strict';

const mem = new Map();
globalThis.localStorage = { getItem: (k) => (mem.has(k) ? mem.get(k) : null), setItem: (k, v) => mem.set(k, String(v)), removeItem: (k) => mem.delete(k) };
const { searchWide, wideStore } = await import('../src/lib/herowide.js');

const it = { type: 'movie', id: '1', name: 'Pantera Negra', group: 'movie:1', versions: [{ id: '1' }, { id: '2' }] };
const api = (byId) => ({ vodInfo: async (id) => ({ info: byId[id] || {} }) });
const check = async (u) => (u.startsWith('dead') ? null : u.startsWith('wide'));
const none = async () => [];

test('usa o fundo de outra versão quando a primeira só tem pôster', async () => {
  const r = await searchWide({ api: api({ 1: { backdrop_path: ['poster1'], movie_image: 'poster2' }, 2: { backdrop_path: ['wide2'] } }), it, check, find: none });
  assert.deepEqual(r, { url: 'wide2', sure: true });
});

test('a larga escolhida à mão vem primeiro; a guardada, depois das do servidor', async () => {
  const a = api({ 2: { backdrop_path: 'wide2' } });
  assert.equal((await searchWide({ api: a, it, art: { manual: true, wide: 'wideM' }, check, find: none })).url, 'wideM');
  assert.equal((await searchWide({ api: a, it, art: { wide: 'wideG' }, check, find: none })).url, 'wide2');
  assert.equal((await searchWide({ api: api({}), it, art: { wide: 'wideG' }, check, find: none })).url, 'wideG');
});

test('capa em pé escolhida à mão não impede a imagem larga; sem nada no servidor, vai às fontes de capa', async () => {
  let asked;
  const find = async (name, type, o) => ((asked = [name, type, o]), [{ src: 'Apple', img: 'p', score: 5 }, { src: 'TMDB', img: 'p', wide: 'wideT', score: 5 }]);
  const r = await searchWide({ api: api({ 1: { releasedate: '2018-02-15' } }), it, art: { manual: true, img: 'p' }, tmdbKey: 'k', check, find });
  assert.equal(r.url, 'wideT');
  assert.deepEqual(asked, ['Pantera Negra', 'movie', { year: '2018', tmdbKey: 'k' }]);
});

test('outro título com nome diferente não empresta a imagem', async () => {
  const find = async () => [{ src: 'TMDB', img: 'p', wide: 'wideX', score: 1 }];
  assert.equal((await searchWide({ api: api({}), it, check, find })).url, '');
});

test('"não tem" só fica guardado quando tudo respondeu, e é refeito com a chave do TMDB', async () => {
  let now = 1000;
  let res = { url: '', sure: false };
  let n = 0;
  const mk = () => wideStore({ now: () => now, online: () => true, search: async () => (n++, res) });
  let s = mk();
  assert.equal(s.get(it), undefined);
  await s.load({ it });
  assert.equal(s.get(it), '');
  s.retry();
  assert.equal(s.get(it), undefined);
  res = { url: '', sure: true };
  await s.load({ it });
  s = mk(); // app aberto de novo
  assert.equal(s.get(it), '');
  assert.equal(s.get(it, null, 'chave'), undefined);
  now += 4 * 864e5;
  assert.equal(s.get(it), undefined);
  res = { url: 'wide1', sure: true };
  assert.equal(await s.load({ it }), 'wide1');
  assert.equal(await s.load({ it }), 'wide1');
  assert.equal(n, 3);
  assert.equal(s.get({ ...it, id: '2' }), 'wide1'); // vale para as outras versões
  assert.equal(s.get(it, { manual: true, wide: 'wideM' }), undefined); // trocou à mão: procura de novo
  s.drop(it);
  assert.equal(s.get(it), undefined);
});
