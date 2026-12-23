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

/** Envoltório para o que é montado e desmontado direto na tela (sem componente próprio). */
export function Leaving({ menuRef, ...rest }) {
  const ref = useLeave();
  return <div ref={menuRef ? (el) => ((ref.current = el), (menuRef.current = el)) : ref} {...rest} />;
}
