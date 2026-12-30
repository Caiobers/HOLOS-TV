package com.lumen.play.util;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import com.lumen.play.data.Media;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * "Transmitir para a TV" do celular: acha o Holos TV das TVs da casa (NSD _holostv._tcp) e pede para a TV tocar
 * o título com a conta dela (protocolo v1, o mesmo do iPad). O vídeo não passa pelo celular.
 */
public final class CastClient {
    private CastClient() {}

    public static final class Tv {
        public final String name, host;
        public final int port;
        Tv(String name, String host, int port) { this.name = name; this.host = host; this.port = port; }
        /** "Na TV Sala", sem repetir quando o nome já começa com TV ("TV Caio e Luana"). */
        public String where() { return (name.matches("(?i)tv\\b.*") ? "Na " : "Na TV ") + name; }
        /** O mesmo aparelho, mesmo achado de novo na rede. */
        public boolean same(Tv t) { return t != null && host.equals(t.host) && port == t.port; }
        String base() { return "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + port; }
    }

    public interface Listener { void found(List<Tv> tvs); }

    /** TV escolhida na última transmissão (para o controle continuar enquanto o app está aberto). */
    public static Tv current;
    /** Capa do último título mandado (o controle mostra). */
    public static String lastPoster;

    /** Larga o controle: a TV continua passando e o próximo título escolhido toca aqui. */
    public static void leave() {
        current = null;
        CastNow.clear();
        CastNotice.stop();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Procura TVs até {@link #stop}. O listener roda na thread principal, a cada TV encontrada. */
    public static Runnable discover(Context ctx, Listener l) {
        final Context c = ctx.getApplicationContext();
        final NsdManager nsd = (NsdManager) c.getSystemService(Context.NSD_SERVICE);
        final List<Tv> tvs = new ArrayList<>();
        final boolean[] stopped = {false};
        final NsdManager.DiscoveryListener dl = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) {}
            @Override public void onStopDiscoveryFailed(String t, int e) {}
            @Override public void onDiscoveryStarted(String t) {}
            @Override public void onDiscoveryStopped(String t) {}
            @Override public void onServiceLost(NsdServiceInfo s) {}

            @Override
            public void onServiceFound(NsdServiceInfo s) {
                if (stopped[0]) return;
                resolve(nsd, s, tvs, l, stopped);
            }
        };
        try {
            nsd.discoverServices("_holostv._tcp", NsdManager.PROTOCOL_DNS_SD, dl);
        } catch (RuntimeException e) {
            return () -> {};
        }
        return () -> {
            if (stopped[0]) return;
            stopped[0] = true;
            try { nsd.stopServiceDiscovery(dl); } catch (RuntimeException ignored) { }
        };
    }

    private static void resolve(NsdManager nsd, NsdServiceInfo s, List<Tv> tvs, Listener l, boolean[] stopped) {
        try {
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo si, int e) {
                    // Só um resolve por vez em aparelhos antigos: tenta de novo em seguida.
                    if (e == NsdManager.FAILURE_ALREADY_ACTIVE && !stopped[0]) MAIN.postDelayed(() -> resolve(nsd, s, tvs, l, stopped), 400);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo si) {
                    if (si.getHost() == null) return;
                    Tv tv = new Tv(si.getServiceName(), si.getHost().getHostAddress(), si.getPort());
                    MAIN.post(() -> {
                        if (stopped[0]) return;
                        for (Tv t : tvs) if (t.host.equals(tv.host) && t.port == tv.port) return;
                        tvs.add(tv);
                        l.found(new ArrayList<>(tvs));
                    });
                }
            });
        } catch (RuntimeException ignored) {
            // descoberta já parou
        }
    }

    /** Corpo do /play para um filme, episódio ou canal desta conta (só listas Xtream). null se não dá. */
    public static JSONObject playBody(Media m, long startMs) {
        if (m == null || m.skey == null || !m.skey.startsWith("x:")) return null;
        try {
            JSONObject o = new JSONObject();
            String[] p = m.skey.split(":", 3);
            if (p.length < 3) return null;
            String kind = "vod".equals(p[1]) ? "movie" : "episode".equals(p[1]) ? "episode" : "live".equals(p[1]) ? "live" : null;
            if (kind == null) return null;
            o.put("kind", kind);
            o.put("id", p[2]);
            if (m.url != null && !m.url.startsWith("file:")) {
                String last = android.net.Uri.parse(m.url).getLastPathSegment();
                int d = last == null ? -1 : last.lastIndexOf('.');
                if (d > 0) o.put("ext", last.substring(d + 1));
            }
            o.put("title", m.title == null ? "" : m.title);
            o.put("startAt", startMs / 1000.0);
            if (m.poster != null && m.poster.startsWith("http")) o.put("img", m.poster);
            if ("episode".equals(kind)) {
                if (m.parent != null) o.put("seriesId", m.parent);
                o.put("seriesName", m.title == null ? "" : m.title);
                if (m.subtitle != null) o.put("epTitle", m.subtitle);
            }
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    /** Chamada HTTP à TV (fora da thread principal). */
    public static JSONObject call(Tv tv, String path, JSONObject body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(tv.base() + path).openConnection();
        h.setConnectTimeout(2500);
        h.setReadTimeout(4000);
        h.setRequestProperty("Connection", "close");
        if (body != null) {
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] b = body.toString().getBytes("UTF-8");
            h.setFixedLengthStreamingMode(b.length);
            try (OutputStream os = h.getOutputStream()) { os.write(b); }
        }
        try (InputStream in = h.getResponseCode() >= 400 ? h.getErrorStream() : h.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new JSONObject(bo.toString("UTF-8"));
        } finally {
            h.disconnect();
        }
    }

    public static JSONObject control(Tv tv, String action, double value) throws Exception {
        JSONObject o = new JSONObject();
        o.put("action", action);
        o.put("value", value);
        return call(tv, "/control", o);
    }
}
