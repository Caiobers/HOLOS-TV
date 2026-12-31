import { test } from 'node:test';
import assert from 'node:assert/strict';
import { epName, groupTitles, parseTitle, versionLabel } from '../src/lib/titles.js';
const T = (n) => parseTitle(n).title;
test('marcas saem', () => {
  for (const [a, b, v] of [
    ['Duna [L]', 'Duna', 'Legendado'], ['Duna 4K HDR', 'Duna', '4K · HDR'], ['Duna (Cinema)', 'Duna', 'Cinema'], ['Duna Legendado', 'Duna', 'Legendado'],
    ['Duna (2021) [4K] Dublado', 'Duna (2021)', 'Dublado · 4K'], ['Duna 4K (2021)', 'Duna (2021)', '4K'], ['Duna - 4K', 'Duna', '4K'], ['[4K] Duna', 'Duna', '4K'],
    ['Duna 4K Cinema', 'Duna', 'Cinema · 4K'], ['Duna [HDR/4K] [L]', 'Duna', 'Legendado · 4K · HDR'], ['Cinema 4K', 'Cinema', '4K'], ['Cinema Paradiso [L]', 'Cinema Paradiso', 'Legendado'],
  ]) assert.deepEqual([T(a), versionLabel(parseTitle(a))], [b, v], a);
});
test('nomes de verdade ficam inteiros', () => {
  for (const n of ['Cinema Paradiso', 'Cinema', 'O Legendado', 'Dublado', 'Identidade Nacional', 'Noite no Cinema', '1984', '1984 (1956)', '(1984)', 'Blade Runner 2049', '2012', '(500) Dias com Ela (2009)', 'Duna (Parte 2)', 'Duna [Versão Estendida]', 'Era Uma Vez... [D]o', 'Dual', '4K', 'E.T.', '[REC]', 'Plano B'])
    assert.deepEqual([T(n), parseTitle(n).tags], [n, []], n);
});
test('avisos do servidor entre parênteses saem do título', () => {
  for (const n of ['Duna (Lançamento)', 'Duna [LANÇAMENTO]', 'Duna (Lancamento) 4K', 'Duna (Hybrid)', 'Duna [4K Hybrid]', '(Lançamento) Duna']) assert.equal(T(n), 'Duna', n);
  assert.equal(T('Duna (2021) (Lançamento) (Hybrid)'), 'Duna (2021)');
  for (const n of ['Lançamento', 'O Lançamento', 'Hybrid', 'Hybrid Theory', 'Duna (O Lançamento do Livro)']) assert.equal(T(n), n);
  assert.deepEqual([parseTitle('Duna (Lançamento)').tags, parseTitle('Duna (Hybrid)').tags], [[], ['Hybrid']]);
});
test('junta só título e ano iguais', () => {
  const g = (...n) => groupTitles(n.map((name) => ({ name }))).map((x) => x.map((i) => i.name));
  assert.deepEqual(g('Duna (1984)', 'Duna (2021)', 'Duna (2021) [L]', 'Duna 4K'), [['Duna (1984)'], ['Duna (2021)', 'Duna (2021) [L]'], ['Duna 4K']]);
  assert.deepEqual(g('Duna (2021)', 'Duna 4K'), [['Duna (2021)', 'Duna 4K']]);
  assert.equal(g('1984', '1984 (1956)', '1984 (1984) [L]').length, 3);
  assert.equal(g('Duna', 'Duna (Parte 2)', 'Duna 2').length, 3);
});
test('sem ano e sem marca que diferencie, só a mesma capa junta', () => {
  const g = (...n) => groupTitles(n.map(([name, img]) => ({ name, img }))).map((x) => x.length);
  assert.deepEqual(g(['Suits', 'a.jpg'], ['Suits', 'b.jpg']), [1, 1]);
  assert.deepEqual(g(['Suits', 'a.jpg'], ['Suits (2019)', 'b.jpg']), [1, 1]);
  assert.deepEqual(g(['Suits', 'http://x/w185/a.jpg'], ['Suits', 'http://x/w500/a.jpg']), [2]);
  // Duas possíveis: a legendada só entra na que tem a mesma capa.
  assert.deepEqual(g(['Suits', 'a.jpg'], ['Suits', 'b.jpg'], ['Suits [L]', 'c.jpg']), [1, 1, 1]);
  assert.deepEqual(g(['Suits', 'a.jpg'], ['Suits', 'b.jpg'], ['Suits [L]', 'b.jpg']), [1, 2]);
});
test('título do episódio sem o nome da série nem as marcas', () => {
  for (const [t, v] of [['Hotel [L] - S01E02 - A carta', 'A carta'], ['Hotel 4K - S01E02', ''], ['Hotel - S01E02 - A carta', 'A carta'], ['Hotel [L] - A carta', 'A carta'], ['Hotel', ''], ['A carta', 'A carta'], ['S01E02 - A carta', 'S01E02 - A carta']])
    assert.equal(epName({ title: t }, 'Hotel'), v, t);
});
