import React, { useState } from 'react';
import { Icon, Pill, SearchField, Sheet, matchWords } from '../components/ui.jsx';

const KINDS = [
  ['movie', 'Filmes'],
  ['series', 'Séries'],
  ['live', 'TV ao Vivo'],
];

/** "Categorias no Início": toque marca ★ e a categoria vira uma fileira no Início. */
export default function CategoryPicker({ ctx, onClose }) {
  const [kind, setKind] = useState('movie');
  const [q, setQ] = useState('');
  const cats = ctx.cat.cats[kind].filter((c) => matchWords(c.name, q));
  return (
    <Sheet title="Categorias no Início" sub="Toque para marcar a estrela: a categoria vira uma fileira no Início." className="cat-picker" onClose={onClose}>
      <div className="row-gap wrap cat-kinds">
        {KINDS.map(([k, label]) => (
          <Pill key={k} on={kind === k} onClick={() => setKind(k)}>
            {label}
          </Pill>
        ))}
      </div>
      <SearchField value={q} onChange={setQ} placeholder="Buscar categoria" />
      <div className="picker-list">
        {cats.map((c) => {
          const on = ctx.isPinned({ kind, id: c.id });
          return (
            <button key={c.id} className={'cat' + (on ? ' pinned' : '')} onClick={() => ctx.togglePin({ kind, id: c.id, name: c.name })}>
              <span className="cat-name">
                <Icon name={on ? 'starFill' : 'star'} size={16} className="cat-star" />
                {c.name}
              </span>
            </button>
          );
        })}
      </div>
      <button className="opt cancel strong" onClick={onClose}>
        Concluir
      </button>
    </Sheet>
  );
}
