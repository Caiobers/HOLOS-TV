import React, { useEffect, useMemo, useState } from 'react';
import { Art, DetailHero, heroPick, DownloadButton, Icon, RoundButton, Synopsis, TitleAction, dialog, haptic, useLongPress } from '../components/ui.jsx';
import { askDownload, downloadKey, removeDownload, useDownloads } from '../lib/downloads.js';
import { epName, nextEpisodeOf, playEpisode, seasonsOf } from '../lib/actions.js';
import { isFinished } from '../lib/store.js';
import { nextToWatch, placeOf } from '../lib/continue.js';
import { artOf, histOf, ratingOf, startVersion } from '../lib/versions.js';
import { PlayOrControl } from '../components/Cast.jsx';
import PillMenu from '../components/PillMenu.jsx';
import Versions from '../components/Versions.jsx';
import { loadInfo } from '../lib/infocache.js';
import { cachedSynopsis, findSynopsis } from '../lib/art.js';
import { isNativeIOS } from '../lib/player.js';
import { fmtDur, seasonSummary, toSec } from '../lib/durations.js';
import { useLeave } from '../lib/leave.jsx';
import { useEpTimes, useFocusTimes } from '../lib/epTimes.js';

/** Página da série: temporadas e episódios (get_series_info), com progresso por episódio. */
export default function SeriesDetail({ ctx, item: opened, onClose }) {
  const leave = useLeave();
  // Vindo de Novos Episódios (goSeason), fica na versão que tem o episódio.
  const [item, setItem] = useState(() => (opened.goSeason ? opened : startVersion(ctx.pdata, opened)));
  const [data, setData] = useState(null);
  const [err, setErr] = useState('');
  const [season, setSeason] = useState(null);
  useEffect(
    () =>
      loadInfo(
        ctx.api,
        'series',
        item.id,
        (o) => setData(o || {}),
        (e) => setErr(e.message),
      ),
    [item.id],
  );

  const seasons = useMemo(() => seasonsOf(data), [data]);

  const h = histOf(ctx.pdata, item); // de qualquer versão: trocar continua no mesmo episódio
  useEffect(() => {
    if (seasons.length && !seasons.some((s) => s.n === season)) setSeason(item.goSeason && seasons.some((s) => s.n === item.goSeason) ? item.goSeason : h && seasons.some((s) => s.n === String(h.season)) ? String(h.season) : seasons[0].n);
  }, [seasons]);

  const info = (data && data.info) || {};
  // Sinopse: a do servidor (plot ou description); sem ela, a do TMDB em português (guardada no aparelho).
  const own = info.plot || info.description || item.plot || '';
  const [syn, setSyn] = useState(() => cachedSynopsis('series:' + item.id));
  useEffect(() => {
    if (!data || own) return;
    let alive = true;
    findSynopsis('series:' + item.id, info.name || item.name, 'series', {
      tmdbKey: ctx.prefs.tmdbKey || '',
      tmdbId: info.tmdb || info.tmdb_id || item.tmdb || '',
      year: (info.releaseDate || info.release_date || '').slice(0, 4),
      seasons: seasons.length,
      imgs: [].concat(info.backdrop_path || [], info.cover || [], item.img || []),
    }).then((t) => alive && t && setSyn(t));
    return () => {
      alive = false;
    };
  }, [data, own]);
  const back = (Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || item.backdrop || info.cover;
  const cur = seasons.find((s) => s.n === season);
  const fresh = new Set((ctx.newEps[item.id] || []).map((e) => e.id));
  const times = useEpTimes();
  useFocusTimes(seasons, season, ctx.inList(item));
  // Tempo do episódio: o do servidor, o lido do vídeo ou o de quando foi assistido.
  const durOf = (e) => {
    const eh = ctx.pdata.history['ep:' + e.id];
    return toSec(e.dur) || times[e.id] || (eh && eh.dur) || 0;
  };
  const r = ratingOf(ctx.pdata, item);

  const sItem = { ...item, wide: back || '' };
  const dls = useDownloads();
  const epEntry = (e) => ({
      kind: 'ep', id: e.id, ext: e.ext, name: `${item.name} · T${e.season}E${e.episode}`, img: e.img || back || item.img,
      seriesId: item.id, seriesName: item.name, seriesImg: item.img, season: e.season, episode: e.episode, epTitle: e.title || '',
    });
  const queueEp = (e) => askDownload(ctx.api, epEntry(e));
  const all = seasons.flatMap((s) => s.eps);
  const lastEp = h && h.epId && all[placeOf(all, h)];
  // Episódio já assistido: o botão passa para o próximo não visto, o mesmo do Continuar Assistindo (com todos vistos, o seguinte).
  const nextEp = lastEp && isFinished(h) ? nextToWatch(seasons, h, ctx.pdata.history, isFinished) || nextEpisodeOf(seasons, lastEp.id) : null;
  const nextAt = nextEp ? ctx.pdata.history['ep:' + nextEp.id] : null;
  const resumeEp = nextEp || lastEp;

  // Marcar como assistido: com episódios anteriores ainda não vistos, pergunta se marca só este ou todos.
  const markEp = async (e, done) => {
    if (done) {
      const all = seasons.flatMap((s) => s.eps);
      const idx = all.findIndex((x) => x.id === e.id);
      const before = all.slice(0, Math.max(0, idx)).filter((x) => !isFinished(ctx.pdata.history['ep:' + x.id]));
      if (before.length) {
        const n = before.length;
        const pick = await dialog.choose('Marcar como assistido', {
          sub: n === 1 ? 'Há 1 episódio anterior que você ainda não viu.' : `Há ${n} episódios anteriores que você ainda não viu.`,
          options: [
            { label: 'Só este episódio', value: 'one' },
            { label: n === 1 ? 'Este e o anterior' : `Este e os ${n} anteriores`, value: 'all' },
          ],
        });
        if (!pick) return;
        if (pick === 'all') for (const x of before) ctx.markWatched(x.id, true, item.id);
      }
    }
    ctx.markWatched(e.id, done, item.id);
    haptic(done ? 'success' : 'light');
  };

  return (
    <div className="detail" ref={leave}>
      <DetailHero {...heroPick(artOf(ctx.pdata, item), back, item.img, { loading: !data && !err, detail: true })} name={item.name} onClose={onClose} cast={ctx.castButton} />
      <div className="detail-body col">
        <div className="detail-top">
          <Art src={item.img} name={item.name} className="detail-poster" />
          <div className="detail-info">
            <div className="eyebrow">Série</div>
            <h1>{item.name}</h1>
            <div className="muted">{[info.releaseDate && info.releaseDate.slice(0, 4), info.genre, seasons.length > 1 && `${seasons.length} temporadas`].filter(Boolean).join(' · ')}</div>
            <Versions item={item} onPick={(v) => (setData(null), setErr(''), setItem(v))} />
            <div className="t-acts">
              <PlayOrControl item={item}>
                {resumeEp && (
                  <button className="pill primary big play-btn" onClick={() => playEpisode(ctx, sItem, resumeEp, nextEp ? (nextAt && !isFinished(nextAt) ? nextAt.pos : 0) : isFinished(h) ? 0 : h.pos)}>
                    <Icon name="play" size={18} /> {nextEp ? 'Assistir' : 'Continuar'} T{resumeEp.season}E{resumeEp.episode}
                  </button>
                )}
                {!resumeEp && seasons[0] && seasons[0].eps[0] && (
                  <button className="pill primary big play-btn" onClick={() => playEpisode(ctx, sItem, seasons[0].eps[0])}>
                    <Icon name="play" size={18} /> Assistir T{seasons[0].eps[0].season}E{seasons[0].eps[0].episode}
                  </button>
                )}
              </PlayOrControl>
              <TitleAction label="Minha Lista">
                <RoundButton icon={ctx.inList(item) ? 'check' : 'plus'} on={ctx.inList(item)} label="Minha Lista" onClick={() => ctx.toggleList(item)} />
              </TitleAction>
              <TitleAction label="Gostei">
                <RoundButton icon="thumbUp" on={r === 1} label="Gostei" onClick={() => ctx.rate(item, 1)} />
              </TitleAction>
              <TitleAction label="Não gostei">
                <RoundButton icon="thumbDown" on={r === -1} label="Não gostei" onClick={() => ctx.rate(item, -1)} />
              </TitleAction>
            </div>
            <Synopsis text={data ? own || syn : err || 'Carregando…'} />
          </div>
        </div>
        {seasons.length > 0 && (
          <div className="season-row">
            <SeasonPicker seasons={seasons} season={season} onPick={setSeason} durOf={durOf} seen={(e) => isFinished(ctx.pdata.history['ep:' + e.id])} />
            {isNativeIOS() && cur && cur.eps.length > 0 && <SeasonDownload n={cur.n} eps={cur.eps} dls={dls} onStart={() => askDownload(ctx.api, cur.eps.map(epEntry))} />}
            {cur && <span className="season-sum">{seasonSummary(cur.eps, durOf).split(' · ').map((x) => <span key={x}>{x}</span>)}</span>}
          </div>
        )}
        <div className="eps">
          {cur &&
            cur.eps.map((e) => (
               <EpRow
                 key={e.id} ctx={ctx} item={item} e={e} isNew={fresh.has(e.id)} durSec={durOf(e)}
                 onPlay={(eh) => playEpisode(ctx, sItem, e, eh && !isFinished(eh) ? eh.pos : 0)}
                 dl={isNativeIOS() ? dls[downloadKey('ep', e.id)] || null : undefined}
                 onDownload={() => queueEp(e)}
                 onMark={(done) => markEp(e, done)}
               />
            ))}
        </div>
      </div>
    </div>
  );
}

/** Pílula com a temporada atual; tocar abre o menu para trocar. Com uma temporada só, é apenas o nome. */
function SeasonPicker({ seasons, season, onPick, durOf, seen }) {
  return (
    <PillMenu
      label={`Temporada ${season}`}
      value={season}
      onPick={onPick}
      rows={seasons.map((s) => {
        const n = s.eps.filter(seen).length;
        const all = n > 0 && n === s.eps.length;
        return {
          id: s.n, label: `Temporada ${s.n}`, sub: seasonSummary(s.eps, durOf),
          end: n > 0 && <span className={'sp-seen' + (all ? ' all' : '')}>{all ? 'Assistida' : `${n} de ${s.eps.length}`}</span>,
        };
      })}
    />
  );
}

/** Baixar a temporada inteira: botão redondo igual ao dos episódios, sempre com confirmação. */
function SeasonDownload({ n, eps, dls, onStart }) {
  const list = eps.map((e) => dls[downloadKey('ep', e.id)]).filter(Boolean);
  const done = list.filter((d) => d.status === 'done');
  const busy = list.filter((d) => ['downloading', 'queued', 'converting'].includes(d.status));
  const all = done.length === eps.length;
  const d = all
    ? { status: 'done' }
    : busy.length
      ? { status: 'downloading', progress: (done.length + busy.reduce((t, x) => t + (x.status === 'downloading' ? x.progress || 0 : 0), 0)) / eps.length }
      : null;
  const left = eps.length - done.length;
  const start = async () => {
    const ok = await dialog.confirm(`Baixar a temporada ${n} inteira?`, {
      sub: done.length ? `Faltam ${left} de ${eps.length} episódios.` : eps.length === 1 ? 'É 1 episódio.' : `São ${eps.length} episódios.`,
      ok: 'Baixar',
    });
    if (ok) onStart();
  };
  // Baixada inteira: apaga tudo. Baixando: cancela só o que falta.
  const remove = () => (all ? done : busy).forEach((x) => removeDownload(x.key));
  return (
    <DownloadButton small d={d} label={`Baixar temporada ${n}`} what={all ? `a temporada ${n} baixada` : `o download da temporada ${n}`} onStart={start} onRemove={remove} />
  );
}

/** Episódio: toque toca; segurar marca ou desmarca como assistido (igual ao Android). À direita, os ícones
 *  de baixar e de assistido: apagado até assistir; assistido fica com contorno e ✓ em amarelo (tocar alterna). */
function EpRow({ ctx, item, e, isNew, onPlay, durSec, dl, onDownload, onMark }) {
  const eh = ctx.pdata.history['ep:' + e.id];
  const seen = isFinished(eh);
  const p = eh && eh.dur && !seen ? eh.pos / eh.dur : 0;
  const toggle = () => onMark(!seen);
  // Muitos servidores mandam só "S01 E01" como título: não repete o código, mostra "Episódio 1".
  const epTitle = epName(e, item.name).replace(/^(s|t)\d+\s*[ex]\d+[\s\-–:]*/i, '');
  const lp = useLongPress(toggle);
  const stop = (ev) => ev.stopPropagation();
  return (
    <button className={'ep' + (seen ? ' seen' : '')} onClick={lp.wrap(() => onPlay(eh))} {...lp.handlers}>
      <div className="ep-thumb">
        <Art src={e.img || item.img} name={`E${e.episode}`} wide />
        {p > 0 && (
          <div className="track thin abs">
            <div className="bar" style={{ width: `${p * 100}%` }} />
          </div>
        )}
      </div>
      <div className="ep-text">
        <div className="ep-title">
          {epTitle ? `${e.episode}. ${epTitle}` : `Episódio ${e.episode}`}
        </div>
        <div className="muted small">
          {isNew && <span className="ep-new">Novo</span>}
          {fmtDur(durSec)}
        </div>
        {e.plot && <div className="ep-plot muted small">{e.plot}</div>}
      </div>
      <span className="ep-icons" onClick={stop} onTouchStart={stop} onMouseDown={stop}>
        {dl !== undefined && (
          <DownloadButton small d={dl} label="Baixar episódio" onStart={onDownload} onRemove={() => removeDownload(downloadKey('ep', e.id))} />
        )}
        <span
          role="button"
          tabIndex={0}
          className={'ep-seen' + (seen ? ' on' : '')}
          onClick={toggle}
          aria-label={seen ? 'Assistido (tocar desmarca)' : 'Marcar como assistido'}
          title={seen ? 'Assistido' : 'Marcar como assistido'}
        >
          <Icon name="check" size={18} />
        </span>
      </span>
    </button>
  );
}
