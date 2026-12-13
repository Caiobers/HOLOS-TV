package com.lumen.play.util;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.util.DisplayMetrics;
import android.view.View;

/**
 * TV ou celular/tablet. Na TV nada muda. No celular o app usa a mesma interface, em paisagem, com a escala
 * ajustada para caber na tela (o layout foi desenhado para 960×540 dp), toque além do controle remoto,
 * Downloads e "Transmitir para a TV".
 */
public final class Device {
    private Device() {}

    private static Boolean tv;

    public static boolean isTv(Context c) {
        if (tv == null) {
            Context a = c.getApplicationContext() != null ? c.getApplicationContext() : c;
            UiModeManager ui = (UiModeManager) a.getSystemService(Context.UI_MODE_SERVICE);
            boolean t = ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
            PackageManager pm = a.getPackageManager();
            if (!t && pm != null) t = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                    || !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
            tv = t;
        }
        return tv;
    }

    public static boolean isMobile(Context c) { return !isTv(c); }

    /** Só para testes. */
    public static void force(Boolean isTv) { tv = isTv; }

    /**
     * Celular/tablet: contexto com a densidade que faz a tela ter pelo menos 960×540 dp em paisagem.
     * Na TV devolve o próprio contexto.
     */
    public static Context scaled(Context base) {
        if (isTv(base)) return base;
        DisplayMetrics dm = base.getResources().getDisplayMetrics();
        int lo = Math.min(dm.widthPixels, dm.heightPixels), hi = Math.max(dm.widthPixels, dm.heightPixels);
        float d = Math.min(lo / 540f, hi / 960f);
        if (d <= 0) return base;
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.densityDpi = Math.max(80, Math.round(d * 160));
        cfg.fontScale = 1f; // letra grande do sistema estouraria os cards
        cfg.screenWidthDp = Math.round(hi / d);
        cfg.screenHeightDp = Math.round(lo / d);
        cfg.smallestScreenWidthDp = cfg.screenHeightDp;
        return base.createConfigurationContext(cfg);
    }

    /** Celular: tela cheia, sem barras do sistema (voltam com um gesto na borda). */
    @SuppressWarnings("deprecation")
    public static void immersive(Activity a) {
        if (isTv(a)) return;
        View d = a.getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            a.getWindow().getAttributes().layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
    }
}
