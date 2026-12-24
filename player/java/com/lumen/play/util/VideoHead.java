package com.lumen.play.util;

import android.media.MediaDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lê só os trechos do vídeo que dizem a duração (o cabeçalho e, em alguns MP4, o fim do arquivo). A conexão é nossa,
 * e não do sistema, para poder ser cortada na hora em que o player precisar dela: muitas contas só aceitam uma.
 */
final class VideoHead extends MediaDataSource {
    /** Limites por vídeo: um arquivo estranho não pode baixar o filme inteiro nem prender a fila. */
    private static final long MAX_BYTES = 24L << 20, MAX_MS = 25_000;
    /** Pulo curto para a frente: lê e descarta, em vez de abrir outra conexão. */
    private static final int SKIP = 256 << 10;

    private final String url, ua;
    private final long deadline = System.currentTimeMillis() + MAX_MS;
    private final byte[] buf = new byte[64 << 10];
    private long bufAt, size = -1, at, total;
    private int bufLen;
    private volatile HttpURLConnection conn;
    private InputStream in;
    private volatile boolean cancelled;
    /** Última resposta do servidor (0 = não respondeu). */
    volatile int status;

    VideoHead(String url, String ua) {
        this.url = url;
        this.ua = ua;
    }

    /** Abre a conexão (o tamanho do arquivo precisa ser conhecido antes da leitura). */
    void connect() throws IOException { open(0); }

    private void open(long from) throws IOException {
        disconnect();
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            if (cancelled) throw new IOException("cancelado");
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            conn = c;
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false);
            if (ua != null) c.setRequestProperty("User-Agent", ua);
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Range", "bytes=" + from + "-");
            int code = c.getResponseCode();
            status = code;
            String to = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && to != null) {
                u = new URL(new URL(u), to).toString();
                c.disconnect();
                continue;
            }
            if (code != 206 && (code != 200 || from > 0)) throw new IOException("HTTP " + code);
            if (size < 0) {
                String r = c.getHeaderField("Content-Range"); // bytes 0-99/1234
                int k = r == null ? -1 : r.lastIndexOf('/');
                try {
                    size = k >= 0 ? Long.parseLong(r.substring(k + 1).trim()) : c.getContentLengthLong();
                } catch (NumberFormatException e) {
                    size = -1;
                }
            }
            in = c.getInputStream();
            at = from;
            return;
        }
        throw new IOException("redirecionamentos demais");
    }

    @Override
    public synchronized int readAt(long pos, byte[] out, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (size >= 0 && pos >= size) return -1;
        if (pos < bufAt || pos >= bufAt + bufLen) {
            if (!fill(pos)) return -1;
        }
        int k = (int) Math.min(len, bufAt + bufLen - pos);
        System.arraycopy(buf, (int) (pos - bufAt), out, off, k);
        return k;
    }

    private boolean fill(long pos) throws IOException {
        if (cancelled || total > MAX_BYTES || System.currentTimeMillis() > deadline) throw new IOException("interrompido");
        if (in == null || pos < at || pos - at > SKIP) open(pos);
        bufLen = 0;
        while (at < pos) {
            int k = in.read(buf, 0, (int) Math.min(buf.length, pos - at));
            if (k < 0) return false;
            at += k;
            total += k;
        }
        int k = in.read(buf, 0, buf.length);
        if (k <= 0) return false;
        bufAt = pos;
        bufLen = k;
        at += k;
        total += k;
        return true;
    }

    @Override public long getSize() { return size; }

    /** Corta a leitura em curso. Pode ser chamado de outra thread (nunca da principal: fecha a conexão). */
    void cancel() {
        cancelled = true;
        disconnect();
    }

    private void disconnect() {
        HttpURLConnection c = conn;
        conn = null;
        if (c != null) c.disconnect();
    }

    @Override public void close() { cancel(); }
}
