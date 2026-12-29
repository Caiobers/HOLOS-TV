/**
 * Destaques do Início: sorteio entre Minha Lista, Recomendados e Novidades, novo a cada abertura do app.
 * Este arquivo não depende de React (testes em test/hero.test.js).
 */
import { groupOf } from './versions.js';
export const HERO_MAX = 12;
const AWAY = 30 * 60e3; // voltar ao app depois disso conta como nova abertura

/** Número de 0 a 1 que só depende do texto: com a mesma semente, a ordem não muda enquanto o app está aberto. */
function chance(text) {
  let h = 2166136261;
  for (let i = 0; i < text.length; i++) h = Math.imul(h ^ text.charCodeAt(i), 16777619);
  h = Math.imul(h ^ (h >>> 16), 2246822507);
  h = Math.imul(h ^ (h >>> 13), 3266489909);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}

export const heroKey = (it) => groupOf(it);

/**
 * Os três grupos do sorteio, cada item com o motivo que aparece acima do título. Série acompanhada com episódio
 * novo conta como novidade mesmo estando na Minha Lista; nos outros casos a Minha Lista vem antes.
 */
export function heroGroups({ news, mine, recs, fresh, person }) {
  const as = (why) => (it) => ({ it, why });
  const own = new Set([...mine, ...recs].map(heroKey));
  return [
    [...news.map(as('Novo episódio')), ...fresh.filter((x) => !own.has(heroKey(x.it)))],
    mine.map(as('De Minha Lista')),
    recs.map(as(`Recomendado para ${person}`)),
  ];
}

/**
 * groups: [[{it, why}]], um por origem; título em mais de um grupo fica no primeiro em que aparece.
 * Sorteia partes iguais de cada grupo, completa com os outros quando falta e embaralha tudo.
 * keep: chave do título que está na tela; continua entre os escolhidos se ainda estiver em algum grupo.
 * -> [{it, why}]
 */
export function pickHero(groups, seed, keep = null, max = HERO_MAX) {
  const seen = new Set();
  const pools = groups.map((g) =>
    g
      .filter(({ it }) => !seen.has(heroKey(it)) && seen.add(heroKey(it)))
      .map((x) => ({ ...x, k: heroKey(x.it), r: chance(seed + '|' + heroKey(x.it)) }))
      .sort((a, b) => (b.k === keep) - (a.k === keep) || a.r - b.r),
  );
  const out = [];
  for (let n = 0; out.length < max && pools.some((p) => n < p.length); n++)
    for (const p of pools) if (n < p.length && out.length < max) out.push(p[n]);
  return out
    .map((x) => ({ it: x.it, why: x.why, o: chance(seed + '|ordem|' + x.k) }))
    .sort((a, b) => a.o - b.o)
    .map(({ it, why }) => ({ it, why }));
}

/** Semente da abertura atual. Muda quando o app abre de novo ou volta depois de meia hora fora. */
export function heroSeeds(random = Math.random) {
  let seed = String(random());
  let left = 0;
  return {
    get: () => seed,
    leave: (now) => (left = now),
    /** true = conta como nova abertura */
    back(now) {
      const fresh = left > 0 && now - left >= AWAY;
      left = 0;
      if (fresh) seed = String(random());
      return fresh;
    },
  };
}
