import test from 'node:test';
import assert from 'node:assert/strict';
import { continueList, dismissNext, keepDur, nextToWatch } from '../src/lib/continue.js';

// lansync.js lê o localStorage ao carregar.
globalThis.localStorage = { getItem: () => null, setItem() {}, removeItem() {} };
const { applyDoc, toDoc } = await import('../src/lib/lansync.js');

const isFinished = (h) => !!h && (h.done != null ? !!h.done : !!h.dur && h.pos / h.dur >= 0.91);
const ep = (season, episode) => ({ id: `${season}0${episode}`, title: `Cap ${episode}`, season, episode, ext: 'mkv', img: `s${season}e${episode}.jpg` });
const seasons = [
  { n: '1', eps: [ep(1, 1), ep(1, 2), ep(1, 3)] },
  { n: '2', eps: [ep(2, 1)] },
];
const watched = (e, pos = 1000, at = 50) => ({
  key: 'series:7', type: 'series', id: '7', name: 'Dark', img: 'p.jpg', wide: e.img, epId: e.id, epLabel: `T${e.season}E${e.episode}`,
  epTitle: e.title, ext: e.ext, season: e.season, episode: e.episode, pos, dur: 1000, at,
});
const END = { pos: 1000, dur: 1000 };
const list = (history, info = { 7: seasons }) => continueList({ history }, info, isFinished);

test('terminou o episódio: o próximo entra no lugar, do começo', () => {
  const [x, ...rest] = list({ 'series:7': watched(ep(1, 1)), 'ep:101': END });
  assert.equal(rest.length, 0);
  assert.deepEqual(
    [x.key, x.epId, x.epLabel, x.epTitle, x.season, x.episode, x.ext, x.wide, x.pos, x.dur, x.next],
    ['series:7', '102', 'T1E2', 'Cap 2', 1, 2, 'mkv', 's1e2.jpg', 0, 0, true],
  );
});

test('fim da temporada: passa para a seguinte; fim da série: sai da fileira', () => {
  assert.equal(list({ 'series:7': watched(ep(1, 3)) })[0].epLabel, 'T2E1');
  assert.deepEqual(list({ 'series:7': watched(ep(2, 1)) }), []);
});

test('episódio pela metade continua igual, e a ordem é a do último assistido', () => {
  const movie = { key: 'movie:1', type: 'movie', id: '1', pos: 10, dur: 100, at: 60 };
  const half = watched(ep(1, 2), 300);
  assert.deepEqual(list({ 'series:7': half }), [half]);
  assert.deepEqual(list({ 'series:7': watched(ep(1, 1)), 'movie:1': movie }).map((x) => x.key), ['movie:1', 'series:7']);
  assert.deepEqual(list({ 'series:7': watched(ep(1, 1), 1000, 70), 'movie:1': movie }).map((x) => x.key), ['series:7', 'movie:1']);
});

test('pula os já vistos e retoma o que já tinha começado', () => {
  assert.equal(list({ 'series:7': watched(ep(1, 1)), 'ep:102': { done: true } })[0].epId, '103');
  const [x] = list({ 'series:7': watched(ep(1, 1)), 'ep:102': { pos: 200, dur: 1000 } });
  assert.deepEqual([x.epId, x.pos, x.dur], ['102', 200, 1000]);
});

test('o provedor trocou o id do episódio: acha por temporada e número', () => {
  assert.equal(nextToWatch(seasons, { epId: 'velho', season: 1, episode: 2 }, {}, isFinished).id, '103');
});

test('sem a ficha da série não inventa episódio; filme visto não volta', () => {
  assert.deepEqual(list({ 'series:7': watched(ep(1, 1)) }, {}), []);
  assert.deepEqual(list({ 'movie:1': { key: 'movie:1', type: 'movie', pos: 99, dur: 100, at: 1 } }), []);
});

test('remover o próximo da fileira mantém o episódio visto, e a série volta ao terminar outro', () => {
  const d = { history: { 'series:7': watched(ep(1, 1)), 'ep:101': END } };
  dismissNext(d, 'series:7');
  assert.deepEqual(list(d.history), []);
  assert.deepEqual(d.history['ep:101'], END);
  d.history['series:7'] = { ...d.history['series:7'], ...watched(ep(1, 2)) };
  assert.equal(list(d.history)[0].epId, '103');
});

test('sincronização: nada do próximo episódio vai para a TV, e episódio terminado na TV traz o próximo aqui', () => {
  const d = { history: { 'series:7': watched(ep(1, 1)), 'ep:101': { ...END, at: 50 } } };
  const before = JSON.stringify(toDoc(d));
  list(d.history);
  dismissNext(d, 'series:7');
  assert.equal(JSON.stringify(toDoc(d)), before);

  const tv = { hist: { 'ep:102': { t: 90, pos: 1000, dur: 1000, series: '7', name: 'Dark', s: 1, e: 2, ext: 'mkv' } }, seen: { 'ep:102': 90 } };
  const [x] = list(applyDoc(d, tv).history);
  assert.deepEqual([x.epId, x.at, x.next], ['103', 90, true]);
});

test('sair com o vídeo travado (sem duração) mantém a duração conhecida do mesmo episódio ou filme', () => {
  const m5 = { key: 'series:7', epId: '105' };
  assert.equal(keepDur({ 'ep:105': { pos: 600, dur: 3000 } }, m5, 0), 3000);
  assert.equal(keepDur({ 'series:7': { epId: '104', dur: 2000 } }, m5, 0), 0);
  assert.equal(keepDur({ 'series:7': { epId: '105', dur: 2000 } }, m5, 0), 2000);
  assert.equal(keepDur({ 'movie:1': { dur: 5400 } }, { key: 'movie:1' }, 0), 5400);
  assert.equal(keepDur({ 'ep:105': { dur: 3000 } }, m5, 3100), 3100);
});
