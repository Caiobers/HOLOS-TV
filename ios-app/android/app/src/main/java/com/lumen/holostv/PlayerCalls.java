package com.lumen.holostv;

import android.content.Intent;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;

/** O que VlcPlayer e NativePlayer têm em comum no Android: os dois abrem o mesmo PlayerActivity (Media3). */
final class PlayerCalls {
    private PlayerCalls() {}

    static Intent intent(Plugin p, PluginCall call) {
        String url = call.getString("url");
        Intent i = new Intent(p.getContext(), PlayerActivity.class);
        i.putExtra("url", url);
        i.putExtra("title", call.getString("title", ""));
        Double at = call.getDouble("startAt");
        i.putExtra("startAt", at == null ? 0d : at);
        i.putExtra("live", Boolean.TRUE.equals(call.getBoolean("live", false)));
        String ua = call.getString("userAgent");
        if (ua == null) {
            String u = call.getString("ua", "vlc");
            ua = "none".equals(u) ? "" : "safari".equals(u) ? "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Safari/537.36" : null;
        }
        if (ua != null) i.putExtra("ua", ua);
        i.putExtra("upNext", call.getString("upNext"));
        Integer s = call.getInt("upNextSec");
        i.putExtra("upNextSec", s == null || s <= 0 ? 10 : s);
        i.putExtra("upNextSeries", call.getString("upNextSeries"));
        i.putExtra("idleMin", num(call, "idleMin", 0));
        i.putExtra("subSize", num(call, "subSize", 0));
        i.putExtra("subColor", num(call, "subColor", 0xFFFFFF));
        i.putExtra("audioLang", call.getString("audioLang"));
        return i;
    }

    private static int num(PluginCall call, String key, int def) {
        Integer v = call.getInt(key);
        return v == null ? def : v;
    }

    static void result(PluginCall call, ActivityResult r) {
        PlayerActivity.progress = null;
        if (call == null) return;
        Intent d = r.getData();
        if (d == null) {
            call.reject("O player fechou");
            return;
        }
        String err = d.getStringExtra("error");
        if (err != null) {
            call.reject(err);
            return;
        }
        JSObject o = new JSObject();
        o.put("position", d.getDoubleExtra("position", 0));
        o.put("duration", d.getDoubleExtra("duration", 0));
        o.put("ended", d.getBooleanExtra("ended", false));
        o.put("next", d.getBooleanExtra("next", false));
        o.put("noNext", d.getBooleanExtra("noNext", false));
        o.put("engine", "exo");
        call.resolve(o);
    }

    static JSObject progress(double pos, double dur) {
        JSObject o = new JSObject();
        o.put("position", pos);
        o.put("duration", dur);
        return o;
    }
}
