import React, { useRef, useState } from 'react';
import { Icon, Overlay, haptic } from '../components/ui.jsx';

/**
 * "Organizar Início": lista das fileiras com alça para arrastar (toque e arraste pela alça).
 * items: [{id, title}]; onSave(ids, ocultas) grava a ordem e as fileiras ocultas.
 */
export default function Organize({ items, hidden = [], onSave, onClose }) {
  const [list, setList] = useState(items);
  const [off, setOff] = useState(() => new Set(hidden));
  const flip = (id) => {
    haptic('light');
    setOff((o) => {
      const n = new Set(o);
      n.has(id) ? n.delete(id) : n.add(id);
      return n;
    });
  };
  const [drag, setDrag] = useState(null); // {id, dy}
  const box = useRef(null);
  const st = useRef(null);
  const ROW = 56;

  const down = (e, id) => {
    e.preventDefault();
    e.currentTarget.setPointerCapture(e.pointerId);
    st.current = { id, y0: e.clientY, idx: list.findIndex((x) => x.id === id) };
    setDrag({ id, dy: 0 });
    haptic('medium');
  };
  const move = (e) => {
    const s = st.current;
    if (!s) return;
    const dy = e.clientY - s.y0;
    const want = Math.max(0, Math.min(list.length - 1, s.idx + Math.round(dy / ROW)));
    const cur = list.findIndex((x) => x.id === s.id);
    if (want !== cur) {
      const next = [...list];
      const [it] = next.splice(cur, 1);
      next.splice(want, 0, it);
      setList(next);
      haptic('light');
    }
    setDrag({ id: s.id, dy: dy - (want - s.idx) * ROW });
  };
  const up = () => {
    st.current = null;
    setDrag(null);
  };

  return (
    <Overlay>
      <div className="sheet-bg" onClick={onClose}>
        <div className="sheet glass-strong organize" onClick={(e) => e.stopPropagation()}>
          <div className="grabber" />
          <div className="opt-head">
            <h2>Organizar Início</h2>
            <p className="muted small opt-sub">Arraste pela alça para mudar a ordem. Toque no olho para exibir ou ocultar a fileira.</p>
          </div>
          <div className="opt-group org-list" ref={box} onPointerMove={move} onPointerUp={up} onPointerCancel={up}>
            {list.map((it) => (
              <div
                key={it.id}
                className={'org-row' + (drag && drag.id === it.id ? ' dragging' : '')}
                style={drag && drag.id === it.id ? { transform: `translateY(${drag.dy}px)` } : undefined}
              >
                <button className={'org-eye' + (off.has(it.id) ? ' off' : '')} onClick={() => flip(it.id)} aria-label={off.has(it.id) ? 'Exibir' : 'Ocultar'}>
                  <Icon name={off.has(it.id) ? 'eyeSlash' : 'eye'} size={20} />
                </button>
                <span className={'org-title' + (off.has(it.id) ? ' off' : '')}>{it.title}</span>
                <span className="org-grip" onPointerDown={(e) => down(e, it.id)} aria-label="Arrastar">
                  <Icon name="reorder" size={20} />
                </span>
              </div>
            ))}
          </div>
          <div className="row-gap org-btns">
            <button className="opt cancel" onClick={() => (onSave([], []), onClose())}>
              Ordem padrão
            </button>
            <button
              className="opt cancel strong"
              onClick={() => {
                // Mantém ocultas também as fileiras que estão sem conteúdo agora (ex.: Novos Episódios).
                onSave(list.map((x) => x.id), [...off]);
                haptic('success');
                onClose();
              }}
            >
              Salvar
            </button>
          </div>
        </div>
      </div>
    </Overlay>
  );
}
