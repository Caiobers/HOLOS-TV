import React, { useDeferredValue, useMemo, useState } from 'react';
import { Card, ChannelCard, SearchField, Shelf, matchWords } from '../components/ui.jsx';
import { playLive } from '../lib/actions.js';

const LIMIT = 40;

/** Busca universal (lupa ao lado da engrenagem): filmes primeiro, depois séries e por fim canais. */
export default function Search({ ctx }) {
  const { cat } = ctx;
  const [q, setQ] = useState('');
  const dq = useDeferredValue(q);
  const res = useMemo(() => {
    if (dq.trim().length < 2) return null;
    const f = (list) => list.filter((x) => matchWords(x.find || x.name, dq));
    return { movie: f(cat.movie), series: f(cat.series), live: f(cat.live) };
  }, [cat, dq]);
  const more = (n) => (n > LIMIT ? ` · mostrando ${LIMIT} de ${n}` : '');

  return (
    <div className="page search-page">
      <div className="sticky-search">
        <SearchField value={q} onChange={setQ} placeholder="Buscar filmes, séries e canais" autoFocus />
      </div>
      {!res && <div className="center-msg">Digite pelo menos 2 letras.</div>}
      {res && !res.movie.length && !res.series.length && !res.live.length && (
        <div className="center-msg">Nada encontrado para "{dq.trim()}".</div>
      )}
      {res && res.movie.length > 0 && (
        <Shelf title={`Filmes (${res.movie.length})${more(res.movie.length)}`}>
          {res.movie.slice(0, LIMIT).map((m) => (
            <Card key={m.id} item={m} caption onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Shelf>
      )}
      {res && res.series.length > 0 && (
        <Shelf title={`Séries (${res.series.length})${more(res.series.length)}`}>
          {res.series.slice(0, LIMIT).map((s) => (
            <Card key={s.id} item={s} caption onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Shelf>
      )}
      {res && res.live.length > 0 && (
        <Shelf title={`Canais (${res.live.length})${more(res.live.length)}`}>
          {res.live.slice(0, LIMIT).map((c) => (
            <ChannelCard key={c.id} ch={c} onClick={(x) => playLive(ctx, x)} onLongPress={ctx.channelMenu} />
          ))}
        </Shelf>
      )}
    </div>
  );
}
