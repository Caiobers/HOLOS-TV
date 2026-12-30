package com.lumen.holostv;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Transmitir para a TV no celular e no tablet: acha o Holos TV das TVs da casa (_holostv._tcp), pede para ele tocar com
 * a conta da TV e vira o controle remoto. Mesmo comportamento do iPhone (HolosCast.swift), sem o Google Cast.
 * Tudo na thread principal, menos os pedidos HTTP.
 */
final class HolosCast {
    interface Done { void done(JSONObject json, String error); }
    interface Events {
        void devices(JSONArray list);
        void state(JSONObject st);
    }

    static final class Tv {
        final String id, name, host;
        final int port;
        Tv(String name, String host, int port) {
            this.id = "holos:" + name;
            this.name = name;
            this.host = host;
            this.port = port;
        }
        /** "Na TV Sala", sem repetir quando o nome já começa com TV ("TV Caio e Luana"). */
        String where() { return (name.matches("(?i)tv\\b.*") ? "Na " : "Na TV ") + name; }
    }

    /** Segundos sem resposta da TV até desistir (só com o app na tela). Ela pode ficar ocupada por um minuto. */
    private static final int GIVE_UP = 300;

    private static HolosCast one;

    static HolosCast get(Context c) {
        if (one == null) one = new HolosCast(c.getApplicationContext());
        return one;
    }

    final Handler main = new Handler(Looper.getMainLooper());
    private final Context app;
    private final ExecutorService net = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "holos-cast");
        t.setDaemon(true);
        return t;
    });
    Events events;

    private final Map<String, Tv> tvs = new TreeMap<>();
    private NsdManager.DiscoveryListener search;

    /** TV que este aparelho está controlando, ou null. */
    Tv current;
    String image = "", title = "";
    private JSONObject last = new JSONObject();
    private String sentId = "", ours = "";
    private boolean front = true, busy, seenPlaying;
    private int quiet, idle, asked, session;
    private double volWanted = -1;
    private boolean volBusy;
    private long volHold;

    private HolosCast(Context c) { app = c; }

    // ---------- descoberta ----------

    void browse() {
        if (search != null) return;
        NsdManager nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return;
        final NsdManager.DiscoveryListener l = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { main.post(() -> { if (search == this) search = null; }); }
            @Override public void onStopDiscoveryFailed(String t, int e) {}
            @Override public void onDiscoveryStarted(String t) {}
            @Override public void onDiscoveryStopped(String t) {}
            @Override public void onServiceFound(NsdServiceInfo s) { resolve(nsd, s, this, 0); }
            @Override public void onServiceLost(NsdServiceInfo s) {
                main.post(() -> {
                    if (tvs.remove("holos:" + s.getServiceName()) != null) tellDevices();
                });
            }
        };
        search = l;
        try {
            nsd.discoverServices("_holostv._tcp", NsdManager.PROTOCOL_DNS_SD, l);
        } catch (RuntimeException e) {
            search = null; // sem permissão de rede local ou serviço indisponível
        }
    }

    void stopBrowse() {
        NsdManager.DiscoveryListener l = search;
        search = null;
        if (l == null) return;
        try {
            ((NsdManager) app.getSystemService(Context.NSD_SERVICE)).stopServiceDiscovery(l);
        } catch (RuntimeException ignored) {
            // já tinha parado
        }
    }

    @SuppressWarnings("deprecation") // a troca só existe no Android 14+
    private void resolve(NsdManager nsd, NsdServiceInfo s, NsdManager.DiscoveryListener from, int tries) {
        try {
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo si, int e) {
                    // Só um resolve por vez em aparelhos antigos: tenta de novo em seguida.
                    if (e == NsdManager.FAILURE_ALREADY_ACTIVE && tries < 10)
                        main.postDelayed(() -> { if (search == from) resolve(nsd, s, from, tries + 1); }, 400);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo si) {
                    if (si.getHost() == null) return;
                    Tv tv = new Tv(si.getServiceName(), si.getHost().getHostAddress(), si.getPort());
                    main.post(() -> found(tv));
                }
            });
        } catch (RuntimeException ignored) {
            // a procura já parou
        }
    }

    void found(Tv tv) {
        tvs.put(tv.id, tv);
        tellDevices();
    }

    private void tellDevices() { if (events != null) events.devices(devices()); }

    JSONArray devices() {
        JSONArray a = new JSONArray();
        for (Tv t : tvs.values()) a.put(json(t));
        return a;
    }

    private static JSONObject json(Tv t) {
        JSONObject o = new JSONObject();
        put(o, "id", t.id);
        put(o, "name", t.name);
        put(o, "kind", "holos");
        put(o, "model", "");
        return o;
    }

    // ---------- transmitir ----------

    void play(String id, JSONObject body, String title, String image, double startAt, Done done) {
        Tv d = tvs.get(id);
        if (d == null) {
            done.done(null, "A TV não está mais na rede");
            return;
        }
        end(false);
        final int mine = ++session;
        request(d, "POST", "/play", body, 6000, (j, err) -> {
            if (mine != session) {
                done.done(null, "A transmissão foi trocada");
                return;
            }
            if (err == null && j != null && !j.optBoolean("ok", true)) err = j.optString("error", "A TV recusou");
            if (err != null) {
                done.done(null, err);
                return;
            }
            JSONObject s = new JSONObject();
            put(s, "state", "buffering");
            put(s, "position", startAt);
            begin(d, title, image, body.optString("id"), s);
            CastNotice.start(app, title);
            done.done(state(), null);
        });
    }

    /** Assume o controle do que a TV já está tocando, aberto nela ou por outro aparelho. */
    void join(String id, String image, Done done) {
        Tv d = tvs.get(id);
        if (d == null) {
            done.done(null, "A TV não está mais na rede");
            return;
        }
        final int mine = ++session;
        request(d, "GET", "/state", null, 6000, (j, err) -> {
            if (mine != session) {
                done.done(null, "A transmissão foi trocada");
                return;
            }
            if (err != null || j == null || !j.has("state")) {
                done.done(null, err != null ? err : "A TV não respondeu");
                return;
            }
            if (!active(j)) {
                done.done(null, "A TV não está passando nada agora");
                return;
            }
            end(false);
            begin(d, j.optString("title"), image, j.optString("id"), j);
            CastNotice.start(app, title);
            done.done(state(), null);
        });
    }

    private void begin(Tv d, String title, String image, String id, JSONObject st) {
        current = d;
        this.title = title == null ? "" : title;
        this.image = image == null ? "" : image;
        sentId = id;
        last = st;
        ours = "";
        quiet = idle = 0;
        busy = seenPlaying = false;
        volWanted = -1;
        volHold = 0;
        main.removeCallbacks(tick);
        main.postDelayed(tick, 1000);
    }

    void control(String action, double value) {
        Tv d = current;
        if (d == null) return;
        asked++;
        if ("volume".equals(action)) {
            volume(value);
            return;
        }
        send(d, action, value, null);
        CastNotice.sync(action, value);
        if ("stop".equals(action)) end(true);
    }

    static JSONObject command(String action, double value) {
        JSONObject o = new JSONObject();
        put(o, "action", action);
        put(o, "value", value);
        return o;
    }

    private void send(Tv d, String action, double value, Done done) {
        request(d, "POST", "/control", command(action, value), 6000, done == null ? (j, e) -> {} : done);
    }

    /** Arrastar o volume gera dezenas de valores: vai um pedido por vez, sempre com o mais novo. */
    private void volume(double v) {
        final Tv d = current;
        volWanted = v;
        put(last, "volume", v);
        if (volBusy) return;
        volBusy = true;
        send(d, "volume", v, (j, e) -> {
            volBusy = false;
            if (current == null || volWanted < 0) return;
            if (volWanted != v) {
                volume(volWanted);
                return;
            }
            volWanted = -1;
            volHold = SystemClock.elapsedRealtime() + 1500;
        });
    }

    JSONObject state() {
        JSONObject o = new JSONObject();
        if (current == null) return put(o, "active", false);
        merge(o, last);
        put(o, "active", true);
        put(o, "device", json(current));
        if (!o.has("title")) put(o, "title", title);
        return o;
    }

    /** Encerra o controle neste aparelho (a TV só para com o comando stop). tell: avisa a interface. */
    void end(boolean tell) {
        main.removeCallbacks(tick);
        if (current == null) return;
        JSONObject o = state();
        current = null;
        CastNotice.stop();
        if (!tell || events == null) return;
        put(o, "active", false);
        put(o, "ended", true);
        events.state(o);
    }

    private void emit(JSONObject extra) {
        if (current == null || events == null) return;
        JSONObject o = state();
        merge(o, extra);
        events.state(o);
    }

    // ---------- consulta ----------

    /** Fora da tela só o cartão da tela bloqueada consulta a TV (com a tela acesa). */
    void front(boolean on) {
        front = on;
        main.removeCallbacks(tick);
        if (!on || current == null) return;
        quiet = 0;
        tick();
    }

    private final Runnable tick = this::tick;

    private void tick() {
        main.removeCallbacks(tick);
        if (current == null || !front) return;
        main.postDelayed(tick, 1000);
        if (++quiet >= GIVE_UP) {
            end(true);
            return;
        }
        if (quiet == 8) emit(put(new JSONObject(), "waiting", true)); // o controle continua na tela, tentando
        if (idle > 0) idle++;
        if (busy) return; // uma consulta por vez: com a TV ocupada, pedidos empilhados só atrasariam a volta
        busy = true;
        final Tv d = current;
        final int n = asked;
        request(d, "GET", "/state", null, 6000, (j, err) -> {
            if (current != d) return;
            busy = false;
            if (j == null || err != null || !j.has("state")) return;
            quiet = 0;
            String st = j.optString("state");
            if ("idle".equals(st)) {
                JSONObject w = put(new JSONObject(), "waiting", false);
                if (!seenPlaying) {
                    emit(w);
                    return;
                }
                // Troca de episódio: o player continua aberto na TV. A versão antiga do app da TV não diz isso.
                if (idle == 0) idle = 1;
                if (idle > (!j.has("open") ? 30 : j.optBoolean("open") ? 180 : 4)) end(true);
                else emit(put(w, "state", "buffering"));
                return;
            }
            idle = 0;
            if ("playing".equals(st) || "paused".equals(st)) seenPlaying = true;
            if (n != asked) return; // resposta de antes de um comando não vale mais
            // Outro título começou na própria TV: a capa que temos não é a dele.
            String name = j.optString("title");
            if (j.optString("id").equals(sentId)) ours = name;
            else if (!ours.isEmpty() && !name.equals(ours)) image = "";
            if (volWanted >= 0) put(j, "volume", volWanted);
            else if (SystemClock.elapsedRealtime() < volHold && last.has("volume")) put(j, "volume", last.optDouble("volume"));
            put(j, "waiting", false);
            last = j;
            emit(j);
        });
    }

    /** A TV tem algo aberto no player. */
    static boolean active(JSONObject st) {
        String s = st.optString("state");
        return "playing".equals(s) || "paused".equals(s) || "buffering".equals(s);
    }

    // ---------- HTTP ----------

    void request(String id, String method, String path, JSONObject body, int timeout, Done done) {
        Tv d = tvs.get(id);
        if (d == null) done.done(null, "A TV não está na rede");
        else request(d, method, path, body, timeout, done);
    }

    private void request(Tv d, String method, String path, JSONObject body, int timeout, Done done) {
        net.execute(() -> {
            JSONObject j = null;
            String err = null;
            try {
                j = call(d, method, path, body, timeout);
            } catch (Exception e) {
                err = "A TV não respondeu";
            }
            if (j != null && j.has("httpError")) err = j.optString("error", "A TV respondeu com erro");
            final JSONObject fj = j;
            final String fe = err;
            main.post(() -> done.done(fj, fe));
        });
    }

    /** Fora da thread principal. */
    static JSONObject call(Tv d, String method, String path, JSONObject body, int timeout) throws Exception {
        String host = d.host.contains(":") ? "[" + d.host + "]" : d.host;
        HttpURLConnection h = (HttpURLConnection) new URL("http://" + host + ":" + d.port + path).openConnection();
        h.setConnectTimeout(Math.min(2500, timeout));
        h.setReadTimeout(timeout);
        h.setRequestProperty("Connection", "close");
        try {
            if (!"GET".equals(method)) {
                byte[] b = (body == null ? "{}" : body.toString()).getBytes("UTF-8");
                h.setRequestMethod(method);
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                h.setFixedLengthStreamingMode(b.length);
                try (OutputStream os = h.getOutputStream()) { os.write(b); }
            }
            boolean bad = h.getResponseCode() >= 400;
            try (InputStream in = bad ? h.getErrorStream() : h.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
                JSONObject o = bo.size() == 0 ? new JSONObject() : new JSONObject(bo.toString("UTF-8"));
                return bad ? put(o, "httpError", true) : o;
            }
        } finally {
            h.disconnect();
        }
    }

    private static JSONObject put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException ignored) {
            // número inválido: fica sem o campo
        }
        return o;
    }

    private static void merge(JSONObject to, JSONObject from) {
        for (Iterator<String> i = from.keys(); i.hasNext(); ) {
            String k = i.next();
            put(to, k, from.opt(k));
        }
    }
}
