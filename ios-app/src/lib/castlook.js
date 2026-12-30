/** O que o controle da transmissão mostra e a que título pertence o estado que a TV manda. Sem React, para testar. */

/** "Na TV Sala", sem repetir quando o nome já começa com TV ("TV Caio e Luana"). */
export const onTv = (name) => (/^tv\b/i.test(name || '') ? 'Na ' : 'Na TV ') + (name || '').trim();

const first = (x) => (Array.isArray(x) ? x[0] : x) || '';

/** Título, episódio e imagens. info = ficha do provedor (filme ou série), se já houver. */
export function castLook(req, o) {
  const m = req.meta || {};
  const info = (o && o.info) || {};
  const poster = req.poster || m.img || '';
  const back = first(info.backdrop_path);
  const img = req.wide || m.wide || back || poster;
  if (req.live) return { title: req.title, sub: 'Ao vivo', img: poster, poster, back: '' };
  if (m.type === 'series')
    return { title: m.name || req.title, sub: m.epLabel || '', img, poster, back };
  return { title: req.title, sub: '', img, poster, back };
}

/** "T1 · E2  Neblina" (como a TV escreve) → "T1E2" */
const epLine = (s) => {
  const m = /^T(\d+) · E(\d+)/.exec(s || '');
  return m ? `T${m[1]}E${m[2]}` : '';
};

/** Chave (filme ou série) do que está passando na TV, a mesma do Continuar Assistindo e do catálogo. */
export const nowKey = (s) => {
  const m = s && (s.moved ? s.nowMeta : s.meta);
  return m && m.id && m.type !== 'live' && !s.live ? (m.type === 'series' ? 'series:' : 'movie:') + m.id : '';
};

/** Algo aberto no player da TV. */
export const onNow = (st) => !!st && ['playing', 'paused', 'buffering'].includes(st.state) && !!st.title;

/** O que mostrar do que a TV abriu por conta própria. it = o item do catálogo (filme, série ou canal), se achado. */
export function tvLook(st, it, o) {
  const live = st.kind === 'live';
  const type = live ? 'live' : st.kind === 'episode' ? 'series' : 'movie';
  const meta = { type, name: st.title, img: (it && it.img) || '', id: String(type === 'series' ? (it && it.id) || 'tv' : st.id), ...(type === 'series' ? { epId: String(st.id) } : {}) };
  const look = castLook({ title: st.title, live, meta, poster: it && it.poster, wide: it && it.wide }, o);
  return { ...look, ...(type === 'series' ? { sub: epLine(st.subtitle) } : {}), live, meta };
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
  if (s.moved && s.tvId === String(st.id)) return null;
  const own = s.own || { title: s.title, sub: s.sub, img: s.img, poster: s.poster, live: s.live };
  const same = m.type === 'series' && st.kind === 'episode' && st.title === m.name;
  return {
    ...s, own, seen: true, moved: true, tvId: String(st.id), live: st.kind === 'live', title: st.title || own.title, sub: st.kind === 'live' ? 'Ao vivo' : epLine(st.subtitle),
    img: same ? s.back || own.poster : '', poster: same ? own.poster : '',
  };
}
