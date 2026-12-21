import React, { useEffect, useState } from 'react';
import { Art, DetailHero, heroPick, DownloadButton, Icon, RoundButton } from '../components/ui.jsx';
import { askDownload, downloadKey, removeDownload, useDownloads } from '../lib/downloads.js';
import { isNativeIOS } from '../lib/player.js';
import { playMovie } from '../lib/actions.js';
import { loadInfo } from '../lib/infocache.js';
import { cachedSynopsis, findSynopsis } from '../lib/art.js';
import { fmtLeft, isFinished } from '../lib/store.js';

/** Página do filme: sinopse (get_vod_info), Assistir/Continuar, Minha Lista e joinhas. */
export default function MovieDetail({ ctx, item, onClose }) {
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
  const h = ctx.pdata.history['movie:' + item.id];
  const canResume = h && !isFinished(h) && h.pos > 30;
  const r = ctx.pdata.ratings['movie:' + item.id] || 0;
  const back = info && ((Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || info.cover_big || info.movie_image);
  const year = info && (info.releasedate || info.release_date || '').slice(0, 4);
  const dur = info && info.duration;
  const meta = [year, info && info.genre, dur].filter(Boolean).join(' · ');
  const own = info ? info.plot || info.description || '' : '';
  const [syn, setSyn] = useState(() => cachedSynopsis('movie:' + item.id));
  useEffect(() => {
    if (!info || own) return;
    let alive = true;
    findSynopsis('movie:' + item.id, info.name || item.name, 'movie', { tmdbKey: ctx.prefs.tmdbKey || '', tmdbId: info.tmdb_id || info.tmdb || '', year }).then((t) => alive && t && setSyn(t));
    return () => {
      alive = false;
    };
  }, [info, own]);

  return (
    <div className="detail">
      <DetailHero {...heroPick(ctx.pdata.art['movie:' + item.id], back, item.img, { loading: !info, detail: true })} name={item.name} onClose={onClose} cast={ctx.castButton} />
      <div className="detail-body">
        <Art src={item.img} name={item.name} className="detail-poster" />
        <div className="detail-info">
          <div className="eyebrow">Filme</div>
          <h1>{item.name}</h1>
          {meta && <div className="muted">{meta}</div>}
          <p className="synopsis">{info ? own || syn || 'Sem sinopse.' : 'Carregando…'}</p>
          {info && info.cast && <p className="muted small">Elenco: {info.cast}</p>}
          <div className="row-gap wrap">
            <button className="pill primary big play-btn" onClick={() => playMovie(ctx, { ...item, ext: (info && info.container_extension) || item.ext, wide: (info && Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || '' }, canResume ? h.pos : 0)}>
              <Icon name="play" size={18} /> {canResume ? 'Continuar' : 'Assistir'}
            </button>
            <RoundButton icon={ctx.inList(item) ? 'check' : 'plus'} on={ctx.inList(item)} label="Minha Lista" onClick={() => ctx.toggleList(item)} />
            {isNativeIOS() && (
              <RoundButton
                icon="tv"
                label="Transmitir para a TV"
                onClick={() => playMovie(ctx, { ...item, ext: (info && info.container_extension) || item.ext, wide: (info && Array.isArray(info.backdrop_path) && info.backdrop_path[0]) || '' }, canResume ? h.pos : 0, { cast: true })}
              />
            )}
            {isNativeIOS() && (
              <DownloadButton
                d={dl}
                label="Baixar filme"
                onStart={() => askDownload(ctx.api, { kind: 'movie', id: item.id, ext: (info && info.container_extension) || item.ext, name: item.name, img: item.img })}
                onRemove={() => removeDownload(downloadKey('movie', item.id))}
              />
            )}
            <RoundButton icon="thumbUp" on={r === 1} label="Gostei" onClick={() => ctx.rate(item, 1)} />
            <RoundButton icon="thumbDown" on={r === -1} label="Não gostei" onClick={() => ctx.rate(item, -1)} />
          </div>
          {dl && dl.status === 'done' && <div className="muted small">Baixado neste iPad: toca sem internet.</div>}
          {canResume && <div className="muted small">{fmtLeft(h)}</div>}
        </div>
      </div>
    </div>
  );
}
