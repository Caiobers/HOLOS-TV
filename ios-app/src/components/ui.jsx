import React, { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { sharper } from '../lib/store.js';
import { NativePlayer, isNativeAndroid, isNativeIOS } from '../lib/player.js';
import { Leaving } from '../lib/leave.jsx';
import { deviceName, isTouch, isPhone } from '../lib/device.js';

// Mesma barra do Android: sem Busca e sem relógio; Ajustes fica no menu do avatar (no Android TV, na engrenagem).
export const TABS = ['Início', 'Minha Lista', 'Filmes', 'Séries', 'TV ao Vivo'];
/** Celular: as mesmas abas ficam embaixo, só com ícones. */
const TAB_ICONS = { Início: 'home', 'Minha Lista': 'bookmark', Filmes: 'film', Séries: 'series', 'TV ao Vivo': 'antenna' };

/** Gradiente determinístico por nome (o mesmo efeito "aurora" dos cards sem arte do Android). */
export function hueOf(s) {
  let h = 0;
  for (let i = 0; i < (s || '').length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0;
  return h % 360;
}
export const aurora = (name) => {
  const h = hueOf(name);
  return `radial-gradient(120% 90% at 30% 15%, hsl(${h} 85% 58%) 0%, hsl(${(h + 40) % 360} 70% 32%) 45%, #0d0d12 100%)`;
};

/** Imagem com fallback: se a arte falhar, mostra o gradiente com o nome. */
export function Art({ src, name, className = '', showName = true, wide = false, hq = false }) {
  const big = sharper(src, wide, hq);
  const [url, setUrl] = useState(big);
  const [bad, setBad] = useState(!src);
  useEffect(() => {
    setUrl(big);
    setBad(!src);
  }, [src, big]);
  // Se a versão maior do TMDB falhar, volta para a original antes de desistir.
  const fail = () => (url !== src ? setUrl(src) : setBad(true));
  return (
    <div className={'art ' + className} style={bad ? { background: aurora(name) } : undefined}>
      {!bad && <img src={url} alt="" loading="lazy" decoding="async" onError={fail} />}
      {bad && showName && <span className="art-name">{name}</span>}
    </div>
  );
}

/**
 * Segurar o dedo (ou clique direito no PC) = "segurar OK" do Android.
 * Devolve os handlers e wrap(fn), que ignora o toque que terminou num segurar.
 */
export function useLongPress(onLong, ms = 550) {
  const t = useRef(0);
  const fired = useRef(false);
  const from = useRef(null);
  const end = () => clearTimeout(t.current);
  return {
    handlers: {
      onTouchStart: (e) => {
        fired.current = false;
        end();
        from.current = e.touches[0] && { x: e.touches[0].clientX, y: e.touches[0].clientY };
        t.current = setTimeout(() => {
          fired.current = true;
          haptic('medium');
          onLong();
        }, ms);
      },
      // Soltar depois de segurar não é um toque: sem isto ele cairia no menu que acabou de abrir.
      onTouchEnd: (e) => {
        end();
        if (!fired.current || !e.cancelable) return;
        e.preventDefault();
        fired.current = false;
      },
      onTouchCancel: end,
      // O dedo parado treme alguns pontos: só cancela quando ele anda de verdade.
      onTouchMove: (e) => {
        const p = e.touches[0];
        if (!p || !from.current || Math.hypot(p.clientX - from.current.x, p.clientY - from.current.y) > 10) end();
      },
      onContextMenu: (e) => {
        e.preventDefault();
        fired.current = true;
        onLong();
        setTimeout(() => (fired.current = false), 400);
      },
    },
    wrap: (fn) => (...a) => {
      if (fired.current) {
        fired.current = false;
        return;
      }
      fn(...a);
    },
  };
}

/** Botão com "segurar" (abre o menu da categoria/canal). */
export function Hold({ onLong, onClick, children, ...rest }) {
  const lp = useLongPress(onLong);
  return (
    <button {...rest} onClick={lp.wrap(onClick)} {...lp.handlers}>
      {children}
    </button>
  );
}

/** Topo da página do título, no estilo do app TV: imagem de ponta a ponta que some num degradê. */
/**
 * Imagem grande do destaque/página do título. Com `poster` (capa em pé escolhida em Trocar capa, sem imagem
 * larga), mostra a capa nítida à direita sobre ela mesma ampliada e desfocada, como no app TV da Apple.
 * fit: a área tem o formato da imagem larga; se o servidor mandar uma capa em pé no lugar, usa esse mesmo modo.
 */
export function HeroImage({ src, poster, name, className = '', fit = false, onError }) {
  const [upright, setUpright] = useState('');
  if (!poster && src && upright === src) poster = src;
  if (poster)
    return (
      <div className={'art hero-poster ' + className}>
        <img className="hp-blur" src={poster} alt="" />
        <img className="hp-img" src={poster} alt={name || ''} />
      </div>
    );
  if (!src) return <div className={'art hero-wait ' + className} />;
  return <SharpHero key={src} src={src} name={name} className={className} onUpright={fit ? () => setUpright(src) : undefined} onError={onError} />;
}

/**
 * Capa larga em duas etapas: a versão média (quase sempre já no cache, aparece na hora) e por cima a
 * original do TMDB, que pesa alguns MB e aparece com um fade quando termina de chegar.
 */
function SharpHero({ src, name, className, onUpright, onError }) {
  const low = sharper(src, true, false);
  const high = sharper(src, true, true);
  const [ok, setOk] = useState(false);
  const [bad, setBad] = useState(false);
  if (bad) return <Art src={src} name={name} className={className} showName={false} wide />;
  return (
    <div className={'art hero-sharp ' + className}>
      <img src={low} alt="" decoding="async" onLoad={(e) => onUpright && e.target.naturalHeight > e.target.naturalWidth && onUpright()} onError={() => (setBad(true), onError && onError())} />
      {high !== low && <img className={'hs-high' + (ok ? ' on' : '')} src={high} alt={name || ''} decoding="async" onLoad={() => setOk(true)} />}
    </div>
  );
}

/** Qual imagem usar no destaque: capa escolhida à mão > fundo do provedor > fundo/capa achados.
 *  loading: a ficha do servidor ainda não chegou; sem capa guardada, espera em vez de mostrar a capinha
 *  pequena do servidor esticada (que depois "pulava" para a certa). */
export function heroPick(a, back, img, { loading = false, detail = false } = {}) {
  if (a && a.manual) return a.wide ? { src: a.wide } : { poster: a.img };
  if (back) return { src: back };
  if (a && a.wide) return { src: a.wide };
  if (a && a.img) return { poster: a.img };
  if (loading) return {};
  // Página do título sem fundo largo: a capa nítida sobre ela desfocada, em vez de esticada e borrada.
  return detail && img ? { poster: img } : { src: img };
}

export function DetailHero({ src, poster, name, onClose, cast }) {
  return (
    <>
      <div className="detail-hero">
        <HeroImage src={src} poster={poster} name={name} fit={isPhone} />
        <div className="hero-fade" />
      </div>
      <button className="round-glass detail-close" onClick={onClose} aria-label="Voltar">
        <Icon name="chevronLeft" size={22} />
      </button>
      {cast && (
        <button
          className={'round-glass detail-cast' + (cast.on ? ' on' : '')}
          onClick={() => (haptic(), cast.onClick())}
          aria-label={cast.on ? `Transmitindo para ${cast.on}` : 'Transmitir para a TV'}
        >
          <Icon name="cast" size={21} />
        </button>
      )}
    </>
  );
}

/**
 * Baixar para ver offline: seta (baixar), anel de progresso (baixando; toque cancela) ou seta cheia
 * (baixado; toque apaga). d = entrada de lib/downloads.js ou null.
 */
export function DownloadButton({ d, onStart, onRemove, small = false, label = 'Baixar', what = 'o download' }) {
  const st = d ? d.status : 'none';
  const pct = d && d.progress ? Math.max(0.03, d.progress) : 0.03;
  const busy = st === 'downloading' || st === 'queued' || st === 'converting';
  const R = 15;
  const C = 2 * Math.PI * R;
  const click = async (e) => {
    e.stopPropagation();
    haptic();
    if (st === 'done') {
      if (await dialog.confirm(`Apagar ${what}?`, { sub: `Continua no catálogo; só o que foi baixado some do ${deviceName}.`, ok: 'Apagar', danger: true })) onRemove();
    } else if (busy) {
      if (st === 'converting') await dialog.confirm('Convertendo para transmissão', { sub: `O ${deviceName} está deixando o vídeo compatível com AirPlay e Google Cast. Deixe o app aberto até terminar.`, ok: 'OK' });
      else if (await dialog.confirm(`Cancelar ${what}?`, { ok: 'Cancelar download', danger: true })) onRemove();
    } else onStart();
  };
  const title = st === 'done' ? 'Baixado' : st === 'queued' ? 'Na fila' : st === 'downloading' ? `Baixando ${Math.round((d.progress || 0) * 100)}%` : st === 'converting' ? `Convertendo para transmissão ${Math.round((d.progress || 0) * 100)}%` : st === 'waiting' ? 'Esperando o Wi-Fi: toque para baixar agora' : st === 'paused' ? 'Pausado: toque para continuar' : st === 'error' ? 'Falhou: toque para tentar de novo' : label;
  return (
    <button className={'round-glass dl-btn' + (small ? ' small' : ' action') + (st === 'done' ? ' on' : '') + (st === 'error' ? ' err' : '')} onClick={click} aria-label={title} title={title}>
      {busy ? (
        <svg viewBox="0 0 36 36" width={small ? 26 : 30} height={small ? 26 : 30} aria-hidden="true">
          <circle cx="18" cy="18" r={R} fill="none" stroke="rgba(255,255,255,0.22)" strokeWidth="3" />
          <circle
            cx="18" cy="18" r={R} fill="none" stroke="#fff" strokeWidth="3" strokeLinecap="round"
            strokeDasharray={st === 'queued' ? '3 5' : `${C * pct} ${C}`} transform="rotate(-90 18 18)"
            style={{ transition: 'stroke-dasharray 400ms ease' }}
          />
          <rect x="14" y="14" width="8" height="8" rx="1.5" fill="#fff" />
        </svg>
      ) : (
        <Icon name={st === 'done' ? 'downloaded' : 'download'} size={small ? 18 : 22} />
      )}
    </button>
  );
}

/** Botão redondo de vidro com ícone (Minha Lista, joinhas). */
export function RoundButton({ icon, on, label, onClick }) {
  return (
    <button className={'round-glass action' + (on ? ' on' : '')} onClick={onClick} aria-label={label} title={label}>
      <Icon name={icon} size={22} />
    </button>
  );
}

/** Ação com o nome embaixo do ícone (página do título). No iPad o nome some e fica só o botão redondo. */
export function TitleAction({ label, children }) {
  return (
    <div className="t-act">
      {children}
      <span className="t-act-l" aria-hidden="true">
        {label}
      </span>
    </div>
  );
}

/** Sinopse em 3 linhas; tocar mostra o resto (e recolhe). */
export function Synopsis({ text }) {
  const [open, setOpen] = useState(false);
  const [long, setLong] = useState(false);
  const ref = useRef(null);
  useEffect(() => {
    const el = ref.current;
    if (el && !open) setLong(el.scrollHeight > el.clientHeight + 2);
  }, [text]);
  if (!text) return null;
  return (
    <div className="syn" onClick={() => long && setOpen(!open)}>
      <p ref={ref} className={'synopsis' + (open ? '' : ' clamp')}>
        {text}
      </p>
      {long && <button className="syn-more">{open ? 'Mostrar menos' : 'Ler mais'}</button>}
    </div>
  );
}

export function Card({ item, shape = 'poster', onClick, progress, badge, sub, onLongPress, caption }) {
  const t = useRef(0);
  const long = useRef(false);
  const start = () => {
    if (!onLongPress) return;
    long.current = false;
    t.current = setTimeout(() => {
      long.current = true;
      haptic('medium');
      onLongPress(item);
    }, 550);
  };
  const end = () => clearTimeout(t.current);
  const btn = (
    <button
      className={`card card-${shape}`}
      onClick={() => !long.current && onClick && onClick(item)}
      onTouchStart={start}
      onTouchEnd={end}
      onTouchMove={end}
      onContextMenu={(e) => {
        if (onLongPress) {
          e.preventDefault();
          onLongPress(item);
        }
      }}
    >
      <Art src={item.img} name={item.name} className={shape === 'square' ? 'contain' : ''} showName={shape !== 'wide'} wide={shape === 'wide'} hq={!!item.hq} />
      {badge && <span className={typeof badge !== 'string' ? 'badge icon' : /^Restam/.test(badge) ? 'badge soft' : /^Novo/.test(badge) ? 'badge new' : 'badge'}>{badge}</span>}
      {shape === 'wide' && (
        <div className="wide-foot">
          <div className="wide-title">{item.name}</div>
          {sub && <div className="wide-sub">{sub}</div>}
          {progress != null && (
            <div className="track">
              <div className="bar" style={{ width: `${Math.min(100, Math.max(2, progress * 100))}%` }} />
            </div>
          )}
        </div>
      )}
      {shape === 'square' && <div className="sq-name">{item.name}</div>}
    </button>
  );
  if (!caption) return btn;
  return (
    <div className={`captioned captioned-${shape}`}>
      {btn}
      <div className="caption">{item.name}</div>
    </div>
  );
}

/** Foto da pessoa (escolhida no próprio aparelho em Ajustes › Pessoas) ou a inicial sobre a cor. */
/** Assinatura discreta "HOLOS TV" no fim das páginas. */
export function Brand() {
  return <div className="page-brand">HOLOS TV</div>;
}

export function Avatar({ p, className = 'avatar' }) {
  return (
    <span className={className + (p.photo ? ' has-photo' : '')} style={{ background: p.color }}>
      {p.photo ? <img src={p.photo} alt="" /> : p.name.slice(0, 1)}
    </span>
  );
}

/** Cartão para trocar de perfil (abre pelo avatar no canto superior esquerdo). */
export function PersonSwitcher({ people, current, onPick, onClose, onSettings, inSettings }) {
  return (
    <Leaving className="switcher-bg" onClick={onClose}>
      <div className="switcher glass-strong" onClick={(e) => e.stopPropagation()} role="dialog" aria-label="Trocar de perfil">
        <div className="switcher-title">Quem está assistindo?</div>
        {people.map((p) => (
          <button key={p.id} className={'switcher-row' + (p.id === current ? ' on' : '')} onClick={() => (haptic(), onPick(p.id))}>
            <Avatar p={p} className="avatar sw" />
            <span className="switcher-name">{p.name}</span>
            {p.id === current && <Icon name="check" size={18} />}
          </button>
        ))}
        {onSettings && (
          <>
            <div className="switcher-sep" />
            <button className={'switcher-row' + (inSettings ? ' on' : '')} onClick={() => (haptic(), onSettings())}>
              <span className="switcher-gear">
                <GearIcon />
              </span>
              <span className="switcher-name">Ajustes</span>
            </button>
          </>
        )}
      </div>
    </Leaving>
  );
}

/** Abre o seletor de fotos do iPad e devolve a imagem recortada em quadrado (256 px, JPEG). */
export function pickPhoto() {
  return new Promise((resolve) => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = 'image/*';
    input.onchange = () => {
      const f = input.files && input.files[0];
      if (!f) return resolve(null);
      const img = new Image();
      img.onload = () => {
        const n = 256;
        const c = document.createElement('canvas');
        c.width = c.height = n;
        const side = Math.min(img.width, img.height);
        c.getContext('2d').drawImage(img, (img.width - side) / 2, (img.height - side) / 2, side, side, 0, 0, n, n);
        URL.revokeObjectURL(img.src);
        resolve(c.toDataURL('image/jpeg', 0.85));
      };
      img.onerror = () => resolve(null);
      img.src = URL.createObjectURL(f);
    };
    input.click();
  });
}

export const initials = (name) =>
  (name || '?')
    .replace(/[^\p{L}\p{N} ]/gu, ' ')
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase() || '?';

export const solid = (name) => `hsl(${hueOf(name)} 42% 30%)`;

/** Logo do canal; sem logo, quadrado de cor sólida com as iniciais (igual ao Android). */
export function ChannelLogo({ ch, className = '' }) {
  const [bad, setBad] = useState(!ch.img);
  useEffect(() => setBad(!ch.img), [ch.img]);
  return (
    <div className={'chlogo ' + className} style={bad ? { background: solid(ch.name) } : undefined}>
      {!bad ? <img src={ch.img} alt="" loading="lazy" onError={() => setBad(true)} /> : <span>{initials(ch.name)}</span>}
    </div>
  );
}

/** Card de canal do Início: número, ponto "ao vivo", logo (ou nome sobre cor sólida) e legenda. */
export function ChannelCard({ ch, onClick, onLongPress }) {
  const t = useRef(0);
  const long = useRef(false);
  const [bad, setBad] = useState(!ch.img);
  const start = () => {
    long.current = false;
    t.current = setTimeout(() => {
      long.current = true;
      haptic('medium');
      onLongPress && onLongPress(ch);
    }, 550);
  };
  const end = () => clearTimeout(t.current);
  return (
    <div className="captioned captioned-channel">
      <button
        className="card card-channel"
        style={bad ? { background: solid(ch.name) } : undefined}
        onClick={() => !long.current && onClick(ch)}
        onTouchStart={start}
        onTouchEnd={end}
        onTouchMove={end}
        onContextMenu={(e) => {
          e.preventDefault();
          onLongPress && onLongPress(ch);
        }}
      >
        {ch.num > 0 && <span className="ch-num">{ch.num}</span>}
        <span className="live-pip" />
        {!bad ? <img src={ch.img} alt="" loading="lazy" onError={() => setBad(true)} /> : <span className="ch-title">{ch.name}</span>}
      </button>
      <div className="caption">{ch.name}</div>
      <div className="caption sub">Ao vivo</div>
    </div>
  );
}

/* ---------- Ícones de linha (estilo SF Symbols) ---------- */
const ICONS = {
  home: <path d="M4 10.8L12 4l8 6.8V19a1.2 1.2 0 0 1-1.2 1.2H14.6v-5.4H9.4v5.4H5.2A1.2 1.2 0 0 1 4 19z" strokeLinejoin="round" />,
  bookmark: <path d="M6.5 5.4A1.9 1.9 0 0 1 8.4 3.5h7.2a1.9 1.9 0 0 1 1.9 1.9v15L12 16.2l-5.5 4.2z" strokeLinejoin="round" />,
  expand: <path d="M14 4h6v6M10 20H4v-6M20 4l-7 7M4 20l7-7" strokeLinejoin="round" />,
  menu: <path d="M4 7h16M4 12h16M4 17h16" />,
  film: (
    <>
      <rect x="3" y="4.5" width="18" height="15" rx="2.6" />
      <path d="M7.5 4.5v15M16.5 4.5v15M7.5 12h9M3 9.5h4.5M3 14.5h4.5M16.5 9.5H21M16.5 14.5H21" />
    </>
  ),
  series: (
    <>
      <rect x="3" y="9" width="18" height="11.5" rx="2.6" />
      <path d="M5.5 6.2h13M8 3.5h8" />
    </>
  ),
  antenna: (
    <>
      <circle cx="12" cy="12" r="1.9" fill="currentColor" stroke="none" />
      <path d="M8.3 15.7a5.2 5.2 0 0 1 0-7.4M15.7 8.3a5.2 5.2 0 0 1 0 7.4M5.3 18.7a9.5 9.5 0 0 1 0-13.4M18.7 5.3a9.5 9.5 0 0 1 0 13.4" />
    </>
  ),
  more: (
    <>
      <circle cx="5.5" cy="12" r="1.6" fill="currentColor" stroke="none" />
      <circle cx="12" cy="12" r="1.6" fill="currentColor" stroke="none" />
      <circle cx="18.5" cy="12" r="1.6" fill="currentColor" stroke="none" />
    </>
  ),
  people: <path d="M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20c.6-3.4 3.2-5.5 6.5-5.5s5.9 2.1 6.5 5.5M16 4.3a3.3 3.3 0 0 1 0 6.4M18 14.8c2 .7 3.2 2.5 3.5 5.2" />,
  sync: <path d="M20 12a8 8 0 0 1-14.3 4.9M4 12a8 8 0 0 1 14.3-4.9M18.5 3.5v3.8h-3.8M5.5 20.5v-3.8h3.8" />,
  play: <path d="M8 5.5v13a1 1 0 0 0 1.5.86l10.4-6.5a1 1 0 0 0 0-1.72L9.5 4.64A1 1 0 0 0 8 5.5z" fill="currentColor" />,
  plus: <path d="M12 5v14M5 12h14" />,
  check: <path d="M5 12.5l4.5 4.5L19 7.5" />,
  download: <path d="M12 4v11M7 10.5l5 5 5-5M5 19.5h14" />,
  downloaded: <path d="M12 4v11M7 10.5l5 5 5-5M5 19.5h14" strokeWidth="2.4" />,
  chevronLeft: <path d="M15 5l-7 7 7 7" />,
  chevronRight: <path d="M9 5l7 7-7 7" />,
  chevronDown: <path d="M5 9l7 7 7-7" />,
  chevronUp: <path d="M5 15l7-7 7 7" />,
  sort: (
    <>
      <path d="M7 4v16M3.5 16.5L7 20l3.5-3.5" />
      <path d="M14 6h7M14 11h5M14 16h3" />
    </>
  ),
  xmark: <path d="M6 6l12 12M18 6L6 18" />,
  star: <path d="M12 3.6l2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8L3.6 9.7l5.8-.8z" strokeLinejoin="round" />,
  starFill: <path d="M12 3.6l2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8L3.6 9.7l5.8-.8z" fill="currentColor" strokeLinejoin="round" />,
  thumbUp: <path d="M7 10.5V20H4.5a1 1 0 0 1-1-1v-7.5a1 1 0 0 1 1-1zM7 10.5l3.6-6.3a1.6 1.6 0 0 1 3 1l-.8 4h5.4a2 2 0 0 1 2 2.4l-1.3 6.8a2 2 0 0 1-2 1.6H7" strokeLinejoin="round" />,
  thumbDown: <path d="M17 13.5V4h2.5a1 1 0 0 1 1 1v7.5a1 1 0 0 1-1 1zM17 13.5l-3.6 6.3a1.6 1.6 0 0 1-3-1l.8-4H5.8a2 2 0 0 1-2-2.4l1.3-6.8a2 2 0 0 1 2-1.6H17" strokeLinejoin="round" />,
  search: (
    <>
      <circle cx="10.5" cy="10.5" r="6.5" />
      <path d="M15.5 15.5L21 21" />
    </>
  ),
  pip: (
    <>
      <rect x="3" y="5" width="18" height="14" rx="2.5" />
      <rect x="12" y="11.5" width="6.5" height="5" rx="1" fill="currentColor" stroke="none" />
    </>
  ),
  phone: (
    <>
      <rect x="7" y="3" width="10" height="18" rx="2.6" />
      <path d="M11 18h2" />
    </>
  ),
  tablet: (
    <>
      <rect x="4.5" y="3" width="15" height="18" rx="2.6" />
      <path d="M10.5 18h3" />
    </>
  ),
  tv: (
    <>
      <rect x="3" y="5" width="18" height="12" rx="2.6" />
      <path d="M8 20.3h8" />
    </>
  ),
  cast: (
    <>
      <path d="M3 8.5V7a2.5 2.5 0 0 1 2.5-2.5h13A2.5 2.5 0 0 1 21 7v10a2.5 2.5 0 0 1-2.5 2.5H14" />
      <path d="M3 12.5a7 7 0 0 1 7 7M3 16a3.5 3.5 0 0 1 3.5 3.5" />
      <circle cx="3.6" cy="19.2" r="0.9" fill="currentColor" stroke="none" />
    </>
  ),
  pause: <path d="M8 5.5v13M16 5.5v13" strokeWidth="3.2" strokeLinecap="round" />,
  back10: (
    <>
      <path d="M4.5 12a7.5 7.5 0 1 0 2.2-5.3L4.5 9" />
      <path d="M4.5 4.5V9H9" />
    </>
  ),
  fwd10: (
    <>
      <path d="M19.5 12a7.5 7.5 0 1 1-2.2-5.3L19.5 9" />
      <path d="M19.5 4.5V9H15" />
    </>
  ),
  speaker: <path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11" strokeLinejoin="round" />,
  photo: (
    <>
      <rect x="3.5" y="5" width="17" height="14" rx="2.5" />
      <circle cx="9" cy="10" r="1.6" />
      <path d="M4 17l4.5-4.5 3.5 3.5 2.5-2.5L20 18" strokeLinejoin="round" />
    </>
  ),
  info: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 11v6M12 7.5v.5" />
    </>
  ),
  eyeSlash: <path d="M3 3l18 18M10.6 6.1A9.8 9.8 0 0 1 12 6c5 0 8.5 4.5 9.5 6a17 17 0 0 1-2.6 3.2M6.5 7.6C4.6 8.9 3.2 10.7 2.5 12c1 1.5 4.5 6 9.5 6 1.5 0 2.9-.4 4.1-1M9.9 9.9a3 3 0 0 0 4.2 4.2" />,
  eye: (
    <>
      <path d="M2.5 12c1-1.5 4.5-6 9.5-6s8.5 4.5 9.5 6c-1 1.5-4.5 6-9.5 6s-8.5-4.5-9.5-6z" strokeLinejoin="round" />
      <circle cx="12" cy="12" r="3" />
    </>
  ),
  reorder: <path d="M4 7h16M4 12h16M4 17h16" />,
  grip: <path d="M8 6h.01M8 12h.01M8 18h.01M16 6h.01M16 12h.01M16 18h.01" strokeWidth="3" />,
  trash: <path d="M4.5 7h15M9.5 7V4.8h5V7M6.5 7l1 12.5h9l1-12.5" strokeLinejoin="round" />,
};
export function Icon({ name, size = 20, className = '' }) {
  return (
    <svg className={'icon ' + className} viewBox="0 0 24 24" width={size} height={size} fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
      {ICONS[name]}
    </svg>
  );
}

/* ---------- Vibração leve (Taptic Engine pelo plugin nativo) ---------- */
export function haptic(style = 'light') {
  if (!isNativeIOS() && !(isNativeAndroid() && isTouch)) return;
  NativePlayer.haptic({ style }).catch(() => {});
}

/* ---------- Diálogos no estilo iOS (no lugar de confirm/prompt do navegador) ---------- */
let pushDialog = null;
let dropDialog = null;
export const dialog = {
  /** Promise<boolean> */
  confirm: (title, { sub = '', ok = 'Confirmar', danger = false, cancel = 'Cancelar' } = {}) =>
    new Promise((resolve) => (pushDialog ? pushDialog({ kind: 'confirm', title, sub, ok, danger, cancel, resolve }) : resolve(window.confirm(title)))),
  /** Alerta com botões empilhados. Promise<value|null>. options: [{label, value}] */
  choose: (title, { sub = '', options = [] } = {}) =>
    new Promise((resolve) => (pushDialog ? pushDialog({ kind: 'choose', title, sub, options, resolve }) : resolve(options[0] ? options[0].value : null))),
  /** Promise<string|null> */
  prompt: (title, { sub = '', value = '', placeholder = '', ok = 'OK', numeric = false, secure = false, maxLength = 40, raw = false } = {}) =>
    new Promise((resolve) =>
      pushDialog ? pushDialog({ kind: 'prompt', title, sub, value, placeholder, ok, numeric, secure, maxLength, raw, resolve }) : resolve(window.prompt(title, value)),
    ),
  /** Código grande para digitar em outro aparelho. { close(), closed: Promise<true se a pessoa fechou> } */
  code: (code, title, { sub = '' } = {}) => {
    const d = { kind: 'code', code, title, sub };
    const closed = new Promise((r) => (d.resolve = (v) => r(v !== undefined)));
    if (pushDialog) pushDialog(d);
    return { closed, close: () => dropDialog && dropDialog(d) };
  },
};

export function DialogHost() {
  const [d, setD] = useState(null);
  const [val, setVal] = useState('');
  const open = useRef(null);
  open.current = d;
  useEffect(() => {
    pushDialog = (x) => {
      // Um diálogo por cima de outro (o código chega a qualquer hora): o de baixo conta como cancelado.
      const was = open.current;
      if (was) was.resolve(was.kind === 'confirm' ? false : null);
      setVal(x.value || '');
      setD(x);
    };
    dropDialog = (x) => {
      if (open.current !== x) return;
      setD(null);
      x.resolve(undefined);
    };
    return () => (pushDialog = dropDialog = null);
  }, []);
  if (!d) return null;
  const done = (v) => {
    setD(null);
    d.resolve(v);
  };
  const cancel = () => done(d.kind === 'confirm' ? false : null);
  return (
    <Leaving className="alert-bg" onClick={cancel}>
      <form
        className="alert glass-strong"
        onClick={(e) => e.stopPropagation()}
        onSubmit={(e) => {
          e.preventDefault();
          done(d.kind === 'confirm' ? true : val);
        }}
      >
        <div className="alert-body">
          <h3>{d.title}</h3>
          {d.sub && <p>{d.sub}</p>}
          {d.kind === 'code' && (
            <div className="alert-code" aria-label={d.code.split('').join(' ')}>
              {d.code.slice(0, 3)} {d.code.slice(3)}
            </div>
          )}
          {d.kind === 'prompt' && (
            <input
              className="alert-input"
              value={val}
              autoFocus={!d.numeric}
              readOnly={d.numeric}
              placeholder={d.placeholder}
              maxLength={d.maxLength}
              type={d.secure ? 'password' : 'text'}
              // Números: teclado próprio abaixo (o iPad não tem teclado só de números); o do sistema não abre.
              inputMode={d.numeric ? 'none' : undefined}
              autoComplete={d.numeric ? 'one-time-code' : d.raw || d.secure ? 'off' : undefined}
              // Chaves, usuários e senhas: sem letra maiúscula automática nem correção (o iPad mudava "caio" para "Caio").
              autoCapitalize={d.raw || d.secure ? 'none' : undefined}
              autoCorrect={d.raw || d.secure ? 'off' : undefined}
              spellCheck={d.raw || d.secure ? false : undefined}
              onChange={(e) => setVal(d.numeric ? e.target.value.replace(/\D/g, '') : e.target.value)}
            />
          )}
          {d.kind === 'prompt' && d.numeric && (
            <div className="keypad">
              {['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', '⌫'].map((k, i) =>
                k ? (
                  <button
                    type="button"
                    key={i}
                    className={k === '⌫' ? 'kp-del' : ''}
                    aria-label={k === '⌫' ? 'Apagar' : k}
                    onClick={() => {
                      haptic('light');
                      setVal((v) => (k === '⌫' ? v.slice(0, -1) : v.length < d.maxLength ? v + k : v));
                    }}
                  >
                    {k}
                  </button>
                ) : (
                  <span key={i} />
                ),
              )}
            </div>
          )}
        </div>
        {d.kind === 'code' ? (
          <div className="alert-btns stack">
            <button type="button" onClick={cancel}>
              Cancelar
            </button>
          </div>
        ) : d.kind === 'choose' ? (
          <div className="alert-btns stack">
            {d.options.map((o) => (
              <button type="button" key={o.value} className="strong" onClick={() => done(o.value)}>
                {o.label}
              </button>
            ))}
            <button type="button" onClick={cancel}>
              Cancelar
            </button>
          </div>
        ) : (
        <div className="alert-btns">
          <button type="button" onClick={cancel}>
            {d.cancel || 'Cancelar'}
          </button>
          <button type="submit" className={'strong' + (d.danger ? ' danger' : '')}>
            {d.ok}
          </button>
        </div>
        )}
      </form>
    </Leaving>
  );
}

/**
 * Folha de opções no estilo iOS (sobe de baixo, com alça). Com `preview` (um título), vira o menu de
 * contexto: a capa ampliada em cima e as ações embaixo. options: [{label, icon, danger, onClick}]
 */
export function Options({ title, sub, options, onClose, noCancel, preview }) {
  return (
    <Leaving className="sheet-bg" onClick={() => onClose()}>
      <div className={'sheet glass-strong options' + (preview ? ' with-preview' : '')} onClick={(e) => e.stopPropagation()}>
        <div className="grabber" />
        {preview && (
          <div className="ctx-preview">
            <Art src={preview.img} name={preview.name} className="ctx-poster" />
          </div>
        )}
        <div className="opt-head">
          <h2>{title}</h2>
          {sub && <p className="muted small opt-sub">{sub}</p>}
        </div>
        <div className="opt-group">
          {options.map((o) => (
            <button
              key={o.label}
              className={'opt' + (o.danger ? ' danger' : '')}
              onClick={() => {
                onClose(true);
                o.onClick();
              }}
            >
              <span>{o.label}</span>
              {o.icon && <Icon name={o.icon} size={20} />}
            </button>
          ))}
        </div>
        {!noCancel && (
          <button className="opt cancel" onClick={() => onClose()}>
            Cancelar
          </button>
        )}
      </div>
    </Leaving>
  );
}

export const GearIcon = () => (
  <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
    <path
      fill="currentColor"
      fillRule="evenodd"
      d="M19.14 12.94c.04-.3.06-.61.06-.94s-.02-.64-.07-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.49.49 0 0 0-.59-.22l-2.39.96a7.03 7.03 0 0 0-1.62-.94l-.36-2.54a.48.48 0 0 0-.48-.41h-3.84a.47.47 0 0 0-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96a.48.48 0 0 0-.59.22L2.74 8.87a.47.47 0 0 0 .12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32a.48.48 0 0 0-.12-.61l-2.01-1.58zM12 15.6a3.6 3.6 0 1 1 0-7.2 3.6 3.6 0 0 1 0 7.2z"
    />
  </svg>
);

export function Shelf({ title, children, action, onTitle }) {
  return (
    <section className="shelf">
      <div className="shelf-head">
        {onTitle ? (
          <button className="shelf-title" onClick={() => (haptic('light'), onTitle())}>
            <h2>
              {title}
              <Icon name="chevronRight" size={18} />
            </h2>
          </button>
        ) : (
          <h2>{title}</h2>
        )}
        {action}
      </div>
      <div className="shelf-row">{children}</div>
    </section>
  );
}

/** Fileira que pode ser ocultada pelo ícone de olho à direita do título (fica só o título, para exibir de novo). */
export function Collapsible({ id, title, off, onToggle, children, onTitle }) {
  const eye = (
    <button className="eye-btn" onClick={() => (haptic('light'), onToggle(id))} aria-label={off ? 'Exibir fileira' : 'Ocultar fileira'}>
      <Icon name={off ? 'eyeSlash' : 'eye'} size={20} />
    </button>
  );
  if (off)
    return (
      <section className="shelf collapsed">
        <div className="shelf-head">
          <h2>{title}</h2>
          {eye}
        </div>
      </section>
    );
  return (
    <Shelf title={title} action={eye} onTitle={onTitle}>
      {children}
    </Shelf>
  );
}

export function EmptyCard({ title, hint, onClick }) {
  return (
    <button className="card card-poster empty" onClick={onClick}>
      <div className="plus">+</div>
      <div className="empty-t">{title}</div>
      <div className="empty-h">{hint}</div>
    </button>
  );
}

/**
 * Avatar do topo: toque abre a troca de pessoa; deslizar para cima/baixo troca direto, com o avatar
 * rolando como uma roda (o anterior sai por um lado e o novo entra pelo outro).
 */
function NavMe({ person, onAvatar, onSwipe, onHold }) {
  const g = useRef(null);
  const holdT = useRef(null);
  const [drag, setDrag] = useState(0);
  const [holding, setHolding] = useState(false);
  const stopHold = () => {
    clearTimeout(holdT.current);
    holdT.current = null;
    setHolding(false);
  };
  useEffect(() => () => clearTimeout(holdT.current), []);
  const [roll, setRoll] = useState(null); // { prev, dir }
  const last = useRef(person);
  useEffect(() => {
    const before = last.current;
    last.current = person;
    if (!before || before.id === person.id) return;
    const dir = g.current && g.current.dir ? g.current.dir : 1;
    setRoll({ prev: before, dir, n: Date.now() });
    const t = setTimeout(() => setRoll(null), 420);
    return () => clearTimeout(t);
  }, [person]);
  const down = (e) => {
    g.current = { y: e.clientY, dy: 0, swiped: false, id: e.pointerId };
    // Segurar 1,5 s volta para "Quem está assistindo?".
    if (onHold) {
      stopHold();
      setHolding(true);
      holdT.current = setTimeout(() => {
        holdT.current = null;
        setHolding(false);
        if (g.current) g.current.swiped = true; // o soltar não abre o cartão
        haptic('success');
        onHold();
      }, 1500);
    }
    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {}
  };
  const move = (e) => {
    const s = g.current;
    if (!s || s.swiped || s.y == null) return;
    s.dy = e.clientY - s.y;
    if (Math.abs(s.dy) > 8 && holdT.current) stopHold();
    setDrag(Math.max(-26, Math.min(26, s.dy * 0.6)));
  };
  const up = () => {
    if (holdT.current) stopHold();
    const s = g.current;
    if (!s || s.y == null) return;
    setDrag(0);
    if (Math.abs(s.dy) > 14 && onSwipe) {
      s.swiped = true;
      s.dir = s.dy > 0 ? 1 : -1;
      haptic('medium');
      onSwipe(s.dir);
    }
    s.y = null;
  };
  const click = () => {
    if (g.current && g.current.swiped) {
      g.current.swiped = false;
      return;
    }
    haptic();
    onAvatar();
  };
  return (
    <>
    {holding && (
      <svg className="me-hold" viewBox="0 0 60 60" aria-hidden="true">
        <circle cx="30" cy="30" r="28" />
      </svg>
    )}
    <button
      className={'nav-me glass' + (holding ? ' holding' : '')}
      onClick={click}
      onContextMenu={(e) => {
        e.preventDefault();
        // Na TV (Holos TV Pro), segurar OK no avatar faz o mesmo que segurar o dedo 1,5 s.
        if (onHold && document.documentElement.classList.contains('tv')) {
          haptic('success');
          onHold();
        }
      }}
      onPointerDown={down}
      onPointerMove={move}
      onPointerUp={up}
      onPointerCancel={up}
      aria-label={`Perfil: ${person.name}. Toque para trocar de perfil${isTouch ? ' ou abrir os Ajustes' : ''}, deslize para cima ou para baixo, ou segure para voltar a Quem está assistindo`}
    >
      <span className="me-wheel">
        {roll && (
          <span key={'o' + roll.n} className={'me-slot out ' + (roll.dir > 0 ? 'down' : 'up')}>
            <Avatar p={roll.prev} className="avatar me" />
          </span>
        )}
        <span
          key={'i' + person.id}
          className={'me-slot' + (roll ? ' in ' + (roll.dir > 0 ? 'down' : 'up') : '')}
          style={drag ? { transform: `translateY(${drag}px) scale(${1 - Math.abs(drag) / 140})`, transition: 'none' } : undefined}
        >
          <Avatar p={person} className="avatar me" />
        </span>
      </span>
    </button>
    </>
  );
}

export function NavBar({ tab, onTab, person, onAvatar, onSwipe, onHold, cast }) {
  const ref = useRef(null);
  const [glide, setGlide] = useState(null);
  // A "gota" de vidro desliza até a aba ativa (com mola), como a barra de abas do iOS 26.
  useEffect(() => {
    const nav = ref.current;
    const el = nav && nav.querySelector('.tab.on');
    if (!el) return setGlide(null);
    const place = () => setGlide({ x: el.offsetLeft, w: el.offsetWidth });
    place();
    if (!isPhone) el.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'smooth' });
    window.addEventListener('resize', place);
    return () => window.removeEventListener('resize', place);
  }, [tab]);
  return (
    <header className="nav">
      <div className="nav-scrim" />
      {person && (
        <NavMe person={person} onAvatar={onAvatar} onSwipe={onSwipe} onHold={onHold} />
      )}
      <nav className="tabs glass" ref={ref}>
        {glide && <span className="tab-glider" style={{ transform: `translateX(${glide.x}px)`, width: glide.w }} />}
        {TABS.map((t) => (
          <button key={t} className={'tab' + (t === tab ? ' on' : '')} onClick={() => (t !== tab && haptic(), onTab(t))} aria-label={t}>
            {isPhone ? <Icon name={TAB_ICONS[t]} size={27} /> : t}
          </button>
        ))}
      </nav>
      <div className="nav-actions">
        {cast && (
          <button
            className={'gear nav-cast glass' + (cast.on ? ' on' : '')}
            onClick={() => (haptic(), cast.onClick())}
            aria-label={cast.on ? `Transmitindo para ${cast.on}` : 'Transmitir para a TV'}
          >
            <Icon name="cast" size={22} />
          </button>
        )}
        <button className={'gear glass' + (tab === 'Busca' ? ' on' : '')} onClick={() => onTab('Busca')} aria-label="Buscar em tudo">
          <Icon name="search" size={21} />
        </button>
        {!isTouch && (
          <button className={'gear glass' + (tab === 'Ajustes' ? ' on' : '')} onClick={() => onTab('Ajustes')} aria-label="Ajustes">
            <GearIcon />
          </button>
        )}
      </div>
    </header>
  );
}

export const SearchIcon = () => (
  <svg className="ico" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
    <circle cx="10.5" cy="10.5" r="6.5" fill="none" stroke="currentColor" strokeWidth="2.4" />
    <path d="M15.5 15.5L21 21" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" />
  </svg>
);

export function Pill({ children, on, onClick, primary }) {
  return (
    <button className={'pill' + (on ? ' on' : '') + (primary ? ' primary' : '')} onClick={onClick}>
      {children}
    </button>
  );
}

/** Ligar/desligar: uma pílula só. Ligado: branca, com ✓. Desligado: apagada e fosca. */
export function Toggle({ on, onChange, label }) {
  return (
    <button className={'pill toggle' + (on ? ' on' : ' off')} role="switch" aria-checked={!!on} aria-label={label} onClick={() => (haptic('light'), onChange(!on))}>
      {on && <Icon name="check" size={16} />}
      {on ? 'Ligado' : 'Desligado'}
    </button>
  );
}

export function Spinner({ label }) {
  return (
    <div className="spin-wrap">
      <div className="spinner" />
      {label && <div className="spin-label">{label}</div>}
    </div>
  );
}

/**
 * Janela aberta de dentro de uma tela. Vai para o <body>: o .main tem z-index próprio (1), então lá dentro
 * a janela ficaria por baixo das barras (.nav, 20), seja qual for o z-index dela.
 */
export const Overlay = ({ children }) => createPortal(children, document.body);

/** Cabeçalho das janelas que sobem de baixo: alça, título no centro e uma linha de explicação. */
export function SheetHead({ title, sub }) {
  return (
    <>
      <div className="grabber" />
      <div className="opt-head">
        <h2>{title}</h2>
        {sub && <p className="muted small opt-sub">{sub}</p>}
      </div>
    </>
  );
}

export function Sheet({ title, sub, className = '', onClose, children }) {
  return (
    <Overlay>
      <Leaving className="sheet-bg" onClick={onClose}>
        <div className={'sheet glass-strong ' + className} onClick={(e) => e.stopPropagation()}>
          <SheetHead title={title} sub={sub} />
          {children}
        </div>
      </Leaving>
    </Overlay>
  );
}

/** Grade com renderização incremental (catálogos de 20 mil títulos não podem ir de uma vez). */
export function Grid({ items, render, page = 60, className = 'grid' }) {
  const [n, setN] = useState(page);
  const sentinel = useRef(null);
  useEffect(() => setN(page), [items, page]);
  useEffect(() => {
    const el = sentinel.current;
    if (!el) return;
    const io = new IntersectionObserver((es) => es[0].isIntersecting && setN((x) => x + page), { rootMargin: '800px' });
    io.observe(el);
    return () => io.disconnect();
  }, [items, page]);
  return (
    <>
      <div className={className}>{items.slice(0, n).map(render)}</div>
      {n < items.length && <div ref={sentinel} className="sentinel" />}
    </>
  );
}

/** Lupa discreta que vira campo ao tocar e recolhe ao limpar (busca de categorias do Android). */
export function LupaField({ value, onChange, placeholder }) {
  const [open, setOpen] = useState(!!value);
  const ref = useRef(null);
  useEffect(() => {
    if (open && ref.current) ref.current.focus();
  }, [open]);
  if (!open)
    return (
      <button className="lupa" onClick={() => setOpen(true)} aria-label={placeholder}>
        <SearchIcon />
      </button>
    );
  return (
    <div className="lupa-field">
      <SearchIcon />
      <input
        ref={ref}
        value={value}
        placeholder={placeholder}
        onChange={(e) => onChange(e.target.value)}
        onBlur={() => !value && setOpen(false)}
        autoCorrect="off"
        autoCapitalize="none"
      />
      <button
        className="x"
        onClick={() => {
          onChange('');
          setOpen(false);
        }}
        aria-label="Fechar busca"
      >
        <Icon name="xmark" size={14} />
      </button>
    </div>
  );
}

/** Campo de busca fixo ("Buscar em Todos os filmes"). */
export function SearchField({ value, onChange, placeholder, autoFocus }) {
  return (
    <div className="search-fixed">
      <SearchIcon />
      <input value={value} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} autoCorrect="off" enterKeyHint="search" autoFocus={autoFocus} />
      {value && (
        <button className="x" onClick={() => onChange('')} aria-label="Limpar">
          <Icon name="xmark" size={14} />
        </button>
      )}
    </div>
  );
}

/** Busca sem acentos e por palavras (como a do Android). */
export const normText = (s) => (s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
export function matchWords(name, q) {
  const words = normText(q).split(/\s+/).filter(Boolean);
  if (!words.length) return true;
  const n = normText(name);
  return words.every((w) => n.includes(w));
}

/** Moldura "Ver todos" no fim das fileiras de filmes e séries do Início. */
export function SeeAll({ title, onClick }) {
  return (
    <button className="card card-poster see-all" onClick={onClick}>
      <span className="see-all-arrow">›</span>
      <span className="empty-t">{title}</span>
    </button>
  );
}
