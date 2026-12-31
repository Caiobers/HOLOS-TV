package com.lumen.holostv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** VlcPlayer no Android: mesma API do iPad (play/stop/proxy), tocando no Media3. */
@CapacitorPlugin(name = "VlcPlayer", permissions = @Permission(alias = "lan", strings = {"android.permission.ACCESS_LOCAL_NETWORK"}))
public class VlcPlayerPlugin extends Plugin {
    // ---------- transmitir para a TV (HolosCast) ----------

    private HolosCast cast() {
        HolosCast c = HolosCast.get(getContext());
        c.events = new HolosCast.Events() {
            @Override public void devices(JSONArray list) { notifyListeners("castDevices", obj("devices", list)); }
            @Override public void state(JSONObject st) { notifyListeners("castState", js(st)); }
        };
        return c;
    }

    private static JSObject obj(String k, Object v) {
        JSObject o = new JSObject();
        o.put(k, v);
        return o;
    }

    private static JSObject js(JSONObject o) {
        try {
            return JSObject.fromJSONObject(o);
        } catch (JSONException e) {
            return new JSObject();
        }
    }

    private void ui(Runnable r) { getActivity().runOnUiThread(r); }

    private static void answer(PluginCall call, JSONObject j, String err) {
        if (err != null || j == null) call.reject(err != null ? err : "A TV não respondeu");
        else call.resolve(js(j));
    }

    /** Procura TVs na rede; a lista chega no evento "castDevices" (e volta na hora com as já achadas). */
    @PluginMethod
    public void castBrowse(PluginCall call) {
        // Android 17: falar com aparelhos da rede de casa precisa da permissão da pessoa.
        if (android.os.Build.VERSION.SDK_INT >= 37 && getPermissionState("lan") != PermissionState.GRANTED) requestPermissionForAlias("lan", call, "lanAnswer");
        else search(call);
    }

    @PermissionCallback
    private void lanAnswer(PluginCall call) { search(call); }

    private void search(PluginCall call) {
        ui(() -> {
            HolosCast c = cast();
            c.browse();
            call.resolve(obj("devices", c.devices()));
        });
    }

    @PluginMethod
    public void castStopBrowse(PluginCall call) {
        ui(() -> {
            cast().stopBrowse();
            call.resolve();
        });
    }

    /** { device, title, image, startAt, holos: corpo do /play } */
    @PluginMethod
    public void castPlay(PluginCall call) {
        String id = call.getString("device");
        JSObject body = call.getObject("holos");
        if (id == null || body == null) { call.reject("Escolha uma TV"); return; }
        double at = call.getDouble("startAt", 0d);
        ui(() -> cast().play(id, body, call.getString("title", ""), call.getString("image", ""), at, (j, e) -> answer(call, j, e)));
    }

    /** { action: play|pause|seek|stop|volume, value } */
    @PluginMethod
    public void castControl(PluginCall call) {
        ui(() -> {
            cast().control(call.getString("action", ""), call.getDouble("value", 0d));
            call.resolve();
        });
    }

    @PluginMethod
    public void castState(PluginCall call) { ui(() -> call.resolve(js(cast().state()))); }

    @PluginMethod
    public void castEnd(PluginCall call) {
        ui(() -> {
            cast().control("stop", 0);
            call.resolve();
        });
    }

    /** Controla o que a TV já está tocando. { device, image } → estado */
    @PluginMethod
    public void castJoin(PluginCall call) {
        String id = call.getString("device");
        if (id == null) { call.reject("Escolha uma TV"); return; }
        ui(() -> cast().join(id, call.getString("image", ""), (j, e) -> answer(call, j, e)));
    }

    /** Larga o controle sem parar a TV. */
    @PluginMethod
    public void castLeave(PluginCall call) {
        ui(() -> {
            cast().end(false);
            call.resolve();
        });
    }

    /** { device, path, method, body, timeout } → resposta da TV */
    @PluginMethod
    public void syncRequest(PluginCall call) {
        String id = call.getString("device"), path = call.getString("path");
        if (id == null || path == null) { call.reject("faltou a TV"); return; }
        int ms = (int) (call.getDouble("timeout", 15d) * 1000);
        ui(() -> cast().request(id, call.getString("method", "POST"), path, call.getObject("body"), ms, (j, e) -> answer(call, j, e)));
    }

    @Override protected void handleOnResume() { HolosCast.get(getContext()).front(true); }
    @Override protected void handleOnPause() { HolosCast.get(getContext()).front(false); }

    // ---------- player ----------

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
