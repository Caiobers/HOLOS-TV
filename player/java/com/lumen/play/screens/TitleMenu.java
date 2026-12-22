package com.lumen.play.screens;

import android.content.Context;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.util.Bg;

/**
 * Segurar OK num título: Minha Lista ou Trocar capa. Num item do Continuar Assistindo:
 * episódio → "Ir para Episódios" ou "Remover"; filme → "Remover" ou Minha Lista.
 */
final class TitleMenu {
    private TitleMenu() {}

    static String favKind(Media m) {
        if (m.kind == Media.SERIES || Db.SERIES.equals(m.dbKind)) return Db.SERIES;
        return Db.VOD;
    }

    /** Título comum (pôster): confirma adicionar ou remover da Minha Lista. */
    static void list(Context c, Screen.Host host, Media m, Runnable changed) {
        if (m == null || m.skey == null) return;
        boolean fav = Db.get(c).isFav(m.skey);
        Runnable fv = () -> toggle(c, host, m, changed), art = () -> host.openPopup(new ArtPicker(c, host, m));
        String favLabel = fav ? "Remover da lista" : "Adicionar à Minha Lista";
        // Série: Ir para Episódios, Minha Lista e Trocar capa (como no iPad).
        if (m.kind == Media.SERIES) {
            host.openPopup(new OptionsScreen(c, host, m.title, null,
                    new String[] {"Ir para Episódios", favLabel, "Trocar capa"},
                    new Runnable[] {() -> host.openSeries(m), fv, art}));
            return;
        }
        host.openPopup(new OptionsScreen(c, host, m.title, null,
                new String[] {favLabel, "Trocar capa"}, new Runnable[] {fv, art}));
    }

    static void toggle(Context c, Screen.Host host, Media m, Runnable changed) {
        String kind = favKind(m);
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFav(m.skey, kind);
            Bg.ui(() -> {
                host.hint(on ? "＋  " + m.title + " na Minha Lista" : m.title + " saiu da Minha Lista");
                if (changed != null) changed.run();
            });
        });
    }

    /** Item do Continuar Assistindo. */
    static void continuing(Context c, Screen.Host host, Media m, Runnable changed) {
        continuing(c, host, m, changed, "Remover do Continuar Assistindo");
    }

    /** removeLabel: na Minha Lista é "Remover da lista" (como no iPad). */
    static void continuing(Context c, Screen.Host host, Media m, Runnable changed, String removeLabel) {
        if (m == null || m.skey == null) return;
        Runnable remove = () -> Bg.run(() -> {
            Db.get(c).removeContinue(m.skey);
            Bg.ui(() -> {
                host.hint("Removido de Continuar Assistindo");
                if (changed != null) changed.run();
            });
        });
        boolean episode = m.kind == Media.EPISODE || Db.EPISODE.equals(m.dbKind);
        if (episode) {
            Runnable go = () -> Bg.run(() -> {
                String sid = Db.get(c).seriesOf(m.skey);
                Media s = sid == null ? null : Db.get(c).seriesBySid(sid);
                Bg.ui(() -> {
                    if (s != null) host.openSeries(s);
                    else host.hint("Não achei a página dessa série na sua lista.");
                });
            });
            String name = m.seriesTitle != null ? m.seriesTitle : m.title;
            host.openPopup(new OptionsScreen(c, host, name, m.subtitle,
                    new String[] {"Ir para Episódios", removeLabel}, new Runnable[] {go, remove}));
            return;
        }
        Runnable art = () -> host.openPopup(new ArtPicker(c, host, m));
        if (!removeLabel.equals("Remover do Continuar Assistindo")) {
            // Minha Lista: um só "Remover" para não confundir com sair da Minha Lista.
            host.openPopup(new OptionsScreen(c, host, m.title, null, new String[] {removeLabel, "Trocar capa"},
                    new Runnable[] {remove, art}));
            return;
        }
        boolean fav = Db.get(c).isFav(m.skey);
        host.openPopup(new OptionsScreen(c, host, m.title, null,
                new String[] {removeLabel, fav ? "Remover da Minha Lista" : "Adicionar à Minha Lista", "Trocar capa"},
                new Runnable[] {remove, () -> toggle(c, host, m, changed), () -> host.openPopup(new ArtPicker(c, host, m))}));
    }
}
