package com.lumen.holostv;

import android.view.HapticFeedbackConstants;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.net.HttpURLConnection;
import java.net.URL;

/** NativePlayer no Android: play (Media3), check (segue redirecionamentos), probe e haptic. */
@CapacitorPlugin(name = "NativePlayer")
public class NativePlayerPlugin extends Plugin {
    @PluginMethod
    public void play(PluginCall call) {
        if (call.getString("url") == null) { call.reject("Sem endereço do vídeo"); return; }
        PlayerActivity.progress = (pos, dur) -> notifyListeners("progress", PlayerCalls.progress(pos, dur));
        startActivityForResult(call, PlayerCalls.intent(this, call), "done");
    }

    @ActivityCallback
    private void done(PluginCall call, ActivityResult r) { PlayerCalls.result(call, r); }

    /** Vibração leve dos toques (a TV não tem). */
    @PluginMethod
    public void haptic(PluginCall call) {
        String style = call.getString("style", "light");
        getActivity().runOnUiThread(() -> getBridge().getWebView().performHapticFeedback(
                "light".equals(style) ? HapticFeedbackConstants.KEYBOARD_TAP : HapticFeedbackConstants.LONG_PRESS));
        call.resolve();
    }

    @PluginMethod
    public void probe(PluginCall call) {
        final String url = call.getString("url");
        new Thread(() -> {
            try {
                int code = open(url, "VLC/3.0.20 LibVLC/3.0.20", true).getResponseCode();
                if (code >= 400) call.reject("HTTP " + code); else call.resolve(new JSObject().put("ok", true));
            } catch (Exception e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        }, "probe").start();
    }

    @PluginMethod
    public void check(PluginCall call) {
        final String url = call.getString("url");
        new Thread(() -> {
            try {
                String cur = url;
                int code = 0;
                for (int i = 0; i < 6; i++) {
                    HttpURLConnection c = open(cur, "VLC/3.0.20 LibVLC/3.0.20", false);
                    code = c.getResponseCode();
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (code >= 300 && code < 400 && loc != null) cur = new URL(new URL(cur), loc).toString();
                    else break;
                }
                JSObject o = new JSObject();
                o.put("final", cur);
                o.put("status", code);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        }, "check").start();
    }

    private static HttpURLConnection open(String url, String ua, boolean follow) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(follow);
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", ua);
        c.setRequestProperty("Range", "bytes=0-1");
        return c;
    }
}
