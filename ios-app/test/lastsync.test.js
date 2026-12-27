import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fmtSince, fmtStamp } from '../src/lib/since.js';

const at = (d, h, m = 0) => new Date(2026, 11, d, h, m).getTime();
const now = at(27, 0, 40);

test('tempo desde a última sincronização usa o dia do calendário', () => {
  assert.equal(fmtSince(now - 30e3, now), 'agora mesmo');
  assert.equal(fmtSince(now - 5 * 60e3, now), 'há 5 min');
  assert.equal(fmtSince(at(26, 23, 50), now), 'há 50 min'); // virou o dia, mas foi há pouco
  assert.equal(fmtSince(at(27, 9), at(27, 21)), 'há 12 h');
  assert.equal(fmtSince(at(26, 21), now), 'ontem');
  assert.equal(fmtSince(at(24, 21, 40), now), 'há 3 dias');
});

test('data e hora completas', () => {
  assert.equal(fmtStamp(at(24, 9, 5)), '24/12/2026 às 09:05');
});
