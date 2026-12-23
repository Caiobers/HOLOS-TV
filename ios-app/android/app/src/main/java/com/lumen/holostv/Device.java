package com.lumen.holostv;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.BatteryManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

/**
 * Em que aparelho o app abriu: "tv" (controle remoto), "phone" (visual do iPhone) ou "tablet" (visual do iPad).
 * O JS lê o mesmo valor pela ponte HolosDevice (src/lib/device.js).
 */
final class Device {
    static final String TV = "tv", PHONE = "phone", TABLET = "tablet";
    /** Menor lado da tela, em dp, a partir do qual o Android considera o aparelho um tablet. */
    private static final int TABLET_DP = 600;

    private Device() {}

    static String kind(Context c) {
        return isTv(c) ? TV : smallestDp(c) >= TABLET_DP ? TABLET : PHONE;
    }

    static boolean isTv(Context c) {
        UiModeManager ui = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        if (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        PackageManager pm = c.getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) return true;
        // TV box com Android comum costuma dizer que tem tela de toque; o que ela não tem é bateria.
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && !b.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true);
    }

    /** Mede a tela inteira, não a janela: um tablet em tela dividida continua tablet. */
    @SuppressWarnings("deprecation")
    private static int smallestDp(Context c) {
        Display d = ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay();
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        return Math.round(Math.min(m.widthPixels, m.heightPixels) / m.density);
    }

    /** A TV fica sempre deitada; celular e tablet giram com o aparelho, como no iOS. */
    static void applyOrientation(Activity a, boolean tv) {
        a.setRequestedOrientation(tv ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }
}
