import React, { useEffect, useRef, useState } from 'react';
import { armCast, castControl, castStop, castTo, closeCastPicker, disarmCast, showCastControl, useCast } from '../lib/cast.js';
import { Icon, Spinner, haptic } from './ui.jsx';

const clock = (s) => {
  s = Math.max(0, Math.floor(s || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const ss = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
};

/** Card "Transmitir para": TVs com o app Holos TV, depois as de Google Cast, e "Continuar no iPad". */
export function CastPicker({ ctx }) {
  const { picker, devices, target, active, session } = useCast();
  const [busy, setBusy] = useState('');
  const [err, setErr] = useState('');
  const [waited, setWaited] = useState(false);
  useEffect(() => {
    if (!picker) return;
    setErr('');
    setBusy('');
    setWaited(false);
    const t = setTimeout(() => setWaited(true), 6000);
    return () => clearTimeout(t);
  }, [picker]);
  if (!picker) return null;
  if (picker.hub) return <CastHub ctx={ctx} devices={devices} target={target} active={active} session={session} waited={waited} />;
  const holos = devices.filter((d) => d.kind === 'holos');
  const cast = devices.filter((d) => d.kind === 'cast');
  const pick = async (d) => {
    if (busy) return;
    haptic();
    setBusy(d.id);
    setErr('');
    try {
      await castTo(d, picker, ctx.api);
      haptic('success');
    } catch (e) {
      setErr((e && e.message) || 'Não deu para transmitir');
      setBusy('');
    }
  };
  const row = (d) => (
    <button key={d.id} className="cast-row" onClick={() => pick(d)} disabled={!!busy}>
      <span className={'cast-ic' + (d.kind === 'holos' ? ' holos' : '')}>{d.kind === 'holos' ? 'HOLOS' : <Icon name="tv" size={20} />}</span>
      <span className="cast-t">
        <b>{d.name}</b>
        <span>{d.kind === 'holos' ? 'Abre no app Holos TV · todos os formatos' : `${d.model || 'Android TV'} · Google Cast`}</span>
      </span>
      {busy === d.id ? <Spinner /> : d.kind === 'holos' ? <span className="cast-ok">● pronta</span> : null}
    </button>
  );
  return (
    <div className="sheet-bg" onClick={closeCastPicker}>
      <div className="sheet glass-strong cast-sheet" onClick={(e) => e.stopPropagation()}>
        <div className="grabber" />
        <div className="opt-head">
          <h2>Transmitir para</h2>
          <p className="muted small opt-sub">{picker.title}</p>
        </div>
        {holos.length > 0 && (
          <>
            <div className="set-sub">Holos TV nas suas TVs</div>
            <div className="opt-group">{holos.map(row)}</div>
          </>
        )}
        {cast.length > 0 && (
          <>
            <div className="set-sub">Google Cast</div>
            <div className="opt-group">{cast.map(row)}</div>
          </>
        )}
        {!devices.length && (
          <div className="cast-empty">
            {!waited ? (
              <>
                <Spinner /> <span>Procurando TVs na rede…</span>
              </>
            ) : (
              <span>
                Nenhuma TV encontrada. A TV precisa estar no mesmo Wi-Fi. Para aparecer como Holos TV, o app precisa estar aberto nela. Se o
                iPad perguntou sobre a "Rede local", permita em Ajustes do iPad › Holos TV.
              </span>
            )}
          </div>
        )}
        {err && <div className="cast-err">{err}</div>}
        {!picker.live && cast.length > 0 && <p className="muted small cast-note">Pelo Google Cast, MKV depende da TV. Se não abrir, use outra versão do título ou a TV com o app Holos TV.</p>}
        <button
          className="opt cancel strong cast-local"
          onClick={() => {
            closeCastPicker();
            if (picker.local) picker.local();
          }}
        >
          Continuar no iPad
        </button>
      </div>
    </div>
  );
}

/**
 * Botão de transmissão do topo (ao lado do avatar): card no centro com as TVs, no estilo do AirPlay.
 * A TV escolhida fica conectada: o próximo título tocado vai direto para ela e abre o controle remoto.
 */
function CastHub({ ctx, devices, target, active, session, waited }) {
  const holos = devices.filter((d) => d.kind === 'holos');
  const cast = devices.filter((d) => d.kind === 'cast');
  const list = [...holos, ...cast];
  if (target && !list.some((d) => d.id === target.id)) list.unshift(target);
  const pick = (d) => {
    haptic('success');
    armCast(d);
    if (ctx && ctx.say) ctx.say(`Conectado a ${d.name}. Escolha um título para assistir nela.`);
  };
  const here = () => {
    haptic();
    disarmCast();
    closeCastPicker();
  };
  const row = (d) => {
    const on = target && target.id === d.id;
    return (
      <button key={d.id} className={'cast-row hub' + (on ? ' sel' : '')} onClick={() => (on ? closeCastPicker() : pick(d))}>
        <span className={'cast-ic' + (d.kind === 'holos' ? ' holos' : '')}>{d.kind === 'holos' ? 'HOLOS' : <Icon name="tv" size={20} />}</span>
        <span className="cast-t">
          <b>{d.name}</b>
          <span>{d.kind === 'holos' ? 'App Holos TV · todos os formatos' : `${d.model || 'Android TV'} · Google Cast`}</span>
        </span>
        {on && <Icon name="check" size={20} />}
      </button>
    );
  };
  return (
    <div className="cast-hub-bg" onClick={closeCastPicker}>
      <div className="cast-hub glass-strong" onClick={(e) => e.stopPropagation()}>
        <div className="cast-hub-head">
          <span className="cast-hub-ic">
            <Icon name="cast" size={22} />
          </span>
          <div>
            <b>Transmitir para</b>
            <span>{target ? `Toque num filme, episódio ou canal para ver em ${target.name}.` : 'Escolha a TV. Depois, é só tocar num título.'}</span>
          </div>
        </div>
        <div className="cast-hub-list">
          <button className={'cast-row hub' + (!target ? ' sel' : '')} onClick={here}>
            <span className="cast-ic">
              <Icon name="pip" size={20} />
            </span>
            <span className="cast-t">
              <b>Este iPad</b>
              <span>Assistir aqui</span>
            </span>
            {!target && <Icon name="check" size={20} />}
          </button>
          {list.map(row)}
          {!devices.length && (
            <div className="cast-empty small">
              {!waited ? (
                <>
                  <Spinner /> <span>Procurando TVs na rede…</span>
                </>
              ) : (
                <span>Nenhuma TV encontrada. Ela precisa estar no mesmo Wi-Fi. Para aparecer como Holos TV, o app precisa estar aberto nela.</span>
              )}
            </div>
          )}
        </div>
        {active && session && (
          <button className="opt strong cast-local" onClick={() => (closeCastPicker(), showCastControl(true))}>
            Abrir controle remoto · {session.title}
          </button>
        )}
      </div>
    </div>
  );
}

/** Controle da transmissão (o iPad vira o controle remoto) + barrinha no rodapé quando minimizado. */
export function CastControl() {
  const { active, full, session, status } = useCast();
  const [drag, setDrag] = useState(null);
  const [shown, setShown] = useState(0); // posição exibida, andando entre as atualizações
  const at = useRef({ pos: 0, t: 0 });
  useEffect(() => {
    if (!status) return;
    at.current = { pos: status.position || 0, t: Date.now() };
    setShown(status.position || 0);
  }, [status && status.position]);
  useEffect(() => {
    if (!active) return;
    const t = setInterval(() => {
      const playing = status && status.state === 'playing';
      setShown(playing ? at.current.pos + (Date.now() - at.current.t) / 1000 : at.current.pos);
    }, 500);
    return () => clearInterval(t);
  }, [active, status && status.state]);
  if (!active || !session) return null;
  const st = status || {};
  const dur = st.duration || 0;
  const pos = drag != null ? drag : Math.min(shown, dur || shown);
  const playing = st.state === 'playing' || st.state === 'buffering';
  const where = session.device.name;
  const stop = async () => {
    haptic('medium');
    await castStop();
  };

  if (!full)
    return (
      <div className="cast-bar glass-strong" onClick={() => showCastControl(true)}>
        {session.poster ? <img className="cast-bar-img" src={session.poster} alt="" /> : <span className="cast-bar-img" />}
        <div className="cast-bar-t">
          <b>{session.title}</b>
          <span>Transmitindo na {where}</span>
        </div>
        <button className="cast-bar-btn" onClick={(e) => (e.stopPropagation(), castControl(playing ? 'pause' : 'play'))} aria-label={playing ? 'Pausar' : 'Continuar'}>
          <Icon name={playing ? 'pause' : 'play'} size={20} />
        </button>
        <button className="cast-bar-btn" onClick={(e) => (e.stopPropagation(), stop())} aria-label="Parar na TV">
          <Icon name="xmark" size={18} />
        </button>
      </div>
    );

  return (
    <div className="sheet-bg" onClick={() => showCastControl(false)}>
      <div className="sheet glass-strong cast-card" onClick={(e) => e.stopPropagation()}>
        <div className="grabber" />
        {(session.img || session.poster) && (
          <div className="cast-cover" aria-hidden="true">
            <img src={session.img || session.poster} alt="" />
          </div>
        )}
        <div className="cast-top">
          {session.poster ? <img className="cast-poster" src={session.poster} alt="" /> : <div className="cast-poster" />}
          <div className="cast-head">
            <span className="cast-live">● Na {where}</span>
            <div className="cast-name">{session.title}</div>
            <div className="muted small">
              {st.state === 'buffering' ? 'Carregando na TV…' : st.state === 'paused' ? 'Pausado' : session.live ? 'Ao vivo' : 'Tocando'}
              {session.device.kind === 'holos' ? ' · app Holos TV' : ' · Google Cast'}
            </div>
          </div>
        </div>
        {st.error && <div className="cast-err">{st.error}</div>}
        {!session.live && (
          <>
            <input
              className="cast-scrub"
              type="range"
              min={0}
              max={Math.max(1, dur)}
              step={1}
              value={Math.min(pos, Math.max(1, dur))}
              style={{ '--p': `${dur ? (pos / dur) * 100 : 0}%` }}
              onChange={(e) => setDrag(Number(e.target.value))}
              onPointerUp={() => drag != null && (castControl('seek', drag), (at.current = { pos: drag, t: Date.now() }), setShown(drag), setDrag(null))}
              onTouchEnd={() => drag != null && (castControl('seek', drag), (at.current = { pos: drag, t: Date.now() }), setShown(drag), setDrag(null))}
            />
            <div className="cast-times">
              <span>{clock(pos)}</span>
              <span>{dur ? '−' + clock(dur - pos) : ''}</span>
            </div>
          </>
        )}
        <div className="cast-ctr">
          {!session.live && (
            <button className="cast-c glass" onClick={() => (haptic(), castControl('seek', Math.max(0, pos - 10)))} aria-label="Voltar 10 segundos">
              <Icon name="back10" size={24} />
              <i>10</i>
            </button>
          )}
          <button className="cast-c big" onClick={() => (haptic(), castControl(playing ? 'pause' : 'play'))} aria-label={playing ? 'Pausar' : 'Continuar'}>
            <Icon name={playing ? 'pause' : 'play'} size={30} />
          </button>
          {!session.live && (
            <button className="cast-c glass" onClick={() => (haptic(), castControl('seek', pos + 10))} aria-label="Avançar 10 segundos">
              <Icon name="fwd10" size={24} />
              <i>10</i>
            </button>
          )}
        </div>
        <div className="cast-vol">
          <Icon name="speaker" size={18} />
          <input
            type="range"
            min={0}
            max={1}
            step={0.02}
            defaultValue={st.volume != null ? st.volume : 0.5}
            onChange={(e) => castControl('volume', Number(e.target.value))}
            aria-label="Volume da TV"
          />
        </div>
        <div className="row-gap org-btns">
          <button className="opt cancel" onClick={() => showCastControl(false)}>
            Minimizar
          </button>
          <button className="opt cancel danger-txt" onClick={stop}>
            Parar na TV
          </button>
        </div>
      </div>
    </div>
  );
}
