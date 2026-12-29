package com.lumen.play.screens;

import android.content.Context;

import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.design.GlassButton;
import com.lumen.play.util.Bg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** A versão (Dublado, Legendado, 4K…) na página do filme ou da série: qual abre e o menu para trocar. */
final class VersionPill {
    private VersionPill() {}

    /** A página abre na última versão vista; sem nenhuma, na que veio do card. follow=false mantém a do card. */
    static void open(Context c, Media m, boolean follow, BiConsumer<Media, List<Media>> then) {
        if (m.skey == null) {
            then.accept(m, Collections.emptyList());
            return;
        }
        Bg.run(() -> {
            Db db = Db.get(c);
            List<Media> all = db.versions(m.skey);
            String last = follow && all.size() > 1 ? db.lastVersion(m.skey) : null;
            Media at = m;
            for (int i = 0; i < all.size(); i++) {
                Media v = all.get(i);
                if (v.poster == null) v.poster = m.poster;
                if (v.skey.equals(m.skey)) { // o próprio item do card, que pode trazer mais (capa, temporada pedida)
                    m.version = v.version;
                    m.rawName = v.rawName;
                    all.set(i, m);
                }
            }
            if (last != null) for (Media v : all) if (v.skey.equals(last)) at = v;
            final Media open = at;
            Bg.ui(() -> then.accept(open, all));
        });
    }

    /** O nome da versão quando só existe uma e ela tem marca ("Legendado"); senão null. */
    static String only(List<Media> all) {
        return all.size() == 1 && !"Padrão".equals(all.get(0).version) ? all.get(0).version : null;
    }

    /** Cada linha traz embaixo o nome que o servidor deu. */
    static void menu(Context c, Screen.Host host, GlassButton pill, android.view.View root, List<Media> all, Media cur, Consumer<Media> pick) {
        List<SeasonMenu.Row> rows = new ArrayList<>();
        for (Media v : all) {
            SeasonMenu.Row r = new SeasonMenu.Row();
            r.season = v.skey;
            r.label = v.version;
            r.sub = v.rawName;
            rows.add(r);
        }
        int[] at = new int[2], base = new int[2];
        pill.getLocationInWindow(at);
        root.getLocationInWindow(base);
        int y = at[1] - base[1];
        host.openPopup(new SeasonMenu(c, host, rows, cur.skey, at[0] - base[0], y, y + pill.getHeight(), k -> {
            if (k.equals(cur.skey)) return;
            for (Media v : all) if (v.skey.equals(k)) pick.accept(v);
        }));
    }
}
