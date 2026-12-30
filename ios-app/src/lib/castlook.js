/** O que o controle da transmissão mostra e a que título pertence o estado que a TV manda. Sem React, para testar. */

/** "Na TV Sala", sem repetir quando o nome já começa com TV ("TV Caio e Luana"). */
export const onTv = (name) => (/^tv\b/i.test(name || '') ? 'Na ' : 'Na TV ') + (name || '').trim();

const first = (x) => (Array.isArray(x) ? x[0] : x) || '';

/** Título, linha de baixo e imagens. info = ficha do provedor (filme ou série), se já houver. */
export function castLook(req, o) {
  const m = req.meta || {};
  const info = (o && o.info) || {};
  const poster = req.poster || m.img || '';
  const back = first(info.backdrop_path);
  const img = req.wide || m.wide || back || poster;
  if (req.live) return { title: req.title, sub: 'Ao vivo', img: poster, poster, back: '' };
  if (m.type === 'series')
    return { title: m.name || req.title, sub: [m.epLabel, m.epTitle].filter(Boolean).join(' · '), img, poster, back };
  const year = String(info.releasedate || info.release_date || info.releaseDate || '').slice(0, 4);
  return { title: req.title, sub: [year, info.genre].filter(Boolean).join(' · '), img, poster, back };
}

const WAIT_MS = 15000;

/**
 * A TV pode trocar sozinha de título (próximo episódio, ou alguém com o controle dela).
 * Devolve a sessão nova, null se nada muda, ou 'old' se a resposta ainda é do que tocava antes.
 */
export function followTv(s, st, now = Date.now()) {
  const m = s.meta || {};
  if (!st.id || !m.id) return null;
  const mine = m.type === 'series' ? ['episode', m.epId] : [s.live || m.type === 'live' ? 'live' : 'movie', m.id];
  if ((!st.kind || st.kind === mine[0]) && String(st.id) === String(mine[1])) {
    if (s.moved) return { ...s, ...s.own, moved: false, seen: true };
    return s.seen ? null : { ...s, seen: true };
  }
  if (!s.seen && now - (s.at || 0) < WAIT_MS) return st.active === false ? null : 'old';
  const sub = (st.subtitle || '').replace(/^T(\d+) · E(\d+)\s*/, (_, a, b) => `T${a}E${b} · `).replace(/ · $/, '');
  if (s.moved && s.title === st.title && s.sub === sub) return null;
  const own = s.own || { title: s.title, sub: s.sub, img: s.img, poster: s.poster, live: s.live };
  const same = m.type === 'series' && st.kind === 'episode' && st.title === m.name;
  return {
    ...s, own, seen: true, moved: true, live: st.kind === 'live', title: st.title || own.title, sub: st.kind === 'live' ? 'Ao vivo' : sub,
    img: same ? s.back || own.poster : '', poster: same ? own.poster : '',
  };
}
