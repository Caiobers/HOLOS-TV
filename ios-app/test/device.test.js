import test from 'node:test';
import assert from 'node:assert/strict';
import { deviceKind } from '../src/lib/device.js';

const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148';
const IPAD = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15';
const DROID = 'Mozilla/5.0 (Linux; Android 15; SM-X710; wv) AppleWebKit/537.36 Chrome/140 Safari/537.36';

test('iPhone e iPad continuam pelo user agent', () => {
  assert.equal(deviceKind({ ua: IPHONE }), 'phone');
  assert.equal(deviceKind({ ua: IPAD }), 'tablet');
});
test('no Android vale o que o aparelho responde', () => {
  for (const k of ['phone', 'tablet', 'tv']) assert.equal(deviceKind({ ua: DROID, native: k }), k);
});
test('Android sem a ponte: "Mobile" é celular, o resto continua como TV', () => {
  assert.equal(deviceKind({ ua: DROID.replace('Safari', 'Mobile Safari') }), 'phone');
  assert.equal(deviceKind({ ua: DROID }), 'tv');
});
test('prévia no navegador', () => {
  assert.equal(deviceKind({ ua: IPAD, search: '?tv=1' }), 'tv');
  assert.equal(deviceKind({ ua: IPAD, search: '?device=phone&os=android' }), 'phone');
});
