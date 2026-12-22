import React, { useDeferredValue, useEffect, useMemo, useState } from 'react';
import { Card, Grid, Hold, Icon, LupaField, SearchField, haptic, matchWords } from '../components/ui.jsx';
import CatDrawer from '../components/CatDrawer.jsx';
import { SORTS, SortMenu, cmp } from './ListPage.jsx';
import { byRecent } from '../lib/actions.js';
import { drawerCats, isPhone } from '../lib/device.js';

const ALL = '__all';
const MINE = '__mine';
const CAT_SORTS = ['new', 'az', 'za', 'rating'].map((id) => SORTS.find((s) => s.id === id));

/**
 * Filmes / Séries. iPhone e iPad: categorias num menu lateral retrátil; cada uma abre o catálogo dela, com
 * busca interna e ordem (novidades, A–Z, Z–A, avaliação). Android TV: coluna fixa de categorias à esquerda.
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
  const [drawer, setDrawer] = useState(false);
  const sortKey = 'cat-' + kind;
  const sort = CAT_SORTS.find((s) => s.id === (pdata.listSort || {})[sortKey]) || CAT_SORTS[0];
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
  const sorted = useMemo(() => {
    if (!drawerCats || (sel === ALL && sort.id === 'new')) return base; // "Todos" já vem por novidade
    return [...base].sort(cmp[sort.id]);
  }, [base, sort.id]);
  const items = useMemo(() => (dtq.trim() ? sorted.filter((x) => matchWords(x.name, dtq)) : sorted), [sorted, dtq]);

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
  }, [sel, sort.id]);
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

  const catList = (done) => {
    const go = (id) => (pick(id), done && done());
    return (
      <div className="cat-list">
        {!cq && (
          <>
            <button className={'cat top' + (sel === ALL ? ' on' : '')} onClick={() => go(ALL)}>
              {allLabel}
            </button>
            <button className={'cat top' + (sel === MINE ? ' on' : '')} onClick={() => go(MINE)}>
              Minha Lista · {person.name}
            </button>
          </>
        )}
        {cats.map((c) => (
          <Hold key={c.id} className={'cat' + (sel === c.id ? ' on' : '')} onClick={() => go(c.id)} onLong={() => pinMenu(c)}>
            <span className="cat-name">
              {ctx.isPinned({ kind, id: c.id }) && <Icon name="starFill" size={14} className="cat-star" />}
              {c.name}
            </span>
            {done && <span>{counts.get(c.id)}</span>}
          </Hold>
        ))}
        {done && !cats.length && <div className="center-msg small">Nenhuma categoria encontrada.</div>}
      </div>
    );
  };
  const star = sel !== ALL && sel !== MINE && (
    <button className="pill pin-btn" onClick={() => ctx.togglePin({ kind, id: sel, name: selName })} aria-label="Favoritar categoria">
      <Icon name={ctx.isPinned({ kind, id: sel }) ? 'starFill' : 'star'} size={20} className={ctx.isPinned({ kind, id: sel }) ? 'star-ico' : ''} />
    </button>
  );
  const search = <SearchField value={tq} onChange={setTq} placeholder={`Buscar em ${selName}`} />;
  const grid = (
    <>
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
    </>
  );

  if (!drawerCats)
    return (
      <div className="page split">
        <aside className="cats glass">
          <LupaField value={cq} onChange={setCq} placeholder="Buscar categoria" />
          {catList()}
        </aside>
        <section className="split-main">
          <div className="sticky-search">
            {search}
            {star}
          </div>
          {grid}
        </section>
      </div>
    );

  return (
    <div className="page catalog">
      <div className="ctl-head">
        {sel === ALL ? (
          <h1>{isPhone ? allLabel : kind === 'movie' ? 'Filmes' : 'Séries'}</h1>
        ) : (
          <button className="lp-back" onClick={() => (haptic('light'), pick(ALL))} aria-label={`${selName}. Voltar para ${allLabel}`}>
            <Icon name="chevronLeft" size={30} />
            <span>{selName}</span>
          </button>
        )}
        {star}
      </div>
      <p className="muted small ctl-count">{items.length === 1 ? '1 título' : `${items.length.toLocaleString('pt-BR')} títulos`}</p>
      <div className="sticky-search ctl-bar">
        <button className="ctl-cats glass" onClick={() => (haptic('light'), setDrawer(true))} aria-label="Categorias">
          <Icon name="menu" size={21} />
          <span>Categorias</span>
        </button>
        {search}
        <SortMenu
          sorts={CAT_SORTS}
          cur={sort}
          onSort={(v) =>
            ctx.update((d) => {
              d.listSort = { ...(d.listSort || {}), [sortKey]: v };
              return d;
            })
          }
        />
      </div>
      {grid}
      {drawer && (
        <CatDrawer
          label="Categorias"
          onClose={() => {
            setDrawer(false);
            setCq('');
          }}
        >
          {(close) => (
            <>
              <SearchField value={cq} onChange={setCq} placeholder="Buscar categoria" />
              {catList(close)}
            </>
          )}
        </CatDrawer>
      )}
    </div>
  );
}
