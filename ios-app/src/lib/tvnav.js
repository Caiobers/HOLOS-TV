import { Capacitor, registerPlugin } from '@capacitor/core';
import { isAndroidTouch, isTV } from './device.js';

/**
 * Holos TV Pro (Android TV): a mesma interface do iPad, guiada pelo controle remoto.
 * - Setas: foco espacial (vai para o item mais próximo na direção apertada) e rolagem até ele.
 * - OK: toca no item focado. Segurar OK: menu do título (o mesmo do "segurar" no iPad).
 * - Voltar: fecha a camada de cima (alerta, folha, página de detalhes, lista); na tela inicial sai do app.
 * Tudo que é clicável no React (onClick) vira focável sozinho, então as telas não precisam mudar.
 */
const HolosTv = registerPlugin('HolosTv');
const SystemBars = registerPlugin('SystemBars');

const NATIVE = 'button, a[href], input, select, textarea, [tabindex]';
const LAYERS = ['.alert-bg', '.sheet-bg', '.switcher-bg', '.sp-menu', '.lp-menu', '.player', '.detail'];
/** Elementos abertos: os que estão só terminando a animação de saída (lib/leave.jsx) não contam. */
const openAll = (sel) => [...document.querySelectorAll(sel)].filter((el) => !el.closest('.leaving'));
const top = (sel) => openAll(sel).pop();
let propsKey = null;

const reactProps = (el) => {
  if (!propsKey) {
    propsKey = Object.keys(el).find((k) => k.startsWith('__reactProps$')) || null;
    if (!propsKey) return null;
  }
  return el[propsKey] || null;
};

/** Só para dentro (stopPropagation) não conta como clicável: é a caixa da folha/alerta. */
const onlyStops = (fn) => {
  const s = String(fn);
  return s.length < 80 && s.includes('stopPropagation');
};

function tag(root) {
  const els = root.querySelectorAll ? root.querySelectorAll('div, span, li, img, section, article, figure, p, h2, h3') : [];
  for (const el of els) {
    if (el.hasAttribute('tabindex') || el.dataset.tvSkip) continue;
    const p = reactProps(el);
    if (!p) continue;
    const click = p.onClick || p.onContextMenu;
    if (!click || onlyStops(click)) continue;
    if (el.matches('.alert-bg, .sheet-bg, .switcher-bg, .lp-menu-bg, .sp-out')) continue;
    // Blocos largos que já têm botões dentro (o destaque do Início): o foco vai nos botões, não no bloco.
    if (el.getBoundingClientRect().width > window.innerWidth * 0.55 && el.querySelector('button, a[href], input')) {
      el.dataset.tvSkip = '1';
      continue;
    }
    el.tabIndex = 0;
  }
}

const visible = (el) => {
  if (el.disabled || el.tabIndex < 0 || el.closest('[aria-hidden="true"], [inert]')) return false;
  const r = el.getBoundingClientRect();
  if (r.width < 2 || r.height < 2) return false;
  const st = getComputedStyle(el);
  return st.visibility !== 'hidden' && st.pointerEvents !== 'none' && Number(st.opacity) > 0.05;
};

function layer() {
  for (const sel of LAYERS) {
    const el = top(sel);
    if (el) return el;
  }
  return document.querySelector('.app') || document.body;
}

const candidates = (scope) => [...scope.querySelectorAll(NATIVE)].filter(visible);

function center(r) {
  return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
}

/** Próximo item na direção: mais perto no eixo da seta, com peso maior para o desvio lateral. */
function pick(from, list, dir) {
  const a = from.getBoundingClientRect();
  const ca = center(a);
  let best = null;
  let bestScore = Infinity;
  for (const el of list) {
    if (el === from || el.contains(from) || from.contains(el)) continue;
    const b = el.getBoundingClientRect();
    const cb = center(b);
    let main, side, overlap;
    if (dir === 'left' || dir === 'right') {
      main = dir === 'right' ? b.left - a.right : a.left - b.right;
      if ((dir === 'right' ? cb.x <= ca.x + 1 : cb.x >= ca.x - 1)) continue;
      overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
      // ←/→ ficam na mesma faixa: não pulam para a barra lá em cima nem para outra fileira distante.
      if (overlap <= 0 && Math.abs(cb.y - ca.y) > Math.max(a.height, b.height) * 1.2 + 30) continue;
      side = overlap > 0 ? 0 : Math.abs(cb.y - ca.y);
    } else {
      main = dir === 'down' ? b.top - a.bottom : a.top - b.bottom;
      if ((dir === 'down' ? cb.y <= ca.y + 1 : cb.y >= ca.y - 1)) continue;
      overlap = Math.min(a.right, b.right) - Math.max(a.left, b.left);
      side = overlap > 0 ? Math.abs(cb.x - ca.x) * 0.15 : Math.abs(cb.x - ca.x);
    }
    const score = Math.max(main, -20) + side * 3;
    if (score < bestScore) {
      bestScore = score;
      best = el;
    }
  }
  return best;
}

function focusEl(el) {
  if (!el) return;
  el.focus({ preventScroll: true });
  el.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' });
  // Fileiras horizontais: deixa um respiro para o card vizinho aparecer.
  const r = el.getBoundingClientRect();
  if (r.top < 70) window.scrollBy({ top: r.top - 90, behavior: 'smooth' });
}

function firstIn(scope) {
  const list = candidates(scope);
  if (!list.length) return null;
  // Dentro de alertas/folhas, começa no primeiro botão; na página, no item mais alto à esquerda (abaixo da barra).
  const main = list.filter((el) => !el.closest('.nav'));
  const pool = main.length ? main : list;
  return pool.sort((x, y) => {
    const a = x.getBoundingClientRect();
    const b = y.getBoundingClientRect();
    return a.top - b.top || a.left - b.left;
  })[0];
}

const isText = (el) =>
  el && ((el.tagName === 'INPUT' && !/^(checkbox|radio|range|button|submit)$/i.test(el.type)) || el.tagName === 'TEXTAREA');

function move(dir) {
  const scope = layer();
  let cur = document.activeElement;
  if (!cur || cur === document.body || !scope.contains(cur) || !visible(cur)) {
    focusEl(firstIn(scope));
    return;
  }
  const next = pick(cur, candidates(scope), dir);
  if (next) focusEl(next);
}

/** Voltar: fecha a camada de cima. true = tratado; false = estava na tela inicial (o app sai). */
function back() {
  const alertBg = top('.alert-bg');
  if (alertBg) return alertBg.click(), true;
  const sheet = top('.sheet-bg');
  if (sheet) return sheet.click(), true;
  // Troca de perfil, temporadas, ordem e categorias (menu lateral).
  const menu = top('.switcher-bg') || top('.sp-out') || top('.lp-menu-bg') || top('.drawer-bg');
  if (menu) return menu.click(), true;
  const upnext = document.querySelector('.upnext .pill:not(.primary)');
  if (upnext) return upnext.click(), true;
  const player = top('.player');
  if (player) {
    const x = player.querySelector('[aria-label*="Fechar"], .player-close');
    if (x) return x.click(), true;
  }
  const detail = top('.detail');
  if (detail) {
    const x = detail.querySelector('.detail-close');
    if (x) return x.click(), true;
  }
  // Sub-páginas (Ajustes, listas): o botão "‹ Voltar" visível.
  const backs = [...document.querySelectorAll('.main .lp-back, .main button')].filter(
    (b) => visible(b) && (b.classList.contains('lp-back') || b.querySelector('path[d="M15 5l-7 7 7 7"]')),
  );
  if (backs.length) return backs[0].click(), true;
  if (window.__holosHome && window.__holosHome()) {
    if (isTV) setTimeout(() => focusEl(firstIn(layer())), 120);
    return true;
  }
  return false;
}

let holdTimer = null;
let held = false;

function onKeyDown(e) {
  const k = e.key;
  const ae = document.activeElement;
  const dirs = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' };
  if (dirs[k]) {
    // Na caixa de texto, ← e → andam no texto; ↑ e ↓ saem dela.
    if (isText(ae) && (k === 'ArrowLeft' || k === 'ArrowRight') && ae.value) return;
    if (ae && ae.type === 'range' && (k === 'ArrowLeft' || k === 'ArrowRight')) return;
    e.preventDefault();
    move(dirs[k]);
    return;
  }
  if (k === 'Enter' || k === ' ') {
    if (isText(ae)) {
      if (k === 'Enter' && !e.repeat) HolosTv.keyboard().catch(() => {});
      return;
    }
    if (!ae || ae === document.body) {
      e.preventDefault();
      move('down');
      return;
    }
    e.preventDefault();
    if (e.repeat) return;
    held = false;
    clearTimeout(holdTimer);
    holdTimer = setTimeout(() => {
      held = true;
      // Segurar OK = "segurar o dedo" do iPad: os componentes escutam contextmenu.
      const r = ae.getBoundingClientRect();
      ae.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 }));
    }, 600);
    return;
  }
  if (k === 'Escape' || k === 'GoBack' || k === 'BrowserBack') {
    e.preventDefault();
    back();
  }
}

function onKeyUp(e) {
  if (e.key !== 'Enter' && e.key !== ' ') return;
  const ae = document.activeElement;
  if (isText(ae)) return;
  clearTimeout(holdTimer);
  holdTimer = null;
  if (held) {
    held = false;
    return;
  }
  if (ae && ae !== document.body) {
    e.preventDefault();
    ae.click();
  }
}

/** Quando abre uma camada nova (alerta, folha, detalhes), o foco vai para dentro dela. */
let lastLayer = null;
// Último item focado em cada camada: ao fechar a página do título, o controle volta para a capa de onde saiu.
const lastFocus = new WeakMap();
function followLayer() {
  const l = layer();
  if (l !== lastLayer) {
    lastLayer = l;
    const ae = document.activeElement;
    if (!ae || ae === document.body || !l.contains(ae)) {
      requestAnimationFrame(() => {
        const was = lastFocus.get(l);
        if (was && l.contains(was) && visible(was)) return focusEl(was);
        const prefer = l.querySelector('.sp-row.on, .lp-menu .on, .detail .play-btn, .alert-btns button.strong, .alert-btns button[type="submit"], .opt-list button, .sheet button');
        focusEl(prefer && visible(prefer) ? prefer : firstIn(l));
      });
    }
  } else {
    const ae = document.activeElement;
    // O item focado sumiu (ex.: trocou de aba): volta a focar algo visível.
    if (!ae || ae === document.body || !document.contains(ae)) {
      const f = firstIn(l);
      if (f) focusEl(f);
    }
  }
}

/**
 * Celular e tablet Android: a interface de toque do iPhone/iPad. Só o que o Android tem de diferente:
 * o Voltar (botão ou gesto), os ícones claros da barra de status, o segurar e o teclado.
 */
function setupTouch() {
  window.__holosBack = back;
  if (Capacitor.getPlatform() === 'android') SystemBars.setStyle({ style: 'DARK' }).catch(() => {});
  // Segurar o dedo: o Android também manda "contextmenu", e o menu abriria duas vezes (as telas já contam
  // o tempo do toque, como no iOS). Nas caixas de texto ele fica, para colar.
  document.addEventListener(
    'contextmenu',
    (e) => {
      if (isText(e.target)) return;
      e.preventDefault();
      e.stopImmediatePropagation();
    },
    true,
  );
  // Soltar o dedo depois de segurar não é um toque: sem isto ele cairia no menu que acabou de abrir e o fecharia.
  let held = 0;
  document.addEventListener('touchstart', (e) => (held = isText(e.target) ? 0 : Date.now()), { capture: true, passive: true });
  document.addEventListener('touchmove', () => (held = 0), { capture: true, passive: true });
  document.addEventListener(
    'touchend',
    (e) => {
      if (held && Date.now() - held > 540 && e.cancelable) e.preventDefault();
    },
    { capture: true, passive: false },
  );
  // O teclado do Android encolhe a página (o do iOS passa por cima): some com a barra de abas enquanto ele está aberto.
  let full = { w: 0, h: 0 };
  const kbd = () => {
    const w = window.innerWidth;
    const h = window.innerHeight;
    if (w !== full.w || h > full.h) full = { w, h };
    document.documentElement.classList.toggle('kbd', isText(document.activeElement) && h < full.h * 0.8);
  };
  kbd();
  window.addEventListener('resize', kbd);
}

export function setupDevice() {
  if (isAndroidTouch) setupTouch();
  if (!isTV) return;
  document.documentElement.classList.add('tv');
  const vp = document.querySelector('meta[name="viewport"]');
  if (vp) vp.setAttribute('content', 'width=1280, user-scalable=no');
  window.__holosBack = back;
  document.addEventListener('keydown', onKeyDown, true);
  document.addEventListener('keyup', onKeyUp, true);
  // Foco por item: classe tv-small nos itens pequenos para ampliar (1.07x) sem mexer nos blocos grandes.
  document.addEventListener(
    'focusin',
    (e) => {
      const el = e.target;
      if (!(el instanceof HTMLElement)) return;
      const l = layer();
      if (l.contains(el)) lastFocus.set(l, el);
      const r = el.getBoundingClientRect();
      el.classList.toggle('tv-big', r.width > 640 || r.height > 400);
    },
    true,
  );
  let queued = false;
  const run = () => {
    queued = false;
    tag(document.body);
    followLayer();
  };
  new MutationObserver(() => {
    if (!queued) {
      queued = true;
      requestAnimationFrame(run);
    }
  }).observe(document.body, { childList: true, subtree: true });
  setTimeout(run, 300);
}
