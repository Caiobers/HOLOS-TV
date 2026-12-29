import React from 'react';
import PillMenu from './PillMenu.jsx';
import { asVersion } from '../lib/versions.js';

const current = (it) => (it.versions || []).find((v) => v.id === it.id);

/** Nome para o download: com mais de uma versão, diz qual é. */
export const versionName = (it) => (it.versions && it.versions.length > 1 ? `${it.name} · ${current(it).label}` : it.name);

/** Versão na página do título. Cada linha traz embaixo o nome original do servidor. */
export default function Versions({ item, onPick }) {
  const cur = current(item);
  if (!cur) return null;
  return (
    <div className="ver-row">
      <PillMenu label={cur.label} value={cur.id} rows={item.versions.map((v) => ({ id: v.id, label: v.label, sub: v.raw }))} onPick={(id) => onPick(asVersion(item, id))} />
    </div>
  );
}
