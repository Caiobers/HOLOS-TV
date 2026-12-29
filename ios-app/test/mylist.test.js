import test from 'node:test';
import assert from 'node:assert/strict';
import { doneSeriesKeys, isSeriesDone, myListKeys } from '../src/lib/mylist.js';

const isFinished = (h) => !!h && (h.done != null ? !!h.done : !!h.dur && h.pos / h.dur >= 0.91);
const ep = (season, episode) => ({ id: `${season}0${episode}`, title: `Cap ${episode}`, season, episode });
const seasons = [
  { n: '1', eps: [ep(1, 1), ep(1, 2), ep(1, 3)] },
  { n: '2', eps: [ep(2, 1)] },
];
const watched = (e, pos = 1000, at = 50) => ({ key: 'series:7', type: 'series', id: '7', epId: e.id, season: e.season, episode: e.episode, pos, dur: 1000, at });
const END = { pos: 1000, dur: 1000 };
const keysOf = (p, info = { 7: seasons }) => myListKeys(p, doneSeriesKeys(p, info, isFinished));
const person = (history, extra = {}) => ({ myList: ['series:7', 'series:8', 'movie:1'], listAt: { 'series:7': 10, 'series:8': 20, 'movie:1': 30 }, history, ...extra });

test('Minha Lista: a série terminada vai para o fim, mesmo sendo a última assistida', () => {
  assert.deepEqual(keysOf(person({ 'series:7': watched(ep(1, 1)) })), ['series:7', 'movie:1', 'series:8']);
  assert.deepEqual(keysOf(person({ 'series:7': watched(ep(2, 1)) })), ['movie:1', 'series:8', 'series:7']);
});

test('Minha Lista: episódio novo ou revendo pela metade, a série volta ao lugar normal', () => {
  const more = [...seasons, { n: '3', eps: [ep(3, 1)] }];
  assert.equal(keysOf(person({ 'series:7': watched(ep(2, 1)) }), { 7: more })[0], 'series:7');
  const all = { 'ep:101': END, 'ep:102': END, 'ep:103': END, 'ep:201': END };
  assert.equal(keysOf(person({ ...all, 'series:7': watched(ep(1, 1), 300) }))[0], 'series:7');
  assert.equal(keysOf(person({ ...all, 'series:7': watched(ep(1, 1)) })).at(-1), 'series:7');
});

test('série terminada: tudo marcado à mão conta; sem a ficha ou com episódio fora dela, não', () => {
  const hand = Object.fromEntries(['101', '102', '103', '201'].map((id) => ['ep:' + id, { done: true, series: '7' }]));
  assert.equal(isSeriesDone(seasons, undefined, hand, isFinished), true);
  assert.equal(isSeriesDone(seasons, undefined, { ...hand, 'ep:201': { done: false } }, isFinished), false);
  assert.equal(isSeriesDone(seasons, { ...watched(ep(9, 9)) }, {}, isFinished), false);
  assert.equal(isSeriesDone([], watched(ep(2, 1)), {}, isFinished), false);
  assert.equal(doneSeriesKeys(person({ 'series:7': watched(ep(2, 1)) }), {}, isFinished).size, 0);
});

test('várias terminadas: no fim, a terminada por último vem antes', () => {
  const s8 = { ...watched(ep(2, 1), 1000, 90), key: 'series:8', id: '8' };
  assert.deepEqual(keysOf(person({ 'series:7': watched(ep(2, 1)), 'series:8': s8 }), { 7: seasons, 8: seasons }), ['movie:1', 'series:8', 'series:7']);
});
