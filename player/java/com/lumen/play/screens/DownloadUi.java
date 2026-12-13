package com.lumen.play.screens;

import android.content.Context;

import com.lumen.play.data.Media;
import com.lumen.play.util.Downloads;

import java.util.List;

/** Ações de download (celular): baixar, cancelar e apagar, com confirmação. */
final class DownloadUi {
    private DownloadUi() {}

    static void toggle(Context c, Screen.Host host, Media m, Runnable after) {
        Downloads.Info i = Downloads.info(c, m.skey);
        String name = m.kind == Media.EPISODE && m.subtitle != null ? m.subtitle.trim() : m.title;
        if (i == null || i.status == Downloads.FAILED) {
            if (i != null) Downloads.remove(c, m.skey);
            Downloads.start(c, m, err -> {
                host.hint(err != null ? err : "Baixando " + name + ". Acompanhe na notificação.");
                if (after != null) after.run();
            });
        } else if (i.status == Downloads.DONE) {
            host.openPopup(new ConfirmScreen(c, host, "Apagar o download de " + name + "?", "Apagar", () -> {
                Downloads.remove(c, m.skey);
                host.hint("Download apagado");
                if (after != null) after.run();
            }));
        } else {
            host.openPopup(new ConfirmScreen(c, host, "Cancelar o download de " + name + "?", "Cancelar download", () -> {
                Downloads.remove(c, m.skey);
                host.hint("Download cancelado");
                if (after != null) after.run();
            }));
        }
    }

    /** Baixa os episódios que ainda não estão baixados (o sistema baixa alguns por vez). */
    static void season(Context c, Screen.Host host, List<Media> eps, Runnable after) {
        int n = 0;
        for (Media e : eps) {
            Downloads.Info i = Downloads.info(c, e.skey);
            if (i != null && i.status != Downloads.FAILED) continue;
            if (i != null) Downloads.remove(c, e.skey);
            n++;
            Downloads.start(c, e, err -> { if (err != null) host.hint(err); if (after != null) after.run(); });
        }
        host.hint(n == 0 ? "A temporada já está baixada" : "Baixando " + n + (n == 1 ? " episódio" : " episódios") + ". Acompanhe na notificação.");
    }
}
