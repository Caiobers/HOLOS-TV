// Dados da pessoa na tela, sempre junto com o dono. Quem lê ou grava diz de quem é: a resposta que chega depois da
// troca de pessoa (sincronização, capa, fim de um vídeo) vai para a dona dela, nunca para quem está na tela agora.

/** S: { getPersonData(id), setPersonData(id, d) }. onChange({ id, data }) roda quando o que está na tela muda. */
export function personStore(S, onChange) {
  let now = { id: '', data: null };
  const show = (id, data) => {
    now = { id, data };
    onChange(now);
  };
  return {
    now: () => now,
    /** Mostra a pessoa id ('' = ninguém, tela "Quem está assistindo?"). */
    pick: (id) => show(id, id ? S.getPersonData(id) : null),
    read: (id) => (id && id === now.id ? now.data : S.getPersonData(id)),
    /** Altera os dados da pessoa id, esteja ela na tela ou não. fn recebe uma cópia e devolve o resultado. */
    write: (id, fn) => {
      if (!id) return;
      const mine = id === now.id;
      const next = fn(structuredClone(mine ? now.data : S.getPersonData(id)));
      S.setPersonData(id, next);
      if (mine) show(id, next);
    },
  };
}
