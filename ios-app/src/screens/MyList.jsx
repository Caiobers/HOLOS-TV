import React, { useEffect, useMemo, useRef, useState } from 'react';
import ListPage from './ListPage.jsx';
import { Brand, Card, Collapsible, Icon, Shelf, dialog } from '../components/ui.jsx';
import { finishedList, playEpisode, playMovie, resume, seasonsOf } from '../lib/actions.js';
import { storedInfo } from '../lib/infocache.js';
import { autoDlMode } from '../lib/autodl.js';
import { fmtBytes, queueDownload, removeDownload, useDownloads } from '../lib/downloads.js';
import { nowBadge, showCastControl, useNowOnTv } from '../lib/cast.js';
import { fmtLeft, isFinished } from '../lib/store.js';
import { myListKeys } from '../lib/mylist.js';
import { groupOf, histOf, keysOf, ratingOf, uniqTitles } from '../lib/versions.js';
import { deviceName } from '../lib/device.js';

/** Minha Lista: Continuar Assistindo, Séries, Filmes e Já assistidos (filme visto até o fim ou avaliado; série com todos os episódios vistos). */
export default function MyList({ ctx }) {
  const { cat, pdata, cont } = ctx;
  const onTvNow = useNowOnTv();
  const done = finishedList(pdata);
  const mine = uniqTitles(myListKeys(pdata, ctx.doneSeries, (k) => (cat.byKey.has(k) ? keysOf(cat.byKey.get(k)) : [k])).map((k) => cat.byKey.get(k)).filter(Boolean)).map(ctx.withArt);
  const ser = mine.filter((x) => x.type === 'series');
  const vod = mine.filter((x) => x.type === 'movie');
  // Já assistidos: filme visto até o fim ou avaliado (Gostei/Não gostei); série só com TODOS os episódios vistos.
  const seen = new Set();
  const watched = [];
  for (const h of done) {
    if (h.type !== 'movie') continue;
    const it = cat.byKey.get(h.key);
    if (it && !seen.has(groupOf(it))) seen.add(groupOf(it)) && watched.push(it);
  }
  for (const k of Object.keys(pdata.ratings)) {
    if (!k.startsWith('movie:')) continue;
    const it = cat.byKey.get(k);
    if (it && !seen.has(groupOf(it))) seen.add(groupOf(it)) && watched.push(it);
  }
  const seriesEps = useSeriesEpisodes(ctx);
  const doneSeries = Object.entries(seriesEps)
    .filter(([, ids]) => ids.length && ids.every((id) => isFinished(pdata.history['ep:' + id])))
    .map(([k]) => k)
    .sort((a, b) => ((pdata.history[b] || {}).at || 0) - ((pdata.history[a] || {}).at || 0));
  for (const k of doneSeries) {
    const it = cat.byKey.get(k);
    if (it && !seen.has(groupOf(it))) seen.add(groupOf(it)) && watched.push(it);
  }
  const rateBadge = (it) => {
    const r = ratingOf(pdata, it);
    return r === 1 ? <Icon name="thumbUp" size={15} /> : r === -1 ? <Icon name="thumbDown" size={15} /> : null;
  };
  const watchedMovies = watched.filter((it) => it.type === 'movie');
  const watchedSeries = watched.filter((it) => it.type === 'series');
  const off = pdata.listCollapsed || [];
  const toggle = (id) =>
    ctx.update((d) => {
      const c = d.listCollapsed || [];
      d.listCollapsed = c.includes(id) ? c.filter((x) => x !== id) : [...c, id];
      return d;
    });
  const dls = Object.values(useDownloads()).sort((a, b) => (a.seriesName || a.name).localeCompare(b.seriesName || b.name) || (a.season || 0) - (b.season || 0) || (a.episode || 0) - (b.episode || 0));
  const dlSub = (d) => {
    const size = fmtBytes(d.bytes);
    const ep = d.kind === 'ep' ? `T${d.season}E${d.episode} · ` : '';
    return ep + dlState(d, size);
  };
  const dlState = (d, size) => {
    if (d.status === 'done') return `Baixado${size ? ' · ' + size : ''}${d.converted ? ' · pronto para transmitir' : d.convertError ? ' · não foi convertido' : ''}`;
    if (d.status === 'downloading') return `Baixando ${Math.round((d.progress || 0) * 100)}%${size ? ' de ' + size : ''}`;
    if (d.status === 'converting') return `Convertendo para transmissão ${Math.round((d.progress || 0) * 100)}%`;
    if (d.status === 'queued') return 'Na fila';
    if (d.status === 'waiting') return autoDlMode(ctx.prefs) === 'any' ? 'Na espera · toque para baixar agora' : 'Esperando o Wi-Fi · toque para baixar agora';
    if (d.status === 'paused') return 'Pausado · toque para continuar';
    return 'Falhou · toque para tentar de novo';
  };
  const playDl = async (d) => {
    if (['waiting', 'paused', 'error'].includes(d.status)) return queueDownload(ctx.api, { ...d, status: undefined });
    if (d.status === 'converting')
      return dialog.confirm('Convertendo para transmissão', { sub: `O ${deviceName} está deixando o vídeo compatível com AirPlay e Google Cast. Deixe o app aberto até terminar.`, ok: 'OK' });
    if (d.status !== 'done') {
      if (await dialog.confirm(`Cancelar o download de ${d.name}?`, { ok: 'Cancelar download', danger: true })) removeDownload(d.key);
      return;
    }
    if (d.kind === 'movie') {
      const h = pdata.history['movie:' + d.id];
      return playMovie(ctx, { id: d.id, name: d.name, img: d.img, ext: d.ext }, h && !isFinished(h) ? h.pos : 0);
    }
    const h = pdata.history['ep:' + d.id];
    playEpisode(
      ctx,
      { id: d.seriesId, name: d.seriesName, img: d.seriesImg },
      { id: d.id, title: d.epTitle, season: d.season, episode: d.episode, ext: d.ext, img: d.img },
      h && !isFinished(h) ? h.pos : 0,
    );
  };
  const removeDl = async (d) => (await dialog.confirm(`Apagar o download de ${d.name}?`, { sub: `O arquivo sai deste ${deviceName}.`, ok: 'Apagar', danger: true })) && removeDownload(d.key);
  const page = ctx.listPage;
  const back = useRef(false); // voltou de uma subpágina: a lista entra pela esquerda
  if (page) back.current = true;
  const setPage = ctx.setListPage;
  const sorts = pdata.listSort || {};
  const setSort = (id, v) =>
    ctx.update((d) => {
      d.listSort = { ...(d.listSort || {}), [id]: v };
      return d;
    });
  const lastSeen = (it) => (histOf(pdata, it) || {}).at || 0;
  const listOrder = new Map(mine.map((it, i) => [`${it.type}:${it.id}`, mine.length - i]));
  const titleEntries = (items, badge) =>
    items.map((it) => ({
      key: it.type + it.id, item: it, name: it.name, recent: listOrder.get(`${it.type}:${it.id}`) || lastSeen(it), added: it.added, rating: it.rating,
      watched: lastSeen(it), badge: badge ? badge(it) : null, onClick: ctx.open, onLongPress: ctx.listMenu,
    }));
  const pages = {
    series: { title: 'Séries', entries: () => titleEntries(ser, ctx.newBadge) },
    movies: { title: 'Filmes', entries: () => titleEntries(vod) },
    seenMovies: { title: 'Filmes já assistidos', entries: () => titleEntries(watchedMovies, rateBadge) },
    seenSeries: { title: 'Séries já assistidas', entries: () => titleEntries(watchedSeries, rateBadge) },
    downloads: {
      title: 'Baixados',
      entries: () =>
        dls.map((d) => ({
          key: d.key, item: { name: d.kind === 'ep' ? d.seriesName : d.name, img: d.kind === 'ep' ? d.seriesImg || d.img : d.img, hq: true },
          name: d.kind === 'ep' ? `${d.seriesName} ${String(d.season).padStart(3, '0')} ${String(d.episode).padStart(3, '0')}` : d.name,
          recent: d.at, added: d.at, watched: (pdata.history[(d.kind === 'ep' ? 'ep:' : 'movie:') + d.id] || {}).at || 0,
          sub: dlSub(d), progress: d.status === 'done' ? null : d.progress || 0, onClick: () => playDl(d), onLongPress: () => removeDl(d),
        })),
    },
  };
  if (page && pages[page])
    return (
      <ListPage
        title={pages[page].title}
        entries={pages[page].entries()}
        sort={sorts[page] || 'recent'}
        onSort={(v) => setSort(page, v)}
        onBack={() => setPage(null)}
      />
    );
  const removeList = async (it) => (await dialog.confirm(`Remover ${it.name} da Minha Lista?`, { ok: 'Remover', danger: true })) && ctx.toggleList(it);

  if (!cont.length && !mine.length && !watched.length && !dls.length)
    return (
      <div className="page">
        <div className="center-msg">
          <h2>Sua lista está vazia</h2>
          <p>Abra um filme ou série e toque em + Minha Lista.</p>
          <button className="pill primary" onClick={() => ctx.setTab('Filmes')}>
            Ver filmes
          </button>
        </div>
        <Brand />
      </div>
    );

  return (
    <div className={'page' + (back.current ? ' page-back' : '')}>
      {cont.length > 0 && (
        <Shelf title="Continuar Assistindo">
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
        </Shelf>
      )}
      {ser.length > 0 && (
        <Shelf title="Séries" onTitle={() => setPage('series')}>
          {ser.map((it) => (
            <Card key={it.id} item={it} badge={ctx.newBadge(it)} onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Shelf>
      )}
      {vod.length > 0 && (
        <Shelf title="Filmes" onTitle={() => setPage('movies')}>
          {vod.map((it) => (
            <Card key={it.id} item={it} onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Shelf>
      )}
      {dls.length > 0 && (
        <Shelf title="Baixados" onTitle={() => setPage('downloads')}>
          {dls.map((d) => (
            <Card
              key={d.key}
              item={{ name: d.kind === 'ep' ? d.seriesName : d.name, img: d.img, hq: true }}
              shape="wide"
              progress={d.status === 'done' ? null : d.progress || 0}
              badge={d.status === 'done' ? '⬇︎ Offline' : null}
              sub={dlSub(d)}
              onClick={() => playDl(d)}
              onLongPress={() => removeDl(d)}
            />
          ))}
        </Shelf>
      )}
      {watchedMovies.length > 0 && (
        <Collapsible id="seenMovies" title="Filmes já assistidos" off={off.includes('seenMovies')} onToggle={toggle} onTitle={() => setPage('seenMovies')}>
          {watchedMovies.map((it) => (
            <Card key={it.type + it.id} item={it} badge={rateBadge(it)} onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Collapsible>
      )}
      {watchedSeries.length > 0 && (
        <Collapsible id="seenSeries" title="Séries já assistidas" off={off.includes('seenSeries')} onToggle={toggle} onTitle={() => setPage('seenSeries')}>
          {watchedSeries.map((it) => (
            <Card key={it.type + it.id} item={it} badge={rateBadge(it)} onClick={ctx.open} onLongPress={ctx.listMenu} />
          ))}
        </Collapsible>
      )}
      <p className="muted small">Segure um título para tirá-lo da lista. Downloads são apagados sozinhos depois de assistidos até o fim.</p>
      <Brand />
    </div>
  );
}

/**
 * Episódios de cada série com algum episódio visto ({"series:12": [ids]}), da ficha guardada no aparelho.
 * Sem ficha guardada, busca no servidor (uma de cada vez) e guarda para as próximas.
 */
function useSeriesEpisodes(ctx) {
  const { pdata, api } = ctx;
  // Candidatas: séries com o último episódio visto até o fim, ou com algum episódio marcado como assistido.
  const keys = useMemo(() => {
    const out = new Set();
    for (const [k, h] of Object.entries(pdata.history)) {
      if (!h) continue;
      if (k.startsWith('series:') && isFinished(h)) out.add(k);
      else if (k.startsWith('ep:') && h.series && isFinished(h)) out.add('series:' + h.series);
    }
    return [...out].sort();
  }, [pdata.history]);
  const [eps, setEps] = useState({});
  useEffect(() => {
    let alive = true;
    (async () => {
      for (const k of keys) {
        if (!alive) return;
        if (eps[k]) continue;
        const id = k.slice(7);
        let info = await storedInfo('series', id);
        if (!info && api) {
          try {
            info = await api.seriesInfo(id);
          } catch {}
        }
        if (!alive || !info) continue;
        const ids = seasonsOf(info).flatMap((s) => s.eps.map((e) => e.id));
        setEps((m) => ({ ...m, [k]: ids }));
      }
    })();
    return () => {
      alive = false;
    };
  }, [keys.join(',')]);
  return eps;
}
