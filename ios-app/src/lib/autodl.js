/**
 * Baixar o próximo episódio sozinho (Ajustes › Exibição): quem assiste a um episódio baixado já encontra o
 * seguinte baixado. O download começa quando o episódio atual abre, porque ele toca do arquivo e deixa a conexão
 * livre. Fica sempre um só à frente.
 * O pedido é um download comum marcado com auto. Quando a rede ou a conta não deixam, ele fica em 'waiting' e
 * começa quando der. Este arquivo não depende de React nem do Capacitor (testes em test/autodl.test.js).
 */
export const AUTO_DL = [['off', 'Desligado'], ['wifi', 'Só no Wi-Fi'], ['any', 'Wi-Fi e dados móveis']];
export const autoDlMode = (prefs) => (prefs && AUTO_DL.some(([v]) => v === prefs.autoDl) ? prefs.autoDl : 'wifi');

/** Primeiro episódio ainda não visto depois deste, ou null. */
export function nextToDownload(seasons, epId, isSeen) {
  const all = seasons.flatMap((s) => s.eps);
  const i = all.findIndex((e) => e.id === String(epId));
  return i < 0 ? null : all.slice(i + 1).find((e) => !isSeen(e.id)) || null;
}

const CHECK = 5000; // confere a rede durante o download, no máximo a cada 5 s

/**
 * store: { all() -> {key: entrada}, wait(key), start(key), drop(key), add(entrada) }
 * mode(): 'off' | 'wifi' | 'any'; wifi(): Promise<bool>; free(): a conta aguenta mais uma conexão agora?
 */
export function createAutoDl({ store, mode, wifi, free, now = Date.now }) {
  const mine = (...st) => Object.values(store.all()).filter((d) => d && d.auto && st.includes(d.status));
  let checked = 0;

  const allowed = async () => {
    const m = mode();
    if (m === 'off' || !free()) return false;
    return m === 'any' || !!(await wifi().catch(() => false));
  };

  /** Começa os que estavam esperando, se já der. Com o ajuste desligado, desiste deles. */
  async function kick() {
    if (mode() === 'off') return mine('waiting').forEach((d) => store.drop(d.key));
    if (!mine('waiting').length || !(await allowed())) return;
    for (const d of mine('waiting')) store.start(d.key);
  }

  /** Para os que estão baixando se a rede ou a conta deixou de permitir. */
  async function guard() {
    if (!mine('queued', 'downloading').length || (await allowed())) return;
    for (const d of mine('queued', 'downloading')) store.wait(d.key);
  }

  return {
    kick,
    guard,
    /** Um episódio baixado abriu (ou terminou): garante o próximo. entry: dados do download, ou null se não há. */
    async ensure(entry) {
      if (!entry || mode() === 'off' || store.all()[entry.key]) return false;
      store.add({ ...entry, auto: true, status: 'waiting' });
      await kick();
      return true;
    },
    /** Vai tocar este título pela internet: se era um pedido automático pela metade, não baixa em paralelo. */
    takeOver(key) {
      const d = store.all()[key];
      if (d && d.auto && ['waiting', 'queued', 'downloading', 'error'].includes(d.status)) store.drop(key);
    },
    /** Chamado a cada aviso de progresso (os timers do app param com o player na frente). */
    tick() {
      if (now() - checked < CHECK) return;
      checked = now();
      return guard();
    },
  };
}
