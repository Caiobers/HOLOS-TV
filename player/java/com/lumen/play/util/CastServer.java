package com.lumen.play.util;

import android.content.Context;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.lumen.play.PlayerActivity;
import com.lumen.play.data.Db;
import com.lumen.play.data.Media;
import com.lumen.play.data.Store;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Recebe "transmitir" do Holos TV do iPad (protocolo v1, /mnt/project-files/dev/holos-cast-protocolo.md):
 * anuncia _holostv._tcp na porta 8765 e responde /info, /play, /state e /control em HTTP simples.
 * O iPad não manda vídeo: só diz o que tocar (ids do mesmo provedor) e controla; a TV toca com a conta dela.
 * Nada de usuário/senha sai daqui: as respostas só têm título, tempos e estado.
 * Roda enquanto o app está aberto (MainActivity liga e desliga).
 */
public final class CastServer {
    public static final int PORT = 8765;
    public static final String TYPE = "_holostv._tcp";

    private static CastServer instance;
    /** Telas do app visíveis agora (o Android não deixa abrir o player com o app em segundo plano). */
    private static int visible;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ServerSocket server;
    private Thread thread;
    private NsdManager nsd;
    private NsdManager.RegistrationListener reg;

    private CastServer(Context c) { app = c.getApplicationContext(); }

    public static synchronized void start(Context c) {
        if (instance != null) return;
        instance = new CastServer(c);
        instance.open();
    }

    public static synchronized void stop() {
        if (instance == null) return;
        instance.close();
        instance = null;
    }

    public static void onVisible(boolean on) { visible = Math.max(0, visible + (on ? 1 : -1)); }

    /** O app está na frente agora (dá para mostrar o código de parear). */
    public static boolean isVisible() { return visible > 0; }

    public static String deviceName(Context c) {
        String n = null;
        try {
            n = android.provider.Settings.Global.getString(c.getContentResolver(), "device_name");
        } catch (Exception ignored) { }
        if (n == null || n.trim().isEmpty()) n = android.os.Build.MODEL;
        return n == null ? "TV" : n.trim();
    }

    /**
     * Pedidos do celular em threads só deles. No Bg eles esperavam o banco: enquanto o catálogo era atualizado
     * (até um minuto), a TV não respondia, o iPhone desistia do controle e o volume chegava todo de uma vez.
     */
    private static final java.util.concurrent.ExecutorService CALLS = new java.util.concurrent.ThreadPoolExecutor(
            0, 8, 30, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>(), r -> {
        Thread t = new Thread(r, "cast-call");
        t.setDaemon(true);
        return t;
    });

    private void open() {
        thread = new Thread(() -> {
            try {
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(PORT));
                main.post(this::register);
                while (!server.isClosed()) {
                    Socket s = server.accept();
                    try {
                        CALLS.execute(() -> handle(s));
                    } catch (java.util.concurrent.RejectedExecutionException e) {
                        s.close(); // pedidos demais ao mesmo tempo: o celular tenta de novo
                    }
                }
            } catch (IOException e) {
                android.util.Log.w("HolosCast", "servidor parou: " + e.getClass().getSimpleName());
            }
        }, "HolosCast");
        thread.setDaemon(true);
        thread.start();
    }

    private void register() {
        try {
            NsdServiceInfo si = new NsdServiceInfo();
            si.setServiceName(deviceName(app));
            si.setServiceType(TYPE);
            si.setPort(PORT);
            si.setAttribute("v", "1");
            nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
            reg = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int code) { android.util.Log.w("HolosCast", "nsd falhou " + code); }
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int code) { }
                @Override public void onServiceRegistered(NsdServiceInfo s) { android.util.Log.i("HolosCast", "anunciado como " + s.getServiceName()); }
                @Override public void onServiceUnregistered(NsdServiceInfo s) { }
            };
            nsd.registerService(si, NsdManager.PROTOCOL_DNS_SD, reg);
        } catch (Exception e) {
            android.util.Log.w("HolosCast", "nsd: " + e.getClass().getSimpleName());
            reg = null;
        }
    }

    private void close() {
        try {
            if (nsd != null && reg != null) nsd.unregisterService(reg);
        } catch (Exception ignored) { }
        reg = null;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) { }
    }

    // ---------- HTTP ----------

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            String line = readLine(in);
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], path = parts[1];
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            int len = 0;
            String h;
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                int k = h.indexOf(':');
                if (k > 0 && h.substring(0, k).trim().equalsIgnoreCase("content-length")) {
                    try { len = Integer.parseInt(h.substring(k + 1).trim()); } catch (NumberFormatException ignored) { }
                }
            }
            // A sincronização com o iPad manda a Minha Lista e o histórico de todas as pessoas de uma vez.
            len = Math.max(0, Math.min(len, path.startsWith("/sync") ? 8 * 1024 * 1024 : 64 * 1024));
            byte[] body = new byte[len];
            int off = 0;
            while (off < len) {
                int r = in.read(body, off, len - off);
                if (r < 0) break;
                off += r;
            }
            JSONObject req = new JSONObject();
            if (off > 0) {
                try { req = new JSONObject(new String(body, 0, off, StandardCharsets.UTF_8)); } catch (Exception ignored) { }
            }
            int code = 200;
            JSONObject res;
            if ("OPTIONS".equals(method)) res = null;
            else if ("GET".equals(method) && "/info".equals(path)) res = info();
            else if ("POST".equals(method) && "/play".equals(path)) res = play(req);
            else if ("GET".equals(method) && "/state".equals(path)) res = onMain(this::state);
            else if ("POST".equals(method) && path.startsWith("/sync")) res = LanSync.handle(app, path, req);
            else if ("POST".equals(method) && "/control".equals(path)) {
                final JSONObject r = req;
                res = onMain(() -> control(r));
            } else {
                code = 404;
                res = err("rota desconhecida");
            }
            write(sock.getOutputStream(), code, res);
        } catch (Exception e) {
            android.util.Log.w("HolosCast", "pedido: " + e.getClass().getSimpleName());
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) throw new IOException("linha longa");
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void write(OutputStream out, int code, JSONObject res) throws IOException {
        byte[] body = res == null ? new byte[0] : res.toString().getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + (code == 200 ? " OK" : " Not Found") + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static JSONObject err(String msg) {
        JSONObject o = new JSONObject();
        try { o.put("ok", false).put("error", msg); } catch (Exception ignored) { }
        return o;
    }

    private static JSONObject ok() {
        JSONObject o = new JSONObject();
        try { o.put("ok", true); } catch (Exception ignored) { }
        return o;
    }

    private interface Job { JSONObject run() throws Exception; }

    /** O player só pode ser mexido na thread principal: roda lá e espera até 1,5 s. */
    private JSONObject onMain(Job j) {
        AtomicReference<JSONObject> out = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        main.post(() -> {
            try { out.set(j.run()); } catch (Exception e) { out.set(err("falhou")); }
            done.countDown();
        });
        try { done.await(1500, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        return out.get() != null ? out.get() : err("a TV demorou para responder");
    }

    // ---------- rotas ----------

    private JSONObject info() throws Exception {
        return new JSONObject().put("app", "holos").put("v", 1).put("name", deviceName(app)).put("id", LanSync.tvId(app)).put("sync", 1)
                .put("ready", Store.XTREAM.equals(Store.type(app)) && !Store.server(app).isEmpty());
    }

    private JSONObject play(JSONObject r) throws Exception {
        if (!Store.XTREAM.equals(Store.type(app)) || Store.server(app).isEmpty()) return err("A TV não tem uma conta configurada.");
        String kind = r.optString("kind"), id = r.optString("id").trim(), ext = r.optString("ext", "").trim();
        if (id.isEmpty() || !id.matches("[0-9A-Za-z_-]+")) return err("id inválido");
        if (!ext.matches("[0-9A-Za-z]{0,6}")) ext = "";
        if (visible == 0) return err("Abra o Holos TV na TV para transmitir.");
        long startMs = Math.max(0, (long) (r.optDouble("startAt", 0) * 1000));
        Intent i;
        if ("live".equals(kind)) {
            long[] ref = Db.get(app).liveRef("x:live:" + id);
            if (ref == null) return err("Canal não encontrado na lista da TV.");
            i = PlayerActivity.live(app, Db.get(app).liveCid("x:live:" + id), ref[0]);
        } else if ("movie".equals(kind) || "episode".equals(kind)) {
            boolean ep = "episode".equals(kind);
            String base = Store.server(app) + (ep ? "/series/" : "/movie/") + Uri.encode(Store.user(app)) + "/" + Uri.encode(Store.pass(app)) + "/";
            String skey = ep ? "x:episode:" + id : "x:vod:" + id;
            String title = r.optString("title", "");
            Media m = new Media(Media.MOVIE, 0, title);
            if (!ep) {
                Media known = Db.get(app).itemByKey(skey);
                if (known != null) {
                    if (title.isEmpty()) m.title = known.title;
                    m.poster = known.poster;
                    if (ext.isEmpty() && known.url != null) {
                        int dot = known.url.lastIndexOf('.');
                        if (dot > 0) ext = known.url.substring(dot + 1);
                    }
                }
            }
            m.url = base + id + "." + (ext.isEmpty() ? "mp4" : ext);
            m.skey = skey;
            m.dbKind = ep ? Db.EPISODE : Db.VOD;
            if (r.optString("img", "").startsWith("http")) m.poster = r.optString("img");
            if (ep) {
                String sn = r.optString("seriesName", "");
                int se = r.optInt("season", 0), en = r.optInt("episode", 0);
                if (!sn.isEmpty()) m.title = sn;
                m.subtitle = (se > 0 ? "T" + se + " · " : "") + (en > 0 ? "E" + en : "")
                        + (r.optString("epTitle", "").isEmpty() ? "" : "  " + r.optString("epTitle"));
                String sid = r.optString("seriesId", "");
                if (sid.matches("[0-9A-Za-z_-]+")) m.parent = sid;
            }
            if (m.title == null || m.title.isEmpty()) m.title = "Holos TV";
            i = PlayerActivity.vod(app, m).putExtra(PlayerActivity.EXTRA_START, startMs);
        } else {
            return err("tipo desconhecido");
        }
        i.putExtra(PlayerActivity.EXTRA_USER, com.lumen.play.data.Users.from(app, r.optJSONObject("person"), LanSync.tvId(app)));
        i.putExtra(PlayerActivity.EXTRA_CAST_KIND, kind).putExtra(PlayerActivity.EXTRA_CAST_ID, id);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final Intent fi = i;
        main.post(() -> app.startActivity(fi));
        return ok();
    }

    private JSONObject state() throws Exception {
        JSONObject o = PlayerActivity.castState();
        android.media.AudioManager am = (android.media.AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        o.put("volume", max <= 0 ? 0 : am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / (double) max);
        o.put("volumeMax", max); // quantos degraus a TV tem: o celular anda de um em um
        return o;
    }

    private JSONObject control(JSONObject r) throws Exception {
        String a = r.optString("action");
        if ("volume".equals(a)) {
            android.media.AudioManager am = (android.media.AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            double v = Math.max(0, Math.min(1, r.optDouble("value", 0.5)));
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (int) Math.round(v * max), android.media.AudioManager.FLAG_SHOW_UI);
            return ok();
        }
        return PlayerActivity.castControl(a, r.optDouble("value", 0)) ? ok() : err("nada tocando na TV");
    }
}
