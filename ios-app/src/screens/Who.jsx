import React, { useState } from 'react';
import { Avatar } from '../components/ui.jsx';

/** "Quem está assistindo?". Sem ninguém cadastrado (versão solta), pede o nome e cria a primeira pessoa. */
export default function Who({ people, onPick, onCreate }) {
  const [name, setName] = useState('');
  if (!people.length) {
    const ok = name.trim().length > 0;
    return (
      <div className="who">
        <div className="ambient" />
        <form
          className="login-card glass-strong"
          onSubmit={(e) => {
            e.preventDefault();
            if (ok) onCreate(name);
          }}
        >
          <div className="eyebrow">Holos TV</div>
          <h1>Quem vai assistir?</h1>
          <p className="muted">Digite seu nome. Depois dá para criar outras pessoas em Ajustes › Pessoas, cada uma com a própria Minha Lista e histórico.</p>
          <label>
            Seu nome
            <input value={name} onChange={(e) => setName(e.target.value)} maxLength={24} autoFocus enterKeyHint="done" />
          </label>
          <button className="pill primary big" disabled={!ok}>
            Continuar
          </button>
        </form>
      </div>
    );
  }
  return (
    <div className="who">
      <div className="ambient" />
      <h1>Quem está assistindo?</h1>
      <div className="who-row">
        {people.map((p) => (
          <button key={p.id} className="who-item" onClick={() => onPick(p.id)}>
            <Avatar p={p} />
            <span className="who-name">{p.name}</span>
          </button>
        ))}
      </div>
      <div className="who-brand">HOLOS TV</div>
    </div>
  );
}
