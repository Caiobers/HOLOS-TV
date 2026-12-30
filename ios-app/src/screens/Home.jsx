import React, { useEffect, useMemo, useState } from 'react';
import { Art, Brand, Card, HeroImage, ChannelCard, EmptyCard, Icon, RoundButton, SeeAll, Shelf, dialog, useLongPress } from '../components/ui.jsx';
import { byRecent, epName, playLive, recentChannels, resume } from '../lib/actions.js';
import { nowBadge, showCastControl, useNowOnTv } from '../lib/cast.js';
import { fmtLeft } from '../lib/store.js';
import { myListKeys } from '../lib/mylist.js';
import { artOf, groupOf, inCategory, keysOf, uniqTitles } from '../lib/versions.js';
import { isPhone } from '../lib/device.js';
import { useRecs } from '../lib/useRecs.js';
import { heroGroups, heroKey, heroSeeds, pickHero } from '../lib/hero.js';
import { wideStore } from '../lib/herowide.js';
import { isReleaseCat } from '../lib/xtream.js';
import CategoryPicker from './CategoryPicker.jsx';
import Organize from './Organize.jsx';

/**
 * Início, na ordem do Holos TV do Android (HomeScreen.java): destaque (sorteio de Minha Lista, Recomendados e Novidades),
 * Continuar Assistindo, Minhas Séries, Meus Filmes, Recomendados para a pessoa, adicionados recentemente, categorias fixadas (★),
 * Adicionar categoria, Canais Favoritos e Canais Assistidos Recentemente.
 */
// Imagem larga de cada destaque (lib/herowide.js): fica no módulo para não procurar de novo ao trocar de aba.
const wides = wideStore();

const seeds = heroSeeds();
// Fica no módulo para valer também quando o app sai e volta em outra aba.
document.addEventListener('visibilitychange', () => (document.visibilityState === 'hidden' ? seeds.leave(Date.now()) : seeds.back(Date.now())));

export default function Home({ ctx }) {
  const { cat, pdata } = ctx;
  const onTvNow = useNowOnTv();
  const [picker, setPicker] = useState(false);
  const recentMovies = useMemo(() => [...cat.movie].sort(byRecent).slice(0, 20), [cat]);
  const recentSeries = useMemo(() => [...cat.series].sort(byRecent).slice(0, 20), [cat]);
  const mine = uniqTitles(myListKeys(pdata, ctx.doneSeries, (k) => (cat.byKey.has(k) ? keysOf(cat.byKey.get(k)) : [k])).map((k) => cat.byKey.get(k)).filter(Boolean)).map(ctx.withArt);
  const myMovies = mine.filter((x) => x.type === 'movie');
  const mySeries = mine.filter((x) => x.type === 'series');
  const recs = useRecs(ctx);
  const removeList = async (it) => (await dialog.confirm(`Remover ${it.name} da Minha Lista?`, { ok: 'Remover', danger: true })) && ctx.toggleList(it);

  // Destaque: sorteio entre Novidades, Minha Lista e Recomendados, novo a cada abertura do app (lib/hero.js).
  const [seed, setSeed] = useState(seeds.get);
  useEffect(() => {
    const vis = () => {
      if (seeds.get() === seed) return;
      wides.retry();
      setCur(null);
      setSeed(seeds.get());
    };
    document.addEventListener('visibilitychange', vis);
    return () => document.removeEventListener('visibilitychange', vis);
  }, [seed]);
  const [cur, setCur] = useState(null); // chave do título na tela; null = o primeiro
  const tmdbKey = ctx.prefs.tmdbKey || '';
  const [, bump] = useState(0); // achou uma imagem larga: desenha de novo
  const [miss, setMiss] = useState(0); // um título não tem: outro entra no lugar dele
  const wideOf = (it) => wides.get(it, artOf(pdata, it), tmdbKey);
  const recKeys = recs.items.map(heroKey).join();
  const picks = useMemo(() => {
    const relCats = new Set(cat.cats.movie.filter((c) => isReleaseCat(c.name)).map((c) => c.id));
    const rel = uniqTitles([...relCats].flatMap((c) => inCategory(cat.movie, c))).sort(byRecent).slice(0, 20);
    const news = Object.keys(ctx.newEps).map((id) => cat.byKey.get('series:' + id)).filter(Boolean);
    const fresh = [
      ...(rel.length ? rel : recentMovies).map((it) => ({ it, why: rel.length ? 'Lançamento' : 'Adicionado recentemente' })),
      ...recentSeries.map((it) => ({ it, why: 'Adicionada recentemente' })),
    ];
    // Fora do sorteio: os removidos dos Destaques (segurar › Remover) e os que não têm imagem larga. Se nenhum
    // tiver, volta a valer a capa, que então ocupa a largura toda.
    const off = new Set(pdata.hidden.filter((x) => x.type === 'hero').flatMap((x) => (x.ids || [x.id]).map((id) => x.kind + ':' + id)));
    const groups = heroGroups({ news, mine, recs: recs.items, fresh, person: ctx.person.name }).map((g) => g.filter(({ it }) => !keysOf(it).some((k) => off.has(k))));
    const large = groups.map((g) => g.filter(({ it }) => wideOf(it) !== ''));
    return pickHero(large.some((g) => g.length) ? large : groups, seed + '|' + ctx.person.id, cur);
  }, [cat, pdata.myList, pdata.art, pdata.hidden, ctx.newEps, recKeys, ctx.person, seed, miss]);
  const hero = useMemo(() => picks.map((x) => x.it), [picks]);

  const at = cur ? hero.findIndex((x) => heroKey(x) === cur) : 0;
  const spot = React.useRef(0); // se o título da tela saiu dos grupos, segue do mesmo ponto
  const i = at >= 0 ? at : Math.min(spot.current, Math.max(0, hero.length - 1));
  const go = (k) => hero.length && setCur(heroKey(hero[(k + hero.length) % hero.length]));
  const shown = hero[i] ? heroKey(hero[i]) : null;
  useEffect(() => {
    spot.current = i;
    if (shown !== cur) setCur(shown); // fixa o que está na tela, para ele não mudar quando os grupos mudam
    if (hero.length < 2) return;
    // Troca a cada 8 s; deslizar reinicia a contagem.
    const t = setTimeout(() => go(i + 1), 8000);
    return () => clearTimeout(t);
  }, [hero, shown, cur]);

  // Deslizar o destaque para o lado: próximo / anterior. Tocar na arte abre a página do título.
  const swipe = React.useRef(null);
  const hold = useLongPress(() => h && ctx.heroMenu(h));
  const heroTouch = {
    onTouchStart: (e) => {
      if (!e.target.closest('button')) hold.handlers.onTouchStart(e);
      const t = e.touches[0];
      swipe.current = { x: t.clientX, y: t.clientY, moved: false };
    },
    onTouchMove: hold.handlers.onTouchMove,
    onTouchCancel: hold.handlers.onTouchCancel,
    onContextMenu: hold.handlers.onContextMenu,
    onTouchEnd: (e) => {
      hold.handlers.onTouchEnd(e);
      const s0 = swipe.current;
      if (!s0 || hero.length < 2) return;
      const t = e.changedTouches[0];
      const dx = t.clientX - s0.x;
      const dy = t.clientY - s0.y;
      if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.3) {
        s0.moved = true;
        go(i + (dx < 0 ? 1 : -1));
      }
    },
    onClick: hold.wrap((e) => {
      if (swipe.current && swipe.current.moved) {
        swipe.current = null;
        return;
      }
      if (e.target.closest('button')) return;
      if (h) ctx.open(h);
    }),
  };

  // iPhone: no topo da página nada escurece a imagem do destaque; depois que ela passa, as fileiras somem
  // sob a barra como nas outras abas (html.home-rows, em styles.css).
  useEffect(() => {
    const m = document.querySelector('.main');
    if (!isPhone || !m) return;
    const root = document.documentElement.classList;
    const on = () => root.toggle('home-rows', m.scrollTop > 110);
    on();
    m.addEventListener('scroll', on, { passive: true });
    return () => {
      m.removeEventListener('scroll', on);
      root.remove('home-rows');
    };
  }, []);

  const { cont } = ctx;
  const favs = pdata.favs.map((id) => cat.byKey.get('live:' + id)).filter(Boolean);
  const recents = recentChannels(pdata, cat, 20);
  const pins = pdata.pins
    .map((p) => {
      const list = cat[p.kind] || [];
      const items = inCategory(list, p.id);
      return { ...p, items: p.kind === 'live' ? items.slice(0, 20) : [...items].sort(byRecent).slice(0, 20) };
    })
    .filter((p) => p.items.length);
  const h = hero[i];
  useEffect(() => {
    // Procura a imagem larga do título na tela e, um por vez, a dos seguintes: a troca já vem nítida.
    let alive = true;
    (async () => {
      for (let n = 0; n < hero.length && alive; n++) {
        const it = hero[(i + n) % hero.length];
        const art = artOf(pdata, it);
        if (wides.get(it, art, tmdbKey) !== undefined) continue;
        const url = await wides.load({ api: ctx.api, it, art, tmdbKey, order: ctx.prefs.artOrder });
        if (alive) (url ? bump : setMiss)((x) => x + 1);
      }
    })();
    return () => (alive = false);
  }, [hero, shown, tmdbKey]);
  const wide = h && wideOf(h);
  const hArt = h && artOf(pdata, h);
  const hSrc = h && (wide === undefined ? '' : wide || (hArt && hArt.img) || h.img);
  const eyebrow = h && picks[i].why;

  const recentMenu = (c) => ctx.channelMenu(c, { recent: true });

  // Fileiras do Início: cada uma tem id, título (para "Organizar Início") e render. A ordem é por pessoa.
  const [organize, setOrganize] = useState(false);
  // As ocultas não aparecem no Início, nem o título: exibir e ocultar é só em "Organizar Início".
  const collapsed = pdata.homeCollapsed || [];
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
              progress={x.dur ? x.pos / x.dur : x.next ? null : 0}
              badge={nowBadge(onTvNow, x) || fmtLeft(x) || (x.next ? 'Próximo episódio' : '')}
              sub={x.epLabel}
              onClick={() => (onTvNow.key === x.key ? showCastControl(true) : resume(ctx, x))}
              onLongPress={() => ctx.contMenu(x)}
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
    .sort((a, b) => lastAt(b.eps) - lastAt(a.eps))
    .filter((x, i, all) => all.findIndex((y) => groupOf(y.it) === groupOf(x.it)) === i);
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
            const art = artOf(pdata, it);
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
      title: p.name,
      star: true,
      head: <><Icon name="starFill" size={18} className="star-ico" /> {p.name}</>,
      body: () => (
        <>
          {p.items.map((it) =>
            p.kind === 'live' ? (
              <ChannelCard key={it.id} ch={it} onClick={(c) => playLive(ctx, c)} onLongPress={ctx.channelMenu} />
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
            <ChannelCard key={c.id} ch={c} onClick={(x) => playLive(ctx, x)} onLongPress={ctx.channelMenu} />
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
          <HeroImage
            key={h.type + h.id}
            src={hSrc}
            name={h.name}
            className="hero-bg"
            onError={() => wide && (wides.drop(h), bump((x) => x + 1))}
          />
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
                <button key={k} className={'dot' + (k === i ? ' on' : '')} onClick={() => go(k)} aria-label={`Destaque ${k + 1}`} />
              ))}
            </div>
          </div>
        </section>
      )}

      {order.map((id) => {
        const sec = sections[id];
        return sec && !collapsed.includes(id) ? (
          <Shelf key={id} title={sec.head} onTitle={sec.page ? () => ctx.openListPage(sec.page) : undefined}>
            {sec.body()}
          </Shelf>
        ) : null;
      })}

      <div className="home-edit">
        <button className="pill" onClick={() => setOrganize(true)}>
          <Icon name="reorder" size={18} /> Organizar Início
        </button>
      </div>

      {organize && (
        <Organize
          items={order.filter((id) => sections[id]).map((id) => ({ id, title: sections[id].title, star: sections[id].star }))}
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
