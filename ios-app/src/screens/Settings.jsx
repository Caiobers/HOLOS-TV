import { AUTO_DL, autoDlMode } from '../lib/autodl.js';
import { ART_SOURCES, findArt } from '../lib/art.js';
import React, { useEffect, useState } from 'react';
import { Avatar, Brand, Icon, Overlay, Pill, Sheet, Spinner, Toggle, dialog, haptic, pickPhoto } from '../components/ui.jsx';
import PillMenu from '../components/PillMenu.jsx';
import { AUDIO_LANGS, SUB_COLORS, SUB_SIZES } from '../lib/subs.js';
import { NativePlayer, VlcPlayer, capabilities, isNativeAndroid, isNativeIOS } from '../lib/player.js';
import { fmtSince, fmtStamp } from '../lib/since.js';
import { COLORS, REFRESH_CHOICES, accountKey, fmtAgo, getPersonData, isFinished, newPerson } from '../lib/store.js';
import { applyRestore, backupName, makeBackup, planRestore, readBackup } from '../lib/backup.js';
import { playLive, resume } from '../lib/actions.js';
import { deviceName, isAndroidTouch, isPhone } from '../lib/device.js';
import { Leaving } from '../lib/leave.jsx';
import { sha256, findTvs, forgetTv, isPeer, lanState, lastSync, pairFinish, pairStart, setAuto, setPersonMap, showForPairing, tvUserFor, useLanSync } from '../lib/lansync.js';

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

function Panel({ title, children }) {
  return (
    <section className="set-group glass">
      <h2 className="panel-title">{title}</h2>
      {children}
    </section>
  );
}

/** Subseção recolhível (dropdown) dentro de um painel: título, resumo e seta; toque abre e fecha. */
function Fold({ title, sub, children, defaultOpen = false }) {
  const [open, setOpen] = useState(defaultOpen);
  return (
    <div className={'fold' + (open ? ' open' : '')}>
      <button className="fold-head" onClick={() => (haptic('light'), setOpen(!open))} aria-expanded={open}>
        <span className="fold-text">
          <span className="fold-title">{title}</span>
          {sub && <span className="muted small">{sub}</span>}
        </span>
        <Icon name="chevronDown" size={18} />
      </button>
      {open && <div className="fold-body">{children}</div>}
    </div>
  );
}

/** Pede um PIN de 4 dígitos (o PinScreen do Android). */
async function askPin(msg) {
  const p = await dialog.prompt(msg, { numeric: true, secure: true, maxLength: 4, placeholder: '••••' });
  if (p == null) return null;
  return p.replace(/\D/g, '').slice(0, 4);
}

/**
 * iPhone: gaveta para editar uma pessoa (ou criar, sem id), com tudo numa tela só. Quem já existe fica salvo ao
 * fechar, de qualquer jeito; a pessoa nova só entra ao tocar em Criar.
 */
function PersonSheet({ person, color, onSave, onDelete, onClose }) {
  const isNew = !person.id;
  const [d, setD] = useState({ name: person.name || '', color: person.color || color, photo: person.photo || '' });
  const set = (patch) => setD((x) => ({ ...x, ...patch }));
  const pick = async () => {
    const photo = await pickPhoto();
    if (photo) set({ photo });
  };
  const changed = d.name.trim() !== person.name || d.color !== person.color || d.photo !== (person.photo || '');
  const done = () => {
    if (!isNew && changed) onSave(d);
    onClose();
  };
  const create = () => {
    if (!d.name.trim()) return;
    haptic('success');
    onSave(d);
    onClose();
  };
  return (
    <Sheet title={isNew ? 'Nova pessoa' : 'Editar perfil'} className="person-sheet" onClose={done}>
      <button className="me-photo ps-photo" onClick={pick} aria-label={d.photo ? 'Trocar foto' : 'Escolher foto'}>
        <Avatar p={{ name: d.name.trim() || '+', color: d.color, photo: d.photo }} className="avatar" />
        <span className="me-cam"><Icon name="photo" size={15} /></span>
      </button>
      <div className="ps-links">
        <button onClick={pick}>{d.photo ? 'Trocar foto' : 'Escolher foto'}</button>
        {d.photo && <button className="danger" onClick={() => (haptic('light'), set({ photo: '' }))}>Remover foto</button>}
      </div>
      <label className="ps-field">
        <span>Nome</span>
        <input
          value={d.name}
          maxLength={24}
          placeholder="Como vai aparecer no app"
          autoCapitalize="words"
          autoCorrect="off"
          enterKeyHint="done"
          onChange={(e) => set({ name: e.target.value })}
          onKeyDown={(e) => e.key === 'Enter' && e.target.blur()}
        />
      </label>
      <div className="ps-field col">
        <span>Cor</span>
        <div className="ps-colors">
          {COLORS.map((c) => (
            <button key={c} className={'swatch' + (d.color === c ? ' on' : '')} style={{ background: c }} onClick={() => (haptic('light'), set({ color: c }))} aria-label="Cor" aria-pressed={d.color === c} />
          ))}
        </div>
      </div>
      <button className="opt strong ps-ok" disabled={isNew && !d.name.trim()} onClick={isNew ? create : () => (haptic('light'), done())}>
        {isNew ? 'Criar' : 'Concluído'}
      </button>
      {onDelete && (
        <button className="opt cancel danger" onClick={() => (onClose(), onDelete())}>
          Excluir perfil
        </button>
      )}
    </Sheet>
  );
}

function People({ ctx }) {
  const { people, setPeople } = ctx;
  // photoAt: quando a foto mudou; na sincronização vale a mais nova (lib/lansync.js).
  const setPhoto = (p, photo) => (setPeople(people.map((x) => (x.id === p.id ? { ...x, photo, photoAt: Date.now() } : x))), ctx.lanSoon());
  // Trocar foto: sem foto, abre a galeria direto; com foto, pergunta "Escolher outra foto" ou "Remover foto".
  const photoMenu = async (p) => {
    const pick = async () => {
      const photo = await pickPhoto();
      if (photo) setPhoto(p, photo);
    };
    if (!p.photo) return pick();
    ctx.ask('Foto de ' + p.name, [
      { label: 'Escolher outra foto', icon: 'photo', onClick: pick },
      { label: 'Remover foto', icon: 'trash', danger: true, onClick: () => setPhoto(p, '') },
    ]);
  };
  const [selId, setSelId] = useState(ctx.person.id);
  const me = ctx.person;
  const sel = people.find((p) => p.id === selId) || me;
  const edit = (p, patch) => setPeople(people.map((x) => (x.id === p.id ? { ...x, ...patch } : x)));
  const rename = async (p) => {
    const n = await dialog.prompt('Nome', { value: p.name, maxLength: 24 });
    if (n && n.trim()) edit(p, { name: n.trim() });
  };
  const remove = async (p) => {
    if (!(await dialog.confirm(`Excluir ${p.name}?`, { ok: 'Excluir', danger: true }))) return;
    if (!(await dialog.confirm('Tem certeza?', { sub: `A Minha Lista e o histórico de ${p.name} serão apagados.`, ok: 'Excluir de vez', danger: true }))) return;
    localStorage.removeItem('holos.p.' + p.id);
    setPeople(people.filter((x) => x.id !== p.id));
    setSelId(me.id);
    if (p.id === me.id) ctx.switchPerson();
  };
  const [form, setForm] = useState(null); // iPhone: a gaveta de edição; {} = pessoa nova
  const save = (p, d) => {
    const { name, color, photo } = d;
    const patch = { name: name.trim() || p.name, color, ...(photo !== (p.photo || '') ? { photo, photoAt: Date.now() } : {}) };
    if (p.id) edit(p, patch);
    else {
      const np = { ...newPerson(people, name), ...patch };
      setPeople([...people, np]);
      ctx.say(`${np.name}: perfil criado. Troque pelo avatar no canto superior esquerdo.`);
    }
    if ('photo' in patch) ctx.lanSoon();
  };
  const create = async () => {
    if (isPhone) return haptic('light'), setForm({});
    const n = await dialog.prompt('Nome da nova pessoa', { maxLength: 24, ok: 'Criar' });
    if (!n || !n.trim()) return;
    const np = newPerson(people, n);
    setPeople([...people, np]);
    setSelId(np.id);
    ctx.say(`${n.trim()} criada. Troque pelo avatar no canto superior esquerdo.`);
  };
  return (
    <Panel title="Quem está assistindo">
      <p className="muted small">Toque numa pessoa para editar. A foto acompanha a sincronização com os outros aparelhos. Segure o avatar do topo por 1,5 s para voltar à tela de escolha.</p>
      <div className="pp-row">
        {people.map((p) => (
          <button
            key={p.id}
            className={'pp-tile' + (p.id === (isPhone ? me.id : sel.id) ? ' on' : '')}
            onClick={() => (haptic('light'), isPhone ? setForm(p) : setSelId(p.id))}
          >
            <span className="pp-av">
              <Avatar p={p} className="avatar" />
            </span>
            <span className="pp-name">{p.name}</span>
            {p.id === me.id ? <span className="pp-now">Assistindo agora</span> : <span className="pp-now off"> </span>}
          </button>
        ))}
        <button className="pp-tile add" onClick={create}>
          <span className="pp-av"><span className="pp-plus">+</span></span>
          <span className="pp-name">Nova pessoa</span>
          <span className="pp-now off"> </span>
        </button>
      </div>
      {!isPhone && (
        <div key={sel.id} className="pp-edit">
          <button className="me-photo" onClick={() => photoMenu(sel)} aria-label="Trocar foto">
            <Avatar p={sel} className="avatar" />
            <span className="me-cam"><Icon name="photo" size={15} /></span>
          </button>
          <div className="me-info">
            <div className="me-name">{sel.name}</div>
            <div className="swatches">
              {COLORS.map((c) => (
                <button key={c} className={'swatch' + (sel.color === c ? ' on' : '')} style={{ background: c }} onClick={() => (haptic('light'), edit(sel, { color: c }))} aria-label="Cor" />
              ))}
            </div>
            <div className="row-gap wrap me-actions">
              <Pill onClick={() => rename(sel)}>Editar nome</Pill>
              <Pill onClick={() => photoMenu(sel)}>{sel.photo ? 'Trocar foto' : 'Escolher foto'}</Pill>
              {people.length > 1 && (
                <button className="pill danger-pill" onClick={() => remove(sel)}>Excluir</button>
              )}
            </div>
          </div>
        </div>
      )}
      {form && (
        <PersonSheet
          person={form}
          color={COLORS[people.length % COLORS.length]}
          onSave={(d) => save(form, d)}
          onDelete={form.id && people.length > 1 ? () => remove(form) : null}
          onClose={() => setForm(null)}
        />
      )}
    </Panel>
  );
}

function Account({ ctx }) {
  const { account, cat } = ctx;
  const every = ctx.prefs.refreshHours != null ? ctx.prefs.refreshHours : 12;
  const exp = account.exp ? new Date(account.exp * 1000).toLocaleDateString('pt-BR') : '—';
  return (
    <Panel title="Conta conectada">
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
      <Row label="Atualizar a cada" hint="Com o app aberto ou ao voltar para ele, baixa a lista de novo quando passar esse tempo.">
        <PillMenu
          label={(REFRESH_CHOICES.find(([h]) => h === every) || [0, `${every} h`])[1]}
          value={every}
          rows={REFRESH_CHOICES.map(([id, label]) => ({ id, label }))}
          onPick={(h) => ctx.setPrefs({ ...ctx.prefs, refreshHours: h })}
        />
      </Row>
      <Fold title="Capa dos títulos" sub={`Fontes: ${(ctx.prefs.artOrder || ART_SOURCES).join(' › ')}${ctx.prefs.tmdbKey ? ' · TMDB ligado' : ''}`}>
        <ArtRefresh ctx={ctx} />
      </Fold>
      {!isNativeAndroid() && <Backup ctx={ctx} />}
      <Row label="Limpar cache" hint="Apaga o catálogo e as capas guardados neste aparelho e baixa tudo de novo. Minha Lista, histórico e capas escolhidas à mão ficam.">
        <Pill
          onClick={async () => {
            if (!(await dialog.confirm('Limpar o cache?', { sub: 'O catálogo e as capas guardados serão apagados e baixados de novo do servidor.', ok: 'Continuar', danger: true }))) return;
            if (!(await dialog.confirm('Tem certeza?', { sub: 'O app vai reiniciar e carregar o catálogo do zero. Isso pode levar alguns minutos.', ok: 'Limpar cache', danger: true }))) return;
            ctx.clearCache();
          }}
        >
          Limpar cache
        </Pill>
      </Row>
      <Row label="Trocar de lista" hint="Sai desta conta e pede servidor, usuário e senha de novo.">
        <button
          className="pill danger-pill"
          onClick={async () => {
            if (!(await dialog.confirm('Trocar de lista?', { sub: 'O app sai desta conta e vai pedir servidor, usuário e senha de novo.', ok: 'Continuar', danger: true }))) return;
            if (!(await dialog.confirm('Tem certeza?', { sub: 'Você vai precisar digitar os dados da lista de novo para voltar a assistir.', ok: 'Trocar lista', danger: true }))) return;
            ctx.logout();
          }}
        >
          Trocar lista
        </button>
      </Row>
    </Panel>
  );
}

/** Backup em arquivo: salvar pelo menu do iOS (Arquivos, AirDrop…) e restaurar escolhendo o arquivo. */
function Backup({ ctx }) {
  const { prefs } = ctx;
  const pick = React.useRef(null);
  const accountMark = sha256(accountKey(ctx.account)).slice(0, 16);
  const subsNow = () => {
    try {
      return JSON.parse(localStorage.getItem('holos.subs') || '{}');
    } catch {
      return {};
    }
  };
  const save = async () => {
    const b = makeBackup({
      people: ctx.people, dataOf: (id) => (id === ctx.person.id ? ctx.pdata : getPersonData(id)), prefs, subs: subsNow(), account: accountMark, device: deviceName,
    });
    const text = JSON.stringify(b);
    try {
      if (isNativeIOS()) {
        const r = await VlcPlayer.saveFile({ name: backupName(), text });
        if (!r || !r.saved) return;
      } else {
        const a = document.createElement('a');
        a.href = URL.createObjectURL(new Blob([text], { type: 'application/json' }));
        a.download = backupName();
        a.click();
        setTimeout(() => URL.revokeObjectURL(a.href), 10000);
      }
      ctx.setPrefs({ ...prefs, backupAt: b.at });
      ctx.say('Backup salvo');
    } catch (e) {
      ctx.say('Não deu para salvar: ' + (e.message || e));
    }
  };
  const restore = async (file) => {
    if (!file) return;
    try {
      const b = readBackup(await file.text());
      const names = b.people.map((p) => p.name);
      const who = names.length > 1 ? `${names.slice(0, -1).join(', ')} e ${names[names.length - 1]}` : names[0];
      const ok = await dialog.confirm('Restaurar este backup?', {
        sub: `Backup de ${fmtStamp(b.at)}. As listas, o histórico e os ajustes de ${who} neste ${deviceName} voltam ao que estava no arquivo.${
          b.account !== accountMark ? '\n\nEle foi feito com outra conta do servidor: alguns títulos podem não aparecer.' : ''
        }`,
        ok: 'Restaurar',
        danger: true,
      });
      if (!ok) return;
      applyRestore(localStorage, planRestore(b, { people: ctx.people, prefs, subs: subsNow() }));
      location.reload();
    } catch (e) {
      await dialog.confirm('Não deu para restaurar', { sub: e.message || String(e), ok: 'OK' });
    }
  };
  return (
    <Fold title="Backup" sub={prefs.backupAt ? `Último: ${fmtStamp(prefs.backupAt)}` : 'Listas, histórico e ajustes em um arquivo'}>
      <p className="muted small">
        Guarda as pessoas, Minha Lista, histórico, joinhas, favoritos, capas escolhidas, categorias fixadas, itens ocultos e ajustes. A conta do
        servidor, as senhas, o PIN e os vídeos baixados ficam de fora.
      </p>
      <div className="row-gap wrap">
        <Pill onClick={save}>Salvar backup</Pill>
        <Pill onClick={() => pick.current.click()}>Restaurar</Pill>
      </div>
      <input
        ref={pick} type="file" accept=".json,application/json" hidden
        onChange={(e) => {
          const f = e.target.files[0];
          e.target.value = '';
          restore(f);
        }}
      />
    </Fold>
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
      const chosen = Object.fromEntries(Object.entries(d.art || {}).filter(([, a]) => a && a.manual));
      d.art = { ...d.art, ...art, ...chosen };
      return d;
    });
    setBusy('');
    ctx.say(`Capas atualizadas: ${Object.keys(art).length} de ${keys.length}`);
  };
  const setKey = async () => {
    const v = await dialog.prompt('Chave do TMDB', {
      sub: 'Opcional. Crie grátis em themoviedb.org › Configurações › API e cole a "Chave da API" (v3). Com ela, as capas e fundos vêm do TMDB em alta e o Início ganha a fileira de recomendados.',
      value: key,
      placeholder: 'Chave da API (v3)',
      maxLength: 64,
      raw: true,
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
      <Row label="Chave do TMDB (opcional)" hint={key ? 'Ligada: capas e fundos em alta e recomendados no Início.' : 'Melhora muito as capas e liga os recomendados no Início. É grátis e fica só neste aparelho.'}>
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
        <Toggle on={always} onChange={(v) => ctx.setPrefs({ ...ctx.prefs, artAlways: v })} label="Sempre usar capas destas fontes" />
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
      <Fold title="Tem alguém assistindo?" sub={prefs.idleMin ? `Pausado por ${prefs.idleMin} min` : 'Desligado'}>
        <p className="muted small">Com o vídeo pausado por esse tempo, aparece a pergunta. Sem resposta em 5 minutos, o vídeo fecha.</p>
        <div className="row-gap wrap">
          <Choice value={prefs.idleMin} options={[[0, 'Desligado'], [15, '15 min'], [30, '30 min'], [60, '60 min']]} onPick={(v) => set('idleMin', v)} />
        </div>
      </Fold>
      <Fold title="Próximo episódio automático" sub={prefs.autoNext ? `Card ${prefs.upNextSec || 10} s antes do fim` : 'Desligado'}>
        <p className="muted small">
          Perto do fim do episódio aparece, dentro do player, o card do próximo com a contagem. Ao acabar, o próximo começa sozinho (dá para
          começar na hora ou fechar o card).
        </p>
        <div className="row-gap wrap">
          <Toggle on={!!prefs.autoNext} onChange={(v) => set('autoNext', v)} label="Próximo episódio automático" />
        </div>
        {prefs.autoNext && (
          <>
            <p className="muted small">Mostrar o card antes do fim:</p>
            <div className="row-gap wrap">
              <Choice value={prefs.upNextSec || 10} options={[[10, '10 s'], [30, '30 s'], [45, '45 s']]} onPick={(v) => set('upNextSec', v)} />
            </div>
          </>
        )}
      </Fold>
      {isNativeIOS() && (
        <Fold title="Baixar o próximo episódio" sub={AUTO_DL.find(([v]) => v === autoDlMode(prefs))[1]}>
          <p className="muted small">
            Ao assistir a um episódio baixado, o seguinte já começa a baixar, sempre um de cada vez. O episódio visto até o fim é apagado. Os
            downloads andam com o app aberto. O que você baixa no botão usa qualquer rede.
          </p>
          <div className="row-gap wrap">
            <Choice value={autoDlMode(prefs)} options={AUTO_DL} onPick={(v) => set('autoDl', v)} />
          </div>
        </Fold>
      )}
      <Fold title="Marcar como assistido" sub={prefs.seenPct ? `Com ${prefs.seenPct}% visto` : 'Só no fim'}>
        <p className="muted small">
          Depois de ver essa parte do filme ou episódio, ele fica marcado como assistido e sai do Continuar Assistindo; numa série, o próximo episódio entra no lugar. Segurar o dedo num
          episódio também marca ou desmarca.
        </p>
        <div className="row-gap wrap">
          <Choice value={prefs.seenPct} options={[[85, '85%'], [91, '91%'], [95, '95%'], [0, 'Só no fim']]} onPick={(v) => set('seenPct', v)} />
        </div>
      </Fold>
    </>
  );
}

const KIND_LABEL = { movie: 'Filmes', series: 'Séries', live: 'TV ao Vivo' };

/** Ocultos: canais e categorias escondidos (segurar o dedo › Ocultar). Toque para mostrar de novo. */
function Hidden({ ctx }) {
  const list = ctx.pdata.hidden;
  return (
    <Fold title="Itens ocultos" sub={list.length ? `${list.length} oculto(s)` : 'Nada oculto'}>
      <p className="muted small">Segure o dedo num título, canal ou categoria e escolha Ocultar. Toque aqui para mostrar de novo.</p>
      {!list.length && <div className="muted">Nada oculto.</div>}
      <div className="hist-list">
        {list.map((h) => (
          <button key={`${h.kind}:${h.type}:${h.id}`} className="hist-row" onClick={() => (ctx.unhide(h), ctx.say(`${h.name} voltou`))}>
            <span className="type-tag">{h.type === 'cat' ? 'Categoria' : h.kind === 'live' ? 'Canal' : h.kind === 'movie' ? 'Filme' : 'Série'}</span>
            <span className="hist-text">
              <span className="hist-name">{h.name}</span>
              <span className="muted small">{h.type === 'hero' ? 'Só nos Destaques do Início' : KIND_LABEL[h.kind]}</span>
            </span>
            <span className="muted small">Mostrar</span>
          </button>
        ))}
      </div>
    </Fold>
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
    const log = isNativeIOS() ? await VlcPlayer.playerLog().catch(() => null) : null;
    if (log && log.lines && log.lines.length) {
      out.push({ k: 'Paradas do vídeo', v: 'mais recentes primeiro', head: true });
      for (const l of log.lines.slice(-40).reverse()) out.push({ k: l.split('|')[0], v: l.split('|').slice(1).join('|') });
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
    <Fold title="Player e áudio" sub={`${isAndroidTouch ? '' : prefs.engine === 'web' ? 'Player web · ' : 'Nativo · '}áudio ${({ por: 'português', eng: 'inglês' })[prefs.audioLang] || 'original'}`}>
      <Row label="Formato dos canais ao vivo" hint={isAndroidTouch ? 'O player tenta este primeiro e, se o canal não abrir, usa o outro.' : 'HLS (.m3u8) toca nativo no aparelho. MPEG-TS (.ts) só pelo player web com MediaSource.'}>
        <Pill on={prefs.liveFormat === 'm3u8'} onClick={() => set('liveFormat', 'm3u8')}>
          HLS .m3u8
        </Pill>
        <Pill on={prefs.liveFormat === 'ts'} onClick={() => set('liveFormat', 'ts')}>
          MPEG-TS .ts
        </Pill>
      </Row>
      {!isAndroidTouch && <Row label="Player" hint="Nativo: filmes e episódios abrem no motor VLC (qualquer formato, como MKV e AVI, com áudio e legendas no botão de balão); canais ao vivo abrem no player da Apple, com PiP.">
        <Pill on={prefs.engine === 'native'} onClick={() => set('engine', 'native')}>
          Nativo
        </Pill>
        <Pill on={prefs.engine === 'web'} onClick={() => set('engine', 'web')}>
          Web
        </Pill>
      </Row>}
      <Row label="Idioma do áudio" hint="O player escolhe sozinho esta faixa quando o vídeo tiver. Português = dublado quando houver. A escolha no balão do player continua valendo.">
        {AUDIO_LANGS.map(([v, l]) => (
          <Pill key={v || 'orig'} on={(prefs.audioLang || '') === v} onClick={() => set('audioLang', v)}>
            {l}
          </Pill>
        ))}
      </Row>
      {!isAndroidTouch && <Diagnose ctx={ctx} />}
      {caps && !isAndroidTouch && (
        <Row label="Este aparelho">
          <span className="muted small">
            {isNativeIOS() ? 'App iOS' : 'Navegador'} · HLS nativo {caps.nativeHls ? 'sim' : 'não'} · MediaSource {caps.mse ? 'sim' : 'não'} ·
            ManagedMediaSource {caps.mms ? 'sim' : 'não'}
          </span>
        </Row>
      )}
    </Fold>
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
    <Fold title="Controle parental" sub={!on ? 'Desligado' : ctx.locked ? 'Ligado · adulto escondido' : 'Desbloqueado até fechar o app'}>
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
    </Fold>
  );
}

const TYPE_LABEL = { movie: 'Filme', series: 'Série', live: 'Canal' };

/** Histórico em páginas de até 20 títulos (Voltar / Próxima). */
const HIST_PAGE = 20;

function History({ ctx }) {
  const { pdata, cat } = ctx;
  const [f, setF] = useState('all');
  const [page, setPage] = useState(0);
  const all = Object.entries(pdata.history)
    .filter(([k]) => !k.startsWith('ep:'))
    .map(([, v]) => v)
    .filter((h) => f === 'all' || h.type === f)
    .sort((a, b) => b.at - a.at);
  const pages = Math.max(1, Math.ceil(all.length / HIST_PAGE));
  const pg = Math.min(page, pages - 1);
  const list = all.slice(pg * HIST_PAGE, pg * HIST_PAGE + HIST_PAGE);
  const go = (n) => (setSel(null), setSwiped(null), setPage(n));
  const open = (h) => {
    if (h.type === 'live') {
      const ch = cat.byKey.get(h.key);
      if (ch) playLive(ctx, ch);
    } else if (!isFinished(h)) resume(ctx, h);
    else ctx.open(cat.byKey.get(h.key) || h);
  };
  const [sel, setSel] = useState(null); // modo seleção: chaves marcadas
  const [swiped, setSwiped] = useState(null); // linha com a lixeira aparecendo
  const removeSel = async () => {
    if (!sel.length) return;
    if (!(await dialog.confirm(`Apagar ${sel.length === 1 ? '1 título' : sel.length + ' títulos'} do histórico?`, { ok: 'Apagar', danger: true }))) return;
    ctx.update((d) => {
      for (const k of sel) if (d.history[k]) ctx.forgetIn(d, k);
      return d;
    });
    haptic('success');
    setSel(null);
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
      <Panel title="O que você assistiu">
        <p className="muted small">Histórico de quem está assistindo agora. Toque para abrir de novo. Deslize para o lado para apagar; segure para selecionar vários.</p>
        <div className="row-gap wrap">
          {[
            ['all', 'Tudo'],
            ['movie', 'Filmes'],
            ['series', 'Séries'],
            ['live', 'Canais'],
          ].map(([k, l]) => (
            <Pill key={k} on={f === k} onClick={() => (setF(k), setPage(0))}>
              {l}
            </Pill>
          ))}
        </div>
        {sel && (
          <div className="hist-bar glass">
            <button onClick={() => setSel(null)}>Cancelar</button>
            <span>{sel.length ? `${sel.length} selecionado${sel.length > 1 ? 's' : ''}` : 'Selecione os títulos'}</span>
            <button onClick={() => setSel(sel.length === list.length ? [] : list.map((h) => h.key))}>
              {sel.length === list.length ? 'Nenhum' : 'Todos'}
            </button>
            <button className="danger" disabled={!sel.length} onClick={removeSel}>
              <Icon name="trash" size={18} /> Apagar
            </button>
          </div>
        )}
        <div className="hist">
          {list.map((h) => (
            <HistRow
              key={h.key}
              h={h}
              onOpen={() => open(h)}
              onDelete={() => {
                haptic('medium');
                setSwiped(null);
                ctx.forget(h.key);
              }}
              selecting={!!sel}
              selected={!!sel && sel.includes(h.key)}
              onToggle={() => (haptic('light'), setSel((cur) => (cur.includes(h.key) ? cur.filter((k) => k !== h.key) : [...cur, h.key])))}
              onLong={() => (setSwiped(null), setSel((cur) => (cur ? cur : [h.key])))}
              swiped={swiped === h.key}
              setSwiped={(v) => setSwiped(v ? h.key : null)}
            />
          ))}
          {!list.length && <div className="muted center">Nada por aqui ainda.</div>}
        </div>
        {pages > 1 && (
          <div className="hist-pages">
            <button className="pill" disabled={pg === 0} onClick={() => go(pg - 1)}>
              <Icon name="chevronLeft" size={16} /> Voltar
            </button>
            <span className="muted small">
              Página {pg + 1} de {pages} · {all.length} títulos
            </span>
            <button className="pill" disabled={pg >= pages - 1} onClick={() => go(pg + 1)}>
              Próxima <Icon name="chevronRight" size={16} />
            </button>
          </div>
        )}
      </Panel>
      <Panel title="Limpar histórico">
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

/**
 * Linha do histórico: deslizar para a esquerda mostra a lixeira; segurar liga a seleção (caixinhas) para
 * apagar vários de uma vez.
 */
function HistRow({ h, onOpen, onDelete, selecting, selected, onToggle, onLong, swiped, setSwiped }) {
  const g = React.useRef(null);
  const [dx, setDx] = useState(null); // deslocamento enquanto arrasta
  const OPEN = -92;
  const base = swiped ? OPEN : 0;
  const x = dx != null ? dx : base;
  const pct = h.dur ? Math.round((h.pos / h.dur) * 100) : 0;
  const sub = [h.epLabel && h.epLabel.replace('E', ' · E'), pct ? `${pct}% assistido` : '', h.type === 'live' && h.num ? `Canal ${h.num}` : '']
    .filter(Boolean)
    .join('  ·  ');
  const down = (e) => {
    g.current = { x: e.clientX, y: e.clientY, drag: false, long: false, moved: false };
    clearTimeout(g.current.t);
    g.current.t = setTimeout(() => {
      if (g.current && !g.current.moved) {
        g.current.long = true;
        haptic('medium');
        onLong();
      }
    }, 550);
  };
  const move = (e) => {
    const s = g.current;
    if (!s) return;
    const mx = e.clientX - s.x;
    const my = e.clientY - s.y;
    if (Math.abs(mx) > 6 || Math.abs(my) > 6) {
      s.moved = true;
      clearTimeout(s.t);
    }
    if (selecting) return;
    if (!s.drag && Math.abs(mx) > 10 && Math.abs(mx) > Math.abs(my) * 1.3) {
      s.drag = true;
      try {
        e.currentTarget.setPointerCapture(e.pointerId);
      } catch {}
    }
    if (s.drag) setDx(Math.max(OPEN - 40, Math.min(0, base + mx)));
  };
  const up = () => {
    const s = g.current;
    if (!s) return;
    clearTimeout(s.t);
    if (s.drag) {
      const open = (dx != null ? dx : base) < OPEN / 2;
      if (open !== swiped) haptic('light');
      setSwiped(open);
      s.dragged = true;
    }
    setDx(null);
  };
  const click = () => {
    const s = g.current;
    if (s && (s.long || s.dragged)) {
      s.long = false;
      s.dragged = false;
      return;
    }
    if (selecting) return onToggle();
    if (swiped) return setSwiped(false);
    onOpen();
  };
  return (
    <div className={'hist-swipe' + (selecting ? ' selecting' : '')}>
      {!selecting && (
        <button
          className="hist-del"
          style={{ width: Math.max(0, -x - 8), opacity: x < -14 ? 1 : 0, transition: dx != null ? 'none' : undefined }}
          onClick={onDelete} aria-label={`Apagar ${h.name} do histórico`}>
          <Icon name="trash" size={22} />
        </button>
      )}
      <button
        className={'hist-row' + (selected ? ' sel' : '')}
        style={{ width: x ? `calc(100% + ${x}px)` : undefined, transition: dx != null ? 'none' : undefined }}
        onClick={click}
        onPointerDown={down}
        onPointerMove={move}
        onPointerUp={up}
        onPointerCancel={up}
        onContextMenu={(e) => e.preventDefault()}
      >
        {selecting && (
          <span className={'hist-check' + (selected ? ' on' : '')} aria-hidden="true">
            {selected && <Icon name="check" size={16} />}
          </span>
        )}
        <span className="type-tag">{TYPE_LABEL[h.type] || ''}</span>
        <span className="hist-text">
          <span className="hist-name">{h.name}</span>
          {sub && <span className="muted small">{sub}</span>}
        </span>
        <span className="muted small">{fmtAgo(h.at)}</span>
      </button>
    </div>
  );
}

const peerIcon = (name) => (/iPhone/.test(name) ? 'phone' : 'tablet');
const the = (tv) => (isPeer(tv) ? `o ${tv.name}` : `a ${tv.name}`);
const on = (tv) => (isPeer(tv) ? `no ${tv.name}` : `na ${tv.name}`);

/** Sincronizar com a TV e com outro iPhone/iPad pela rede de casa: parear com código, sozinho e "Sincronizar agora". */
function LanSyncPanel({ ctx }) {
  const st = useLanSync();
  const [found, setFound] = useState(null);
  const [busy, setBusy] = useState(false);
  const [pairMsg, setPairMsg] = useState('');
  const [finder, setFinder] = useState(false); // janela "Parear aparelho" (como a de Transmitir)
  const tvs = Object.entries(st.tvs);
  const last = lastSync(st.tvs);
  // Com esta tela aberta, o outro iPhone/iPad consegue achar este aparelho.
  useEffect(() => showForPairing(), []);
  const lastTv = tvs.map(([, t]) => t).sort((a, b) => (b.last || 0) - (a.last || 0))[0];
  // "há 5 min" continua certo com a tela aberta.
  const [, tick] = useState(0);
  useEffect(() => {
    const t = setInterval(() => tick((n) => n + 1), 30000);
    return () => clearInterval(t);
  }, []);
  // Deu certo: a linha da última vez já diz tudo. Não deu: o motivo aparece junto da última vez.
  const syncHint = [
    st.ok ? '' : st.msg,
    last ? `Sincronizado com ${isPeer(lastTv) ? the(lastTv) : 'a TV'} pela última vez ${fmtSince(last)} · ${fmtStamp(last)}` : tvs.length ? 'Ainda não sincronizou.' : st.msg ? '' : 'Pareie um aparelho primeiro.',
  ].filter(Boolean);
  const search = async () => {
    setFinder(true);
    setPairMsg('');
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
    setFinder(false);
    setPairMsg(`Pedindo o código ${isPeer(tv) ? 'ao' : 'à'} ${tv.name}…`);
    try {
      await pairStart(tv);
    } catch (e) {
      setPairMsg('Não deu para pedir o código: ' + (e.message || e));
      return;
    }
    setPairMsg('');
    for (let i = 0; i < 5; i++) {
      const pin = await dialog.prompt(`Digite o código que apareceu ${on(tv)}`, { numeric: true, maxLength: 6, placeholder: '000000' });
      if (pin == null) return;
      setPairMsg('Conferindo o código…');
      try {
        await pairFinish(tv, pin, ctx.account, ctx.people);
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
    ctx.ask(`${p.name} ${on(tv)}`, [
      ...(tv.people || []).map((u) => ({
        label: u.name,
        icon: cur === u.id ? 'check' : null,
        onClick: () => setPersonMap(tvId, p.id, u.id),
      })),
      { label: 'Não sincronizar', icon: cur == null ? 'check' : null, onClick: () => setPersonMap(tvId, p.id, '') },
      { label: 'Automático (pelo nome)', onClick: () => setPersonMap(tvId, p.id, undefined) },
    ]);
  };
  // Um botão de opções por aparelho: parear as pessoas, sincronizar agora e esquecer.
  const tvMenu = (id, tv) =>
    ctx.ask(tv.name, [
      {
        label: 'Parear usuários',
        icon: 'people',
        onClick: () =>
          ctx.ask(`Pessoas ${on(tv)}`, ctx.people.map((p) => {
            const u = tvUserFor(tv, p);
            const name = u ? ((tv.people || []).find((x) => x.id === u) || {}).name || u : null;
            return { label: `${p.name} → ${name || 'não sincroniza'}`, onClick: () => mapMenu(id, tv, p) };
          })),
      },
      {
        label: 'Sincronizar lista',
        icon: 'sync',
        onClick: async () => {
          const r = await ctx.lanSync(true);
          const m = lanState().msg;
          ctx.say(m || (r && r.synced && r.synced.length ? 'Sincronizado com ' + r.synced.join(' e ') : 'Sincronizado'));
        },
      },
      {
        label: isPeer(tv) ? 'Esquecer aparelho' : 'Esquecer TV',
        icon: 'trash',
        danger: true,
        onClick: async () =>
          (await dialog.confirm(`Esquecer ${tv.name}?`, { sub: 'Para sincronizar de novo será preciso parear com um código.', ok: 'Esquecer', danger: true })) && forgetTv(id),
      },
    ]);
  return (
    <>
      <Panel title="Aparelhos juntos">
        <p className="muted small">
          Minha Lista, Já assistidos, onde parou em cada título, joinhas e canais favoritos de cada pessoa ficam iguais no iPhone, no iPad e na TV.
          Acontece sozinho quando os aparelhos estão com o Holos TV aberto na mesma rede Wi-Fi, só entre aparelhos pareados e com a mesma conta.
        </p>
        <Row label="Sincronizar agora" hint={syncHint.map((t) => <div key={t}>{t}</div>)}>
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
          <Toggle on={st.auto} onChange={setAuto} label="Sincronizar sozinho" />
        </Row>
      </Panel>
      <Panel title="Aparelhos pareados">
        {tvs.map(([id, tv]) => {
          const linked = ctx.people.filter((p) => tvUserFor(tv, p)).length;
          return (
            <div key={id} className="tv-row">
              <span className="tv-row-ic">
                <Icon name={isPeer(tv) ? peerIcon(tv.name) : 'tv'} size={20} />
              </span>
              <span className="tv-row-t">
                <b>{tv.name}</b>
                <span className={tv.err ? 'bad' : ''}>
                  {/* Com um aparelho só, a hora já está em "Sincronizar agora". */}
                  {tv.err ? `${tv.err} · ` : tvs.length < 2 ? '' : tv.last ? `Sincronizou ${fmtSince(tv.last)} · ` : 'Ainda não sincronizou · '}
                  {linked} de {ctx.people.length} pessoas
                </span>
              </span>
              <button className="tv-row-more" onClick={() => (haptic('light'), tvMenu(id, tv))} aria-label={`Opções de ${tv.name}`}>
                <Icon name="more" size={20} />
              </button>
            </div>
          );
        })}
        {!tvs.length && <p className="muted small">Nenhum aparelho pareado ainda.</p>}
        <div className="row-gap wrap" style={{ marginTop: 10 }}>
          <Pill onClick={search}>
            <Icon name="plus" size={16} /> Localizar aparelho
          </Pill>
        </div>
        {pairMsg && <p className="small">{pairMsg}</p>}
      </Panel>
      {finder && (
        <Overlay>
          <Leaving className="cast-hub-bg" onClick={() => setFinder(false)}>
            <div className="cast-hub glass-strong" onClick={(e) => e.stopPropagation()}>
              <div className="cast-hub-head">
                <span className="cast-hub-ic">
                  <Icon name="sync" size={22} />
                </span>
                <b>Parear aparelho</b>
              </div>
              <div className="cast-hub-list">
                {(found || []).map((tv) => (
                  <button key={tv.tvId} className="cast-row hub" onClick={() => pair(tv)}>
                    {isPeer(tv) ? (
                      <span className="cast-ic"><Icon name={peerIcon(tv.name)} size={22} /></span>
                    ) : (
                      <span className="cast-ic holos"><img src="holos-icon.png" alt="" /></span>
                    )}
                    <span className="cast-t">
                      <b>{tv.name}</b>
                      <span>{tv.paired ? 'Já pareado · parear de novo' : `Toque e digite o código que aparecer ${isPeer(tv) ? 'nele' : 'na TV'}`}</span>
                    </span>
                  </button>
                ))}
                {(busy || !found || !found.length) && (
                  <div className="cast-empty small">
                    {busy ? (
                      <>
                        <Spinner /> <span>Procurando aparelhos com o Holos TV aberto…</span>
                      </>
                    ) : (
                      <span>Nenhum aparelho encontrado. Na TV, abra o Holos TV fora do vídeo. No outro iPhone ou iPad, abra Ajustes › Sincronização. Todos no mesmo Wi-Fi.</span>
                    )}
                  </div>
                )}
              </div>
              {!busy && (
                <button className="opt strong cast-local" onClick={search}>
                  Procurar de novo
                </button>
              )}
            </div>
          </Leaving>
        </Overlay>
      )}
    </>
  );
}

/** Legendas online: chave da API do OpenSubtitles (grátis), login opcional, Testar e "Buscar sozinha". */
function Subtitles({ ctx }) {
  const { prefs, setPrefs } = ctx;
  const [busy, setBusy] = useState(false);
  const [res, setRes] = useState('');
  const set = (p) => setPrefs({ ...prefs, ...p });
  const ask = async (k, title, sub, opts = {}) => {
    const v = await dialog.prompt(title, { sub, value: opts.secure ? '' : prefs[k] || '', maxLength: 80, ...opts });
    if (v === null) return;
    set({ [k]: k === 'osPass' ? v : v.trim() });
    setRes('');
  };
  const test = async () => {
    if (!prefs.osKey) return setRes('Falta a chave da API.');
    setBusy(true);
    setRes('');
    try {
      const r = await VlcPlayer.subsTest({ key: prefs.osKey, user: prefs.osUser || '', pass: prefs.osPass || '' });
      setRes(r && r.ok ? '✓ Funcionando' : (r && r.error) || 'Não funcionou');
    } catch (e) {
      setRes((e && e.message) || 'Não deu para testar aqui');
    }
    setBusy(false);
  };
  return (
    <Fold title="Legendas" sub={`${(SUB_SIZES.find((x) => x[0] === (prefs.subSize || 'm')) || SUB_SIZES[1])[1]} · ${(SUB_COLORS.find((x) => x[0] === (prefs.subColor || 'white')) || SUB_COLORS[0])[1].toLowerCase()}${isAndroidTouch ? '' : prefs.osKey ? ' · online ligada' : ' · online desligada'}`}>
      <Row label="Tamanho da legenda" hint={isAndroidTouch ? 'Vale para filmes e episódios.' : 'Vale para filmes e episódios no player VLC.'}>
        {SUB_SIZES.map(([v, l]) => (
          <Pill key={v} on={(prefs.subSize || 'm') === v} onClick={() => setPrefs({ ...prefs, subSize: v })}>
            {l}
          </Pill>
        ))}
      </Row>
      <Row label="Cor da legenda">
        {SUB_COLORS.map(([v, l, c]) => (
          <Pill key={v} on={(prefs.subColor || 'white') === v} onClick={() => setPrefs({ ...prefs, subColor: v })}>
            <span className="sub-dot" style={{ background: '#' + c.toString(16).padStart(6, '0') }} /> {l}
          </Pill>
        ))}
      </Row>
      {!isAndroidTouch && <>
      <div className="set-sub">Legendas online</div>
      <p className="muted small">
        No player, toque no balão › Legendas › "Buscar legenda online…". Procura no OpenSubtitles, primeiro em português do Brasil, depois em
        inglês. A legenda escolhida e a sincronia (±0,5 s) ficam guardadas para cada título.
      </p>
      <Row label="Chave da API do OpenSubtitles" hint={prefs.osKey ? 'Salva neste aparelho.' : 'Grátis: crie uma conta em opensubtitles.com › API consumers › New consumer e copie a "API key".'}>
        <Pill onClick={() => ask('osKey', 'Chave da API', 'Cole a "API key" do OpenSubtitles.', { placeholder: 'API key', raw: true })}>{prefs.osKey ? 'Trocar chave' : 'Adicionar chave'}</Pill>
      </Row>
      <Row label="Login (opcional)" hint={prefs.osUser ? `Conta: ${prefs.osUser}. Mais downloads por dia.` : 'Sem login dá para baixar algumas legendas por dia; com login, mais.'}>
        <Pill onClick={() => ask('osUser', 'Usuário do OpenSubtitles', 'Deixe vazio para sair.', { placeholder: 'Usuário', raw: true })}>{prefs.osUser ? 'Trocar usuário' : 'Usuário'}</Pill>
        <Pill onClick={() => ask('osPass', 'Senha do OpenSubtitles', 'Fica só neste aparelho.', { placeholder: 'Senha', secure: true })}>{prefs.osPass ? 'Trocar senha' : 'Senha'}</Pill>
      </Row>
      <Row label="Testar" hint={res || 'Confere a chave e o login.'}>
        <Pill onClick={() => !busy && test()}>{busy ? 'Testando…' : 'Testar'}</Pill>
      </Row>
      <Row label="Buscar sozinha" hint="Sem áudio nem legenda em português no vídeo, baixa e liga a legenda em português do Brasil ao começar.">
        <Toggle on={!!prefs.osAuto} onChange={(v) => set({ osAuto: v })} label="Buscar legenda sozinha" />
      </Row>
      </>}
    </Fold>
  );
}

const CARDS = [
  ['people', 'Pessoas', (ctx) => (ctx.people.length < 2 ? ctx.person.name : `${ctx.person.name} e mais ${ctx.people.length - 1 === 1 ? '1 pessoa' : `${ctx.people.length - 1} pessoas`}`)],
  ['account', 'Servidor', () => 'Conta, atualizar, capas e trocar de servidor'],
  ['display', 'Exibição', (ctx) => [`Próximo episódio ${ctx.prefs.autoNext ? `${ctx.prefs.upNextSec || 10} s antes` : 'desligado'}`, ctx.prefs.osKey ? 'legendas online' : 'canais ao vivo e legendas'].join(' · ')],
  ['history', 'Histórico', () => 'O que foi assistido'],
  ['filter', 'Filtrar conteúdo', (ctx) => [ctx.prefs.pin ? 'PIN para adultos' : 'Conteúdo adulto', ctx.pdata.hidden.length ? `${ctx.pdata.hidden.length} oculto(s)` : 'itens ocultos'].join(' · ')],
  // Ainda não existe no app Android (a sincronização é feita pelo plugin do iOS).
  ...(isAndroidTouch ? [] : [['sync', 'Sincronização', () => syncSub()]]),
];

function syncSub() {
  try {
    const v = JSON.parse(localStorage.getItem('holos.sync') || '{}');
    const n = Object.keys(v.tvs || {}).length;
    const last = lastSync(v.tvs);
    const how = last ? ` · última vez ${fmtSince(last)}` : v.auto === false ? ' · só no botão' : ' · automático';
    return n ? (n === 1 ? '1 aparelho pareado' : `${n} aparelhos pareados`) + how : 'Minha Lista e histórico iguais nos aparelhos';
  } catch {
    return 'Minha Lista e histórico iguais nos aparelhos';
  }
}

/** Ajustes em galeria de cards, como no Android; cada card abre o assunto. */
export default function Settings({ ctx }) {
  const [open, setOpen] = useState('');
  const was = React.useRef(false); // voltou de uma área: o mosaico entra pela esquerda
  if (!ctx.person) return null;
  const go = (id) => {
    haptic('light');
    was.current = true;
    setOpen(id);
    const m = document.querySelector('.main');
    if (m) m.scrollTo({ top: 0 });
  };
  if (open) {
    return (
      <div key={open} className="page settings list-page">
        <div className="lp-head">
          <button className="lp-back" onClick={() => go('')} aria-label="Voltar para Ajustes">
            <Icon name="chevronLeft" size={30} />
            <span>{CARDS.find(([id]) => id === open)[1]}</span>
          </button>
        </div>
        {open === 'people' && <People ctx={ctx} />}
        {open === 'account' && <Account ctx={ctx} />}
        {open === 'display' && (
          <Panel title="Como os vídeos tocam">
            <Playback ctx={ctx} />
            <Subtitles ctx={ctx} />
            <Timer ctx={ctx} />
          </Panel>
        )}
        {open === 'history' && <History ctx={ctx} />}
        {open === 'filter' && (
          <Panel title="O que aparece no app">
            <Parental ctx={ctx} />
            <Hidden ctx={ctx} />
          </Panel>
        )}
        {open === 'sync' && <LanSyncPanel ctx={ctx} />}
      </div>
    );
  }
  return (
    <div key="home" className={'page settings' + (was.current ? ' page-back' : '')}>
      <h1 className="large-title">Ajustes</h1>
      <div className="set-gallery">
        {CARDS.map(([id, title, sub]) => (
          <button key={id} className="set-card glass" onClick={() => go(id)}>
            <div className="set-card-title">{title}</div>
            <div className="muted">{sub(ctx)}</div>
          </button>
        ))}
      </div>
      <Brand />
    </div>
  );
}
