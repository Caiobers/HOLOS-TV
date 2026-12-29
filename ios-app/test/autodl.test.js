import { test } from 'node:test';
import assert from 'node:assert/strict';
import { autoDlMode, createAutoDl, nextToDownload } from '../src/lib/autodl.js';

const seasons = [{ n: '1', eps: [{ id: '1' }, { id: '2' }] }, { n: '2', eps: [{ id: '3' }] }];

function setup({ mode = 'wifi', wifi = true, free = true, state = {} } = {}) {
  const s = { mode, wifi, free, state, t: 1e6 };
  const set = (k, status) => (s.state = { ...s.state, [k]: { ...s.state[k], status } });
  const store = {
    all: () => s.state,
    wait: (k) => set(k, 'waiting'),
    start: (k) => set(k, 'queued'),
    drop: (k) => ((s.state = { ...s.state }), delete s.state[k]),
    add: (e) => (s.state = { ...s.state, [e.key]: e }),
  };
  s.dl = createAutoDl({ store, mode: () => s.mode, wifi: async () => s.wifi, free: () => s.free, now: () => s.t });
  s.st = (k) => s.state[k] && s.state[k].status;
  return s;
}

test('próximo a baixar pula os vistos e passa de temporada', () => {
  assert.equal(nextToDownload(seasons, '1', () => false).id, '2');
  assert.equal(nextToDownload(seasons, '1', (id) => id === '2').id, '3');
  assert.equal(nextToDownload(seasons, '3', () => false), null);
  assert.equal(nextToDownload(seasons, '99', () => false), null);
});

test('padrão é só no Wi-Fi', () => {
  assert.equal(autoDlMode({}), 'wifi');
  assert.equal(autoDlMode({ autoDl: 'any' }), 'any');
  assert.equal(autoDlMode({ autoDl: 'x' }), 'wifi');
});

test('no Wi-Fi começa na hora; nos dados móveis espera o Wi-Fi voltar', async () => {
  const a = setup();
  await a.dl.ensure({ key: 'ep:2' });
  assert.equal(a.st('ep:2'), 'queued');
  const b = setup({ wifi: false });
  await b.dl.ensure({ key: 'ep:2' });
  assert.equal(b.st('ep:2'), 'waiting');
  b.wifi = true;
  await b.dl.kick();
  assert.equal(b.st('ep:2'), 'queued');
});

test('com dados liberados não depende do Wi-Fi; desligado não baixa e limpa a espera', async () => {
  const a = setup({ mode: 'any', wifi: false });
  await a.dl.ensure({ key: 'ep:2' });
  assert.equal(a.st('ep:2'), 'queued');
  const b = setup({ mode: 'off', state: { 'ep:9': { key: 'ep:9', auto: true, status: 'waiting' } } });
  assert.equal(await b.dl.ensure({ key: 'ep:2' }), false);
  await b.dl.kick();
  assert.deepEqual(b.state, {});
});

test('perdeu o Wi-Fi no meio: para o automático e não mexe no pedido à mão', async () => {
  const s = setup({ state: { a: { key: 'a', auto: true, status: 'downloading' }, m: { key: 'm', status: 'downloading' } } });
  s.wifi = false;
  await s.dl.tick();
  assert.equal(s.st('a'), 'waiting');
  assert.equal(s.st('m'), 'downloading');
});

test('confere a rede no máximo a cada 5 s', async () => {
  const s = setup({ state: { a: { key: 'a', auto: true, status: 'downloading' } } });
  await s.dl.tick();
  s.wifi = false;
  s.t += 1000;
  await s.dl.tick();
  assert.equal(s.st('a'), 'downloading');
  s.t += 5000;
  await s.dl.tick();
  assert.equal(s.st('a'), 'waiting');
});

test('conta ocupada com outro vídeo segura o automático', async () => {
  const s = setup({ free: false });
  await s.dl.ensure({ key: 'ep:2' });
  assert.equal(s.st('ep:2'), 'waiting');
});

test('já baixado ou pedido não repete; tocar pela internet desiste do automático pela metade', async () => {
  const s = setup({ state: { 'ep:2': { key: 'ep:2', status: 'done' }, 'ep:3': { key: 'ep:3', auto: true, status: 'downloading' }, 'ep:4': { key: 'ep:4', status: 'downloading' } } });
  assert.equal(await s.dl.ensure({ key: 'ep:2' }), false);
  s.dl.takeOver('ep:3');
  s.dl.takeOver('ep:4');
  s.dl.takeOver('ep:2');
  assert.deepEqual(Object.keys(s.state), ['ep:2', 'ep:4']);
});
