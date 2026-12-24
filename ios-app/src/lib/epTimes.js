import { useEffect, useSyncExternalStore } from 'react';
import { createReader } from './durations.js';
import { seasonsOf } from './actions.js';
import { refreshInfo, storedInfo } from './infocache.js';
import { castNow } from './cast.js';
import { downloading } from './downloads.js';
import { NativePlayer, VlcPlayer, isNativeAndroid, isNativeIOS, unsupportedOnIOS } from './player.js';
import { accountKey } from './store.js';

// Liga o leitor de tempos (durations.js) aos players do aparelho.
const canRead = () => isNativeIOS() || isNativeAndroid();
let api = null;
let cancelled = false;

async function probe(e) {
  cancelled = false;
  const url = api.episodeUrl(e.id, e.ext);
  // MP4: o player da Apple lê só o cabeçalho. MKV, AVI e o que ele recusar: VLC, pelo proxy do app.
  // No Android o mesmo leitor abre todos os formatos.
  if (isNativeIOS() && !unsupportedOnIOS(url)) {
    const r = await NativePlayer.probe({ url }).catch(() => null);
    if (r && r.duration > 0) return r.duration;
    if (cancelled) return 0;
  }
  const r = await VlcPlayer.duration({ url, userAgent: 'VLC/3.0.20 LibVLC/3.0.20' });
  return (r && r.duration) || 0;
}

const reader = createReader({
  probe,
  cancel: () => {
    cancelled = true;
    if (isNativeIOS()) NativePlayer.cancelProbe().catch(() => {});
    VlcPlayer.cancelDuration().catch(() => {});
  },
  online: async () => !!(await api.login()),
  // Transmissão e download também usam a conexão da conta.
  free: () => !castNow().active && !castNow().picker && !downloading(),
  // Em segundo plano só no Wi-Fi (ou cabo, na TV) e com o app na frente.
  canBack: async () => {
    if (document.hidden) return false;
    const n = await VlcPlayer.network();
    return !!(n && n.wifi);
  },
  storage: localStorage,
});

export const whilePlaying = (fn) => reader.whilePlaying(fn);
/** Pausa a leitura (prévia da TV ao Vivo). Devolve a função que libera. */
export const holdTimes = () => reader.hold();

/** Tempos já lidos: { [id do episódio]: segundos }. */
export const useEpTimes = () => useSyncExternalStore(reader.subscribe, reader.get);

/** Série da Minha Lista aberta na tela: lê primeiro a temporada escolhida e depois as outras. */
export function useFocusTimes(seasons, season, enabled) {
  useEffect(() => {
    if (!enabled || !canRead() || !api || !season || !seasons.length) return;
    return reader.focus([...seasons.filter((s) => s.n === season), ...seasons.filter((s) => s.n !== season)].flatMap((s) => s.eps));
  }, [seasons, season, enabled]);
}

/** Lê em segundo plano os tempos das séries da Minha Lista. ids: "12,40"; tick muda quando as fichas são atualizadas. */
export function useListTimes({ api: a, account, ids, tick }) {
  useEffect(() => {
    if (!a || !canRead()) return;
    api = a;
    reader.setAccount(accountKey(account));
    const list = ids ? ids.split(',') : [];
    // Espera o app terminar de abrir e as fichas pararem de mudar.
    const t = setTimeout(
      () => reader.setSources(list.map((id) => async () => seasonsOf((await storedInfo('series', id)) || (await refreshInfo(a, 'series', id))).flatMap((s) => s.eps))),
      8000,
    );
    // Retoma o que parou (sem Wi-Fi, app fechado, download em andamento).
    const every = setInterval(reader.kick, 60000);
    const seen = () => !document.hidden && reader.kick();
    document.addEventListener('visibilitychange', seen);
    return () => {
      clearTimeout(t);
      clearInterval(every);
      document.removeEventListener('visibilitychange', seen);
    };
  }, [a, account, ids, tick]);
}
