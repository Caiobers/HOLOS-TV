import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Icon, haptic } from './ui.jsx';
import { Leaving } from '../lib/leave.jsx';

/** Pílula que abre um menu preso a ela (temporadas, versões e frequência em Servidor). rows: [{ id, label, sub, end }]; com uma só, é apenas um rótulo. */
export default function PillMenu({ label, value, rows, onPick }) {
  const [open, setOpen] = useState(false);
  const menu = useRef(null);
  // Lista longa rola dentro do menu, que abre já no item atual. Sem espaço embaixo, abre para cima.
  useLayoutEffect(() => {
    const m = menu.current;
    if (!open || !m) return;
    const r = m.parentElement.getBoundingClientRect();
    const below = window.innerHeight - r.bottom - 34;
    const above = r.top - 70;
    const up = below < Math.min(m.scrollHeight, 220) && above > below;
    m.classList.toggle('up', up);
    m.classList.toggle('end', r.left + m.offsetWidth > window.innerWidth - 24); // pílula na ponta direita da linha
    m.style.maxHeight = `${Math.max(160, Math.min(up ? above : below, 384))}px`;
    const on = m.querySelector('.on');
    if (on) m.scrollTop = on.offsetTop - (m.clientHeight - on.offsetHeight) / 2;
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const esc = (ev) => ev.key === 'Escape' && setOpen(false);
    window.addEventListener('keydown', esc);
    return () => window.removeEventListener('keydown', esc);
  }, [open]);
  if (rows.length < 2) return <span className="pill sp-pill one">{label}</span>;
  return (
    <div className={'sp' + (open ? ' open' : '')}>
      <button className="pill sp-pill" onClick={() => (haptic('light'), setOpen(!open))} aria-haspopup="menu" aria-expanded={open}>
        {label} <Icon name="chevronDown" size={15} />
      </button>
      {open && (
        <>
          <div className="sp-out" onClick={() => setOpen(false)} />
          <Leaving className="sp-menu" role="menu" menuRef={menu}>
            {rows.map((r) => (
              <button
                key={r.id}
                role="menuitemradio"
                aria-checked={r.id === value}
                className={'sp-row' + (r.id === value ? ' on' : '')}
                onClick={() => {
                  haptic('light');
                  if (r.id !== value) onPick(r.id);
                  setOpen(false);
                }}
              >
                <span className="sp-check">{r.id === value && <Icon name="check" size={18} />}</span>
                <span className="sp-text">
                  <b>{r.label}</b>
                  {r.sub && <span className="muted small">{r.sub}</span>}
                </span>
                {r.end}
              </button>
            ))}
          </Leaving>
        </>
      )}
    </div>
  );
}
