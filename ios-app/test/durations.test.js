import test from 'node:test';
import assert from 'node:assert/strict';
import { createReader, seasonSummary } from '../src/lib/durations.js';

const store = (init = {}) => {
  const m = new Map(Object.entries(init));
  return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, v) };
};
const ep = (id, dur = '') => ({ id, dur });
const make = (o = {}) => {
  const asked = [];
  const r = createReader({
    probe: async (e) => (asked.push(e.id), 1200),
    online: async () => true, canBack: async () => true, storage: store(), rest: 0, ...o,
  });
  return { r, asked };
};
const src = (...eps) => async () => eps;

test('lê todas as séries da lista e pula o que já tem tempo', async () => {
  const { r, asked } = make({ storage: store({ 'holos.epdur': '{"2":900}' }) });
  r.setSources([src(ep('1'), ep('2'), ep('3', '00:40:00')), src(ep('4'))]);
  await r.kick();
  assert.deepEqual(asked, ['1', '4']);
  assert.deepEqual(r.get(), { 1: 1200, 2: 900, 4: 1200 });
});

test('a série aberta passa na frente', async () => {
  const asked = [];
  let r;
  const probe = async (e) => {
    asked.push(e.id);
    if (e.id === '1') r.focus([ep('9')]);
    return 60;
  };
  ({ r } = make({ probe }));
  r.setSources([src(ep('1'), ep('2'))]);
  await r.kick();
  assert.deepEqual(asked, ['1', '9', '2']);
});

test('fora do Wi-Fi só lê a série aberta', async () => {
  const { r, asked } = make({ canBack: async () => false });
  r.setSources([src(ep('1'))]);
  r.focus([ep('2')]);
  await r.kick();
  await r.kick();
  assert.deepEqual(asked, ['2']);
});

test('player aberto cancela a leitura sem marcar falha e retoma depois', async () => {
  let stop;
  let n = 0;
  const storage = store();
  const probe = () => (++n === 1 ? new Promise((_, no) => (stop = () => no(new Error('cancelado')))) : Promise.resolve(60));
  const { r } = make({ probe, cancel: () => stop(), storage });
  r.focus([ep('1')]);
  await new Promise((ok) => setTimeout(ok, 5));
  await r.whilePlaying(async () => {
    await new Promise((ok) => setTimeout(ok, 5));
    assert.equal(n, 1);
  });
  await new Promise((ok) => setTimeout(ok, 5));
  assert.deepEqual(r.get(), { 1: 60 });
  assert.equal(storage.getItem('holos.epdurFail'), null);
});

test('falha do vídeo só é tentada de novo dias depois; servidor fora não conta como falha', async () => {
  let t = 1e12;
  let up = true;
  const asked = [];
  const { r } = make({ probe: async (e) => (asked.push(e.id), 0), online: async () => up, now: () => t });
  const go = () => (r.setSources([src(ep('1'))]), r.kick());
  await go();
  await go();
  assert.equal(asked.length, 1);
  t += 4 * 86400000;
  up = false;
  await go();
  up = true;
  await r.kick();
  assert.equal(asked.length, 3);
});

test('outra conta começa do zero', () => {
  const { r } = make({ storage: store({ 'holos.epdur': '{"2":900}' }) });
  r.setAccount('a');
  assert.deepEqual(r.get(), { 2: 900 });
  r.setAccount('b');
  assert.deepEqual(r.get(), {});
});

test('soma da temporada só com o tempo de todos', () => {
  const eps = [ep('1'), ep('2')];
  assert.equal(seasonSummary(eps, () => 2700), '2 episódios · 1h 30 min');
  assert.equal(seasonSummary(eps, (e) => (e.id === '1' ? 2700 : 0)), '2 episódios');
  assert.equal(seasonSummary([ep('1')], () => 2700), '1 episódio · 45 min');
});
