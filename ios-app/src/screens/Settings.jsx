import { ART_SOURCES, findArt } from '../lib/art.js';
import React, { useEffect, useState } from 'react';
import { Avatar, Icon, Pill, dialog, haptic, pickPhoto } from '../components/ui.jsx';
import { NativePlayer, capabilities, isNativeIOS } from '../lib/player.js';
import { COLORS, fmtAgo, isFinished, newPerson } from '../lib/store.js';
import { playLive, resume } from '../lib/actions.js';
import { findTvs, forgetTv, lanState, pairFinish, pairStart, setAuto, setPersonMap, tvUserFor, useLanSync } from '../lib/lansync.js';

function Row({ label, hint, children }) {
  return (
    <div className="set-row">
      <div>
        <div className="set-label">{label}</div>
        {hint && <div className="muted small">{hint}</div>}
      </div>
      <div className="row-gap wrap">{children}</div>
    </div>
  );
}

function Panel({ eyebrow, title, children }) {
  return (
    <section className="set-group glass">
      <div className="eyebrow">{eyebrow}</div>
      <h2 className="panel-title">{title}</h2>
      {children}
    </section>
  );
}

/** Pede um PIN de 4 dígitos (o PinScreen do Android). */
async function askPin(msg) {
  const p = await dialog.prompt(msg, { numeric: true, secure: true, maxLength: 4, placeholder: '••••' });
  if (p == null) return null;
  return p.replace(/\D/g, '').slice(0, 4);
}

function People({ ctx }) {
  const { people, setPeople } = ctx;
  const menu = (p) =>
    ctx.ask(p.name, [
      {
        label: 'Renomear',
        onClick: async () => {
          const n = await dialog.prompt('Novo nome', { value: p.name, maxLength: 24 });
          if (n && n.trim()) setPeople(people.map((x) => (x.id === p.id ? { ...x, name: n.trim() } : x)));
        },
      },
      {
        label: p.photo ? 'Trocar foto' : 'Escolher foto',
        onClick: async () => {
          const photo = await pickPhoto();
          if (photo) setPeople(people.map((x) => (x.id === p.id ? { ...x, photo } : x)));
        },
      },
      ...(p.photo
        ? [{ label: 'Remover foto', onClick: () => setPeople(people.map((x) => (x.id === p.id ? { ...x, photo: '' } : x))) }]
        : []),
      {
        label: 'Mudar cor',
        onClick: () => {
          const i = COLORS.indexOf(p.color);
          setPeople(people.map((x) => (x.id === p.id ? { ...x, color: COLORS[(i + 1) % COLORS.length] } : x)));
        },
      },
      ...(people.length > 1
        ? [
            {
              label: 'Excluir',
              danger: true,
              onClick: async () => {
                if (!(await dialog.confirm(`Excluir ${p.name}?`, { ok: 'Excluir', danger: true }))) return;
                if (!(await dialog.confirm('Tem certeza?', { sub: `A Minha Lista e o histórico de ${p.name} serão apagados.`, ok: 'Excluir de vez', danger: true }))) return;
                localStorage.removeItem('holos.p.' + p.id);
                setPeople(people.filter((x) => x.id !== p.id));
                if (p.id === ctx.person.id) ctx.switchPerson();
              },
            },
          ]
        : []),
    ]);
  const me = ctx.person;
  const edit = (p, patch) => setPeople(people.map((x) => (x.id === p.id ? { ...x, ...patch } : x)));
  const others = people.filter((p) => p.id !== me.id);
  return (
    <Panel eyebrow="Quem está assistindo" title="Pessoas">
      <div className="me-card">
        <button className="me-photo" onClick={async () => { const photo = await pickPhoto(); if (photo) edit(me, { photo }); }} aria-label="Trocar foto">
          <Avatar p={me} className="avatar" />
          <span className="me-cam"><Icon name="photo" size={15} /></span>
        </button>
        <div className="me-info">
          <div className="me-name">{me.name}</div>
          <div className="muted small">Assistindo agora</div>
          <div className="row-gap wrap me-actions">
            <Pill onClick={async () => { const n = await dialog.prompt('Nome', { value: me.name, maxLength: 24 }); if (n && n.trim()) edit(me, { name: n.trim() }); }}>Editar nome</Pill>
            <Pill onClick={async () => { const photo = await pickPhoto(); if (photo) edit(me, { photo }); }}>{me.photo ? 'Trocar foto' : 'Escolher foto'}</Pill>
            {me.photo && <Pill onClick={() => edit(me, { photo: '' })}>Remover foto</Pill>}
          </div>
          <div className="swatches">
            {COLORS.map((c) => (
              <button key={c} className={'swatch' + (me.color === c ? ' on' : '')} style={{ background: c }} onClick={() => edit(me, { color: c })} aria-label="Cor" />
            ))}
          </div>
        </div>
      </div>
      <div className="set-sub">Outras pessoas</div>
      <div className="opt-group people-list">
        {others.map((p) => (
          <button key={p.id} className="people-item" onClick={() => menu(p)}>
            <Avatar p={p} className="avatar xs" />
            <span className="people-name">{p.name}</span>
            <Icon name="chevronRight" size={18} className="muted" />
          </button>
        ))}
        <button
          className="people-item add"
          onClick={async () => {
            const n = await dialog.prompt('Nome da nova pessoa', { maxLength: 24, ok: 'Criar' });
            if (!n || !n.trim()) return;
            setPeople([...people, newPerson(people, n)]);
            ctx.say(`${n.trim()} criada. Troque pelo avatar no canto superior esquerdo.`);
          }}
        >
          <span className="people-plus">+</span>
          <span className="people-name">Criar pessoa</span>
        </button>
      </div>
    </Panel>
  );
}

function Account({ ctx }) {
  const { account, cat } = ctx;
  const exp = account.exp ? new Date(account.exp * 1000).toLocaleDateString('pt-BR') : '—';
  return (
    <Panel eyebrow="Sua lista" title="Conta conectada">
      <Row label="Servidor" hint={account.server}>
        <span className="muted">Usuário {account.user}</span>
      </Row>
      <Row label="Validade" hint={account.maxConn ? `${account.maxConn} telas simultâneas` : ''}>
        <span className="muted">{exp}</span>
      </Row>
      <Row
        label="Atualizar lista"
        hint={cat ? `${cat.live.length} canais · ${cat.movie.length} filmes · ${cat.series.length} séries · ${fmtAgo(cat.at)}` : ''}
      >
        <Pill onClick={() => ctx.refresh(true)}>{ctx.loading ? ctx.loading + '…' : 'Atualizar agora'}</Pill>
      </Row>
      <ArtRefresh ctx={ctx} />
      <Row label="Trocar de lista" hint="Sai desta conta e pede servidor, usuário e senha de novo.">
        <Pill onClick={async () => (await dialog.confirm('Sair desta lista?', { sub: 'O app vai pedir servidor, usuário e senha de novo.', ok: 'Sair', danger: true })) && ctx.logout()}>Trocar lista</Pill>
      </Row>
    </Panel>
  );
}

/** Busca de novo as capas dos títulos da Minha Lista (pôster em alta e imagem larga), como no Android. */
function ArtRefresh({ ctx }) {
  const [busy, setBusy] = useState('');
  const key = ctx.prefs.tmdbKey || '';
  const run = async () => {
    // As capas escolhidas à mão (Trocar capa) ficam como estão.
    const opts = { order: ctx.prefs.artOrder || ART_SOURCES, always: ctx.prefs.artAlways !== false };
    const keys = ctx.pdata.myList.filter((k) => (k.startsWith('movie:') || k.startsWith('series:')) && !(ctx.pdata.art[k] && ctx.pdata.art[k].manual));
    if (!keys.length) return ctx.say('Nada para atualizar na Minha Lista.');
    const art = {};
    let n = 0;
    for (const k of keys) {
      setBusy(`${++n} de ${keys.length}`);
      const it = ctx.cat.byKey.get(k);
      const a = await findArt(ctx.api, k, (it && it.name) || '', key, opts);
      if (a.img || a.wide) art[k] = { ...a, at: Date.now() };
    }
    ctx.update((d) => {
      d.art = { ...d.art, ...art };
      return d;
    });
    setBusy('');
    ctx.say(`Capas atualizadas: ${Object.keys(art).length} de ${keys.length}`);
  };
  const setKey = async () => {
    const v = await dialog.prompt('Chave do TMDB', {
      sub: 'Opcional. Crie grátis em themoviedb.org › Configurações › API e cole a "Chave da API" (v3). Com ela, as capas e fundos vêm do TMDB em alta.',
      value: key,
      placeholder: 'Chave da API (v3)',
      maxLength: 64,
    });
    if (v === null) return;
    ctx.setPrefs({ ...ctx.prefs, tmdbKey: v.trim() });
    ctx.say(v.trim() ? 'Chave do TMDB salva' : 'Chave do TMDB removida');
  };
  return (
    <>
      <Row label="Atualizar capas da Minha Lista" hint="Procura nas fontes abaixo, na ordem de preferência. Capas escolhidas à mão (segure o título › Trocar capa) não mudam.">
        <Pill onClick={() => !busy && run()}>{busy ? `Atualizando ${busy}…` : 'Atualizar capas'}</Pill>
      </Row>
      <ArtOrder ctx={ctx} />
      <Row label="Chave do TMDB (opcional)" hint={key ? 'Ligada: capas e fundos em alta do TMDB.' : 'Melhora muito as capas. É grátis e fica só neste aparelho.'}>
        <Pill onClick={setKey}>{key ? 'Trocar chave' : 'Adicionar chave'}</Pill>
      </Row>
    </>
  );
}

/** Ordem de preferência das fontes de capa (setas para subir/descer) e "sempre usar, mesmo com capa do servidor". */
function ArtOrder({ ctx }) {
  const order = (ctx.prefs.artOrder || ART_SOURCES).filter((s) => ART_SOURCES.includes(s));
  ART_SOURCES.forEach((s) => !order.includes(s) && order.push(s));
  const always = ctx.prefs.artAlways !== false;
  const move = (i, d) => {
    const j = i + d;
    if (j < 0 || j >= order.length) return;
    const next = [...order];
    [next[i], next[j]] = [next[j], next[i]];
    haptic('light');
    ctx.setPrefs({ ...ctx.prefs, artOrder: next });
  };
  const note = { TMDB: ctx.prefs.tmdbKey ? 'filmes e séries · pôster e fundo' : 'precisa da chave (abaixo)', TVmaze: 'só séries', Apple: 'filmes e séries · só pôster', 'Wikipédia': 'último recurso' };
  return (
    <>
      <Row label="Sempre usar capas destas fontes" hint={always ? 'Mesmo quando o servidor manda capa, usa a das fontes abaixo, na ordem.' : 'Só procura nas fontes quando o servidor não manda capa.'}>
        <Pill on={always} onClick={() => (haptic('light'), ctx.setPrefs({ ...ctx.prefs, artAlways: !always }))}>
          {always ? 'Ligado' : 'Desligado'}
        </Pill>
      </Row>
      <div className="art-order">
        <div className="muted small">Ordem de preferência</div>
        {order.map((s, i) => (
          <div key={s} className="art-order-row">
            <span className="art-order-n">{i + 1}</span>
            <span className="art-order-t">
              <b>{s}</b>
              <span>{note[s]}</span>
            </span>
            <button onClick={() => move(i, -1)} disabled={i === 0} aria-label={`Subir ${s}`}>
              <Icon name="chevronUp" size={18} />
            </button>
            <button onClick={() => move(i, 1)} disabled={i === order.length - 1} aria-label={`Descer ${s}`}>
              <Icon name="chevronDown" size={18} />
            </button>
          </div>
        ))}
      </div>
    </>
  );
}

function Choice({ value, options, onPick }) {
  return options.map(([v, label]) => (
    <Pill key={label} on={value === v} onClick={() => onPick(v)}>
      {label}
    </Pill>
  ));
}

/** Timer e automático (igual à seção do Android). */
function Timer({ ctx }) {
  const { prefs, setPrefs } = ctx;
  const set = (k, v) => setPrefs({ ...prefs, [k]: v });
  return (
    <>
      <Panel eyebrow="Timer" title="Tem alguém assistindo?">
        <p className="muted small">Com o vídeo pausado por esse tempo, aparece a pergunta. Sem resposta em 5 minutos, o vídeo fecha.</p>
        <div className="row-gap wrap">
          <Choice value={prefs.idleMin} options={[[0, 'Desligado'], [15, '15 min'], [30, '30 min'], [60, '60 min']]} onPick={(v) => set('idleMin', v)} />
        </div>
      </Panel>
      <Panel eyebrow="Séries" title="Próximo episódio automático">
        <p className="muted small">
          Perto do fim do episódio aparece, dentro do player, o card do próximo com a contagem. Ao acabar, o próximo começa sozinho (dá para
          começar na hora ou fechar o card).
        </p>
        <div className="row-gap wrap">
          <Choice value={!!prefs.autoNext} options={[[true, 'Ligado'], [false, 'Desligado']]} onPick={(v) => set('autoNext', v)} />
        </div>
        {prefs.autoNext && (
          <>
            <p className="muted small">Mostrar o card antes do fim:</p>
            <div className="row-gap wrap">
              <Choice value={prefs.upNextSec || 10} options={[[10, '10 s'], [30, '30 s'], [45, '45 s']]} onPick={(v) => set('upNextSec', v)} />
            </div>
          </>
        )}
      </Panel>
      <Panel eyebrow="Filmes e séries" title="Marcar como assistido">
        <p className="muted small">
          Depois de ver essa parte do filme ou episódio, ele fica marcado como assistido e sai do Continuar Assistindo. Segurar o dedo num
          episódio também marca ou desmarca.
        </p>
        <div className="row-gap wrap">
          <Choice value={prefs.seenPct} options={[[85, '85%'], [91, '91%'], [95, '95%'], [0, 'Só no fim']]} onPick={(v) => set('seenPct', v)} />
        </div>
      </Panel>
    </>
  );
}

const KIND_LABEL = { movie: 'Filmes', series: 'Séries', live: 'TV ao Vivo' };

/** Ocultos: canais e categorias escondidos (segurar o dedo › Ocultar). Toque para mostrar de novo. */
function Hidden({ ctx }) {
  const list = ctx.pdata.hidden;
  return (
    <Panel eyebrow="Ocultos" title="Itens ocultos">
      <p className="muted small">Segure o dedo num título, canal ou categoria e escolha Ocultar. Toque aqui para mostrar de novo.</p>
      {!list.length && <div className="muted">Nada oculto.</div>}
      <div className="hist-list">
        {list.map((h) => (
          <button key={`${h.kind}:${h.type}:${h.id}`} className="hist-row" onClick={() => (ctx.unhide(h), ctx.say(`${h.name} voltou`))}>
            <span className="type-tag">{h.type === 'cat' ? 'Categoria' : h.kind === 'live' ? 'Canal' : h.kind === 'movie' ? 'Filme' : 'Série'}</span>
            <span className="hist-text">
              <span className="hist-name">{h.name}</span>
              <span className="muted small">{KIND_LABEL[h.kind]}</span>
            </span>
            <span className="muted small">Mostrar</span>
          </button>
        ))}
      </div>
    </Panel>
  );
}

/** Diagnóstico do player: testa um canal, um filme e um episódio com o mesmo caminho do AVPlayer. */
function Diagnose({ ctx }) {
  const [lines, setLines] = useState(null);
  const run = async () => {
    const { cat, api, pdata } = ctx;
    const ch = pdata.favs.map((id) => cat.byKey.get('live:' + id)).find(Boolean) || cat.live[0];
    const mv = pdata.myList.map((k) => cat.byKey.get(k)).find((x) => x && x.type === 'movie') || cat.movie[0];
    const tests = [];
    if (ch) tests.push(['Canal', ch.name, api.liveUrl(ch.id, 'm3u8')]);
    if (mv) tests.push(['Filme', mv.name, api.movieUrl(mv.id, mv.ext)]);
    const se = pdata.myList.map((k) => cat.byKey.get(k)).find((x) => x && x.type === 'series') || cat.series[0];
    if (se) {
      try {
        const info = await api.seriesInfo(se.id);
        const eps = info && info.episodes ? Object.values(info.episodes).flat() : [];
        const e0 = eps[0];
        if (e0) tests.push(['Episódio', `${se.name} · ${e0.title || ''}`, api.episodeUrl(e0.id, e0.container_extension)]);
      } catch {}
    }
    const out = [];
    setLines([{ k: 'Testando…', v: '' }]);
    const hide = (u) => {
      try {
        const x = new URL(u);
        return `${x.protocol}//${x.host} · .${(x.pathname.split('.').pop() || '?').slice(0, 5)}`;
      } catch {
        return '';
      }
    };
    for (const [kind, name, url] of tests) {
      out.push({ k: `${kind}: ${name}`, v: hide(url), head: true });
      if (!isNativeIOS()) {
        out.push({ k: 'Só funciona no app do iPad/iPhone', v: '' });
        continue;
      }
      try {
        const r = await NativePlayer.check({ url });
        out.push({ k: 'Servidor', v: r.error ? `${r.error}${r.final ? ' · redireciona para ' + hide(r.final) : ''}` : `HTTP ${r.status} · ${r.type || 'sem tipo'}${r.final && r.final !== url ? ' · redireciona para ' + hide(r.final) : ''}`, bad: !r.ok });
      } catch (e) {
        out.push({ k: 'Servidor', v: e.message, bad: true });
      }
      for (const [ua, label] of [['vlc', 'como VLC'], ['none', 'como iOS'], ['safari', 'como Safari']]) {
        try {
          const r = await NativePlayer.probe({ url, ua });
          out.push({ k: `AVPlayer ${label}`, v: r.duration > 0 ? `abre (duração ${Math.round(r.duration / 60)} min)` : 'abre (ao vivo)' });
        } catch (e) {
          out.push({ k: `AVPlayer ${label}`, v: e.message, bad: true });
        }
        setLines([...out]);
      }
      setLines([...out]);
    }
    setLines(out);
  };
  return (
    <>
      <Row label="Diagnóstico do player" hint="Testa um canal, um filme e um episódio da sua lista. Se o player não abrir, me mande um print do resultado.">
        <Pill onClick={run}>Rodar diagnóstico</Pill>
      </Row>
      {lines && (
        <div className="diag">
          {lines.map((l, i) => (
            <div key={i} className={'diag-row' + (l.head ? ' head' : '') + (l.bad ? ' bad' : '')}>
              <span>{l.k}</span>
              <span>{l.v}</span>
            </div>
          ))}
        </div>
      )}
    </>
  );
}

function Playback({ ctx }) {
  const { prefs, setPrefs } = ctx;
  const [caps, setCaps] = useState(null);
  useEffect(() => {
    capabilities().then(setCaps);
  }, []);
  const set = (k, v) => setPrefs({ ...prefs, [k]: v });
  return (
    <Panel eyebrow="Reprodução" title="Canais ao vivo">
      <Row label="Formato dos canais ao vivo" hint="HLS (.m3u8) toca nativo no iPad. MPEG-TS (.ts) só pelo player web com MediaSource.">
        <Pill on={prefs.liveFormat === 'm3u8'} onClick={() => set('liveFormat', 'm3u8')}>
          HLS .m3u8
        </Pill>
        <Pill on={prefs.liveFormat === 'ts'} onClick={() => set('liveFormat', 'ts')}>
          MPEG-TS .ts
        </Pill>
      </Row>
      <Row label="Player" hint="Nativo: filmes e episódios abrem no motor VLC (qualquer formato, como MKV e AVI, com áudio e legendas no botão de balão); canais ao vivo abrem no player da Apple, com PiP.">
        <Pill on={prefs.engine === 'native'} onClick={() => set('engine', 'native')}>
          Nativo
        </Pill>
        <Pill on={prefs.engine === 'web'} onClick={() => set('engine', 'web')}>
          Web
        </Pill>
      </Row>
      <Diagnose ctx={ctx} />
      {caps && (
        <Row label="Este aparelho">
          <span className="muted small">
            {isNativeIOS() ? 'App iOS' : 'Navegador'} · HLS nativo {caps.nativeHls ? 'sim' : 'não'} · MediaSource {caps.mse ? 'sim' : 'não'} ·
            ManagedMediaSource {caps.mms ? 'sim' : 'não'}
          </span>
        </Row>
      )}
    </Panel>
  );
}

function Parental({ ctx }) {
  const { prefs, setPrefs } = ctx;
  const on = !!prefs.pin;
  const newPin = async () => {
    const a = await askPin('Crie um PIN de 4 dígitos. Ele será pedido para ver conteúdo adulto.');
    if (!a) return;
    if (a.length !== 4) return ctx.say('O PIN precisa ter 4 dígitos.');
    const b = await askPin('Repita o PIN');
    if (b !== a) return ctx.say('Os PINs não batem.');
    setPrefs({ ...prefs, pin: a });
    ctx.setUnlocked(false);
    ctx.say('Controle parental ligado.');
  };
  const check = async (msg) => {
    const p = await askPin(msg);
    if (p == null) return false;
    if (p !== prefs.pin) {
      ctx.say('PIN incorreto.');
      return false;
    }
    return true;
  };
  return (
    <Panel eyebrow="Controle parental" title="Conteúdo adulto">
      <p className="muted">
        {!on
          ? 'Desligado. Ao criar um PIN, categorias adultas (+18, XXX, Adultos…) somem de todas as abas e do Início.'
          : ctx.locked
            ? 'Ligado: o conteúdo adulto está escondido.'
            : 'Desbloqueado até você fechar o app.'}
      </p>
      <div className="row-gap wrap">
        {!on && <Pill onClick={newPin}>Criar PIN e ativar</Pill>}
        {on && (
          <>
            <Pill
              onClick={async () => {
                if (!ctx.locked) return ctx.setUnlocked(false), ctx.say('Conteúdo adulto escondido.');
                if (await check('Digite o PIN')) ctx.setUnlocked(true), ctx.say('Desbloqueado até fechar o app.');
              }}
            >
              {ctx.locked ? 'Desbloquear (até fechar o app)' : 'Bloquear agora'}
            </Pill>
            <Pill onClick={async () => (await check('PIN atual')) && newPin()}>Trocar PIN</Pill>
            <Pill
              onClick={async () => {
                if (!(await check('Digite o PIN para desativar'))) return;
                setPrefs({ ...prefs, pin: '' });
                ctx.say('Controle parental desativado.');
              }}
            >
              Desativar
            </Pill>
          </>
        )}
      </div>
    </Panel>
  );
}

const TYPE_LABEL = { movie: 'Filme', series: 'Série', live: 'Canal' };

function History({ ctx }) {
  const { pdata, cat } = ctx;
  const [f, setF] = useState('all');
  const list = Object.entries(pdata.history)
    .filter(([k]) => !k.startsWith('ep:'))
    .map(([, v]) => v)
    .filter((h) => f === 'all' || h.type === f)
    .sort((a, b) => b.at - a.at);
  const open = (h) => {
    if (h.type === 'live') {
      const ch = cat.byKey.get(h.key);
      if (ch) playLive(ctx, ch);
    } else if (!isFinished(h)) resume(ctx, h);
    else ctx.open(cat.byKey.get(h.key) || h);
  };
  const clear = async (type, label) => {
    if (!(await dialog.confirm(`Apagar ${label} do histórico de ${ctx.person.name}?`, { ok: 'Apagar', danger: true }))) return;
    ctx.update((d) => {
      for (const k of Object.keys(d.history)) {
        const t = k.startsWith('ep:') ? 'series' : k.split(':')[0];
        if ((type === 'all' || t === type) && d.history[k]) ctx.forgetIn(d, k);
      }
      return d;
    });
  };
  return (
    <>
      <Panel eyebrow="Histórico" title="O que você assistiu">
        <p className="muted small">Histórico de quem está assistindo agora. Toque para abrir de novo; segure para tirar da lista.</p>
        <div className="row-gap wrap">
          {[
            ['all', 'Tudo'],
            ['movie', 'Filmes'],
            ['series', 'Séries'],
            ['live', 'Canais'],
          ].map(([k, l]) => (
            <Pill key={k} on={f === k} onClick={() => setF(k)}>
              {f === k ? '✓ ' : ''}
              {l}
            </Pill>
          ))}
        </div>
        <div className="hist">
          {list.map((h) => (
            <HistRow key={h.key} h={h} onOpen={() => open(h)} onRemove={async () => (await dialog.confirm(`Tirar ${h.name} do histórico?`, { ok: 'Tirar', danger: true })) && ctx.forget(h.key)} />
          ))}
          {!list.length && <div className="muted center">Nada por aqui ainda.</div>}
        </div>
      </Panel>
      <Panel eyebrow="Histórico" title="Limpar histórico">
        <div className="row-gap wrap">
          <Pill onClick={() => clear('all', 'tudo')}>Limpar tudo</Pill>
          <Pill onClick={() => clear('movie', 'os filmes')}>Filmes</Pill>
          <Pill onClick={() => clear('series', 'as séries')}>Séries</Pill>
          <Pill onClick={() => clear('live', 'os canais')}>Canais</Pill>
        </div>
      </Panel>
    </>
  );
}

function HistRow({ h, onOpen, onRemove }) {
  const t = React.useRef(0);
  const long = React.useRef(false);
  const pct = h.dur ? Math.round((h.pos / h.dur) * 100) : 0;
  const sub = [h.epLabel && h.epLabel.replace('E', ' · E'), pct ? `${pct}% assistido` : '', h.type === 'live' && h.num ? `Canal ${h.num}` : '']
    .filter(Boolean)
    .join('  ·  ');
  return (
    <button
      className="hist-row"
      onClick={() => !long.current && onOpen()}
      onTouchStart={() => {
        long.current = false;
        t.current = setTimeout(() => ((long.current = true), onRemove()), 550);
      }}
      onTouchEnd={() => clearTimeout(t.current)}
      onTouchMove={() => clearTimeout(t.current)}
      onContextMenu={(e) => (e.preventDefault(), onRemove())}
    >
      <span className="type-tag">{TYPE_LABEL[h.type] || ''}</span>
      <span className="hist-text">
        <span className="hist-name">{h.name}</span>
        {sub && <span className="muted small">{sub}</span>}
      </span>
      <span className="muted small">{fmtAgo(h.at)}</span>
    </button>
  );
}

/** Sincronizar com a TV (Holos TV Android) pela rede de casa: parear com código, sozinho e "Sincronizar agora". */
function LanSyncPanel({ ctx }) {
  const st = useLanSync();
  const [found, setFound] = useState(null);
  const [busy, setBusy] = useState(false);
  const [pairMsg, setPairMsg] = useState('');
  const tvs = Object.entries(st.tvs);
  const search = async () => {
    setBusy(true);
    setFound(null);
    try {
      setFound(await findTvs(3));
    } catch (e) {
      ctx.say('Não deu para procurar: ' + (e.message || e));
    } finally {
      setBusy(false);
    }
  };
  const pair = async (tv) => {
    setPairMsg(`Pedindo o código à ${tv.name}…`);
    try {
      await pairStart(tv);
    } catch (e) {
      setPairMsg('Não deu para pedir o código: ' + (e.message || e));
      return;
    }
    setPairMsg('');
    for (let i = 0; i < 5; i++) {
      const pin = await dialog.prompt(`Digite o código que apareceu na ${tv.name}`, { numeric: true, maxLength: 6, placeholder: '000000' });
      if (pin == null) return;
      setPairMsg('Conferindo o código com a TV…');
      try {
        await pairFinish(tv, pin, ctx.account);
        haptic('success');
        setPairMsg(`Pareado com ${tv.name}. Sincronizando…`);
        setFound(null);
        const r = await ctx.lanSync(true);
        setPairMsg(r && r.synced && r.synced.length ? 'Pareado e sincronizado com ' + r.synced.join(' e ') + '.' : lanState().msg || `Pareado com ${tv.name}.`);
        return;
      } catch (e) {
        const m = e.message || String(e);
        setPairMsg('Não pareou: ' + m);
        if (!/errado/i.test(m)) return;
      }
    }
  };
  const mapMenu = (tvId, tv, p) => {
    const cur = tvUserFor(tv, p);
    ctx.ask(`${p.name} na ${tv.name}`, [
      ...(tv.people || []).map((u) => ({
        label: (cur === u.id ? '✓ ' : '') + u.name,
        onClick: () => setPersonMap(tvId, p.id, u.id),
      })),
      { label: (cur == null ? '✓ ' : '') + 'Não sincronizar', onClick: () => setPersonMap(tvId, p.id, '') },
      { label: 'Automático (pelo nome)', onClick: () => setPersonMap(tvId, p.id, undefined) },
    ]);
  };
  return (
    <>
      <Panel eyebrow="Sincronizar" title="iPad e TV juntos">
        <p className="muted small">
          Minha Lista, Já assistidos, onde parou em cada título, joinhas e canais favoritos de cada pessoa ficam iguais aqui e no Holos TV da TV.
          Acontece sozinho quando os dois estão abertos na mesma rede Wi-Fi, só com TVs pareadas e com a mesma conta.
        </p>
        <Row label="Sincronizar agora" hint={st.msg || (tvs.length ? '' : 'Pareie uma TV primeiro.')}>
          <Pill
            onClick={async () => {
              const r = await ctx.lanSync(true);
              const m = lanState().msg;
              if (m) ctx.say(m);
              else if (r && r.synced && r.synced.length) ctx.say('Sincronizado com ' + r.synced.join(' e '));
            }}
          >{st.busy ? 'Sincronizando…' : 'Sincronizar agora'}</Pill>
        </Row>
        <Row label="Sincronizar sozinho" hint="Ao abrir o app, a cada 5 minutos e logo depois de mudar a lista ou assistir algo.">
          <Pill on={st.auto} onClick={() => setAuto(!st.auto)}>
            {st.auto ? '✓ Ligado' : 'Desligado'}
          </Pill>
        </Row>
      </Panel>
      {tvs.map(([id, tv]) => (
        <Panel key={id} eyebrow="TV pareada" title={tv.name}>
          <p className="muted small">
            {tv.err ? tv.err : tv.last ? `Última sincronização ${fmtAgo(tv.last)}.` : 'Ainda não sincronizou.'} As pessoas são ligadas pelo nome; toque para trocar.
          </p>
          {ctx.people.map((p) => {
            const u = tvUserFor(tv, p);
            const name = u ? ((tv.people || []).find((x) => x.id === u) || {}).name || u : null;
            return (
              <Row key={p.id} label={p.name} hint={name ? `Na TV: ${name}` : 'Não sincroniza (sem par na TV)'}>
                <Pill onClick={() => mapMenu(id, tv, p)}>Trocar</Pill>
              </Row>
            );
          })}
          <div className="row-gap wrap">
            <Pill
              onClick={async () =>
                (await dialog.confirm(`Esquecer ${tv.name}?`, { sub: 'Para sincronizar de novo será preciso parear com um código.', ok: 'Esquecer', danger: true })) &&
                forgetTv(id)
              }
            >
              Esquecer esta TV
            </Pill>
          </div>
        </Panel>
      ))}
      <Panel eyebrow="Parear" title="Parear com uma TV">
        <p className="muted small">Abra o Holos TV na TV (fora do vídeo). Toque em Procurar, escolha a TV e digite o código de 6 dígitos que aparece na tela dela.</p>
        <div className="row-gap wrap">
          <Pill onClick={search}>{busy ? 'Procurando…' : 'Procurar TVs'}</Pill>
          {(found || []).map((tv) => (
            <Pill key={tv.tvId} onClick={() => pair(tv)}>
              {tv.name}
              {tv.paired ? ' · parear de novo' : ''}
            </Pill>
          ))}
        </div>
        {pairMsg && <p className="small">{pairMsg}</p>}
        {found && !found.length && <p className="muted small">Nenhuma TV com o Holos TV aberto nesta rede. Confira se a TV está ligada, com o app aberto e no mesmo Wi-Fi.</p>}
      </Panel>
    </>
  );
}

const CARDS = [
  ['people', 'Pessoas', (ctx) => (ctx.people.length < 2 ? ctx.person.name : `${ctx.person.name} e mais ${ctx.people.length - 1 === 1 ? '1 pessoa' : `${ctx.people.length - 1} pessoas`}`)],
  ['account', 'Sua lista', () => 'Conta, atualizar e trocar de lista'],
  ['playback', 'Reprodução', () => 'Formato dos canais ao vivo e player'],
  ['timer', 'Timer e automático', (ctx) => `Próximo episódio ${ctx.prefs.autoNext ? `${ctx.prefs.upNextSec || 10} s antes do fim` : 'desligado'} · assistido em ${ctx.prefs.seenPct ? ctx.prefs.seenPct + '%' : 'só no fim'}`],
  ['parental', 'Controle parental', () => 'PIN para conteúdo adulto'],
  ['hidden', 'Ocultos', (ctx) => (ctx.pdata.hidden.length ? `${ctx.pdata.hidden.length} oculto(s)` : 'Canais e categorias escondidos')],
  ['history', 'Histórico', () => 'O que foi assistido'],
  ['sync', 'Sincronizar com a TV', () => syncSub()],
];

function syncSub() {
  try {
    const v = JSON.parse(localStorage.getItem('holos.sync') || '{}');
    const n = Object.keys(v.tvs || {}).length;
    return n ? (n === 1 ? '1 TV pareada' : `${n} TVs pareadas`) + (v.auto === false ? ' · só no botão' : ' · automático') : 'Minha Lista e histórico iguais na TV';
  } catch {
    return 'Minha Lista e histórico iguais na TV';
  }
}

/** Ajustes em galeria de cards, como no Android; cada card abre o assunto. */
export default function Settings({ ctx }) {
  const [open, setOpen] = useState('');
  if (!ctx.person) return null;
  if (open) {
    return (
      <div className="page settings">
        <button className="pill back" onClick={() => setOpen('')}>
          <Icon name="chevronLeft" size={18} /> Ajustes
        </button>
        {open === 'people' && <People ctx={ctx} />}
        {open === 'account' && <Account ctx={ctx} />}
        {open === 'playback' && <Playback ctx={ctx} />}
        {open === 'parental' && <Parental ctx={ctx} />}
        {open === 'timer' && <Timer ctx={ctx} />}
        {open === 'hidden' && <Hidden ctx={ctx} />}
        {open === 'history' && <History ctx={ctx} />}
        {open === 'sync' && <LanSyncPanel ctx={ctx} />}
      </div>
    );
  }
  return (
    <div className="page settings">
      <div className="set-gallery">
        {CARDS.map(([id, title, sub]) => (
          <button key={id} className="set-card glass" onClick={() => setOpen(id)}>
            <div className="set-card-title">{title}</div>
            <div className="muted">{sub(ctx)}</div>
          </button>
        ))}
      </div>
      <p className="muted small center">Holos TV para iPhone e iPad · Idioma e legendas ficam no menu do próprio player.</p>
    </div>
  );
}
