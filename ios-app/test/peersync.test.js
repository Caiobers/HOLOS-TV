import { test } from 'node:test';
import assert from 'node:assert/strict';

// Dois aparelhos no mesmo processo: duas cópias do lansync.js, ligadas por uma "rede" que faz o papel do HolosSync.swift.
const mem = new Map();
globalThis.localStorage = { getItem: (k) => mem.get(k) ?? null, setItem: (k, v) => mem.set(k, v), removeItem: (k) => mem.delete(k) };
Object.defineProperty(globalThis, 'navigator', { value: { userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)' }, configurable: true });
globalThis.document = { documentElement: { classList: { add() {} } } };
globalThis.webkit = { messageHandlers: { bridge: { postMessage() {} } } };
const net = {}; // nome do serviço → cópia do lansync.js que atende
let busy = false;
let down = false;
const served = [];
const wire = (x) => JSON.parse(JSON.stringify(x));
const native = {
  syncFind: () => ({ devices: down ? [] : Object.keys(net).map((id) => ({ id, name: id, kind: 'peer' })) }),
  syncRequest: ({ device, path, body }) => wire(net[device].answer(path, wire(body || {}), { busy })),
  syncServe: (o) => served.push(o.on),
  syncReply: () => {},
};
globalThis.Capacitor = {
  PluginHeaders: [{ name: 'VlcPlayer', methods: [...Object.keys(native).map((name) => ({ name, rtype: 'promise' })), { name: 'addListener', rtype: 'callback' }, { name: 'removeListener', rtype: 'promise' }] }],
  nativePromise: async (_p, m, o) => (native[m] ? native[m](o) : undefined),
  nativeCallback: () => 'cb',
};

const load = async (q) => {
  mem.delete('holos.sync'); // cada cópia sorteia o próprio id
  return import('../src/lib/lansync.js?' + q);
};
const A = await load('a');
const B = await load('b');
assert.notEqual(A.lanState().device, B.lanState().device);
net.A = A;
net.B = B;

const account = { user: 'caio', pass: '123' };
const makeHost = (prefix, names, acc = account) => {
  const data = {};
  const people = names.map((name, i) => ((data[prefix + i] = { myList: [], history: {}, ratings: {}, favs: [] }), { id: prefix + i, name }));
  return { data, account: acc, people, read: (id) => data[id], write: (id, fn) => (data[id] = fn(data[id])) };
};
const a = makeHost('a', ['Caio', 'Luana']);
const b = makeHost('b', ['Luana', 'Caio']); // ordem e ids diferentes: casa pelo nome
let shown = null;
A.serveSync(() => a);
B.serveSync(() => b, { onPin: (p) => (shown = p) });
const pair = async (pin, acc = account) => A.pairFinish((await A.findTvs())[0], pin, acc, a.people);

test('só fica visível na rede quando precisa', async () => {
  assert.deepEqual(served, []);
  const hide = B.showForPairing();
  hide();
  await new Promise((r) => setTimeout(r, 5));
  assert.deepEqual(served, [true, false]);
});

test('acha o outro aparelho e não a si mesmo', async () => {
  const f = await A.findTvs();
  assert.equal(f.length, 1);
  assert.equal(f[0].tvId, B.lanState().device);
  assert.equal(f[0].kind, 'ios');
});

test('sem parear, ninguém lê nada', () => {
  assert.equal(B.answer('/sync', { device: A.lanState().device, ts: Date.now(), payload: '{}', sig: 'x' }).error, 'unpaired');
});

test('código: recusa com vídeo aberto, código errado, conta diferente e tentativas demais', async () => {
  const [tv] = await A.findTvs();
  busy = true;
  await assert.rejects(A.pairStart(tv), /Feche o vídeo/);
  busy = false;
  await A.pairStart(tv);
  assert.match(shown, /^\d{6}$/);
  const good = shown;
  const bad = good === '111111' ? '222222' : '111111';
  await assert.rejects(pair(bad), /Código errado/);
  await assert.rejects(pair(good, { user: 'outro', pass: 'x' }), /contas diferentes/);
  assert.equal(shown, null); // o aviso some
  await assert.rejects(pair(good), /venceu/); // o código não vale duas vezes
  await A.pairStart(tv);
  const next = shown;
  const wrong = next === '111111' ? '222222' : '111111';
  for (let i = 0; i < 5; i++) await assert.rejects(pair(wrong), /errado/);
  await assert.rejects(pair(next), /Muitas tentativas/);
  await A.pairStart(tv);
  B.cancelPin(); // fechou o aviso
  await assert.rejects(pair(shown), /venceu/);
  assert.deepEqual(A.lanState().tvs, {});
  assert.deepEqual(B.lanState().tvs, {});
});

test('pareia uma vez e sincroniza nos dois sentidos, pessoa por pessoa', async () => {
  const [tv] = await A.findTvs();
  await A.pairStart(tv);
  await pair(shown);
  const t = Date.now() - 5000;
  a.data.a0 = { ...a.data.a0, myList: ['movie:1'], listAt: { 'movie:1': t } }; // Caio no A
  b.data.b1 = { ...b.data.b1, myList: ['series:2'], listAt: { 'series:2': t }, history: { 'movie:9': { key: 'movie:9', name: 'Filme', pos: 60, dur: 600, at: t } } };
  b.data.b0 = { ...b.data.b0, favs: ['7'], favAt: { 7: t } }; // Luana no B
  const r = await A.syncNow(a, { manual: true });
  assert.deepEqual(r.synced, ['iPhone']);
  for (const p of [a.data.a0, b.data.b1]) {
    assert.deepEqual([...p.myList].sort(), ['movie:1', 'series:2']);
    assert.equal(p.history['movie:9'].pos, 60);
    assert.deepEqual(p.favs, []);
  }
  assert.deepEqual(a.data.a1.favs, ['7']);
  // Agora é o B que pede, sem parear de novo; a remoção também passa.
  b.data.b1 = B.markDel({ ...b.data.b1, myList: ['series:2'] }, 'list', 'movie:1');
  assert.deepEqual((await B.syncNow(b)).synced, ['iPhone']);
  assert.deepEqual(a.data.a0.myList, ['series:2']);
  assert.ok(A.lastSync(A.lanState().tvs) > 0 && B.lastSync(B.lanState().tvs) > 0);
});

test('os dois pedindo ao mesmo tempo terminam iguais', async () => {
  const t = Date.now();
  a.data.a0 = { ...a.data.a0, myList: ['movie:3', ...a.data.a0.myList], listAt: { ...a.data.a0.listAt, 'movie:3': t } };
  b.data.b1 = { ...b.data.b1, myList: ['movie:4', ...b.data.b1.myList], listAt: { ...b.data.b1.listAt, 'movie:4': t } };
  await Promise.all([A.syncNow(a), B.syncNow(b)]);
  assert.deepEqual([...a.data.a0.myList].sort(), ['movie:3', 'movie:4', 'series:2']);
  assert.deepEqual([...b.data.b1.myList].sort(), ['movie:3', 'movie:4', 'series:2']);
});

test('"Sincronizar sozinho" desligado no outro: só atende o botão, sem mostrar erro', async () => {
  B.setAuto(false);
  const r = await A.syncNow(a);
  assert.deepEqual([r.synced, r.errors], [[], []]);
  assert.equal((await A.syncNow(a, { manual: true })).synced.length, 1);
  B.setAuto(true);
});

test('assinatura errada, conta trocada e relógio muito diferente são recusados', async () => {
  const id = A.lanState().device;
  const key = A.hmac(A.acctHash(account), A.lanState().tvs[B.lanState().device].seed);
  const ask = (ts, payload, k = key) => B.answer('/sync', { device: id, ts, payload, sig: A.hmac(k, ts + '\n' + payload) });
  assert.equal(ask(Date.now(), '{}', 'outra').error, 'sig');
  assert.match(ask(Date.now() - 31 * 60000, '{}').error, /relógio/);
  a.account = { user: 'caio', pass: 'nova' };
  await A.syncNow(a, { manual: true });
  assert.match(A.lanState().msg, /O iPhone está com outra conta/);
  a.account = account;
});

test('foto de perfil: vale a mais nova, inclusive removida; versão antiga continua funcionando', async () => {
  const J = 'data:image/jpeg;base64,';
  for (const h of [a, b])
    h.setPhoto = (id, photo, photoAt) => (h.people = h.people.map((p) => (p.id === id ? { ...p, photo, photoAt } : p)));
  const of = (h, name) => h.people.find((p) => p.name === name);
  const put = (h, name, photo, at) => h.setPhoto(of(h, name).id, photo, at);
  const go = async () => (assert.deepEqual((await A.syncNow(a, { manual: true })).errors, []), await B.syncNow(b, { manual: true }));
  put(a, 'Caio', J + 'AA', 1000); // daqui para lá
  put(b, 'Luana', J + 'BB', 1000); // de lá para cá
  await A.syncNow(a, { manual: true });
  assert.equal(of(b, 'Caio').photo, J + 'AA');
  assert.equal(of(a, 'Luana').photo, J + 'BB');
  put(b, 'Caio', '', 2000); // removida depois
  await go();
  assert.equal(of(a, 'Caio').photo, '');
  put(a, 'Luana', J + 'ZZ', undefined); // fotos de antes desta versão, diferentes: ficam iguais
  put(b, 'Luana', J + 'YY', undefined);
  await go();
  assert.equal(of(a, 'Luana').photo, J + 'ZZ');
  assert.equal(of(b, 'Luana').photo, J + 'ZZ');
  put(a, 'Luana', 'https://x/y.png', 9e12); // só imagem embutida entra
  await A.syncNow(a, { manual: true });
  assert.equal(of(b, 'Luana').photo, J + 'ZZ');
  delete b.setPhoto;
  put(a, 'Luana', J + 'CC', 5000);
  assert.deepEqual((await A.syncNow(a, { manual: true })).errors, []);
  assert.equal(of(b, 'Luana').photo, J + 'ZZ');
});

test('fora da rede e esquecido: as mensagens falam do aparelho, não da TV', async () => {
  down = true;
  await A.syncNow(a, { manual: true });
  assert.match(A.lanState().msg, /Não achei o iPhone\. Abra o Holos TV nele/);
  down = false;
  B.forgetTv(A.lanState().device);
  await A.syncNow(a, { manual: true });
  assert.match(A.lanState().msg, /O iPhone esqueceu este iPhone\. Pareie de novo/);
});
