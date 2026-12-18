package com.lumen.holostv;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;

/**
 * DNS seguro (DNS-over-HTTPS, Cloudflare 1.1.1.1 e Google 8.8.8.8) para os servidores de filmes que o provedor
 * sorteia e que algumas operadoras bloqueiam no DNS delas. Só entra quando o DNS normal não acha o servidor:
 * segue os redirecionamentos do provedor, resolve cada servidor e devolve o endereço final pelo IP, com o
 * nome certo no cabeçalho Host (vídeo por http; https não pode trocar o nome pelo IP).
 */
public final class Doh {
    private Doh() {}

    private static final Map<String, String> CACHE = new HashMap<>();
    private static final String[] ENDPOINTS = {
        "https://1.1.1.1/dns-query?type=A&name=",
        "https://8.8.8.8/resolve?type=A&name=",
    };

    /** Resultado: url para tocar (talvez com IP) e o Host a mandar (null se não precisou). */
    public static final class Target {
        public final String url, host;
        Target(String url, String host) { this.url = url; this.host = host; }
    }

    /** IP do servidor: DNS normal primeiro; se não achar, DNS seguro. null se nenhum achou. */
    public static String ip(String host) {
        synchronized (CACHE) {
            String c = CACHE.get(host);
            if (c != null) return c;
        }
        try {
            InetAddress.getByName(host);
            return null; // o DNS normal resolve: não precisa
        } catch (UnknownHostException ignored) {
        }
        for (String ep : ENDPOINTS) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(ep + host).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setRequestProperty("Accept", "application/dns-json");
                String body;
                try (InputStream in = c.getInputStream()) { body = read(in); }
                c.disconnect();
                String found = firstA(body);
                if (found != null) {
                    synchronized (CACHE) { CACHE.put(host, found); }
                    return found;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /**
     * Segue até 6 redirecionamentos a partir de url, usando o DNS seguro onde o normal falhar.
     * Devolve null se nada precisou do DNS seguro (o player toca normalmente) ou se não deu para chegar.
     */
    public static Target follow(String url, String userAgent) {
        boolean used = false;
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            try {
                URL u = new URL(cur);
                String host = u.getHost();
                String ip = "http".equals(u.getProtocol()) ? ip(host) : null;
                URL target = ip == null ? u : new URL("http", ip, u.getPort(), u.getFile());
                HttpURLConnection c = (HttpURLConnection) target.openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                if (userAgent != null) c.setRequestProperty("User-Agent", userAgent);
                if (ip != null) c.setRequestProperty("Host", u.getPort() > 0 ? host + ":" + u.getPort() : host);
                c.setRequestProperty("Range", "bytes=0-0");
                int code = c.getResponseCode();
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (ip != null) used = true;
                if (code >= 300 && code < 400 && loc != null) {
                    cur = new URL(u, loc).toString();
                    continue;
                }
                if (!used) return null;
                return ip == null ? new Target(cur, null)
                        : new Target(target.toString(), u.getPort() > 0 ? host + ":" + u.getPort() : host);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /** O erro do player veio de um servidor que o DNS não achou? */
    public static boolean isDnsError(Throwable t) {
        for (int i = 0; t != null && i < 8; i++, t = t.getCause()) {
            if (t instanceof UnknownHostException) return true;
        }
        return false;
    }

    private static String read(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = in.read(b)) > 0 && out.size() < 65536) out.write(b, 0, n);
        return out.toString("UTF-8");
    }

    /** Primeiro registro A ("type":1) da resposta JSON do DoH. */
    static String firstA(String json) {
        try {
            org.json.JSONArray ans = new org.json.JSONObject(json).optJSONArray("Answer");
            if (ans == null) return null;
            for (int i = 0; i < ans.length(); i++) {
                org.json.JSONObject a = ans.getJSONObject(i);
                if (a.optInt("type") == 1) return a.optString("data", null);
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
