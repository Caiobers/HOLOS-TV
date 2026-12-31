package com.lumen.play.screens;

import android.view.View;

import com.lumen.play.data.Media;

import java.util.List;

/** Uma aba do app. As telas são Views simples (sem Fragments/AndroidX), criadas sob demanda. */
public interface Screen {
    /** O que a tela pode pedir para a Activity que a hospeda. */
    interface Host {
        void setAmbient(int color);
        void setNavHidden(boolean hidden);
        void hint(String message);
        /** Leva o foco para a barra de abas (aba Início). */
        void focusNav();
        /** Abre uma aba pelo índice de {@link com.lumen.play.design.NavBar}. */
        void openTab(int tab);

        /** Baixa o catálogo de novo (ou pela primeira vez). */
        void sync();
        boolean syncing();
        /** Última mensagem de progresso/erro da sincronização ("" se nada). */
        String syncStatus();

        /** Toca um canal da lista (zapping com ↑/↓ dentro da mesma lista). */
        void playChannel(String cid, long itemId);
        /** Toca um filme ou episódio (com retomada). */
        void playVod(Media m);
        /** Abre a página de uma série (temporadas e episódios). */
        void openSeries(Media m);
        /** Abre a página de um filme (sinopse, Assistir, Minha Lista, Gostei/Não gostei). */
        void openMovie(Media m);
        /** Abre uma janela sobreposta (ex.: escolher categorias do Início). */
        void openPopup(Screen s);

        /** Troca para outra lista/perfil (id de {@link com.lumen.play.data.Profiles}); null cria uma nova. */
        void switchProfile(String id);
        /** Apaga a lista ativa e volta para outra. */
        void removeProfile();
        /** Mostra "Quem está assistindo?". */
        void chooseUser();
        /** Pede um PIN de 4 dígitos. O listener devolve true para fechar. */
        PinScreen askPin(String title, String subtitle, PinScreen.Listener l);
        /** Fecha a janela sobreposta (PIN, série…). */
        void closePopup();
        /** Outra pessoa assistindo: cada aba mostra só o que é dela. */
        void userChanged();
        /** Recarrega todas as abas (controle parental, conta). */
        void refreshAll();
        /** Lista, histórico, joinhas ou capas mudaram, o catálogo não: cada aba atualiza só o que mudou. */
        void refreshLists();
        /** Abre Filmes ou Séries já numa categoria (null = todos). */
        void openCatalog(String kind, String cid);
        /** Busca por voz (microfone do controle ou botão de microfone). */
        void voiceSearch();
    }

    View view();

    /** Onde o foco cai ao descer da barra de abas. */
    View defaultFocus();

    /** Onde o foco cai com ↓ na barra de abas; null = o vizinho mais próximo (padrão do Android). */
    default View focusFromNav() { return null; }

    /** Voltar dentro da tela (ex.: rolar ao topo). true = consumido. */
    boolean onBack();

    void onShow();

    void onHide();

    /** O catálogo mudou (sincronização terminou ou lista trocada). */
    default void onCatalogChanged() {}

    /** Trocaram de pessoa (o catálogo é o mesmo): nada da anterior pode continuar na tela. */
    default void onUserChanged() { onCatalogChanged(); }

    /** Lista, histórico, joinhas ou capas da pessoa mudaram (sincronização com o iPhone/iPad): sem redesenhar o resto. */
    default void onListsChanged() {}

    /** Texto falado na busca por voz. true = a tela usou (busca dentro dela); false = vai para a busca geral. */
    default boolean onVoice(String text) { return false; }

    /** A checagem achou (ou retirou) episódios novos. */
    default void onNewEpisodes() {}

    /** O guia de programação (XMLTV) foi atualizado. */
    default void onGuideChanged() {}

    /** Progresso da sincronização mudou. */
    default void onSyncProgress(String status, boolean running) {}
}
