import React, { useEffect, useState } from 'react';
import { Art, DetailHero, heroPick, DownloadButton, Icon, RoundButton, Synopsis, TitleAction } from '../components/ui.jsx';
import { askDownload, downloadKey, removeDownload, useDownloads } from '../lib/downloads.js';
import { isNativeIOS } from '../lib/player.js';
import { fmtDur, toSec } from '../lib/durations.js';
import { useLeave } from '../lib/leave.jsx';
import { deviceName } from '../lib/device.js';
import { playMovie } from '../lib/actions.js';
import { loadInfo } from '../lib/infocache.js';
import { cachedSynopsis, findSynopsis } from '../lib/art.js';
import { artOf, histOf, ratingOf, startVersion } from '../lib/versions.js';
import { PlayOrControl } from '../components/Cast.jsx';
import Versions, { versionName } from '../components/Versions.jsx';
import { fmtLeft, isFinished } from '../lib/store.js';

/** Página do filme: sinopse (get_vod_info), Assistir/Continuar, Minha Lista e joinhas. */
export default function MovieDetail({ ctx, item: opened, onClose }) {
  const leave = useLeave();
  const [item, setItem] = useState(() => startVersion(ctx.pdata, opened));
  const [info, setInfo] = useState(null);
  useEffect(
    () =>
      loadInfo(
        ctx.api,
        'movie',
        item.id,
        (o) => setInfo((o && o.info) || {}),
        () => setInfo({}),
      ),
    [item.id],
  );
  const dls = useDownloads();
  const dl = dls[downloadKey('movie', item.id)] || null;
  const h = histOf(ctx.pdata, item); // de qualquer versão: trocar não perde o ponto
  const canResume = h && !isFinished(h) && h.pos > 30;
  const r = ratingOf(ctx.pdata, item);
  const back = info && ((Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || info.cover_big || info.movie_image);
  const year = info && (info.releasedate || info.release_date || '').slice(0, 4);
  // Do servidor vem "01:52:00" (ou só os segundos); mostra "1h 52 min".
  const dur = info && (fmtDur(toSec(info.duration) || Number(info.duration_secs) || 0) || (/[1-9]/.test(info.duration || '') ? info.duration : ''));
  const meta = [year, info && info.genre, dur].filter(Boolean).join(' · ');
  const own = info ? info.plot || info.description || '' : '';
  const [syn, setSyn] = useState(() => cachedSynopsis('movie:' + item.id));
  useEffect(() => {
    if (!info || own) return;
    let alive = true;
    findSynopsis('movie:' + item.id, info.name || item.name, 'movie', { tmdbKey: ctx.prefs.tmdbKey || '', tmdbId: info.tmdb_id || info.tmdb || '', year, imgs: [].concat(info.backdrop_path || [], info.movie_image || [], item.img || []) }).then((t) => alive && t && setSyn(t));
    return () => {
      alive = false;
    };
  }, [info, own]);

  return (
    <div className="detail" ref={leave}>
      <DetailHero {...heroPick(artOf(ctx.pdata, item), back, item.img, { loading: !info, detail: true })} name={item.name} onClose={onClose} cast={ctx.castButton} />
      <div className="detail-body">
        <Art src={item.img} name={item.name} className="detail-poster" />
        <div className="detail-info">
          <div className="eyebrow">Filme</div>
          <h1>{item.name}</h1>
          {meta && <div className="muted">{meta}</div>}
          <Versions item={item} onPick={(v) => (setInfo(null), setItem(v))} />
          <div className="t-acts">
            <PlayOrControl item={item}>
              <button className="pill primary big play-btn" onClick={() => playMovie(ctx, { ...item, ext: (info && info.container_extension) || item.ext, wide: (info && Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || '' }, canResume ? h.pos : 0)}>
                <Icon name="play" size={18} /> {canResume ? 'Continuar' : 'Assistir'}
              </button>
            </PlayOrControl>
            <TitleAction label="Minha Lista">
              <RoundButton icon={ctx.inList(item) ? 'check' : 'plus'} on={ctx.inList(item)} label="Minha Lista" onClick={() => ctx.toggleList(item)} />
            </TitleAction>
            {isNativeIOS() && (
              <TitleAction label={dl && dl.status === 'done' ? 'Baixado' : 'Baixar'}>
                <DownloadButton
                  d={dl}
                  label="Baixar filme"
                  onStart={() => askDownload(ctx.api, { kind: 'movie', id: item.id, ext: (info && info.container_extension) || item.ext, name: versionName(item), img: item.img })}
                  onRemove={() => removeDownload(downloadKey('movie', item.id))}
                />
              </TitleAction>
            )}
            <TitleAction label="Gostei">
              <RoundButton icon="thumbUp" on={r === 1} label="Gostei" onClick={() => ctx.rate(item, 1)} />
            </TitleAction>
            <TitleAction label="Não gostei">
              <RoundButton icon="thumbDown" on={r === -1} label="Não gostei" onClick={() => ctx.rate(item, -1)} />
            </TitleAction>
          </div>
          {canResume && <div className="muted small">{fmtLeft(h)}</div>}
          {dl && dl.status === 'done' && <div className="muted small">Baixado neste {deviceName}: toca sem internet.</div>}
          <Synopsis text={info ? own || syn : 'Carregando…'} />
          {info && info.cast && <p className="muted small">Elenco: {info.cast}</p>}
        </div>
      </div>
    </div>
  );
}
