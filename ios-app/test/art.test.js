import test from 'node:test';
import assert from 'node:assert/strict';
import { findSynopsis, rankTmdb } from '../src/lib/art.js';

// Forma do TMDB; os textos são inventados.
const KR = { id: 1, name: 'Suits', original_name: '슈츠', first_air_date: '2018-04-25', vote_count: 40, overview: 'coreana', backdrop_path: '/kr.jpg' };
const US = { id: 2, name: 'Suits: Homens de Terno', original_name: 'Suits', first_air_date: '2011-06-23', vote_count: 5000, overview: 'americana', backdrop_path: '/us.jpg' };

test('mesmo nome: vale o nome original e o mais votado', () => {
  assert.equal(rankTmdb([KR, US], 'Suits')[0].x.id, 2);
});
test('o ano e a imagem do servidor decidem a favor da outra', () => {
  assert.equal(rankTmdb([US, KR], 'Suits', '2018')[0].x.id, 1);
  assert.equal(rankTmdb([US, KR], 'Suits', '', ['https://image.tmdb.org/t/p/w500/kr.jpg'])[0].x.id, 1);
});
test('sinopse: descarta a série com menos temporadas que o servidor', async () => {
  const store = {};
  globalThis.localStorage = { getItem: (k) => store[k] || null, setItem: (k, v) => (store[k] = v), removeItem: (k) => delete store[k] };
  const real = globalThis.fetch;
  globalThis.fetch = async (u) => ({
    ok: true,
    json: async () => (u.includes('/search/') ? { results: [{ ...KR, vote_count: 9999 }, US] } : { number_of_seasons: u.includes('/tv/2?') ? 9 : 1 }),
  });
  try {
    assert.equal(await findSynopsis('series:1', 'Suits', 'series', { tmdbKey: 'x', seasons: 9 }), 'americana');
  } finally {
    globalThis.fetch = real;
  }
});
