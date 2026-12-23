package com.lumen.holostv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

/** VlcPlayer no Android: mesma API do iPad (play/stop/proxy), tocando no Media3. */
@CapacitorPlugin(name = "VlcPlayer")
public class VlcPlayerPlugin extends Plugin {
    @PluginMethod
    public void play(PluginCall call) {
        if (call.getString("url") == null) { call.reject("Sem endereço do vídeo"); return; }
        PlayerActivity.progress = (pos, dur) -> notifyListeners("progress", PlayerCalls.progress(pos, dur));
        startActivityForResult(call, PlayerCalls.intent(this, call), "done");
    }

    @ActivityCallback
    private void done(PluginCall call, ActivityResult r) { PlayerCalls.result(call, r); }

    @PluginMethod
    public void stop(PluginCall call) {
        PlayerActivity p = PlayerActivity.current;
        if (p != null) p.close();
        call.resolve();
    }

    /** No iPad o proxy contorna o DNS bloqueado; aqui o player faz isso sozinho (Doh), então devolve o mesmo link. */
    @PluginMethod
    public void proxy(PluginCall call) {
        JSObject o = new JSObject();
        o.put("url", call.getString("url"));
        call.resolve(o);
    }

    /** { url, userAgent } → { duration } em segundos. Lê só o cabeçalho do vídeo, sem tocar. */
    @PluginMethod
    public void duration(PluginCall call) {
        String url = call.getString("url");
        if (url == null) { call.reject("Sem endereço do vídeo"); return; }
        String ua = call.getString("userAgent", "VLC/3.0.20 LibVLC/3.0.20");
        getActivity().runOnUiThread(() -> DurationReader.read(getContext().getApplicationContext(), url, ua, sec -> {
            if (sec > 0) call.resolve(new JSObject().put("duration", sec)); else call.reject("Sem duração");
        }));
    }

    @PluginMethod
    public void cancelDuration(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            DurationReader.cancel();
            call.resolve();
        });
    }

    /** { wifi }: há internet por uma rede sem limite de dados (Wi-Fi ou cabo, não a do celular). */
    @PluginMethod
    public void network(PluginCall call) {
        ConnectivityManager cm = (ConnectivityManager) getContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities n = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        call.resolve(new JSObject().put("wifi", n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)));
    }
}
