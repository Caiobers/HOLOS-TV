import React, { useEffect, useMemo, useRef, useState } from 'react';
import CatDrawer from '../components/CatDrawer.jsx';
import { ChannelLogo, Hold, Icon, LupaField, SearchField, haptic, matchWords } from '../components/ui.jsx';
import { playLive, recentChannels } from '../lib/actions.js';
import { isPhone, isTouch } from '../lib/device.js';
import { holdTimes } from '../lib/epTimes.js';
import { canCast } from '../lib/cast.js';
import { kindOf, liveSources } from '../lib/player.js';

// EPG curto por canal, buscado só quando precisa.
const epgCache = new Map();
const EPG_TTL = 10 * 60 * 1000;

function useEpg(api, id, enabled, limit = 2) {
  const key = id + ':' + limit;
  const [epg, setEpg] = useState(() => epgCache.get(key)?.list || null);
  useEffect(() => {
    if (!enabled || !id) return;
    const c = epgCache.get(key);
    if (c && Date.now() - c.at < EPG_TTL) return setEpg(c.list);
    setEpg(null);
    let alive = true;
    api
      .shortEpg(id, limit)
      .then((list) => {
        epgCache.set(key, { at: Date.now(), list });
        if (alive) setEpg(list);
      })
      .catch(() => {
        epgCache.set(key, { at: Date.now(), list: [] });
        if (alive) setEpg([]);
      });
    return () => {
      alive = false;
    };
  }, [api, key, enabled]);
  return epg;
}

const hm = (s) => new Date(s * 1000).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
const nowOf = (epg) => {
  const t = Date.now() / 1000;
  return epg && epg.find((p) => p.start <= t && p.end > t);
};

function ChannelRow({ ctx, ch, fav, selected, onSelect, onMenu }) {
  const ref = useRef(null);
  const [vis, setVis] = useState(false);
  useEffect(() => {
    const io = new IntersectionObserver((es) => es[0].isIntersecting && setVis(true), { rootMargin: '200px' });
    io.observe(ref.current);
    return () => io.disconnect();
  }, []);
  const epg = useEpg(ctx.api, ch.id, vis, 3);
  const cur = nowOf(epg);
  const t = Date.now() / 1000;
  const nxt = epg && epg.find((p) => p.start >= (cur ? cur.end - 1 : t));
  const pct = cur ? Math.min(100, Math.max(0, ((t - cur.start) / (cur.end - cur.start)) * 100)) : 0;
  return (
    <Hold ref={ref} className={'chrow' + (selected ? ' on' : '')} onClick={() => onSelect(ch)} onLong={() => onMenu(ch)}>
      <span className="num">{ch.num > 0 ? ch.num : ''}</span>
      <ChannelLogo ch={ch} />
      <span className="chrow-text">
        <span className="chrow-name">{ch.name}</span>
        <span className="chrow-now">{cur ? cur.title : epg && epg.length === 0 ? '' : ' '}</span>
        {cur && (
          <span className="chrow-track" aria-hidden="true">
            <span style={{ width: pct + '%' }} />
          </span>
        )}
        {nxt && (
          <span className="chrow-next">
            {hm(nxt.start)} · {nxt.title}
          </span>
        )}
      </span>
      {fav && <Icon name="starFill" size={15} className="fav-star" />}
    </Hold>
  );
}

/** Prévia ao vivo (HLS nativo do WebKit; hls.js no navegador do PC). Usa 1 das telas do plano. */
function Preview({ ctx, ch, paused, onFull }) {
  const v = useRef(null);
  const [err, setErr] = useState(false);
  const [shown, setShown] = useState(false); // já tem imagem? Até lá mostra o logo do canal
  useEffect(() => {
    const el = v.current;
    if (!el || !ch) return;
    setErr(false);
    setShown(false);
    const release = holdTimes(); // a prévia usa a conexão da conta
    const onPlay = () => setShown(true);
    el.addEventListener('playing', onPlay);
    let hls;
    let alive = true;
    const url = liveSources(ctx.api, ch.id, 'm3u8')[0];
    const onErr = () => setErr(true);
    el.addEventListener('error', onErr);
    if (el.canPlayType('application/vnd.apple.mpegurl')) {
      el.src = url;
      el.play().catch(() => {});
    } else if (kindOf(url) === 'hls') {
      import('hls.js').then(({ default: Hls }) => {
        if (!alive || !Hls.isSupported()) return setErr(true);
        hls = new Hls({ maxBufferLength: 10 });
        hls.on(Hls.Events.ERROR, (_e, d) => d.fatal && setErr(true));
        hls.loadSource(url);
        hls.attachMedia(el);
        el.play().catch(() => {});
      });
    }
    return () => {
      alive = false;
      release();
      el.removeEventListener('error', onErr);
      el.removeEventListener('playing', onPlay);
      if (hls) hls.destroy();
      el.removeAttribute('src');
      el.load();
    };
  }, [ch && ch.id]);

  const epg = useEpg(ctx.api, ch && ch.id, !!ch, 5);
  if (!ch) return <div className="preview glass empty-prev">{paused ? 'Tocando em tela cheia' : 'Escolha um canal'}</div>;
  const t = Date.now() / 1000;
  const cur = nowOf(epg);
  const next = (epg || []).filter((p) => p.start >= t).slice(0, 3);
  const fav = ctx.pdata.favs.includes(ch.id);
  return (
    <div className="preview glass">
      <div className="prev-video" onClick={onFull}>
        <video ref={v} playsInline autoPlay muted={false} />
        {!shown && !err && (
          <div className="prev-logo">
            <ChannelLogo ch={ch} />
          </div>
        )}
        {err && <div className="prev-msg">Prévia indisponível. Toque para abrir em tela cheia.</div>}
        <div className="prev-full"><Icon name="expand" size={13} /> Tela cheia</div>
      </div>
      <div className="prev-info">
        <div className="prev-head">
          {ch.num > 0 && <span className="num">{ch.num}</span>}
          <h2>{ch.name}</h2>
          <button
            className="pill icon-only"
            onClick={() => ctx.toggleFav(ch)}
            aria-label={fav ? 'Remover dos favoritos' : 'Favoritar'}
            title={fav ? 'Remover dos favoritos' : 'Favoritar'}
          >
            <Icon name={fav ? 'starFill' : 'star'} size={18} />
          </button>
          {canCast() && (
            <button className="pill icon-only" onClick={() => playLive(ctx, ch, { cast: true })} aria-label="Transmitir" title="Transmitir">
              <Icon name="cast" size={18} />
            </button>
          )}
        </div>
        {cur ? (
          <>
            <div className="prev-now">
              <span className="live-badge">AO VIVO</span>
              <span className="muted">
                {hm(cur.start)} – {hm(cur.end)}
              </span>
              <span className="prev-title">{cur.title}</span>
            </div>
            <div className="track">
              <div className="bar" style={{ width: `${((t - cur.start) / (cur.end - cur.start)) * 100}%` }} />
            </div>
          </>
        ) : (
          <div className="muted">{epg ? 'Sem guia de programação para este canal.' : 'Carregando guia…'}</div>
        )}
        {next.length > 0 && (
          <div className="prev-next">
            <div className="eyebrow">A seguir</div>
            {next.map((p) => (
              <div key={p.start} className="prev-next-row">
                <span className="muted">{hm(p.start)}</span> {p.title}
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

const ALL = '__all';
const FAV = '__fav';
const RECENT = '__recent';

/**
 * TV ao Vivo. Celular e tablet: categorias na gaveta do ☰ (a mesma de Filmes e Séries) e só a lista rola.
 *  - celular: prévia presa no topo, de ponta a ponta;
 *  - tablet: deitado, canais à esquerda e prévia grande à direita; em pé, prévia em cima e canais em duas colunas.
 * TV: três colunas (categorias, canais e prévia), guiadas pelo controle remoto.
 */
export default function Live({ ctx }) {
  const { cat, pdata } = ctx;
  // Como no Android: abre sempre em Favoritos (se houver algum).
  const [sel, setSel] = useState(() => (pdata.favs.some((id) => cat.byKey.has('live:' + id)) ? FAV : ALL));
  const [cq, setCq] = useState('');
  const [q, setQ] = useState('');
  const [chosen, setChosen] = useState(null);
  const [drawer, setDrawer] = useState(false);
  const rows = useRef(null);
  // Celular e tablet em pé: pesquisando, a prévia encolhe. A volta espera um instante para o toque num canal não errar o alvo.
  const [typing, setTyping] = useState(false);
  const typingT = useRef(0);
  useEffect(() => () => clearTimeout(typingT.current), []);
  const [off, setOff] = useState(false); // prévia desligada enquanto o player em tela cheia está aberto
  const favSet = useMemo(() => new Set(pdata.favs), [pdata.favs]);
  // Atualiza as barras de progresso da programação a cada minuto.
  const [, tick] = useState(0);
  useEffect(() => {
    const t = setInterval(() => tick((n) => n + 1), 60000);
    return () => clearInterval(t);
  }, []);
  const counts = useMemo(() => {
    const m = new Map();
    for (const it of cat.live) m.set(it.cat, (m.get(it.cat) || 0) + 1);
    return m;
  }, [cat]);
  const base = useMemo(() => {
    if (sel === FAV) return pdata.favs.map((id) => cat.byKey.get('live:' + id)).filter(Boolean);
    if (sel === RECENT) return recentChannels(pdata, cat, 50);
    if (sel === ALL) return cat.live;
    return cat.live.filter((x) => x.cat === sel);
  }, [cat, sel, pdata.favs, pdata.history]);
  // Como no Android: buscando em Favoritos/Vistos, procura em todos os canais.
  const items = useMemo(() => {
    if (!q.trim()) return base;
    const pool = sel === FAV || sel === RECENT ? cat.live : base;
    return pool.filter((x) => matchWords(x.name, q));
  }, [base, q, sel, cat]);
  const cats = cat.cats.live.filter((c) => counts.get(c.id) && matchWords(c.name, cq));
  const ch = chosen || base[0] || null; // pesquisar não troca o canal da prévia a cada letra
  const choose = (c) => setChosen(c);

  const select = (c) => {
    if (typing) document.activeElement?.blur(); // escolheu: fecha o teclado e a prévia volta ao tamanho normal
    // Com um canal tocando no Picture-in-Picture (off), um toque troca o canal da janelinha.
    if (off || (ch && ch.id === c.id)) return full(c);
    choose(c);
  };
  const menu = (c) => ctx.channelMenu(c, { onHide: () => ch && ch.id === c.id && setChosen(null) });
  const catMenu = (c) =>
    ctx.ask(c.name, [
      { label: ctx.isPinned({ kind: 'live', id: c.id }) ? 'Desfavoritar categoria' : 'Favoritar categoria (aparece no Início)', icon: 'star', onClick: () => ctx.togglePin({ kind: 'live', id: c.id, name: c.name }) },
      {
        label: 'Ocultar categoria',
        icon: 'eyeSlash',
        danger: true,
        onClick: () => {
          ctx.hide({ kind: 'live', type: 'cat', id: c.id, name: c.name });
          if (sel === c.id) setSel(ALL);
        },
      },
    ]);
  const fullN = useRef(0);
  const full = async (c) => {
    choose(c);
    setOff(true);
    const n = ++fullN.current;
    try {
      await playLive(ctx, c);
    } finally {
      // No PiP o canal anterior termina quando o novo entra: só reabre a prévia quando o último fechar.
      if (n === fullN.current) setOff(false);
    }
  };

  const fixed = [
    [FAV, 'Favoritos'],
    [ALL, 'Todos os canais'],
    [RECENT, 'Vistos recentemente'],
  ];

  const pick = (id) => {
    setSel(id);
    setQ('');
    setChosen(null);
  };
  // Trocou de categoria ou de busca: a lista volta ao topo.
  useEffect(() => {
    if (rows.current) rows.current.scrollTop = 0;
  }, [sel, q]);

  const list = (
    <>
      {items.slice(0, 400).map((c) => (
        <ChannelRow key={c.id} ctx={ctx} ch={c} fav={favSet.has(c.id)} selected={ch && ch.id === c.id} onSelect={select} onMenu={menu} />
      ))}
      {!items.length && (
        <div className="center-msg small">
          {q.trim() ? `Nenhum canal encontrado para "${q.trim()}".` : sel === FAV ? 'Toque em Favoritar canal na prévia.' : sel === RECENT ? 'Os canais que você abrir aparecem aqui.' : 'Nenhum canal aqui.'}
        </div>
      )}
      {items.length > 400 && <div className="muted small center">Use a busca para achar os outros {items.length - 400} canais.</div>}
    </>
  );
  const preview = <Preview ctx={ctx} ch={off ? null : ch} paused={off} onFull={() => ch && full(ch)} />;

  if (isTouch) {
    const known = fixed.find(([id]) => id === sel);
    const selName = known ? known[1] : cat.cats.live.find((c) => c.id === sel)?.name || '';
    const pinned = !known && ctx.isPinned({ kind: 'live', id: sel });
    return (
      <div className={'page live-touch ' + (isPhone ? 'live-phone' : 'live-pad') + (typing ? ' typing' : '')}>
        {preview}
        <div className="lvp-top">
          <div className="ctl-head">
            {sel === ALL ? (
              <h1>{isPhone ? selName : 'TV ao Vivo'}</h1>
            ) : (
              <button className="lp-back" onClick={() => (haptic('light'), pick(ALL))} aria-label={`${selName}. Voltar para todos os canais`}>
                <Icon name="chevronLeft" size={26} />
                <span>{selName}</span>
              </button>
            )}
            <span className="muted small lvp-count">{items.length === 1 ? '1 canal' : `${items.length.toLocaleString('pt-BR')} canais`}</span>
            {!known && (
              <button className="pill icon-only" onClick={() => ctx.togglePin({ kind: 'live', id: sel, name: selName })} aria-label={pinned ? 'Desfavoritar categoria' : 'Favoritar categoria'}>
                <Icon name={pinned ? 'starFill' : 'star'} size={18} />
              </button>
            )}
          </div>
          <div
            className="ctl-bar"
            onFocus={(e) => {
              if (e.target.tagName !== 'INPUT') return;
              clearTimeout(typingT.current);
              setTyping(true);
            }}
            onBlur={(e) => {
              if (e.target.tagName === 'INPUT') typingT.current = setTimeout(() => setTyping(false), 200);
            }}
          >
            <button className="ctl-cats glass" onClick={() => (haptic('light'), setDrawer(true))} aria-label="Categorias">
              <Icon name="menu" size={21} />
            </button>
            <SearchField value={q} onChange={setQ} placeholder={known ? 'Buscar canal' : `Buscar em ${selName}`} />
          </div>
        </div>
        <div className="lvp-rows" ref={rows}>
          {list}
        </div>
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
                <div className="cat-list">
                  {!cq &&
                    fixed.map(([id, label]) => (
                      <button key={id} className={'cat top' + (sel === id ? ' on' : '')} onClick={() => (pick(id), close())}>
                        {label}
                      </button>
                    ))}
                  {cats.map((c) => (
                    <Hold key={c.id} className={'cat' + (sel === c.id ? ' on' : '')} onClick={() => (pick(c.id), close())} onLong={() => catMenu(c)}>
                      <span className="cat-name">
                        {ctx.isPinned({ kind: 'live', id: c.id }) && <Icon name="starFill" size={14} className="cat-star" />}
                        {c.name}
                      </span>
                      <span>{counts.get(c.id)}</span>
                    </Hold>
                  ))}
                  {!cats.length && <div className="center-msg small">Nenhuma categoria encontrada.</div>}
                </div>
              </>
            )}
          </CatDrawer>
        )}
      </div>
    );
  }

  return (
    <div className="page live3">
      <aside className="col glass">
        <LupaField value={cq} onChange={setCq} placeholder="Buscar categoria" />
        <div className="cat-list">
          {!cq &&
            fixed.map(([id, label]) => (
              <button key={id} className={'cat live-cat' + (sel === id ? ' open' : '')} onClick={() => pick(id)}>
                {label}
              </button>
            ))}
          {cats.map((c) => (
            <Hold key={c.id} className={'cat live-cat' + (sel === c.id ? ' open' : '')} onClick={() => pick(c.id)} onLong={() => catMenu(c)}>
              {c.name} <span>{counts.get(c.id)}</span>
            </Hold>
          ))}
        </div>
      </aside>
      <section className="col glass">
        <LupaField value={q} onChange={setQ} placeholder="Buscar canal" />
        <div className="chan-scroll" ref={rows}>
          {list}
        </div>
      </section>
      {preview}
    </div>
  );
}
