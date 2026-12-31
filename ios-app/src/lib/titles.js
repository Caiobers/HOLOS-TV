/**
 * Nome do servidor -> título limpo, ano e marcas (4K, Legendado…), e a junção das versões do mesmo título.
 * Na dúvida não mexe. Sem dependências (testes em test/titles.test.js).
 */
const DUB = 'Dublado', LEG = 'Legendado';
// Claras: podem sair soltas no fim do nome.
const CLEAR = { '4k': '4K', uhd: '4K', '2160p': '4K', fhd: 'Full HD', fullhd: 'Full HD', '1080p': 'Full HD', '720p': 'HD', hdr: 'HDR', hdr10: 'HDR', dublado: DUB, dublada: DUB, legendado: LEG, legendada: LEG, hdcam: 'Cinema', hdts: 'Cinema' };
// Também são palavras comuns: só entre colchetes/parênteses, ou logo depois de uma clara ("Duna 4K Cinema").
const LOOSE = { hd: 'HD', sd: 'SD', cinema: 'Cinema', cam: 'Cinema', ts: 'Cinema', dub: DUB, leg: LEG, nacional: 'Nacional', dual: 'Dual áudio', audio: '', 'áudio': '' };
// Só entre colchetes ou parênteses: letra sozinha e avisos do servidor ("Duna (Lançamento)", "Duna [Hybrid]").
const LETTER = { l: LEG, d: DUB, 'lançamento': '', lancamento: '', 'lançamentos': '', lancamentos: '', hybrid: 'Hybrid' };

const low = (w) => w.toLowerCase();
const clear = (w) => Object.hasOwn(CLEAR, low(w));
const loose = (w) => clear(w) || Object.hasOwn(LOOSE, low(w));
const label = (w) => CLEAR[low(w)] ?? LOOSE[low(w)] ?? LETTER[low(w)] ?? '';
const words = (s) => s.split(/[\s,/|+·•_-]+/).filter(Boolean);
const EMPTY = /^(o|a|os|as|um|uma|the|e|de|do|da|)$/i;

const cache = new Map();
/** -> { title, year, tags, name }: title já com o ano, quando ele veio entre parênteses. */
export function parseTitle(name) {
  const hit = cache.get(name);
  if (hit) return hit;
  const raw = String(name || '').trim();
  const tags = new Set();
  const take = (list) => list.forEach((w) => label(w) && tags.add(label(w)));
  // 1. Colchetes ou parênteses em que tudo é marca, em qualquer lugar.
  let s = raw.replace(/\[([^\][]*)\]|\(([^()]*)\)/g, (all, a, b, at, str) => {
    if (/[\p{L}\p{N}]/u.test(str[at + all.length] || '')) return all; // colado em outra palavra
    const w = words(a ?? b);
    if (!w.length || !w.every((x) => loose(x) || Object.hasOwn(LETTER, low(x)))) return all;
    take(w);
    return ' ';
  }).replace(/\s+/g, ' ').trim();
  // 2. O ano entre parênteses no fim fica separado: não é marca, é parte da identidade do título.
  let year = 0;
  let tail = [];
  const cut = () => {
    const m = s.match(/^(.*\S)\s*[([]((?:19|20)\d{2})[)\]]$/);
    if (m && !year) {
      s = m[1];
      year = Number(m[2]);
    }
    // 3. Marcas soltas no fim, a partir da primeira clara.
    const parts = s.split(' ');
    let i = parts.length;
    while (i > 0 && (loose(parts[i - 1]) || /^[-–|•·]+$/.test(parts[i - 1]))) i--;
    while (i < parts.length && !clear(parts[i])) i++;
    if (i >= parts.length) return !!m;
    tail = [...tail, ...parts.slice(i)];
    s = parts.slice(0, i).join(' ');
    return true;
  };
  while (cut() && s);
  s = s.replace(/[\s|•·–-]+$/, '').trim();
  let out;
  if (EMPTY.test(s)) out = { title: raw, year: 0, tags: [], name: raw };
  else {
    take(tail);
    out = { title: year ? `${s} (${year})` : s, year, tags: [...tags], name: raw };
  }
  out.base = (year && !EMPTY.test(s) ? s : out.title).normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim() || low(raw);
  cache.set(name, out);
  return out;
}

const ORDER = [DUB, 'Nacional', 'Dual áudio', LEG, 'Cinema', '4K', 'HDR', 'Hybrid', 'Full HD', 'HD', 'SD'];
export const versionLabel = (t) => [...t.tags].sort((a, b) => ORDER.indexOf(a) - ORDER.indexOf(b)).join(' · ') || 'Padrão';

/** Mesma capa: compara o arquivo da imagem, sem o tamanho pedido ao TMDB. */
const artId = (it) => String(it.img || '').split('?')[0].split('/').pop();
const sameArt = (a, b) => !!artId(a) && artId(a) === artId(b);

/**
 * Junta versões: título e ano iguais. O que não tem ano só entra num grupo se não houver dúvida: um único
 * título possível e uma marca que esse grupo ainda não tem (dois "Suits" sem marca podem ser séries
 * diferentes). A mesma capa também confirma.
 */
export function groupTitles(list) {
  const by = new Map();
  for (const it of list) {
    const t = parseTitle(it.name);
    if (!by.has(t.base)) by.set(t.base, new Map());
    const y = by.get(t.base);
    y.has(t.year) ? y.get(t.year).push(it) : y.set(t.year, [it]);
  }
  const out = [];
  for (const y of by.values()) {
    const undated = y.get(0) || [];
    y.delete(0);
    const groups = [...y.values()];
    const own = groups.length > 1 ? [] : groups; // com dois anos possíveis, a marca não decide
    const label = (it) => versionLabel(parseTitle(it.name));
    for (const it of [...undated].sort((a, b) => parseTitle(a.name).tags.length - parseTitle(b.name).tags.length)) {
      const g = groups.find((x) => x.some((o) => sameArt(o, it))) || (own.length === 1 && !own[0].some((o) => label(o) === label(it)) ? own[0] : null);
      if (g) g.push(it);
      else {
        const fresh = [it];
        groups.push(fresh);
        if (own !== groups) own.push(fresh);
      }
    }
    out.push(...groups);
  }
  return out;
}

/**
 * Título do episódio sem o nome da série. O servidor repete o nome com as marcas ("Hotel [L] - S01E02 - A carta"):
 * depois do nome limpo, sai tudo até o "S01E02", ou as marcas entre colchetes quando ele não vem.
 */
export function epName(e, seriesName) {
  let t = e.title || '';
  if (seriesName && t.startsWith(seriesName)) t = t.slice(seriesName.length).replace(/^.*?\b[st]\d+\s*[ex]\d+\b|^(?:\s*\[[^\]]*\])+/i, '');
  return t.replace(/^[\s\-–:|]+/, '');
}
