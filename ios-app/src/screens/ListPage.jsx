import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Card, Icon, haptic } from '../components/ui.jsx';
import { Leaving } from '../lib/leave.jsx';

/** Ordens da subpágina. Cada entrada traz os campos usados: name, recent, added, rating, watched. */
export const SORTS = [
  { id: 'recent', label: 'Adicionados recentemente' },
  { id: 'az', label: 'Ordem alfabética (A–Z)' },
  { id: 'za', label: 'Ordem alfabética (Z–A)' },
  { id: 'watched', label: 'Assistidos recentemente' },
  { id: 'new', label: 'Novidades no catálogo' },
  { id: 'rating', label: 'Mais bem avaliados' },
];

const coll = new Intl.Collator('pt-BR', { sensitivity: 'base', numeric: true });
export const cmp = {
  recent: (a, b) => (b.recent || 0) - (a.recent || 0),
  az: (a, b) => coll.compare(a.name || '', b.name || ''),
  za: (a, b) => coll.compare(b.name || '', a.name || ''),
  watched: (a, b) => (b.watched || 0) - (a.watched || 0) || coll.compare(a.name || '', b.name || ''),
  new: (a, b) => (b.added || 0) - (a.added || 0),
  rating: (a, b) => (b.rating || 0) - (a.rating || 0) || coll.compare(a.name || '', b.name || ''),
};

/** Botão de ordem com o menu de opções (subpáginas e catálogo). */
export function SortMenu({ sorts, cur, onSort }) {
  const [menu, setMenu] = useState(false);
  return (
    <div className="lp-sort-wrap">
      <button className={'lp-sort glass' + (menu ? ' on' : '')} onClick={() => (haptic('light'), setMenu((m) => !m))} aria-label={`Ordenar: ${cur.label}`}>
        <Icon name="sort" size={18} />
        <span>{cur.label}</span>
        <Icon name="chevronDown" size={14} />
      </button>
      {menu && (
        <>
          <div className="lp-menu-bg" onClick={() => setMenu(false)} />
          <Leaving className="lp-menu glass-strong">
            {sorts.map((s) => (
              <button
                key={s.id}
                className={s.id === cur.id ? 'on' : ''}
                onClick={() => {
                  haptic('light');
                  onSort(s.id);
                  setMenu(false);
                }}
              >
                <span>{s.label}</span>
                {s.id === cur.id && <Icon name="check" size={18} />}
              </button>
            ))}
          </Leaving>
        </>
      )}
    </div>
  );
}

/**
 * Subpágina de uma fileira (Séries, Filmes, Baixados…): grade com 6 títulos por fileira, "‹ Título" para
 * voltar e o menu de ordem no canto direito. entries: [{ key, item, name, recent, added, rating, watched,
 * sub, badge, progress, onClick, onLongPress }]
 */
export default function ListPage({ title, entries, sort, onSort, onBack, sorts = SORTS }) {
  const top = useRef(null);
  const cur = sorts.find((s) => s.id === sort) || sorts[0];
  const list = useMemo(() => [...entries].sort(cmp[cur.id] || cmp.recent), [entries, cur.id]);
  useEffect(() => {
    if (top.current) top.current.scrollIntoView({ block: 'start' });
  }, []);
  return (
    <div className="page list-page" ref={top}>
      <div className="lp-head">
        <button className="lp-back" onClick={() => (haptic('light'), onBack())} aria-label={`Voltar · ${title}`}>
          <Icon name="chevronLeft" size={30} />
          <span>{title}</span>
        </button>
        <SortMenu sorts={sorts} cur={cur} onSort={onSort} />
      </div>
      <p className="muted small lp-count">{list.length === 1 ? '1 título' : `${list.length} títulos`}</p>
      <div className="lp-grid">
        {list.map((e) => (
          <Card key={e.key} item={e.item} badge={e.badge} sub={e.sub} progress={e.progress} onClick={e.onClick} onLongPress={e.onLongPress} />
        ))}
      </div>
    </div>
  );
}
