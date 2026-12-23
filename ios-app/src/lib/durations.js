/**
 * Tempos dos episódios das séries da Minha Lista, lidos do próprio vídeo quando o servidor não informa.
 * Lê um episódio por vez: primeiro os da série aberta na tela, depois os das outras, em segundo plano.
 * Para enquanto algo toca, porque muitas contas IPTV só aceitam uma conexão.
 */
const KEY = 'holos.epdur';
const FAIL_KEY = 'holos.epdurFail';
const ACC_KEY = 'holos.epdurAcc';
const RETRY_BACK = 3 * 86400000; // vídeo que não informou o tempo: em segundo plano, tenta de novo em 3 dias
const RETRY_FRONT = 10 * 60000; // com a série aberta, em 10 min

export const toSec = (d) => {
  if (!d) return 0;
  if (/^\d+$/.test(String(d))) return Number(d) * 60;
  const p = String(d).split(':').map(Number);
  return (p.length === 3 ? p[0] * 3600 + p[1] * 60 + p[2] : p.length === 2 ? p[0] * 60 + p[1] : 0) || 0;
};
/** "48 min", "1h 20 min", "2h": o mesmo formato no app todo. */
export const fmtDur = (sec) => {
  const m = Math.round(sec / 60);
  if (!m) return '';
  return [m >= 60 && `${Math.floor(m / 60)}h`, m % 60 && `${m % 60} min`].filter(Boolean).join(' ');
};

/** "10 episódios · 8h 2 min". Sem o tempo de todos, só a quantidade: uma soma parcial enganaria. */
export function seasonSummary(eps, durOf) {
  const n = `${eps.length} ${eps.length === 1 ? 'episódio' : 'episódios'}`;
  const ds = eps.map(durOf);
  return ds.length && ds.every((x) => x > 0) ? `${n} · ${fmtDur(ds.reduce((a, b) => a + b, 0))}` : n;
}

/**
 * probe(ep) → segundos (0 ou erro = não deu); cancel() interrompe a leitura em curso; online() → o servidor
 * responde; free() → a conexão está livre; canBack() → pode ler em segundo plano agora.
 */
export function createReader({ probe, cancel = () => {}, online, free = () => true, canBack, storage, now = Date.now, rest = 400 }) {
  const read = (k) => {
    try {
      return JSON.parse(storage.getItem(k) || '{}') || {};
    } catch {
      return {};
    }
  };
  const write = (k, v) => {
    try {
      storage.setItem(k, JSON.stringify(v));
    } catch {}
  };
  let durs = read(KEY);
  let fails = read(FAIL_KEY);
  let front = [];
  let sources = []; // séries da Minha Lista: () => Promise<episódios>
  let back = [];
  let holds = 0;
  let running = null;
  const subs = new Set();

  const wants = (e, retry) => !toSec(e.dur) && !durs[e.id] && !(fails[e.id] && now() - fails[e.id] < retry);

  async function next() {
    if (!free()) return null;
    while (front.length) {
      const e = front.shift();
      if (wants(e, RETRY_FRONT)) return { e, list: front };
    }
    if (!back.length && !sources.length) return null;
    if (!(await canBack())) return null;
    for (;;) {
      if (front.length) return next(); // abriu uma série enquanto esperava
      while (back.length) {
        const e = back.shift();
        if (wants(e, RETRY_BACK)) return { e, list: back };
      }
      if (!sources.length) return null;
      back = await sources.shift()().catch(() => []);
    }
  }

  async function run() {
    while (!holds) {
      const t = await next();
      if (!t) return;
      if (holds) {
        t.list.unshift(t.e);
        return;
      }
      const sec = Math.round((await Promise.resolve(probe(t.e)).catch(() => 0)) || 0);
      if (sec > 0) {
        durs = { ...durs, [t.e.id]: sec };
        write(KEY, durs);
        if (fails[t.e.id]) {
          delete fails[t.e.id];
          write(FAIL_KEY, fails);
        }
        subs.forEach((f) => f());
      } else if (holds) {
        t.list.unshift(t.e); // interrompida pelo player: não é falha do vídeo
        return;
      } else if (await online().catch(() => false)) {
        fails[t.e.id] = now();
        write(FAIL_KEY, fails);
      } else {
        t.list.unshift(t.e); // sem internet ou servidor fora: tenta na próxima chamada
        return;
      }
      await new Promise((ok) => setTimeout(ok, rest));
    }
  }

  /** Começa a ler, se já não estiver lendo. */
  function kick() {
    if (!running && !holds) running = run().catch(() => {}).finally(() => (running = null));
    return running || Promise.resolve();
  }

  /** Pausa a leitura até chamar a função devolvida. */
  function hold() {
    holds++;
    if (holds === 1 && running) cancel();
    return () => {
      holds--;
      if (!holds) (running || Promise.resolve()).then(kick);
    };
  }

  return {
    kick,
    get: () => durs,
    subscribe: (f) => (subs.add(f), () => subs.delete(f)),
    /** Série aberta na tela: passa na frente. Devolve a função que a tira da fila. */
    focus(eps) {
      const mine = [...eps];
      front = mine;
      kick();
      return () => {
        if (front === mine) front = [];
      };
    },
    /** Séries da Minha Lista, para ler em segundo plano. */
    setSources(list) {
      sources = [...list];
      back = [];
      kick();
    },
    /** Os números dos episódios são de cada conta: outra conta começa do zero. */
    setAccount(acc) {
      const old = storage.getItem(ACC_KEY);
      if (old && old !== acc) {
        durs = {};
        fails = {};
        write(KEY, durs);
        write(FAIL_KEY, fails);
        subs.forEach((f) => f());
      }
      storage.setItem(ACC_KEY, acc);
    },
    /** Pausa a leitura enquanto fn (o player) estiver aberta. */
    async whilePlaying(fn) {
      const release = hold();
      try {
        return await fn();
      } finally {
        release();
      }
    },
    hold,
  };
}
