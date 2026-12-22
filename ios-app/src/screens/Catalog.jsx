import React, { useDeferredValue, useEffect, useMemo, useState } from 'react';
import { Card, Grid, Hold, Icon, LupaField, SearchField, matchWords } from '../components/ui.jsx';
import { byRecent } from '../lib/actions.js';

const ALL = '__all';
const MINE = '__mine';

/**
 * Filmes / Séries como no Android: coluna de categorias (com a lupa discreta) à esquerda e, à direita,
 * a busca fixa "Buscar em <categoria>" sobre a grade de pôsteres com nota e nome.
 */
export default function Catalog({ ctx, kind, target }) {
  const { cat, pdata, person } = ctx;
  const all = cat[kind];
  const [sel, setSel] = useState(target ? target.cid : ALL);
  useEffect(() => {
    if (target) {
      setSel(target.cid);
      setTq('');
      setCq('');
    }
  }, [target && target.n]);
  const [cq, setCq] = useState('');
  const [tq, setTq] = useState('');
  const dtq = useDeferredValue(tq);

  const counts = useMemo(() => {
    const m = new Map();
    for (const it of all) m.set(it.cat, (m.get(it.cat) || 0) + 1);
    return m;
  }, [all]);

  const base = useMemo(() => {
    if (sel === ALL) return [...all].sort(byRecent);
    if (sel === MINE) return pdata.myList.map((k) => cat.byKey.get(k)).filter((x) => x && x.type === kind).map(ctx.withArt);
    return all.filter((x) => x.cat === sel);
  }, [all, sel, pdata.myList]);
  const items = useMemo(() => (dtq.trim() ? base.filter((x) => matchWords(x.name, dtq)) : base), [base, dtq]);

  // Categorias favoritas (★) ficam logo abaixo da Minha Lista; o resto vem depois.
  const allCats = cat.cats[kind].filter((c) => counts.get(c.id) && matchWords(c.name, cq));
  const pinnedIds = pdata.pins.filter((p) => p.kind === kind).map((p) => p.id);
  const cats = [
    ...pinnedIds.map((id) => allCats.find((c) => c.id === id)).filter(Boolean),
    ...allCats.filter((c) => !pinnedIds.includes(c.id)),
  ];
  const allLabel = kind === 'movie' ? 'Todos os filmes' : 'Todas as séries';
  const selName = sel === ALL ? allLabel : sel === MINE ? 'Minha Lista' : (cat.cats[kind].find((c) => c.id === sel) || {}).name || '';

  const pick = (id) => {
    setSel(id);
    setTq('');
  };
  // Trocou de categoria: a grade volta ao topo (antes ficava na posição da categoria anterior).
  const first = React.useRef(true);
  useEffect(() => {
    if (first.current) {
      first.current = false;
      return;
    }
    const m = document.querySelector('.main');
    if (m) m.scrollTo({ top: 0, behavior: 'auto' });
  }, [sel]);
  const pinMenu = (c) =>
    ctx.ask(c.name, [
      { label: ctx.isPinned({ kind, id: c.id }) ? 'Desfavoritar categoria' : 'Favoritar categoria (aparece no Início)', icon: 'star', onClick: () => ctx.togglePin({ kind, id: c.id, name: c.name }) },
      {
        label: 'Ocultar categoria',
        icon: 'eyeSlash',
        danger: true,
        onClick: () => {
          ctx.hide({ kind, type: 'cat', id: c.id, name: c.name });
          if (sel === c.id) pick(ALL);
        },
      },
    ]);

  return (
    <div className="page split">
      <aside className="cats glass">
        <LupaField value={cq} onChange={setCq} placeholder="Buscar categoria" />
        <div className="cat-list">
          {!cq && (
            <>
              <button className={'cat' + (sel === ALL ? ' on' : '')} onClick={() => pick(ALL)}>
                {allLabel}
              </button>
              <button className={'cat' + (sel === MINE ? ' on' : '')} onClick={() => pick(MINE)}>
                Minha Lista · {person.name}
              </button>
            </>
          )}
          {cats.map((c) => (
            <Hold key={c.id} className={'cat' + (sel === c.id ? ' on' : '')} onClick={() => pick(c.id)} onLong={() => pinMenu(c)}>
              <span className="cat-name">
                {ctx.isPinned({ kind, id: c.id }) && <Icon name="starFill" size={14} className="cat-star" />}
                {c.name}
              </span>
            </Hold>
          ))}
        </div>
      </aside>
      <section className="split-main">
        <div className="sticky-search">
          <SearchField value={tq} onChange={setTq} placeholder={`Buscar em ${selName}`} />
          {sel !== ALL && sel !== MINE && (
            <button className="pill pin-btn" onClick={() => ctx.togglePin({ kind, id: sel, name: selName })} aria-label="Favoritar categoria">
              <Icon name={ctx.isPinned({ kind, id: sel }) ? 'starFill' : 'star'} size={20} className={ctx.isPinned({ kind, id: sel }) ? 'star-ico' : ''} />
            </button>
          )}
        </div>
        <Grid
          items={items}
          render={(it) => (
            <Card key={it.id} item={it} caption badge={ctx.newBadge(it) || (it.rating > 0 ? `★ ${Number(it.rating).toFixed(1)}` : null)} onClick={ctx.open} onLongPress={ctx.listMenu} />
          )}
        />
        {!items.length && (
          <div className="center-msg">
            {tq ? 'Nada encontrado nesta categoria.' : sel === MINE ? 'Use + Minha Lista na página do título.' : 'Nada nesta categoria.'}
          </div>
        )}
      </section>
    </div>
  );
}
