import React, { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Icon, haptic } from './ui.jsx';

/**
 * Menu lateral retrátil das categorias (como o do app da HBO Max): entra pela esquerda por cima de tudo e
 * fecha no X, tocando fora, deslizando para a esquerda ou ao escolher uma categoria.
 * children: função que recebe close.
 */
export default function CatDrawer({ onClose, label, children }) {
  const [out, setOut] = useState(false);
  const t = useRef(null);
  const g = useRef(null);
  useEffect(() => () => clearTimeout(t.current), []);
  const close = () => {
    if (t.current) return;
    setOut(true);
    t.current = setTimeout(onClose, 240);
  };
  // No <body>: dentro do .main o menu ficaria por baixo das barras.
  return createPortal(
    <div className={'drawer-bg' + (out ? ' out' : '')} onClick={close}>
      <aside
        className="drawer"
        role="dialog"
        aria-label={label}
        onClick={(e) => e.stopPropagation()}
        onTouchStart={(e) => (g.current = { x: e.touches[0].clientX, y: e.touches[0].clientY })}
        onTouchEnd={(e) => {
          const s = g.current;
          const p = e.changedTouches[0];
          if (s && s.x - p.clientX > 60 && Math.abs(p.clientY - s.y) < 50) close();
        }}
      >
        <button className="drawer-x glass" onClick={() => (haptic(), close())} aria-label="Fechar categorias">
          <Icon name="xmark" size={20} />
        </button>
        {children(close)}
      </aside>
    </div>,
    document.body,
  );
}
