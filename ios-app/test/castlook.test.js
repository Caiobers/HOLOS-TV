import test from 'node:test';
import assert from 'node:assert/strict';
import { castLook, followTv, onTv } from '../src/lib/castlook.js';

test('nome da TV não repete "TV"', () => {
  assert.equal(onTv('TV Caio e Luana'), 'Na TV Caio e Luana');
  assert.equal(onTv('tv sala'), 'Na tv sala');
  assert.equal(onTv('Sala'), 'Na TV Sala');
  assert.equal(onTv('TVBox'), 'Na TV TVBox');
});

const ep = { type: 'series', id: '9', epId: '91', name: 'Hotel', epLabel: 'T1E1', epTitle: 'Chegada', img: 'p', wide: 'still' };

test('título, linha de baixo e imagem', () => {
  assert.deepEqual(castLook({ title: 'Hotel · T1E1 · Chegada', meta: ep }, null), { title: 'Hotel', sub: 'T1E1 · Chegada', img: 'still', poster: 'p', back: '' });
  const m = castLook({ title: 'Farol', meta: { type: 'movie', id: 1, img: 'p' } }, { info: { releasedate: '2025-05-02', genre: 'Drama', backdrop_path: ['b'] } });
  assert.equal(m.sub, '2025 · Drama');
  assert.equal(m.img, 'b');
});

test('a TV passa para o próximo episódio: o controle segue e o ponto do anterior não é estragado', () => {
  const s0 = { meta: ep, title: 'Hotel', sub: 'T1E1 · Chegada', img: 'still', poster: 'p', back: 'b', at: 1000 };
  // Antes de a TV abrir o título novo, ela ainda responde sobre o antigo.
  assert.equal(followTv(s0, { kind: 'movie', id: '7', title: 'Velho' }, 2000), 'old');
  const s1 = followTv(s0, { kind: 'episode', id: '91', title: 'Hotel' }, 3000);
  assert.equal(s1.seen, true);
  assert.equal(followTv(s1, { kind: 'episode', id: '91' }, 4000), null);
  const s2 = followTv(s1, { kind: 'episode', id: '92', title: 'Hotel', subtitle: 'T1 · E2  Neblina' }, 5000);
  assert.equal(s2.moved, true);
  assert.equal(s2.sub, 'T1E2 · Neblina');
  assert.equal(s2.img, 'b');
  assert.equal(followTv(s2, { kind: 'episode', id: '92', title: 'Hotel', subtitle: 'T1 · E2  Neblina' }, 6000), null);
  const s3 = followTv(s2, { kind: 'live', id: '5', title: 'Canal Um' }, 7000);
  assert.equal(s3.live, true);
  assert.equal(s3.img, '');
  const s4 = followTv(s3, { kind: 'episode', id: '91', title: 'Hotel' }, 8000);
  assert.equal(s4.moved, false);
  assert.equal(s4.live, undefined);
  assert.equal(s4.sub, 'T1E1 · Chegada');
});

test('Google Cast não diz o id: nada muda', () => assert.equal(followTv({ meta: ep }, { state: 'playing' }), null));
