import React, { useEffect, useMemo, useState } from 'react';
import { Art, Brand, Card, HeroImage, heroPick, ChannelCard, Collapsible, EmptyCard, Icon, RoundButton, SeeAll, Shelf, dialog } from '../components/ui.jsx';
import { byRecent, epName, historyLists, myListKeys, playLive, recentChannels, resume } from '../lib/actions.js';
import { fmtLeft } from '../lib/store.js';
import { useRecs } from '../lib/useRecs.js';
import { isReleaseCat } from '../lib/xtream.js';
import CategoryPicker from './CategoryPicker.jsx';
import Organize from './Organize.jsx';

/**
 * Início, na ordem do Holos TV do Android (HomeScreen.java): destaque (Minha Lista + Lançamentos),
 * Continuar Assistindo, Minhas Séries, Meus Filmes, Recomendados para a pessoa, adicionados recentemente, categorias fixadas (★),
 * Adicionar categoria, Canais Favoritos e Canais Assistidos Recentemente.
 */
// Arte do destaque: a mesma de alta resolução da página do título (get_vod_info / get_series_info).
const heroArt = new Map();
async function loadHeroArt(api, it) {
  const key = it.type + ':' + it.id;
  if (heroArt.has(key)) return heroArt.get(key);
  heroArt.set(key, null);
  try {
    const o = it.type === 'series' ? await api.seriesInfo(it.id) : await api.vodInfo(it.id);
    const info = (o && o.info) || {};
    const back =
      (Array.isArray(info.backdrop_path) && info.backdrop_path[0]) ||
      (it.type === 'series' ? it.backdrop || info.cover : info.cover_big || info.movie_image) ||
      null;
    heroArt.set(key, back);
    return back;
  } catch {
    return null;
  }
}

export default function Home({ ctx }) {
  const { cat, pdata } = ctx;
  const [picker, setPicker] = useState(false);
  const recentMovies = useMemo(() => [...cat.movie].sort(byRecent).slice(0, 20), [cat]);
  const recentSeries = useMemo(() => [...cat.series].sort(byRecent).slice(0, 20), [cat]);
  const mine = myListKeys(pdata).map((k) => cat.byKey.get(k)).filter(Boolean).map(ctx.withArt);
  const myMovies = mine.filter((x) => x.type === 'movie');
  const mySeries = mine.filter((x) => x.type === 'series');
  const recs = useRecs(ctx);
  const removeList = async (it) => (await dialog.confirm(`Remover ${it.name} da Minha Lista?`, { ok: 'Remover', danger: true })) && ctx.toggleList(it);

  const hero = useMemo(() => {
    const relCats = new Set(cat.cats.movie.filter((c) => isReleaseCat(c.name)).map((c) => c.id));
    let rel = cat.movie.filter((m) => relCats.has(m.cat)).sort(byRecent).slice(0, 8);
    if (!rel.length) rel = recentMovies;
    const out = [];
    const seen = new Set();
    const push = (m) => !seen.has(m.type + m.id) && seen.add(m.type + m.id) && out.push(m);
    myMovies.slice(0, 5).forEach(push);
    mySeries.slice(0, 3).forEach(push);
    for (const m of rel) if (out.length < 12) push(m);
    return out;
  }, [cat, pdata.myList, pdata.art]);

  const [i, setI] = useState(0);
  useEffect(() => {
    if (i >= hero.length) setI(0);
    if (hero.length < 2) return;
    // Troca a cada 8 s; deslizar reinicia a contagem.
    const t = setTimeout(() => setI((x) => (x + 1) % hero.length), 8000);
    return () => clearTimeout(t);
  }, [hero.length, i]);

  // Deslizar o destaque para o lado: próximo / anterior. Tocar na arte abre a página do título.
  const swipe = React.useRef(null);
  const heroTouch = {
    onTouchStart: (e) => {
      const t = e.touches[0];
      swipe.current = { x: t.clientX, y: t.clientY, moved: false };
    },
    onTouchEnd: (e) => {
      const s0 = swipe.current;
      if (!s0 || hero.length < 2) return;
      const t = e.changedTouches[0];
      const dx = t.clientX - s0.x;
      const dy = t.clientY - s0.y;
      if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.3) {
        s0.moved = true;
        setI((x) => (x + (dx < 0 ? 1 : -1) + hero.length) % hero.length);
      }
    },
    onClick: (e) => {
      if (swipe.current && swipe.current.moved) {
        swipe.current = null;
        return;
      }
      if (e.target.closest('button')) return;
      if (h) ctx.open(h);
    },
  };

  const { cont } = historyLists(pdata);
  const favs = pdata.favs.map((id) => cat.byKey.get('live:' + id)).filter(Boolean);
  const recents = recentChannels(pdata, cat, 20);
  const pins = pdata.pins
    .map((p) => {
      const list = cat[p.kind] || [];
      const items = list.filter((x) => x.cat === p.id);
      return { ...p, items: p.kind === 'live' ? items.slice(0, 20) : [...items].sort(byRecent).slice(0, 20) };
    })
    .filter((p) => p.items.length);
  const h = hero[Math.min(i, hero.length - 1)];
  const [, bump] = useState(0);
  useEffect(() => {
    if (!hero.length) return;
    // Carrega a arte do atual e do próximo, para a troca já vir nítida.
    [h, hero[(i + 1) % hero.length]].filter(Boolean).forEach((it) => {
      if (!heroArt.has(it.type + ':' + it.id)) loadHeroArt(ctx.api, it).then((b) => b && bump((n) => n + 1));
    });
  }, [h && h.type + h.id, hero.length]);
  const hPick = h ? heroPick(pdata.art[h.type + ':' + h.id], heroArt.get(h.type + ':' + h.id) || h.backdrop, h.img) : null;
  const eyebrow = h && (ctx.inList(h) ? 'De Minha Lista' : h.type === 'series' ? 'Série em destaque' : 'Adicionado recentemente');

  // Segurar um item do Continuar Assistindo: série tem "Ir para Episódios"; os dois têm "Remover da lista".
  const contMenu = (x) => {
    const target = x.type === 'series' ? cat.byKey.get('series:' + x.id) || x : null;
    const opts = [];
    if (target) opts.push({ label: 'Ir para Episódios', icon: 'info', onClick: () => ctx.open(ctx.withArt(target)) });
    opts.push({ label: 'Remover da lista', icon: 'trash', danger: true, onClick: () => ctx.forget(x.key) });
    ctx.ask(x.name, opts);
  };

  const favMenu = (c) =>
    dialog.confirm(`Remover ${c.name} dos favoritos?`, { ok: 'Remover', danger: true }).then((ok) => ok && ctx.toggleFav(c));
  const recentMenu = (c) =>
    ctx.ask(c.name, [
      { label: 'Remover do Histórico', onClick: () => ctx.forget('live:' + c.id) },
      { label: pdata.favs.includes(c.id) ? 'Remover dos Favoritos' : 'Favoritar', onClick: () => ctx.toggleFav(c) },
    ]);

  // Fileiras do Início: cada uma tem id, título (para "Organizar Início") e render. A ordem é por pessoa.
  const [organize, setOrganize] = useState(false);
  const collapsed = pdata.homeCollapsed || [];
  const toggleCollapse = (id) =>
    ctx.update((d) => {
      const c = d.homeCollapsed || [];
      d.homeCollapsed = c.includes(id) ? c.filter((x) => x !== id) : [...c, id];
      return d;
    });
  const sections = {};
  if (cont.length)
    sections.cont = {
      title: 'Continuar Assistindo',
      head: "Continuar Assistindo",
      body: () => (
        <>
          {cont.map((x) => (
            <Card
              key={x.key}
              item={ctx.wideOf(x)}
              shape="wide"
              progress={x.dur ? x.pos / x.dur : 0}
              badge={fmtLeft(x)}
              sub={x.epLabel}
              onClick={() => resume(ctx, x)}
              onLongPress={() => contMenu(x)}
            />
          ))}
        </>
      ),
    };
  // Séries acompanhadas com episódio que surgiu depois e ainda não foi visto; a novidade mais recente primeiro.
  const lastAt = (eps) => Math.max(...eps.map((e) => e.at));
  const news = Object.entries(ctx.newEps)
    .map(([id, eps]) => ({ it: cat.byKey.get('series:' + id), eps }))
    .filter((x) => x.it)
    .sort((a, b) => lastAt(b.eps) - lastAt(a.eps));
  const newsMenu = (it, eps) =>
    ctx.ask(it.name, [
      { label: 'Ir para Episódios', icon: 'info', onClick: () => ctx.open({ ...ctx.withArt(it), goSeason: eps[0].n }) },
      {
        label: eps.length === 1 ? 'Marcar como assistido' : `Marcar os ${eps.length} como assistidos`,
        icon: 'check',
        onClick: () => eps.forEach((e) => ctx.markWatched(e.id, true, it.id)),
      },
    ]);
  if (news.length)
    sections.newEps = {
      title: 'Novos Episódios',
      head: 'Novos Episódios',
      body: () => (
        <>
          {news.map(({ it, eps }) => {
            const e = eps[0];
            const name = epName(e, it.name);
            const art = pdata.art['series:' + it.id];
            return (
              <Card
                key={it.id}
                item={{ ...it, img: e.img || (art && art.wide) || it.backdrop || it.img }}
                shape="wide"
                badge="Novo episódio"
                sub={eps.length === 1 ? `T${e.season}E${e.episode}${name ? ' · ' + name : ''}` : `${eps.length} novos episódios`}
                onClick={() => ctx.open({ ...ctx.withArt(it), goSeason: e.n })}
                onLongPress={() => newsMenu(it, eps)}
              />
            );
          })}
        </>
      ),
    };
  sections.mySeries = {
    title: 'Minhas Séries',
    head: "Minhas Séries",
    page: mySeries.length ? 'series' : null,
    body: () => (
      <>
        {mySeries.length ? (
          mySeries.map((s) => <Card key={s.id} item={s} badge={ctx.newBadge(s)} onClick={ctx.open} onLongPress={ctx.listMenu} />)
        ) : (
          <EmptyCard title="Adicionar séries" hint="Use + Minha Lista na página do título" onClick={() => ctx.setTab('Séries')} />
        )}
      </>
    ),
  };
  sections.myMovies = {
    title: 'Meus Filmes',
    head: "Meus Filmes",
    page: myMovies.length ? 'movies' : null,
    body: () => (
      <>
        {myMovies.length ? (
          myMovies.map((m) => <Card key={m.id} item={m} onClick={ctx.open} onLongPress={ctx.listMenu} />)
        ) : (
          <EmptyCard title="Adicionar filmes" hint="Use + Minha Lista na página do título" onClick={() => ctx.setTab('Filmes')} />
        )}
      </>
    ),
  };
  if (recs.items.length || recs.needsKey)
    sections.recs = {
      title: `Recomendados para ${ctx.person.name}`,
      head: `Recomendados para ${ctx.person.name}`,
      body: () =>
        recs.needsKey ? (
          <EmptyCard title="Ligar recomendações" hint="Adicione a chave do TMDB em Ajustes › Servidor › Capa dos títulos" onClick={() => ctx.setTab('Ajustes')} />
        ) : (
          <>
            {recs.items.map((it) => (
              <Card key={it.type + it.id} item={it} onClick={ctx.open} onLongPress={ctx.listMenu} />
            ))}
          </>
        ),
    };
  sections.recentMovies = {
    title: 'Filmes Adicionados Recentemente',
    head: "Filmes Adicionados Recentemente",
    body: () => (
      <>
        {recentMovies.map((m) => (
          <Card key={m.id} item={m} onClick={ctx.open} onLongPress={ctx.listMenu} />
        ))}
        <SeeAll title="Ver todos os filmes" onClick={() => ctx.openCatalog('movie', null)} />
      </>
    ),
  };
  sections.recentSeries = {
    title: 'Séries Adicionadas Recentemente',
    head: "Séries Adicionadas Recentemente",
    body: () => (
      <>
        {recentSeries.map((s) => (
          <Card key={s.id} item={s} badge={ctx.newBadge(s)} onClick={ctx.open} onLongPress={ctx.listMenu} />
        ))}
        <SeeAll title="Ver todas as séries" onClick={() => ctx.openCatalog('series', null)} />
      </>
    ),
  };
  for (const p of pins) {
    sections[`pin:${p.kind}:${p.id}`] = {
      title: `★ ${p.name}`,
      head: <><Icon name="starFill" size={18} className="star-ico" /> {p.name}</>,
      body: () => (
        <>
          {p.items.map((it) =>
            p.kind === 'live' ? (
              <ChannelCard key={it.id} ch={it} onClick={(c) => playLive(ctx, c)} onLongPress={recentMenu} />
            ) : (
              <Card key={it.id} item={it} badge={ctx.newBadge(it)} onClick={ctx.open} onLongPress={ctx.listMenu} />
            ),
          )}
          {p.kind !== 'live' && (
            <SeeAll title={`${p.kind === 'series' ? 'Ver todas em' : 'Ver todos em'} ${p.name}`} onClick={() => ctx.openCatalog(p.kind, p.id)} />
          )}
        </>
      ),
    };
  }
  sections.addCat = {
    title: pins.length ? 'Mais categorias' : 'Suas categorias',
    head: pins.length ? 'Mais categorias' : 'Suas categorias',
    body: () => (
      <>
        <EmptyCard title="Adicionar categoria" hint="Fixe uma categoria no Início" onClick={() => setPicker(true)} />
      </>
    ),
  };
  if (favs.length)
    sections.favs = {
      title: 'Canais Favoritos',
      head: "Canais Favoritos",
      body: () => (
        <>
          {favs.map((c) => (
            <ChannelCard key={c.id} ch={c} onClick={(x) => playLive(ctx, x)} onLongPress={favMenu} />
          ))}
        </>
      ),
    };
  if (recents.length)
    sections.recents = {
      title: 'Canais Assistidos Recentemente',
      head: "Canais Assistidos Recentemente",
      body: () => (
        <>
          {recents.map((c) => (
            <ChannelCard key={c.id} ch={c} onClick={(x) => playLive(ctx, x)} onLongPress={recentMenu} />
          ))}
        </>
      ),
    };
  // Ordem salva + fileiras novas no lugar padrão (as categorias fixadas entram antes de "Mais categorias").
  const defaults = Object.keys(sections);
  const saved = (pdata.homeOrder || []).filter((id) => sections[id]);
  const order = [...saved];
  for (const id of defaults) {
    if (order.includes(id)) continue;
    const at = defaults.indexOf(id);
    const after = defaults.slice(0, at).reverse().find((x) => order.includes(x));
    order.splice(after ? order.indexOf(after) + 1 : 0, 0, id);
  }

  return (
    <div className="page home">
      {h && (
        <section className="hero" {...heroTouch}>
          <HeroImage key={h.type + h.id} {...hPick} name={h.name} className="hero-bg" />
          <div className="hero-shade" />
          <div className="hero-info">
            <div className="eyebrow">{eyebrow}</div>
            <h1 className="hero-title">{h.name}</h1>
            <div className="row-gap">
              <button className="pill primary big play-btn" onClick={() => ctx.open(h)}>
                <Icon name="play" size={18} /> Assistir
              </button>
              <RoundButton icon={ctx.inList(h) ? 'check' : 'plus'} on={ctx.inList(h)} label="Minha Lista" onClick={() => ctx.toggleList(h)} />
            </div>
            <div className="dots">
              {hero.map((_, k) => (
                <button key={k} className={'dot' + (k === i ? ' on' : '')} onClick={() => setI(k)} aria-label={`Destaque ${k + 1}`} />
              ))}
            </div>
          </div>
        </section>
      )}

      {order.map((id) => {
        const sec = sections[id];
        return sec ? (
          <Collapsible key={id} id={id} title={sec.head} off={collapsed.includes(id)} onToggle={toggleCollapse} onTitle={sec.page ? () => ctx.openListPage(sec.page) : undefined}>
            {sec.body()}
          </Collapsible>
        ) : null;
      })}

      <div className="home-edit">
        <button className="pill" onClick={() => setOrganize(true)}>
          <Icon name="reorder" size={18} /> Organizar Início
        </button>
      </div>

      {organize && (
        <Organize
          items={order.filter((id) => sections[id]).map((id) => ({ id, title: sections[id].title }))}
          hidden={collapsed}
          onSave={(ids, off) => ctx.update((d) => ((d.homeOrder = ids), (d.homeCollapsed = off), d))}
          onClose={() => setOrganize(false)}
        />
      )}
      {picker && <CategoryPicker ctx={ctx} onClose={() => setPicker(false)} />}
      <Brand />
    </div>
  );
}
