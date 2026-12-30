import { useLayoutEffect, useRef } from 'react';

/** Duração da saída; a mesma das animações .leaving em styles.css. */
const OUT_MS = 240;

/**
 * Animação de saída de janelas, menus e páginas. O React tira o elemento da tela na hora; este hook o
 * devolve ao mesmo lugar, sem responder a toques, só enquanto a animação .leaving roda. Assim quem abre e
 * fecha a janela não precisa esperar nada. Devolve a ref para pôr no elemento de fora da janela.
 */
export function useLeave() {
  const ref = useRef(null);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    return () => {
      const parent = el.parentNode;
      // Fora da página o navegador zera a rolagem: guarda para a janela sair como estava.
      const scrolled = [el, ...el.querySelectorAll('*')].filter((n) => n.scrollTop || n.scrollLeft).map((n) => [n, n.scrollTop, n.scrollLeft]);
      // Depois que o React terminar de remover, e antes de a tela ser desenhada.
      queueMicrotask(() => {
        if (el.isConnected || !parent || !parent.isConnected) return;
        el.classList.add('leaving');
        el.inert = true;
        parent.appendChild(el);
        for (const [n, top, left] of scrolled) {
          n.scrollTop = top;
          n.scrollLeft = left;
        }
        setTimeout(() => el.remove(), OUT_MS);
      });
    };
  }, []);
  return ref;
}

// Dedo na tela agora. Ouvido no documento: vale mesmo se quem foi tocado sair da página no meio do gesto.
let finger = false;
if (typeof document !== 'undefined') {
  const on = (v) => (e) => (finger = v || e.touches.length > 0);
  document.addEventListener('touchstart', on(true), { capture: true, passive: true });
  document.addEventListener('touchend', on(false), { capture: true, passive: true });
  document.addEventListener('touchcancel', on(false), { capture: true, passive: true });
}

/**
 * Janela aberta com o dedo ainda na tela (segurar uma capa): soltar esse dedo pode virar um toque no fundo ou
 * num botão que acabou de aparecer embaixo dele, e a janela se fecharia sozinha. Só vale o toque que começa
 * nela. Quem abre pelo controle remoto, teclado ou mouse não tem dedo na tela, e nada muda.
 */
function useOwnTaps() {
  const wait = useRef(null);
  if (wait.current === null) wait.current = finger;
  const own = () => (wait.current = false);
  return {
    onTouchStartCapture: own,
    onPointerDownCapture: own,
    onClickCapture: (e) => {
      if (!wait.current) return;
      e.preventDefault();
      e.stopPropagation();
    },
  };
}

/** Envoltório para o que é montado e desmontado direto na tela (sem componente próprio). */
export function Leaving({ menuRef, ...rest }) {
  const ref = useLeave();
  const own = useOwnTaps();
  return <div {...own} ref={menuRef ? (el) => ((ref.current = el), (menuRef.current = el)) : ref} {...rest} />;
}
