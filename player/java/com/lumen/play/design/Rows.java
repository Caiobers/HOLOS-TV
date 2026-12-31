package com.lumen.play.design;

import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

import com.lumen.play.util.Bg;

/**
 * Página com muitas fileiras ({@link Shelf}): monta na hora só as que aparecem, adianta as outras aos poucos enquanto a
 * pessoa não está navegando e mantém as capas só das fileiras próximas. Cada fileira já nasce com a altura final.
 */
public final class Rows {
    /** Fileiras de distância em que as capas carregam e, com folga para não ficar trocando, em que elas são soltas. */
    private static final int ABOVE = 2, BELOW = 3, SLACK = 2;
    private static final int CHUNK = 3;
    private static final long PAUSE = 450, STEP = 40;

    private final LinearLayout content;
    /** Onde a página está e para onde a rolagem animada vai (-1 = parada). */
    private int y, goal = -1;
    private long moved;

    public Rows(LinearLayout content) { this.content = content; }

    /** O foco mudou de fileira: a página vai rolar até target. */
    public void going(int target) {
        goal = target;
        moved = SystemClock.uptimeMillis();
        update();
    }

    public void scrolled(int now) {
        y = now;
        moved = SystemClock.uptimeMillis();
        if (y == goal) goal = -1;
        update();
    }

    /** Fileiras entraram, saíram ou mudaram. */
    public void changed() { update(); }

    /** Primeira fileira (posição em content) visível com a página em at. */
    private int first(int at) {
        int n = content.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = content.getChildAt(i);
            if (v.getHeight() == 0 && v instanceof Shelf || v.getBottom() > at) return i;
        }
        return Math.max(0, n - 1);
    }

    private void update() {
        int here = first(y), there = goal < 0 ? here : first(goal);
        // No topo o destaque ocupa quase tudo; rolando, cabem duas fileiras e o foco precisa achar a seguinte pronta.
        int ready = there + ((goal < 0 ? y : goal) > 0 ? 2 : 1);
        for (int i = 0; i < content.getChildCount(); i++) {
            if (!(content.getChildAt(i) instanceof Shelf)) continue;
            Shelf s = (Shelf) content.getChildAt(i);
            if (i >= there && i <= ready) s.fill(Integer.MAX_VALUE);
            if (near(i, here, 0) || near(i, there, 0)) s.setNear(true);
            else if (!near(i, here, SLACK) && !near(i, there, SLACK)) s.setNear(false);
        }
        Bg.UI.removeCallbacks(step);
        Bg.UI.postDelayed(step, PAUSE);
    }

    private static boolean near(int i, int at, int slack) { return i >= at - ABOVE - slack && i <= at + BELOW + slack; }

    /** Uns poucos cards por vez, das fileiras mais próximas para as mais distantes, só com a tela parada. */
    private final Runnable step = new Runnable() {
        @Override
        public void run() {
            long still = SystemClock.uptimeMillis() - moved;
            if (still < PAUSE) {
                Bg.UI.postDelayed(this, PAUSE - still);
                return;
            }
            int n = content.getChildCount(), at = first(y);
            for (int k = 0; k < n; k++) {
                View v = content.getChildAt((at + k) % n);
                if (!(v instanceof Shelf) || !((Shelf) v).fill(CHUNK)) continue;
                Bg.UI.postDelayed(this, STEP);
                return;
            }
        }
    };
}
