import React, { useEffect, useState } from 'react';
import { artCandidates, cleanName } from '../lib/art.js';
import { Icon, Spinner, haptic } from './ui.jsx';

/**
 * "Trocar capa": mostra pôsteres de várias fontes (TMDB com chave, Apple, TVmaze, Wikipédia) para o título.
 * Dá para buscar com outro nome. A escolhida fica salva para a pessoa e não é trocada pela atualização automática.
 */
export default function ArtPicker({ item, tmdbKey, onPick, onReset, onClose }) {
  const [q, setQ] = useState(cleanName(item.name));
  const [term, setTerm] = useState(q);
  const [list, setList] = useState(null);
  useEffect(() => {
    let alive = true;
    setList(null);
    artCandidates(term, item.type, { tmdbKey }).then((l) => alive && setList(l));
    return () => {
      alive = false;
    };
  }, [term]);

  return (
    <div className="sheet-bg" onClick={onClose}>
      <div className="sheet glass-strong art-picker" onClick={(e) => e.stopPropagation()}>
        <div className="grabber" />
        <div className="opt-head">
          <h2>Trocar capa</h2>
          <p className="muted small opt-sub">{item.name}</p>
        </div>
        <form
          className="search-fixed art-search"
          onSubmit={(e) => {
            e.preventDefault();
            setTerm(q.trim() || cleanName(item.name));
          }}
        >
          <Icon name="search" size={17} />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Buscar com outro nome" enterKeyHint="search" />
        </form>
        <div className="art-grid">
          {list === null && (
            <div className="center-msg small">
              <Spinner />
            </div>
          )}
          {list && !list.length && <div className="center-msg small">Nenhuma capa encontrada. Tente o nome original em inglês.</div>}
          {list &&
            list.slice(0, 30).map((c) => (
              <button
                key={c.img}
                className="art-cand"
                onClick={() => {
                  haptic('success');
                  onPick(c);
                }}
              >
                <img src={c.img} alt="" loading="lazy" onError={(e) => (e.currentTarget.parentElement.style.display = 'none')} />
                <span className="art-src">{c.src}</span>
                <span className="art-t">{c.title}</span>
              </button>
            ))}
        </div>
        <div className="row-gap org-btns">
          <button className="opt cancel" onClick={() => (onReset(), onClose())}>
            Voltar à capa do provedor
          </button>
          <button className="opt cancel strong" onClick={onClose}>
            Fechar
          </button>
        </div>
      </div>
    </div>
  );
}
