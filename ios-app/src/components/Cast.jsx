import React, { useEffect, useRef, useState } from 'react';
import { armCast, castControl, castStop, castTo, closeCastPicker, disarmCast, joinCast, leaveCast, showCastControl, useCast, useNowOnTv, watchNow } from '../lib/cast.js';
import { Icon, SheetHead, Spinner, haptic } from './ui.jsx';
import { keysOf } from '../lib/versions.js';
import { deviceName } from '../lib/device.js';
import { Leaving } from '../lib/leave.jsx';
import { nowKey, onTv } from '../lib/castlook.js';

const clock = (s) => {
  s = Math.max(0, Math.floor(s || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const ss = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
};

/** Embaixo do nome da TV: "Passando agora" e o título, ou o texto normal. */
const nowLine = (st, other) =>
  st ? (
    <>
      <span>{st.state === 'paused' ? 'Pausado agora' : 'Passando agora'}</span>
      <span className="cast-now">{st.title}</span>
    </>
  ) : (
    <span>{other}</span>
  );

/** Card "Transmitir para": TVs com o app Holos TV, depois as de Google Cast, e "Continuar no iPad". */
export function CastPicker({ ctx }) {
  const { picker, devices, now, target, active, session } = useCast();
  const names = devices.filter((d) => d.kind === 'holos').map((d) => d.id).join('|');
  useEffect(() => (picker && names ? watchNow() : undefined), [!!picker, names]);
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
  if (picker.hub) return <CastHub ctx={ctx} devices={devices} now={now} target={target} active={active} session={session} waited={waited} />;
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
      setBusy('');
      if (!(e && e.handled)) setErr((e && e.message) || 'Não deu para transmitir');
    }
  };
  const row = (d) => (
    <button key={d.id} className="cast-row" onClick={() => pick(d)} disabled={!!busy}>
      <span className={'cast-ic' + (d.kind === 'holos' ? ' holos' : '')}>{d.kind === 'holos' ? <img src="holos-icon.png" alt="" /> : <Icon name="tv" size={20} />}</span>
      <span className="cast-t">
        <b>{d.name}</b>
        {nowLine(now[d.id], d.kind === 'holos' ? 'Abre no app Holos TV · todos os formatos' : `${d.model || 'Android TV'} · Google Cast`)}
      </span>
      {busy === d.id ? <Spinner /> : d.kind === 'holos' ? <span className="cast-ok">● pronta</span> : null}
    </button>
  );
  return (
    <Leaving className="sheet-bg" onClick={closeCastPicker}>
      <div className="sheet glass-strong cast-sheet" onClick={(e) => e.stopPropagation()}>
        <SheetHead title="Transmitir para" sub={picker.title} />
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
                {deviceName} perguntou sobre a "Rede local", permita em Ajustes do {deviceName} › Holos TV.
              </span>
            )}
          </div>
        )}
        {err && <div className="cast-err">{err}</div>}
        <button
          className="opt cancel strong cast-local"
          onClick={() => {
            closeCastPicker();
            if (picker.local) picker.local();
          }}
        >
          Continuar no {deviceName}
        </button>
      </div>
    </Leaving>
  );
}

/**
 * Botão de transmissão do topo (ao lado do avatar): card no centro com as TVs, no estilo do AirPlay.
 * A TV escolhida fica conectada: o próximo título tocado vai direto para ela e abre o controle remoto.
 */
function CastHub({ ctx, devices, now, target, active, session, waited }) {
  const holos = devices.filter((d) => d.kind === 'holos');
  const cast = devices.filter((d) => d.kind === 'cast');
  const list = [...holos, ...cast];
  if (target && !list.some((d) => d.id === target.id)) list.unshift(target);
  const pick = (d) => {
    haptic('success');
    armCast(d);
    if (ctx && ctx.say) ctx.say(`Conectado a ${d.name}. Escolha um título para assistir nela.`);
  };
  const [busy, setBusy] = useState('');
  const [err, setErr] = useState('');
  // A TV já está passando algo: conectar abre o controle no ponto em que está.
  const join = async (d) => {
    if (busy) return;
    haptic();
    setBusy(d.id);
    setErr('');
    try {
      await joinCast(d);
      haptic('success');
    } catch (e) {
      setErr((e && e.message) || 'A TV não respondeu');
    }
    setBusy('');
  };
  const open = () => (closeCastPicker(), showCastControl(true));
  const here = () => {
    haptic();
    // O que está na TV segue passando; dá para voltar ao controle por este mesmo card.
    if (active && session && session.device.kind === 'holos') leaveCast();
    disarmCast();
    closeCastPicker();
  };
  const row = (d) => {
    const on = target && target.id === d.id;
    const mine = active && session && session.device.id === d.id;
    const st = now[d.id];
    const tap = () => (mine ? open() : st ? join(d) : on ? closeCastPicker() : pick(d));
    return (
      <button key={d.id} className={'cast-row hub' + (on ? ' sel' : '')} onClick={tap}>
        <span className={'cast-ic' + (d.kind === 'holos' ? ' holos' : '')}>{d.kind === 'holos' ? <img src="holos-icon.png" alt="" /> : <Icon name="tv" size={20} />}</span>
        <span className="cast-t">
          <b>{d.name}</b>
          {nowLine(st, d.kind === 'holos' ? 'App Holos TV · todos os formatos' : `${d.model || 'Android TV'} · Google Cast`)}
        </span>
        {busy === d.id ? <Spinner /> : st && !mine ? <span className="cast-take" role="img" aria-label="Controlar"><Icon name="remote" size={20} /></span> : on && <Icon name="check" size={20} />}
      </button>
    );
  };
  return (
    <Leaving className="cast-hub-bg" onClick={closeCastPicker}>
      <div className="cast-hub glass-strong" onClick={(e) => e.stopPropagation()}>
        <div className="cast-hub-head">
          <span className="cast-hub-ic">
            <Icon name="cast" size={22} />
          </span>
          <b>Transmitir para</b>
        </div>
        <div className="cast-hub-list">
          <button className={'cast-row hub' + (!target ? ' sel' : '')} onClick={here}>
            <span className="cast-ic">
              <Icon name="pip" size={20} />
            </span>
            <span className="cast-t">
              <b>Este {deviceName}</b>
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
        {err && <div className="cast-err">{err}</div>}
        {active && session && (
          <button className="opt strong cast-local" onClick={open}>
            Abrir controle remoto · {session.title}
          </button>
        )}
      </div>
    </Leaving>
  );
}

/**
 * Barra fina que se arrasta de qualquer ponto, como as do iOS: o valor anda junto com o dedo a partir de onde
 * estava, então um toque sem querer não muda o volume da TV. Com `tap`, o toque leva a barra até ali.
 */
function Bar({ value, max, label, text, tap, onMove, onEnd }) {
  const from = useRef(null);
  const [on, setOn] = useState(false);
  const down = (e) => {
    if (!max) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    from.current = { x: e.clientX, v: value, now: value, moved: false };
    setOn(true);
  };
  const move = (e) => {
    const f = from.current;
    if (!f) return;
    if (Math.abs(e.clientX - f.x) > 4) f.moved = true;
    if (!f.moved) return;
    const w = e.currentTarget.clientWidth || 1;
    f.now = Math.max(0, Math.min(max, f.v + ((e.clientX - f.x) / w) * max));
    onMove(f.now);
  };
  const up = (e, cancel) => {
    const f = from.current;
    if (!f) return;
    from.current = null;
    setOn(false);
    if (!f.moved && tap && !cancel) {
      const r = e.currentTarget.getBoundingClientRect();
      f.now = Math.max(0, Math.min(max, ((e.clientX - r.left) / r.width) * max));
      f.moved = true;
    }
    onEnd(f.moved && !cancel ? f.now : null);
  };
  const keys = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 };
  return (
    <div
      className={'np-bar' + (on ? ' on' : '')}
      role="slider"
      tabIndex={0}
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={Math.round(max * 100) / 100}
      aria-valuenow={Math.round(value * 100) / 100}
      aria-valuetext={text}
      onPointerDown={down}
      onPointerMove={move}
      onPointerUp={(e) => up(e, false)}
      onPointerCancel={(e) => up(e, true)}
      onKeyDown={(e) => {
        if (!keys[e.key] || !max) return;
        e.preventDefault();
        onEnd(Math.max(0, Math.min(max, value + keys[e.key] * (max > 1 ? 10 : 0.05))));
      }}
    >
      <div className="np-line">
        <i style={{ transform: `translateX(${(max ? Math.min(1, value / max) : 0) * 100 - 100}%)` }} />
      </div>
    </div>
  );
}

/** Controle da transmissão (o iPad vira o controle remoto) + barrinha no rodapé quando minimizado. */
export function CastControl({ ctx }) {
  const { active, full, session, status } = useCast();
  const [drag, setDrag] = useState(null);
  const [noImg, setNoImg] = useState(''); // imagem que não abriu
  const [volDrag, setVolDrag] = useState(null);
  const sentVol = useRef(null);
  const pull = useRef(null);
  const [shown, setShown] = useState(0); // posição exibida, andando entre as atualizações
  const at = useRef({ pos: 0, t: 0 });
  useEffect(() => {
    if (!status) return;
    at.current = { pos: status.position || 0, t: Date.now() };
    setShown(status.position || 0);
  }, [status && status.position, status && status.state]);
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
      <Leaving key="bar" className="cast-bar glass-strong" onClick={() => showCastControl(true)}>
        {session.poster ? <img className="cast-bar-img" src={session.poster} alt="" /> : <span className="cast-bar-img" />}
        <div className="cast-bar-t">
          <b>{session.title}</b>
          <span>{st.waiting ? 'Reconectando à TV…' : onTv(where)}</span>
        </div>
        <button className="cast-bar-btn" onClick={(e) => (e.stopPropagation(), castControl(playing ? 'pause' : 'play'))} aria-label={playing ? 'Pausar' : 'Continuar'}>
          <Icon name={playing ? 'pause' : 'play'} size={20} />
        </button>
        <button className="cast-bar-btn" onClick={(e) => (e.stopPropagation(), session.joined ? (haptic(), leaveCast()) : stop())} aria-label={session.joined ? 'Largar o controle' : 'Parar na TV'}>
          <Icon name="xmark" size={18} />
        </button>
      </Leaving>
    );

  const art = [session.img, session.poster].find((u) => u && u !== noImg) || '';
  const max = st.volumeMax || 100;
  const vol = volDrag != null ? volDrag : st.volume != null ? st.volume : 0.5;
  const setVol = (v) => {
    setVolDrag(v);
    // Só quando muda de degrau na TV; no caminho, o iPhone manda sempre o valor mais novo.
    const n = Math.round(v * max);
    if (n === sentVol.current) return;
    sentVol.current = n;
    castControl('volume', n / max);
  };
  const seek = (v) => {
    at.current = { pos: v, t: Date.now() };
    setShown(v);
    castControl('seek', v);
  };
  const note = st.waiting ? 'Reconectando à TV…' : st.state === 'buffering' ? 'Carregando na TV…' : '';
  const title = ctx.byKey(nowKey(session));
  const min = () => showCastControl(false);

  return (
    <Leaving
      key="full"
      className="np"
      role="dialog"
      aria-label="Controle da TV"
      onTouchStart={(e) => (pull.current = e.target.closest('.np-ctl') ? null : e.touches[0].clientY)}
      onTouchEnd={(e) => {
        if (pull.current != null && e.changedTouches[0].clientY - pull.current > 80) min();
        pull.current = null;
      }}
    >
      {art && <img className="np-blur" src={art} alt="" aria-hidden="true" />}
      {art && (
        <div className={'np-art' + (session.live ? ' logo' : '')} aria-hidden="true">
          <img src={art} alt="" onError={() => setNoImg(art)} />
        </div>
      )}
      <button className="np-min glass" onClick={() => (haptic(), min())} aria-label="Minimizar">
        <Icon name="chevronDown" size={22} />
      </button>
      <div className={'np-ctl' + (session.live ? ' live' : '')}>
        <div className="np-t">
          <div className="np-name">{session.title}</div>
          <div className="np-sub">
            {[session.sub, note].filter(Boolean).join(' · ')}
            {title && (session.sub || note) ? ' · ' : ''}
            {title && (
              <button className="np-link" onClick={() => (haptic(), min(), ctx.open(ctx.withArt(title)))}>
                {title.type === 'series' ? 'Ver série' : 'Ver filme'}
                <Icon name="chevronRight" size={15} />
              </button>
            )}
          </div>
          {st.error && <div className="cast-err">{st.error}</div>}
        </div>
        {!session.live && (
          <div className="np-scrub">
            <Bar
              value={pos}
              max={dur}
              label="Posição"
              text={clock(pos)}
              tap
              onMove={setDrag}
              onEnd={(v) => {
                setDrag(null);
                if (v != null) seek(v);
              }}
            />
            <div className="np-times">
              <span>{clock(pos)}</span>
              <span>{dur ? '−' + clock(dur - pos) : ''}</span>
            </div>
          </div>
        )}
        <div className="np-btns">
          {!session.live && (
            <button onClick={() => (haptic(), seek(Math.max(0, pos - 10)))} aria-label="Voltar 10 segundos">
              <Icon name="back10" size={46} />
            </button>
          )}
          <button className="pp" onClick={() => (haptic(), castControl(playing ? 'pause' : 'play'))} aria-label={playing ? 'Pausar' : 'Continuar'}>
            <Icon name={playing ? 'pause' : 'play'} size={54} />
          </button>
          {!session.live && (
            <button onClick={() => (haptic(), seek(dur ? Math.min(dur - 1, pos + 10) : pos + 10))} aria-label="Avançar 10 segundos">
              <Icon name="fwd10" size={46} />
            </button>
          )}
        </div>
        <div className="np-vol">
          <Icon name="speaker" size={18} />
          <Bar
            value={vol}
            max={1}
            label="Volume da TV"
            text={String(Math.round(vol * max))}
            onMove={setVol}
            onEnd={(v) => {
              if (v != null) setVol(v);
              setVolDrag(null);
              sentVol.current = null;
            }}
          />
          <b>{Math.round(vol * max)}</b>
        </div>
        <div className="np-foot">
          <span className="np-dev">
            <Icon name="tv" size={17} />
            <span>{where}</span>
          </span>
          <button className="np-stop" onClick={stop}>
            Parar na TV
          </button>
        </div>
      </div>
    </Leaving>
  );
}

/**
 * Lugar do Assistir/Continuar na página do título (children). Enquanto a TV controlada por este aparelho passa esse
 * filme ou série, vira "Reproduzindo em TV Sala" e abre o controle, em vez de começar o vídeo de novo.
 */
export function PlayOrControl({ item, children }) {
  const now = useNowOnTv();
  if (!now.key || !keysOf(item).includes(now.key)) return children;
  return (
    <button className="pill primary big play-btn on-tv" onClick={() => (haptic(), showCastControl(true))}>
      <Icon name="remote" size={20} /> <span>{now.paused ? 'Pausado' : 'Reproduzindo'} em {now.tv}</span>
    </button>
  );
}
