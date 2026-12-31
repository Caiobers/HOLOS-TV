import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { DialogHost, Icon, NavBar, Options, PersonSwitcher, Spinner, dialog, haptic } from './components/ui.jsx';
import { deviceName, isTouch } from './lib/device.js';
import { Leaving } from './lib/leave.jsx';
import WebPlayer from './components/WebPlayer.jsx';
import ArtPicker from './components/ArtPicker.jsx';
import { CastControl, CastPicker } from './components/Cast.jsx';
import { castNow, castTo, initCast, openCastHub, openCastPicker, setCastFinder, setCompatOffer, useCast } from './lib/cast.js';
import { epName, nextEpisodeOf, playEpisode, seasonsOf } from './lib/actions.js';
import { peekInfo } from './lib/infocache.js';
import { dismissNext, keepDur } from './lib/continue.js';
import { useContinue } from './lib/useContinue.js';
import { artOf, followVersion, keysOf, oneCont, ratingOf } from './lib/versions.js';
import { indexCatalog, loadCatalog, cachedCatalog } from './lib/catalog.js';
import { NativePlayer, VlcPlayer, isNativeIOS, isNativeAndroid, unsupportedOnIOS } from './lib/player.js';
import * as S from './lib/store.js';
import { personStore } from './lib/who.js';
import { catMaxAge } from './lib/store.js';
import { idbClear } from './lib/idb.js';
import { isAdultCat, isAdultTitle, makeApi } from './lib/xtream.js';
import { checkNewEpisodes, followedSeries, newEpisodesFor } from './lib/newEps.js';
import { useListTimes, whilePlaying } from './lib/epTimes.js';
import { findArt } from './lib/art.js';
import { saveSubChoice, subsOpts, lookOpts } from './lib/subs.js';
import { cancelPin, markDel, serveSync, syncNow, lanState } from './lib/lansync.js';
import { autoDlMode, nextToDownload } from './lib/autodl.js';
import { autoDl, castable, downloadKey, extLabel, getDownload, initDownloads, localUrl, queueDownload, removeDownload, setAutoDl } from './lib/downloads.js';
import Catalog from './screens/Catalog.jsx';
import Home from './screens/Home.jsx';
import Live from './screens/Live.jsx';
import Login from './screens/Login.jsx';
import MovieDetail from './screens/MovieDetail.jsx';
import MyList from './screens/MyList.jsx';
import SeriesDetail from './screens/SeriesDetail.jsx';
import Search from './screens/Search.jsx';
import Settings from './screens/Settings.jsx';
import Who from './screens/Who.jsx';

const clock = (sec) => {
  const t = Math.floor(sec);
  const h = Math.floor(t / 3600);
  const m = String(Math.floor((t % 3600) / 60)).padStart(h ? 2 : 1, '0');
  const ss = String(t % 60).padStart(2, '0');
  return h ? `${h}:${m}:${ss}` : `${m}:${ss}`;
};

/** Chave do download de um título que está tocando (filme ou episódio). */
const dlKeyOf = (meta) =>
  !meta ? null : meta.type === 'movie' ? downloadKey('movie', meta.id) : meta.type === 'series' && meta.epId ? downloadKey('ep', meta.epId) : null;

export default function App() {
  const [account, setAccountState] = useState(S.getAccount);
  const [people, setPeopleState] = useState(S.getPeople);
  const [prefs, setPrefsState] = useState(S.getPrefs);
  // Pessoa e dados dela andam juntos (lib/who.js): trocar de pessoa nunca mistura uma com a outra.
  const [who, setWho] = useState({ id: '', data: null });
  const [persons] = useState(() => personStore(S, setWho));
  const personId = who.id;
  const pdata = who.data;
  const pdataRef = useRef(pdata);
  pdataRef.current = pdata;
  const castSt = useCast();
  const [rawCat, setRawCat] = useState(null);
  const rawCatRef = useRef(null);
  rawCatRef.current = rawCat;
  const [loading, setLoading] = useState('');
  const [loadErr, setLoadErr] = useState('');
  const [tab, setTab] = useState('Início');
  const [listPage, setListPage] = useState(null);
  // Cada aba abre no topo (antes herdava a rolagem da aba anterior).
  useEffect(() => {
    const m = document.querySelector('.main');
    if (m) m.scrollTop = 0;
  }, [tab]);
  const [detail, setDetail] = useState(null); // {type:'movie'|'series', item}
  const [player, setPlayer] = useState(null);
  const [toast, setToast] = useState('');
  const toastT = useRef(0);

  const api = useMemo(() => (account ? makeApi(account) : null), [account]);
  const person = people.find((p) => p.id === personId) || null;
  // Controle parental: com PIN criado, categorias adultas somem até desbloquear (vale até fechar o app).
  const [unlocked, setUnlocked] = useState(false);
  const locked = !!prefs.pin && !unlocked;
  const hidden = pdata ? pdata.hidden : null;
  const cat = useMemo(() => (rawCat ? indexCatalog(rawCat, locked, isAdultCat, hidden || [], isAdultTitle, prefs.audioLang) : null), [rawCat, locked, hidden, prefs.audioLang]);
  const catRef = useRef(null);
  catRef.current = cat;
  const [options, setOptions] = useState(null);
  const [switcher, setSwitcher] = useState(false);
  const [setKey, setSetKey] = useState(0); // abrir Ajustes sempre volta ao mosaico de Ajustes
  const [artFor, setArtFor] = useState(null); // "Trocar capa"
  const [catTarget, setCatTarget] = useState({ movie: null, series: null }); // "Ver todos" do Início
  // Holos TV Pro: o Voltar do controle, sem camada aberta, volta ao Início; já no Início, sai do app.
  useEffect(() => {
    window.__holosHome = () => {
      if (detail) return setDetail(null), true;
      if (tab === 'Minha Lista' && listPage) return setListPage(null), true;
      if (tab !== 'Início') return setTab('Início'), true;
      return false;
    };
  }, [tab, detail, listPage]);

  useEffect(() => {
    if (api) initDownloads(api);
  }, [api]);
  useEffect(() => {
    // O ponto é de quem mandou para a TV, mesmo que outra pessoa esteja na tela agora.
    initCast(
      (meta, r, id) => saveRef.current && saveRef.current(meta, r, id),
      () => S.getPeople().find((p) => p.id === persons.now().id) || null,
    );
  }, []);

  // Título que a TV está passando → item do catálogo (com a capa escolhida pela pessoa).
  useEffect(() => {
    setCastFinder((st) => {
      const c = catRef.current;
      const d = pdataRef.current;
      if (!c || !st || !st.id) return null;
      const h = st.kind === 'episode' && d && d.history['ep:' + st.id];
      const it =
        st.kind === 'episode'
          ? (h && h.series && c.byKey.get('series:' + h.series)) || [...c.byKey.values()].find((x) => x.type === 'series' && x.name === st.title)
          : c.byKey.get((st.kind === 'live' ? 'live:' : 'movie:') + st.id);
      if (!it) return null;
      const a = d && d.art && st.kind !== 'live' ? artOf(d, it) : null;
      return { id: it.id, img: it.img || it.logo || '', poster: (a && a.manual && a.img) || '', wide: (a && a.manual && a.wide) || it.backdrop || '' };
    });
  }, []);

  // Vídeo que não vai por transmissão (MKV/AVI): oferece baixar em MP4 (convertido no iPad) ou ver aqui.
  // Resolve 'download' ou 'local'.
  const compatOffer = useCallback(async (meta, source) => {
    const k = dlKeyOf(meta);
    const d = k && getDownload(k);
    const have = d && d.status === 'done';
    const busy = d && (d.status === 'converting' || (d.compat && (d.status === 'downloading' || d.status === 'queued')));
    if (busy) {
      await dialog.confirm('Ainda preparando para transmitir', {
        sub: 'Este título está sendo baixado em formato compatível. Quando terminar (Minha Lista › Baixados), é só transmitir de novo.',
        ok: `Continuar no ${deviceName}`,
      });
      return 'local';
    }
    const ok = meta && k
      ? await dialog.confirm('Vídeo incompatível com transmissão', {
          sub: `Este título está em ${extLabel(source) || 'um formato'} que a TV não recebe por AirPlay nem Google Cast. ${
            have ? 'Converta o arquivo baixado' : 'Baixe o título'
          } em formato compatível com transmissão (MP4) para conseguir transmitir. A conversão acontece no ${deviceName}, com o app aberto.`,
          ok: have ? 'Converter título' : 'Baixar título',
          cancel: `Continuar no ${deviceName}`,
        })
      : (await dialog.confirm('Vídeo incompatível com transmissão', { sub: `Ele está em ${extLabel(source)}.`, ok: `Continuar no ${deviceName}` }), false);
    if (!ok) return 'local';
    const ext = (source.split('?')[0].split('.').pop() || 'mkv').toLowerCase();
    const entry =
      meta.type === 'movie'
        ? { kind: 'movie', id: meta.id, ext, name: meta.name, img: meta.img }
        : {
            kind: 'ep', id: meta.epId, ext, name: `${meta.name} · ${meta.epLabel || ''}`, img: meta.wide || meta.img,
            seriesId: meta.id, seriesName: meta.name, seriesImg: meta.img, season: meta.season, episode: meta.episode, epTitle: meta.epTitle || '',
          };
    queueDownload(api, { ...entry, compat: true });
    sayRef.current && sayRef.current(have ? 'Convertendo para transmissão… acompanhe em Minha Lista › Baixados' : 'Baixando em formato compatível… acompanhe em Minha Lista › Baixados');
    return 'download';
  }, [api]);
  const sayRef = useRef(null);
  useEffect(() => {
    setCompatOffer(async (req) => {
      if ((await compatOffer(req.meta, req.sources[0])) === 'local' && req.local) req.local();
    });
  }, [compatOffer]);

  const say = useCallback((msg) => {
    setToast(msg);
    clearTimeout(toastT.current);
    toastT.current = setTimeout(() => setToast(''), 2600);
  }, []);
  sayRef.current = say;

  const setPrefs = (p) => {
    S.setPrefs(p);
    setPrefsState(p);
  };
  const setPeople = (p) => {
    S.setPeople(p);
    setPeopleState(p);
  };
  const setAccount = (a) => {
    S.setAccount(a);
    setAccountState(a);
    setRawCat(null);
  };

  const refresh = useCallback(
    async (force = false) => {
      if (!api) return;
      setLoadErr('');
      // Abre na hora com a lista guardada (mesmo velha) e atualiza por trás, sem a tela de "Baixando…".
      let shown = false;
      if (!force) {
        const old = await cachedCatalog(account);
        if (old) {
          if (!rawCatRef.current) setRawCat(old);
          shown = true;
          if (Date.now() - old.at < catMaxAge(prefsRef.current)) return;
        }
      }
      setLoading('Conectando');
      try {
        const c = await loadCatalog(api, account, { force: force || shown, maxAge: catMaxAge(prefsRef.current), onStep: (s) => setLoading('Baixando ' + s) });
        setRawCat(c);
      } catch (e) {
        if (shown) say('Não deu para atualizar a lista agora; usando a guardada.');
        else setLoadErr(e.message || String(e));
      } finally {
        setLoading('');
      }
    },
    [api, account],
  );

  useEffect(() => {
    if (api && !rawCat) refresh(false);
  }, [api, rawCat, refresh]);

  // "Atualizar a cada" (Ajustes › Servidor): com o app aberto ou ao voltar para ele, baixa de novo quando passou do prazo.
  useEffect(() => {
    if (!api) return;
    const check = () => {
      const c = rawCatRef.current;
      if (document.visibilityState === 'visible' && c && c.at && Date.now() - c.at > catMaxAge(prefsRef.current)) refresh(false);
    };
    const t = setInterval(check, 30 * 60 * 1000);
    document.addEventListener('visibilitychange', check);
    return () => {
      clearInterval(t);
      document.removeEventListener('visibilitychange', check);
    };
  }, [api, refresh]);

  const choosePerson = (id) => {
    persons.pick(id);
    setUpNext(null);
    setPrefs({ ...prefs, lastPerson: id });
    setTab('Início');
  };

  /** Altera os dados da pessoa (Minha Lista, histórico, joinhas, favoritos) e salva: a desta tela, ou a de id. */
  const update = useCallback(
    (fn, id = personId) => {
      persons.write(id, fn);
      lanSoon.current && lanSoon.current();
    },
    [personId],
  );

  // ---------- sincronizar com a TV e com outro iPhone/iPad pela rede de casa (lib/lansync.js) ----------
  // Sozinho: ao abrir e ao voltar para o app, a cada 5 min aberto e ~20 s depois de mudar a lista ou o histórico.
  const lanSoon = useRef(null);
  const lanHost = useRef(null);
  lanHost.current = account
    ? {
        account,
        people,
        setPhoto: (id, photo, photoAt) =>
          setPeopleState((cur) => {
            const next = cur.map((p) => (p.id === id && !(p.photoAt > photoAt) ? { ...p, photo, photoAt } : p));
            S.setPeople(next);
            return next;
          }),
        read: persons.read,
        // Pessoa excluída no meio da sincronização não volta.
        write: (id, fn) => S.getPeople().some((p) => p.id === id) && persons.write(id, fn),
      }
    : null;
  const lanSync = useCallback((manual = false) => syncNow(lanHost.current, { manual }), []);
  useEffect(() => {
    if (!account || !isNativeIOS()) return;
    let soon = 0;
    const auto = () => lanState().auto && !document.hidden && syncNow(lanHost.current);
    lanSoon.current = () => {
      clearTimeout(soon);
      soon = setTimeout(auto, 20000);
    };
    const first = setTimeout(auto, 4000);
    const every = setInterval(auto, 5 * 60000);
    const vis = () => !document.hidden && setTimeout(auto, 1500);
    document.addEventListener('visibilitychange', vis);
    return () => {
      clearTimeout(first);
      clearTimeout(soon);
      clearInterval(every);
      document.removeEventListener('visibilitychange', vis);
      lanSoon.current = null;
    };
  }, [account]);

  // Atende o outro iPhone/iPad: mostra o código para parear em qualquer tela e responde às sincronizações.
  useEffect(() => {
    if (!account) return;
    let shown = null;
    return serveSync(() => lanHost.current, {
      onPin: (pin, who) => {
        if (shown) shown.close();
        shown = null;
        if (!pin) return;
        const d = (shown = dialog.code(pin, `Parear com o ${who}`, { sub: `Digite este código no ${who}. Vale por 3 minutos.` }));
        haptic('light');
        d.closed.then((byUser) => {
          if (shown === d) shown = null;
          if (byUser) cancelPin();
        });
      },
      onPaired: (who) => {
        haptic('success');
        say(`Pareado com o ${who}`);
      },
    });
  }, [account]);

  // Capas da Minha Lista: busca sozinha as que faltam (sem pôster do provedor, ou nunca buscadas);
  // tenta de novo a cada 3 dias as que não acharam nada. Uma de cada vez, em segundo plano.
  const artRun = useRef('');
  useEffect(() => {
    if (!api || !cat || !pdata || !personId) return;
    const runId = personId + ':' + cat.at;
    if (artRun.current === runId) return;
    artRun.current = runId;
    const now = Date.now();
    const todo = pdata.myList
      .filter((k) => k.startsWith('movie:') || k.startsWith('series:'))
      .filter((k) => {
        const it = cat.byKey.get(k);
        const a = pdata.art[k];
        if (!it) return false;
        if (a && a.img) return false;
        if (a && now - (a.at || 0) < 3 * 864e5) return false;
        return true;
      })
      .slice(0, 40);
    if (!todo.length) return;
    let alive = true;
    (async () => {
      for (const k of todo) {
        if (!alive) return;
        const it = cat.byKey.get(k);
        const a = await findArt(api, k, it.name, prefsRef.current.tmdbKey || '', { order: prefsRef.current.artOrder, always: prefsRef.current.artAlways !== false });
        if (!alive) return;
        update((d) => {
          if (d.art[k] && d.art[k].manual) return d; // chegou uma escolhida à mão (sincronização) no meio da busca
          d.art = { ...d.art, [k]: { img: a.img || '', wide: a.wide || '', at: Date.now() } };
          return d;
        });
      }
    })();
    return () => {
      alive = false;
      artRun.current = '';
    };
  }, [api, cat, personId, pdata && pdata.myList.length]);

  // Novos episódios: depois de cada atualização da lista (e ao passar a acompanhar uma série), consulta as
  // séries da Minha Lista e do Continuar Assistindo, uma de cada vez, em segundo plano.
  const [epsTick, setEpsTick] = useState(0);
  const followed = pdata ? followedSeries(pdata).sort().join(',') : '';
  const catAt = rawCat ? rawCat.at : 0;
  useEffect(() => {
    if (!api || !rawCat || !pdataRef.current || !personId) return;
    let alive = true;
    const ids = new Set(rawCat.series.map((x) => x.id));
    checkNewEpisodes({
      api,
      account,
      catAt,
      people: people.map((p) => ({ id: p.id, data: p.id === personId ? pdataRef.current : S.getPersonData(p.id) })),
      exists: (id) => ids.has(id),
      alive: () => alive,
      onChange: () => alive && setEpsTick((n) => n + 1),
    });
    return () => {
      alive = false;
    };
  }, [api, catAt, personId, followed, people.length]);
  const newEps = useMemo(() => (pdata && account ? newEpisodesFor(account, personId, pdata) : {}), [account, personId, pdata, epsTick]);

  const { cont: contAll, doneSeries } = useContinue({ api, pdata, cat, tick: epsTick });
  const cont = useMemo(() => (cat && pdata ? oneCont(contAll, pdata, cat.byKey) : contAll), [contAll, cat]);

  // Tempos dos episódios das séries da Minha Lista, lidos aos poucos (ocultas ou travadas ficam de fora).
  const listSeries = pdata && cat ? pdata.myList.filter((k) => k.startsWith('series:') && cat.byKey.has(k)).map((k) => k.slice(7)).join(',') : '';
  useListTimes({ api, account, ids: listSeries, tick: epsTick });

  const inList = (it) => !!pdata && keysOf(it).some((k) => pdata.myList.includes(k));
  const toggleList = (it) => {
    const k = S.itemKey(it);
    const had = inList(it);
    update((d) => {
      d.myList = had ? d.myList.filter((x) => !keysOf(it).includes(x)) : [k, ...d.myList];
      d.listAt = { ...(d.listAt || {}) };
      if (had) for (const x of keysOf(it)) delete d.listAt[x], markDel(d, 'list', x);
      else d.listAt[k] = Date.now();
      return d;
    });
    haptic(had ? 'light' : 'success');
    say(had ? 'Removido da Minha Lista' : 'Adicionado à Minha Lista');
  };
  const rate = (it, v) =>
    update((d) => {
      const k = S.itemKey(it);
      d.rateAt = { ...(d.rateAt || {}) };
      const off = ratingOf(d, it) === v;
      // Vale para o título: a avaliação dada em outra versão sai.
      for (const x of keysOf(it)) if (d.ratings[x]) delete d.ratings[x], delete d.rateAt[x], markDel(d, 'rate', x);
      if (!off) (d.ratings[k] = v), (d.rateAt[k] = Date.now());
      return d;
    });
  const toggleFav = (ch) => {
    const had = pdata.favs.includes(ch.id);
    update((d) => {
      d.favs = had ? d.favs.filter((x) => x !== ch.id) : [ch.id, ...d.favs];
      d.favAt = { ...(d.favAt || {}) };
      if (had) delete d.favAt[ch.id], markDel(d, 'favs', 'live:' + ch.id);
      else d.favAt[ch.id] = Date.now();
      return d;
    });
    haptic(had ? 'light' : 'success');
    say(had ? 'Canal removido dos favoritos' : 'Canal favoritado');
  };
  const markLive = (ch) =>
    update((d) => {
      d.history['live:' + ch.id] = { key: 'live:' + ch.id, type: 'live', id: ch.id, name: ch.name, img: ch.img, num: ch.num, at: Date.now() };
      return d;
    });
  const pinKey = (c) => `${c.kind}:${c.id}`;
  const isPinned = (c) => !!pdata && pdata.pins.some((p) => pinKey(p) === pinKey(c));
  const togglePin = (c) => {
    const had = isPinned(c);
    update((d) => {
      d.pins = had ? d.pins.filter((p) => pinKey(p) !== pinKey(c)) : [...d.pins, { kind: c.kind, id: c.id, name: c.name }];
      // Favoritar de novo uma categoria que estava oculta no Início volta a exibi-la.
      d.homeCollapsed = (d.homeCollapsed || []).filter((x) => x !== 'pin:' + pinKey(c));
      return d;
    });
    haptic(had ? 'light' : 'success');
    say(had ? `${c.name} saiu dos favoritos` : `★ ${c.name} favoritada: aparece no Início e no topo das categorias`);
  };
  const hideKey = (h) => `${h.kind}:${h.type}:${h.id}`;
  const hide = (h) => {
    update((d) => {
      d.hidden = [...d.hidden.filter((x) => hideKey(x) !== hideKey(h)), { kind: h.kind, type: h.type, id: h.id, name: h.name, ...(h.ids ? { ids: h.ids } : {}) }];
      if (h.type === 'cat') d.pins = d.pins.filter((p) => !(p.kind === h.kind && p.id === h.id));
      return d;
    });
    say(h.type === 'hero' ? `${h.name} saiu dos Destaques. Para voltar: Ajustes › Filtrar conteúdo` : `${h.name} ocultado. Para mostrar de novo: Ajustes › Filtrar conteúdo`);
  };
  const unhide = (h) =>
    update((d) => {
      d.hidden = d.hidden.filter((x) => hideKey(x) !== hideKey(h));
      return d;
    });
  /** Marca/desmarca um episódio como assistido (segurar no episódio, como no Android). */
  const markWatched = (epId, done, seriesId) => {
    update((d) => {
      const k = 'ep:' + epId;
      const now = Date.now();
      d.history[k] = { ...(d.history[k] || { pos: 0, dur: 0 }), done, doneAt: now, at: now };
      if (seriesId) d.history[k].series = String(seriesId);
      if (!done) markDel(d, 'seen', k, now);
      const sh = seriesId && d.history['series:' + seriesId];
      if (sh && sh.epId === epId) (sh.done = done), (sh.doneAt = now);
      return d;
    });
    say(done ? 'Marcado como assistido' : 'Desmarcado');
  };
  /** Tira do histórico (e avisa a TV na próxima sincronização). */
  const forgetIn = (d, key) => {
    const h = d.history[key];
    delete d.history[key];
    markDel(d, 'hist', key);
    if (h && key.startsWith('series:') && h.epId) {
      delete d.history['ep:' + h.epId];
      markDel(d, 'hist', 'ep:' + h.epId);
    }
    return d;
  };
  const forget = (key) => update((d) => forgetIn(d, key));
  /** "Remover da lista" no Continuar Assistindo: o próximo episódio só sai da fileira; o já visto fica no histórico. */
  const forgetCont = (x) => {
    if (x.next) return update((d) => dismissNext(d, x.key));
    // Todas as versões: senão a outra, vista antes, apareceria no lugar.
    const it = cat.byKey.get(x.key);
    return update((d) => (it ? keysOf(it) : [x.key]).reduce((o, k) => (o.history[k] ? forgetIn(o, k) : o), d));
  };

  const saveProgress = useCallback(
    (meta, r, id) => {
      if (!meta || !r) return;
      const pos = Number(r.position) || 0;
      if (pos < 5) return;
      update((d) => {
        const dur = keepDur(d.history, meta, Number(r.duration) || 0);
        const rec = { ...meta, pos, dur, at: Date.now() };
        d.history[meta.key] = rec;
        const it = catRef.current && catRef.current.byKey.get(meta.key);
        const old = it && followVersion(d, it, rec.at);
        if (old) markDel(d, 'list', old);
        if (meta.epId) {
          const ek = 'ep:' + meta.epId;
          const oe = d.history[ek] || {};
          // Dados do episódio vão junto para a TV (sincronização pela rede de casa).
          d.history[ek] = {
            ...oe,
            pos,
            dur,
            at: rec.at,
            series: String(meta.id),
            name: meta.name || '',
            img: meta.img || '',
            s: meta.season || 0,
            e: meta.episode || 0,
            epTitle: meta.epTitle || '',
            ext: meta.ext || '',
          };
        }
        return d;
      }, id);
    },
    [update],
  );
  const saveRef = useRef(saveProgress);
  saveRef.current = saveProgress;

  /**
   * Toca um conteúdo. No iPhone/iPad usa o AVPlayer nativo (mais confiável, com PiP); se ele falhar
   * ou se em Ajustes o player escolhido for "Web", abre o player web (hls.js / mpegts.js).
   */
  // Próximo episódio automático (Ajustes › Reprodução): no fim do episódio, contagem de 10 s.
  const [upNext, setUpNext] = useState(null); // {series, ep, left}
  const ctxRef = useRef(null);
  const prefsRef = useRef(prefs);
  prefsRef.current = prefs;
  // Baixar o próximo episódio sozinho: só quando o que está sendo visto também foi baixado.
  const streaming = useRef(false);
  const accountRef = useRef(account);
  accountRef.current = account;
  useEffect(() => {
    setAutoDl({
      mode: () => autoDlMode(prefsRef.current),
      // Vídeo pela internet e transmissão também usam a conexão da conta: com uma tela só, o download espera.
      free: () => !(streaming.current || castNow().active) || ((accountRef.current && accountRef.current.maxConn) || 0) > 1,
    });
  }, []);
  useEffect(() => {
    autoDl.guard();
    autoDl.kick();
  }, [prefs.autoDl]);
  const autoNextDl = useCallback(async (meta, d) => {
    if (!d || d.kind !== 'ep' || !meta || meta.type !== 'series' || autoDlMode(prefsRef.current) === 'off') return;
    try {
      const seen = (id) => S.isFinished(pdataRef.current && pdataRef.current.history['ep:' + id]);
      const ep = nextToDownload(seasonsOf(peekInfo('series', meta.id) || (await ctxRef.current.api.seriesInfo(meta.id))), meta.epId, seen);
      if (!ep) return;
      await autoDl.ensure({
        key: downloadKey('ep', ep.id), kind: 'ep', id: ep.id, ext: ep.ext, compat: !!(d.compat || d.converted),
        name: `${meta.name} · T${ep.season}E${ep.episode}`, img: ep.img || d.seriesImg || meta.img,
        seriesId: meta.id, seriesName: meta.name, seriesImg: d.seriesImg || meta.img, season: ep.season, episode: ep.episode, epTitle: ep.title || '',
      });
    } catch {}
  }, []);
  const afterPlay = useCallback(async (meta, r) => {
    // Download já assistido até o fim: apaga o arquivo para liberar espaço.
    const dk = dlKeyOf(meta);
    if (dk && r && getDownload(dk) && getDownload(dk).status === 'done') {
      const pos = r.position || 0;
      const dur = r.duration || 0;
      if (r.ended || S.isFinished({ pos, dur })) {
        const d = getDownload(dk);
        removeDownload(dk);
        say('Download apagado: já foi assistido');
        // Já pedido quando o episódio abriu; aqui cobre a ficha da série que não carregou naquela hora.
        if (!(r.ended && prefsRef.current.autoNext && !r.noNext)) autoNextDl(meta, d);
      }
    }
    if (!meta || meta.type !== 'series' || !r || !r.ended || !prefsRef.current.autoNext || r.noNext) return;
    const c = ctxRef.current;
    try {
      const info = peekInfo('series', meta.id) || (await c.api.seriesInfo(meta.id));
      const ep = nextEpisodeOf(seasonsOf(info), meta.epId);
      // r.next: o card já apareceu dentro do player (contagem ou "Assistir agora"): abre direto.
      if (ep) setUpNext({ series: { id: meta.id, name: meta.name, img: meta.img }, ep, left: r.next ? 0 : 10 });
    } catch {}
  }, []);
  useEffect(() => {
    if (!upNext) return;
    if (upNext.left <= 0) {
      setUpNext(null);
      playEpisode(ctxRef.current, upNext.series, upNext.ep, 0);
      return;
    }
    const t = setTimeout(() => setUpNext((u) => u && { ...u, left: u.left - 1 }), 1000);
    return () => clearTimeout(t);
  }, [upNext]);

  // Aviso de vencimento da assinatura: até 7 dias antes (ou vencida), uma vez por dia.
  useEffect(() => {
    if (!person || !account || !account.exp) return;
    const exp = account.exp * 1000;
    const now = new Date();
    const today = now.toISOString().slice(0, 10);
    if (prefs.expWarned === today) return;
    const d0 = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const days = Math.floor((exp - d0) / 86400000);
    if (days > 7) return;
    setPrefs({ ...prefs, expWarned: today });
    const date = new Date(exp).toLocaleDateString('pt-BR', { day: 'numeric', month: 'long', year: 'numeric' });
    const gone = exp < Date.now();
    setOptions({
      title: gone
        ? 'Sua assinatura IPTV venceu'
        : days <= 0
          ? 'Sua assinatura IPTV vence hoje'
          : days === 1
            ? 'Sua assinatura IPTV vence amanhã'
            : `Sua assinatura IPTV vence em ${days} dias`,
      sub: `${gone ? 'Venceu em' : 'Vencimento:'} ${date}. Renove com o seu fornecedor para não perder os canais.`,
      options: [{ label: 'Entendi', onClick: () => {} }],
      noCancel: true,
    });
  }, [personId]);

  /**
   * Filmes/episódios passam por um proxy local do app: o provedor redireciona para servidores cujo nome
   * o player não resolve (erro -1003), mas a conexão do próprio app resolve. Vale para todos os títulos.
   */
  const viaProxy = async (u) => {
    try {
      const r = await VlcPlayer.proxy({ url: u, userAgent: 'VLC/3.0.20 LibVLC/3.0.20' });
      return r && r.url ? [r.url, u] : [u];
    } catch {
      return [u];
    }
  };

  const play = useCallback(
    (req) =>
      whilePlaying(() => playNow(req)).finally(() => {
        streaming.current = false;
        autoDl.kick();
      }),
    [prefs.engine, prefs.idleMin, saveProgress, afterPlay, say, api],
  );
  const playNow = useCallback(
    async ({ sources, title, startAt = 0, live = false, meta = null, asked = false, cast = false, here = false }) => {
      // Como no Android: com progresso salvo, pergunta "Retomar 1:02:15" ou "Assistir do começo" antes de tocar.
      if (!live && !asked && startAt > 30) {
        const go = (t) => play({ sources, title, startAt: t, live, meta, asked: true, cast });
        return new Promise((done) =>
          setOptions({
            title: `Continuar assistindo · ${title}`,
            options: [
              { label: `Retomar ${clock(startAt)}`, onClick: () => go(startAt).then(done) },
              { label: 'Assistir do começo', onClick: () => go(0).then(done) },
            ],
            onCancel: done,
          }),
        );
      }
      // TV já escolhida no botão do topo: vai direto para ela e abre o controle remoto.
      const target = here ? null : castNow().target;
      if (target) {
        if (!live && dlKeyOf(meta)) autoDl.takeOver(dlKeyOf(meta));
        const a = meta && meta.key && pdataRef.current && pdataRef.current.art ? artOf(pdataRef.current, (catRef.current && catRef.current.byKey.get(meta.key)) || meta) : null;
        const poster = (a && a.manual && a.img) || (meta && meta.img) || '';
        try {
          await castTo(target, { sources, title, startAt, live, meta, poster, wide: (a && a.manual && a.wide) || '', local: () => play({ sources, title, startAt, live, meta, asked: true, here: true }) }, api);
        } catch (e) {
          if (e && e.handled) return;
          const ok = await dialog.confirm(`Não deu para transmitir em ${target.name}`, {
            sub: `${(e && e.message) || 'A TV não respondeu.'}`,
            ok: `Assistir no ${deviceName}`,
          });
          if (ok) return play({ sources, title, startAt, live, meta, asked: true, here: true });
        }
        return;
      }
      // Transmitir para a TV: abre o card "Transmitir para" (Holos TV / Google Cast); "Continuar no iPad" toca aqui.
      if (cast) {
        openCastPicker({ sources, title, startAt, live, meta, local: () => play({ sources, title, startAt, live, meta, asked: true, here: true }) });
        return;
      }
      // Motor VLC: filmes e episódios abrem nele (qualquer formato, áudio e legendas). Ao vivo usa o player
      // da Apple (Picture-in-Picture) e só cai no VLC se ele falhar.
      // Card "Próximo episódio" dentro do player (Ajustes › Timer e automático: 10, 30 ou 45 s antes do fim).
      let upNextOpt = {};
      if (!live && meta && meta.type === 'series' && meta.epId && prefs.autoNext) {
        try {
          const info =
            peekInfo('series', meta.id) ||
            (await Promise.race([api.seriesInfo(meta.id), new Promise((ok) => setTimeout(() => ok(null), 1500))]));
          const nx = info && nextEpisodeOf(seasonsOf(info), meta.epId);
          if (nx) {
            const t = epName(nx, meta.name);
            upNextOpt = { upNext: `T${nx.season}E${nx.episode}${t ? ' · ' + t : ''}`, upNextSeries: meta.name || '', upNextSec: prefs.upNextSec || 10 };
          }
        } catch {}
      }
      const vlc = (...a) => whilePlaying(() => vlcNow(...a)); // também é chamado direto, pelo card de transmitir
      const vlcNow = async (url, isLive, handoff = !isLive, at = startAt) => {
        let sub;
        try {
          sub = await VlcPlayer.addListener('progress', (d) => !isLive && saveProgress(meta, d));
          const res = await VlcPlayer.play({
            url, title, startAt: at, live: isLive, idleMin: prefs.idleMin, airplayHandoff: handoff,
            ...(isLive ? {} : upNextOpt), ...(isLive ? {} : { subs: subsOpts(prefs, meta, title) }), ...lookOpts(prefs),
          });
          if (!isLive && res && res.subs) saveSubChoice(meta, res.subs);
          if (res && res.cast) {
            // Botão Transmitir no player: guarda o ponto e abre o card com as TVs, a partir dele.
            if (!isLive) saveProgress(meta, res);
            const at2 = isLive ? 0 : res.position || at;
            if (res.castDevice && res.castDevice.id) {
              // TV escolhida no card do próprio player: transmite direto, sem outro card.
              try {
                if (sub) sub.remove();
                sub = null;
                await castTo(res.castDevice, { sources, title, startAt: at2, live: isLive, meta, local: () => vlc(url, isLive, handoff, at2) }, api);
              } catch (e) {
                if (e && e.handled) return { ok: true };
                await dialog.confirm('Não deu para transmitir', {
                  sub: `${(e && e.message) || 'A TV não respondeu.'}\n\nO vídeo continua no ${deviceName}.`,
                  ok: `Continuar no ${deviceName}`,
                });
                return vlc(url, isLive, handoff, at2);
              }
              return { ok: true };
            }
            openCastPicker({ sources, title, startAt: at2, live: isLive, meta, local: () => vlc(url, isLive, handoff, at2) });
            return { ok: true };
          }
          if (res && res.airplay) {
            // AirPlay escolhido: o VLC não transmite vídeo. Reabre no player da Apple, no mesmo ponto, com o
            // endereço do iPad na rede (a Apple TV busca o vídeo pelo proxy do app).
            if (sub) sub.remove();
            sub = null;
            let airUrl = url;
            const pos0 = res.position || startAt;
            if (url.startsWith('file:') && castable(url)) {
              // Arquivo baixado em MP4: o player da Apple manda direto do iPad para a TV.
            } else {
              let src = sources[0];
              if (!castable(src)) {
                const k = dlKeyOf(meta);
                const d = k && getDownload(k);
                const local = d && d.status === 'done' && castable(d.file) ? await localUrl(k) : null;
                if (!local) {
                  // MKV/AVI: o AirPlay não leva. Oferece baixar em formato compatível, ou continua no iPad.
                  if ((await compatOffer(meta, src)) === 'local') return vlc(url, false, false, pos0);
                  return { ok: true };
                }
                src = local;
              }
              if (src.startsWith('file:')) airUrl = src;
              else
                try {
                  const r = await VlcPlayer.proxy({ url: src, userAgent: 'VLC/3.0.20 LibVLC/3.0.20', lan: true });
                  if (r && r.url) airUrl = r.url;
                } catch {}
            }
            say('Transmitindo por AirPlay…');
            sub = await NativePlayer.addListener('progress', (d) => saveProgress(meta, d));
            try {
              const r2 = await NativePlayer.play({ url: airUrl, title, startAt: res.position || startAt, live: false, idleMin: prefs.idleMin, ua: 'vlc' });
              saveProgress(meta, r2);
              afterPlay(meta, r2);
              return { ok: true };
            } catch (e) {
              // Formato que o AirPlay não leva (MKV/AVI, ou o player da Apple recusou): avisa e volta ao VLC no iPad.
              if (sub) sub.remove();
              sub = null;
              await dialog.confirm('Este vídeo não pode ir por AirPlay', {
                sub: `${unsupportedOnIOS(sources[0]) ? 'Ele está em MKV/AVI, formato que a Apple não transmite.' : (e && e.message) || ''}\n\nNo botão AirPlay, escolha "Alto-falante do ${deviceName}" para voltar a ver aqui. Outra versão do título (sem [4K] ou MKV) pode funcionar na TV.`,
                ok: `Continuar no ${deviceName}`,
              });
              return vlc(url, false, false, res.position || startAt);
            }
          }
          if (!isLive) {
            saveProgress(meta, res);
            afterPlay(meta, res);
          }
          return { ok: true };
        } catch (e) {
          return { ok: false, error: (e && e.message) || String(e) };
        } finally {
          if (sub) sub.remove();
        }
      };
      let vlcError = null;
      // Baixado neste iPad: toca o arquivo local (sem internet), sempre no VLC.
      const dk = !live && dlKeyOf(meta);
      const local = dk ? await localUrl(dk) : null;
      if (local) {
        autoNextDl(meta, getDownload(dk));
        const r = await vlc(local, false);
        if (r.ok) return;
        say('O arquivo baixado não abriu, tentando pela internet…');
      }
      streaming.current = true;
      if (dk) autoDl.takeOver(dk);
      autoDl.guard();
      // Holos TV Pro (Android TV): tudo abre no player Media3; ao vivo tenta o outro formato (m3u8/ts) se o primeiro falhar.
      if (isNativeAndroid()) {
        let err = null;
        for (const u of live ? sources : [sources[0]]) {
          const r = await vlc(u, live);
          if (r.ok) return;
          err = r.error;
        }
        await dialog.confirm('O vídeo não abriu', { sub: err || 'Erro desconhecido', ok: 'Entendi', cancel: 'Fechar' });
        return;
      }
      if (prefs.engine === 'native' && isNativeIOS()) {
        let vodUrls = null;
        if (!live) {
          vodUrls = await viaProxy(sources[0]);
          const r = await vlc(vodUrls[0], false);
          if (r.ok) return;
          vlcError = r.error;
          // A ponte local pode ter caído e voltado em outra porta: pega o endereço de novo e, se mudou, repete no VLC.
          const again = await viaProxy(sources[0]);
          const port = (u) => new URL(u).port;
          if (again.length > 1 && (vodUrls.length < 2 || port(again[0]) !== port(vodUrls[0]))) {
            const r2 = await vlc(again[0], false);
            if (r2.ok) return;
            vlcError = r2.error;
          }
          vodUrls = again;
          if (unsupportedOnIOS(sources[0])) {
            const go = await dialog.confirm('O vídeo não abriu', {
              sub: `${vlcError}\n\nDá para rodar o Diagnóstico em Ajustes › Exibição.`,
              ok: 'Tentar no player web',
            });
            if (!go) return;
            await new Promise((done) => setPlayer({ sources, title, startAt, live, meta, done }));
            return;
          }
          say('Tentando o player da Apple…');
        }
        const nativeSources = sources.filter((u) => !/\.ts(\?|$)/i.test(u));
        const url = (vodUrls && vodUrls[0]) || nativeSources[0] || sources[0];
        // Filmes/episódios: alguns servidores só entregam o arquivo para certos "players" (User-Agent).
        // Usa o que funcionou da última vez e, se falhar, descobre outro sem abrir o player.
        let ua = live ? 'vlc' : prefsRef.current.vodUa || 'vlc';
        for (let attempt = 0; attempt < 2; attempt++) {
          let sub;
          try {
            sub = await NativePlayer.addListener('progress', (d) => !live && saveProgress(meta, d));
            const res = await NativePlayer.play({ url, title, startAt, live, idleMin: prefs.idleMin, ua });
            if (!live) {
              saveProgress(meta, res);
              afterPlay(meta, res);
            }
            return;
          } catch (e) {
            if (sub) sub.remove();
            sub = null;
            if (!live && attempt === 0) {
              say('Procurando um jeito de abrir este vídeo…');
              let found = null;
              for (const alt of ['none', 'safari', 'vlc'].filter((x) => x !== ua)) {
                try {
                  await NativePlayer.probe({ url, ua: alt });
                  found = alt;
                  break;
                } catch {}
              }
              if (found) {
                ua = found;
                setPrefs({ ...prefsRef.current, vodUa: found });
                continue;
              }
            }
            if (live) {
              // Canal que o player da Apple não abriu: tenta o VLC com o fluxo MPEG-TS (.ts).
              const ts = sources.find((u) => /\.ts(\?|$)/i.test(u)) || url;
              say('Abrindo no motor VLC…');
              const r = await vlc(ts, true);
              if (r.ok) return;
              vlcError = r.error;
            }
            // Servidor não encontrado (-1003): mostra para qual endereço o provedor redireciona (sem usuário/senha).
            let redir = '';
            if (/-1003/.test((e && e.message) || '')) {
              try {
                const c = await NativePlayer.check({ url });
                if (c.final) redir = `\nO provedor manda para: ${new URL(c.final).host}`;
              } catch {}
            }
            const go = await dialog.confirm('O player nativo não abriu', {
              sub: `${(e && e.message) || 'Erro desconhecido'}${redir}${vlcError ? `\nVLC: ${vlcError}` : ''}\n\nDá para tentar no player web ou rodar o Diagnóstico em Ajustes › Exibição.`,
              ok: 'Player web',
            });
            if (!go) return;
            break;
          } finally {
            if (sub) sub.remove();
          }
        }
      }
      // Player web: a promessa só termina quando ele fecha (a prévia da TV ao Vivo espera por isso).
      // Filmes/episódios também passam pelo proxy local do app (servidores bloqueados no DNS).
      const webSources = !live && isNativeIOS() ? [...new Set([...(await viaProxy(sources[0])), ...sources])] : sources;
      await new Promise((done) => setPlayer({ sources: webSources, title, startAt, live, meta, done }));
    },
    [prefs.engine, prefs.idleMin, saveProgress, afterPlay, say, api],
  );

  const ctx = {
    // Botão de transmitir (o mesmo do topo) também na página do título.
    castButton: { on: castSt.target ? castSt.target.name : '', onClick: () => openCastHub() },
    listPage,
    setListPage,
    openListPage: (id) => (setListPage(id), setTab('Minha Lista')),
    api,
    account,
    cat,
    person,
    pdata,
    prefs,
    setPrefs,
    people,
    setPeople,
    update,
    say,
    play,
    inList,
    toggleList,
    rate,
    toggleFav,
    cont,
    doneSeries,
    forget,
    forgetCont,
    forgetIn,
    lanSync,
    /** Mudou algo que sincroniza fora dos dados da pessoa (a foto): manda daqui a pouco. */
    lanSoon: () => lanSoon.current && lanSoon.current(),
    markLive,
    markWatched,
    newEps,
    /** Selo da capa: "Novo episódio" para as séries acompanhadas. */
    newBadge: (it) => (it.type === 'series' && keysOf(it).some((k) => newEps[k.slice(7)]) ? 'Novo episódio' : null),
    hide,
    unhide,
    isHidden: (h) => !!pdata && pdata.hidden.some((x) => hideKey(x) === hideKey(h)),
    isPinned,
    togglePin,
    /** Item da Minha Lista com a capa melhor (Atualizar capas), em alta. */
    withArt: (it) => {
      const a = pdata && artOf(pdata, it);
      return a && a.img ? { ...it, img: a.img, hq: true } : it;
    },
    /** Continuar Assistindo em imagem larga (cena do episódio / fundo do filme) quando existe. */
    wideOf: (h) => {
      const a = pdata && artOf(pdata, (cat && cat.byKey.get(h.type + ':' + h.id)) || h);
      const w = h.wide || (a && a.wide);
      return w ? { ...h, img: w } : h;
    },
    locked,
    unlocked,
    setUnlocked,
    ask: (title, opts) => setOptions({ title, options: opts }),
    /** Segurar um título: pergunta se adiciona (ou remove) da Minha Lista. */
    listMenu: (it) =>
      setOptions({
        title: it.name,
        preview: it,
        options: [
          inList(it)
            ? { label: 'Remover da lista', icon: 'trash', danger: true, onClick: () => toggleList(it) }
            : { label: 'Adicionar à Minha Lista', icon: 'plus', onClick: () => toggleList(it) },
          { label: it.type === 'series' ? 'Ir para Episódios' : 'Ver detalhes', icon: 'info', onClick: () => setDetail(it) },
          ...(it.type === 'movie' || it.type === 'series' ? [{ label: 'Trocar capa', icon: 'photo', onClick: () => setArtFor(it) }] : []),
          { label: it.type === 'movie' ? 'Ocultar filme' : 'Ocultar série', icon: 'eyeSlash', danger: true, onClick: () => hide({ kind: it.type, type: 'item', id: it.id, name: it.name, ids: it.versions && it.versions.map((v) => v.id) }) },
        ],
      }),
    /** Segurar um item do Continuar Assistindo: abre a página do título ou tira da fileira. */
    contMenu: (x) => {
      const it = cat.byKey.get(`${x.type}:${x.id}`) || x;
      setOptions({
        title: x.name,
        options: [
          { label: x.type === 'series' ? 'Ir para Episódios' : 'Ir para Título', icon: 'info', onClick: () => ctx.open(ctx.withArt(it)) },
          { label: 'Remover da lista', icon: 'trash', danger: true, onClick: () => ctx.forgetCont(x) },
        ],
      });
    },
    /** Segurar o destaque do Início: abre a página do título ou tira dos Destaques (Minha Lista não muda). */
    heroMenu: (it) =>
      setOptions({
        title: it.name,
        options: [
          { label: it.type === 'series' ? 'Ir para Episódios' : 'Ir para Título', icon: 'info', onClick: () => ctx.open(it) },
          { label: 'Remover dos Destaques', icon: 'trash', danger: true, onClick: () => hide({ kind: it.type, type: 'hero', id: it.id, name: it.name, ids: keysOf(it).map((k) => k.slice(it.type.length + 1)) }) },
        ],
      }),
    /** Segurar um canal: o mesmo menu em todas as telas. recent: também tira dos assistidos recentemente. */
    channelMenu: (c, { recent = false, onHide } = {}) => {
      const fav = pdata.favs.includes(c.id);
      setOptions({
        title: c.name,
        options: [
          { label: fav ? 'Remover dos favoritos' : 'Favoritar', icon: fav ? 'starFill' : 'star', onClick: () => ctx.toggleFav(c) },
          ...(recent ? [{ label: 'Remover do histórico', icon: 'trash', danger: true, onClick: () => forget('live:' + c.id) }] : []),
          {
            label: 'Ocultar canal',
            icon: 'eyeSlash',
            danger: true,
            onClick: () => {
              hide({ kind: 'live', type: 'item', id: c.id, name: c.name });
              if (onHide) onHide();
            },
          },
        ],
      });
    },
    openCatalog: (kind, cid) => {
      setCatTarget((t) => ({ ...t, [kind]: { cid: cid || '__all', n: Date.now() } }));
      setTab(kind === 'series' ? 'Séries' : 'Filmes');
    },
    setTab,
    refresh,
    loading,
    open: (item) => setDetail(item),
    byKey: (key) => (key && cat ? cat.byKey.get(key) : null) || null,
    logout: () => {
      setAccount(null);
      persons.pick('');
    },
    switchPerson: () => persons.pick(''),
    /** Limpar cache: catálogo, fichas, durações e capas automáticas. Minha Lista, histórico e capas escolhidas à mão ficam. */
    clearCache: async () => {
      try {
        await idbClear();
      } catch {}
      ['holos.infoIdx', 'holos.epdur', 'holos.epdurFail'].forEach((k) => localStorage.removeItem(k));
      for (let i = localStorage.length - 1; i >= 0; i--) {
        const k = localStorage.key(i);
        if (!k || !k.startsWith('holos.p.')) continue;
        try {
          const d = JSON.parse(localStorage.getItem(k));
          if (d && d.art) {
            d.art = Object.fromEntries(Object.entries(d.art).filter(([, a]) => a && a.manual));
            localStorage.setItem(k, JSON.stringify(d));
          }
        } catch {}
      }
      location.reload();
    },
  };
  ctxRef.current = ctx;

  if (!account) return <Login onDone={(a) => setAccount(a)} />;
  if (!person) return <Who
        people={people}
        onCreate={(name) => {
          const p = S.newPerson(people, name);
          setPeople([...people, p]);
          persons.pick(p.id);
          setPrefs({ ...prefs, lastPerson: p.id });
          setTab('Início');
        }}
        onPick={choosePerson}
      />;

  let body;
  if (!cat) {
    body = loadErr ? (
      <div className="center-msg">
        <h2>Não consegui baixar sua lista</h2>
        <p>{loadErr}</p>
        <div className="row-gap">
          <button className="pill primary" onClick={() => refresh(true)}>
            Tentar de novo
          </button>
          <button className="pill" onClick={() => setTab('Ajustes')}>
            Ajustes
          </button>
        </div>
        {tab === 'Ajustes' && <Settings key={setKey} ctx={ctx} />}
      </div>
    ) : (
      <Spinner label={loading || 'Carregando'} />
    );
  } else {
    body = (
      <>
        {tab !== 'Início' && tab !== 'Ajustes' && !(tab === 'Minha Lista' && listPage) && !(isTouch && (tab === 'Filmes' || tab === 'Séries' || tab === 'TV ao Vivo')) && <h1 className="large-title page">{tab === 'Busca' ? 'Buscar' : tab}</h1>}
        {tab === 'Início' && <Home ctx={ctx} />}
        {tab === 'Minha Lista' && <MyList ctx={ctx} />}
        {tab === 'Filmes' && <Catalog ctx={ctx} kind="movie" key="movie" target={catTarget.movie} />}
        {tab === 'Séries' && <Catalog ctx={ctx} kind="series" key="series" target={catTarget.series} />}
        {tab === 'TV ao Vivo' && <Live ctx={ctx} />}
        {tab === 'Ajustes' && <Settings key={setKey} ctx={ctx} />}
        {tab === 'Busca' && <Search ctx={ctx} />}
      </>
    );
  }

  const goTab = (t) => {
    if (t === 'Ajustes') setSetKey((n) => n + 1);
    if (t === 'Minha Lista') setListPage(null);
    setTab(t);
  };

  return (
    <div className="app">
      <div className="ambient" />
      <NavBar tab={tab} onTab={goTab} person={person}
        onAvatar={() => setSwitcher(true)}
        onHold={() => {
          setSwitcher(false);
          setDetail(null);
          persons.pick('');
        }}
        onSwipe={(dir) => {
          const i = people.findIndex((p) => p.id === personId);
          if (people.length < 2 || i < 0) return;
          const next = people[(i + dir + people.length) % people.length];
          persons.pick(next.id);
          setUpNext(null);
          setPrefs({ ...prefs, lastPerson: next.id });
          setDetail(null);
          say(next.name);
        }}
        cast={{ on: castSt.target ? castSt.target.name : '', onClick: openCastHub }} />
      <CastPicker ctx={ctx} />
      <CastControl ctx={ctx} />
      {artFor && (
        <ArtPicker
          item={artFor}
          tmdbKey={prefs.tmdbKey || ''}
          onClose={() => setArtFor(null)}
          onPick={(c) => {
            update((d) => {
              const old = artOf(d, artFor) || {};
              const art = { img: c.img, wide: c.wide || old.wide || '', at: Date.now(), manual: true };
              d.art = { ...d.art, ...Object.fromEntries(keysOf(artFor).map((x) => [x, art])) };
              return d;
            });
            setArtFor(null);
            say('Capa trocada');
          }}
          onReset={() => {
            update((d) => {
              const art = { ...d.art };
              for (const x of keysOf(artFor)) {
                delete art[x];
                markDel(d, 'art', x); // desfaz também na TV e nos outros aparelhos
              }
              d.art = art;
              return d;
            });
          }}
        />
      )}
      {switcher && (
        <PersonSwitcher
          people={people}
          current={personId}
          onClose={() => setSwitcher(false)}
          inSettings={tab === 'Ajustes'}
          onSettings={isTouch ? () => (setSwitcher(false), goTab('Ajustes')) : null}
          onPick={(id) => {
            setSwitcher(false);
            if (id !== personId) {
              choosePerson(id);
              setDetail(null);
            }
          }}
        />
      )}
      <main className="main">{body}</main>
      {detail && detail.type === 'movie' && <MovieDetail ctx={ctx} item={detail} onClose={() => setDetail(null)} />}
      {detail && detail.type === 'series' && <SeriesDetail ctx={ctx} item={detail} onClose={() => setDetail(null)} />}
      {player && (
        <WebPlayer
          {...player}
          idleMin={prefs.idleMin}
          onClose={(r) => {
            if (!player.live) {
              saveProgress(player.meta, r);
              afterPlay(player.meta, r);
            }
            player.done();
            setPlayer(null);
          }}
        />
      )}
      {options && (
        <Options
          {...options}
          onClose={(chosen) => {
            setOptions(null);
            if (!chosen && options.onCancel) options.onCancel();
          }}
        />
      )}
      {upNext && (
        <div className="upnext glass-strong">
          <div className="eyebrow">Próximo episódio em {upNext.left} s</div>
          <div className="upnext-title">
            {upNext.series.name} · T{upNext.ep.season}E{upNext.ep.episode}
            {upNext.ep.title ? <span className="muted"> {epName(upNext.ep, upNext.series.name)}</span> : null}
          </div>
          <div className="row-gap">
            <button className="pill primary" onClick={() => setUpNext((u) => u && { ...u, left: 0 })}>
              <Icon name="play" size={15} /> Assistir agora
            </button>
            <button className="pill" onClick={() => setUpNext(null)}>
              Cancelar
            </button>
          </div>
        </div>
      )}
      {toast && <Leaving className="toast glass-strong">{toast}</Leaving>}
      <DialogHost />
    </div>
  );
}
