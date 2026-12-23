package com.lumen.holostv;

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
}
