import { test } from 'node:test';
import assert from 'node:assert/strict';

// App nativo simulado: Capacitor em "ios" e uma TV falsa atrás do plugin VlcPlayer.
const mem = new Map();
globalThis.localStorage = { getItem: (k) => mem.get(k) ?? null, setItem: (k, v) => mem.set(k, v), removeItem: (k) => mem.delete(k) };
Object.defineProperty(globalThis, 'navigator', { value: { userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)' }, configurable: true });
globalThis.document = { documentElement: { classList: { add() {} } } };
globalThis.webkit = { messageHandlers: { bridge: { postMessage() {} } } };
let tvOn = true;
let hasKey = null;
const SEED = 'ab'.repeat(32);
const DOC = { list: { 'movie:1': Date.now() }, favs: {}, hist: {}, seen: {}, rate: {}, del: {} };
const tv = {
  syncFind: () => ({ devices: tvOn ? [{ id: 'holos:TV', name: 'TV Sala', kind: 'holos' }] : [] }),
  syncRequest: ({ path, body }) => {
    if (path === '/info') return { app: 'holos', id: 'tv1', name: 'TV Sala', sync: 1 };
    if (path === '/sync/pair') {
      if (body.pin === '000000') return { ok: false, error: 'O iPad e a TV estão com contas diferentes.' };
      return { ok: true, tv: 'tv1', name: 'TV Sala', seed: SEED, people: [{ id: 'u1', name: 'Caio' }] };
    }
    const people = JSON.parse(body.payload).people.map((p) => ({ tv: p.tv, doc: DOC }));
    const payload = JSON.stringify({ people, tvPeople: [{ id: 'u1', name: 'Caio' }], name: 'TV Sala' });
    return { ok: true, ts: 1, payload, sig: hasKey(1 + '\n' + payload) };
  },
};
globalThis.Capacitor = {
  PluginHeaders: [{ name: 'VlcPlayer', methods: Object.keys(tv).map((name) => ({ name, rtype: 'promise' })) }],
  nativePromise: async (_p, m, o) => tv[m](o),
};

const L = await import('../src/lib/lansync.js');
const account = { user: 'caio', pass: '123' };
hasKey = (m) => L.hmac(L.hmac(L.acctHash(account), SEED), m);
const makeHost = (name) => {
  const data = { p1: { myList: [], history: {}, ratings: {}, favs: [] } };
  return { data, account, people: [{ id: 'p1', name }], read: (id) => data[id], write: (id, fn) => (data[id] = fn(data[id])) };
};

test('sincroniza logo depois de parear, mesmo tendo tentado sozinho antes sem TV pareada', async () => {
  const host = makeHost('Caio');
  assert.equal((await L.syncNow(host)).none, true); // 4 s depois de abrir, ainda sem TV
  await L.pairFinish({ device: 'holos:TV', name: 'TV Sala' }, '123456', account);
  const r = await L.syncNow(host, { manual: true });
  assert.deepEqual(r.synced, ['TV Sala']);
  assert.deepEqual(host.data.p1.myList, ['movie:1']);
});

test('nenhuma pessoa com o mesmo nome na TV: avisa em vez de dizer que sincronizou', async () => {
  const host = makeHost('Outro');
  const r = await L.syncNow(host, { manual: true });
  assert.deepEqual(r.synced, []);
  assert.match(L.lanState().msg, /Parear usuários/);
  assert.deepEqual(host.data.p1.myList, []);
});

test('no iPhone as mensagens dizem iPhone', async () => {
  await assert.rejects(L.pairFinish({ device: 'holos:TV', name: 'TV Sala' }, '000000', account), /^Error: O iPhone e a TV/);
  tvOn = false;
  await L.syncNow(makeHost('Caio'), { manual: true });
  assert.match(L.lanState().msg, /Rede local/);
  tvOn = true;
});

test('TV fora do ar: a última vez que deu certo continua guardada', async () => {
  tvOn = true;
  const host = makeHost('Caio');
  await L.syncNow(host, { manual: true });
  const last = L.lastSync(L.lanState().tvs);
  assert.ok(Date.now() - last < 5000);
  assert.equal(L.lanState().ok, true);
  tvOn = false;
  await L.syncNow(host, { manual: true });
  assert.equal(L.lanState().ok, false);
  assert.match(L.lanState().msg, /Não achei a TV/);
  assert.equal(L.lastSync(L.lanState().tvs), last);
  assert.equal(L.lastSync({}), 0);
});

test('título mandado para a TV leva a pessoa e o par dela em cada TV', async () => {
  const { castPerson, tvUserFor } = await import('../src/lib/lansync.js');
  assert.deepEqual(castPerson(null), {});
  assert.equal(castPerson({ id: 'caio', name: 'Caio' }).person.name, 'Caio');
  assert.equal(tvUserFor({ people: [{ id: 'u1', name: 'caio' }], map: {} }, { id: 'caio', name: 'Caio' }), 'u1');
});
