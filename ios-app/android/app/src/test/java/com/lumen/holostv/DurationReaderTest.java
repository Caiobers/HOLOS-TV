package com.lumen.holostv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Tempo dos episódios lido do cabeçalho, com vídeos de 95 s servidos por HTTP (com Range e redirecionamento). */
@RunWith(RobolectricTestRunner.class)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = 33)
public class DurationReaderTest {
    private ServerSocket server;
    private Double got;

    @Before public void start() throws Exception {
        server = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try { Socket s = server.accept(); new Thread(() -> serve(s)).start(); } catch (IOException e) { return; }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @After public void stop() throws Exception { DurationReader.cancel(); server.close(); }

    private void serve(Socket s) {
        try (Socket c = s) {
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()));
            String path = in.readLine().split(" ")[1];
            int from = 0;
            for (String l; (l = in.readLine()) != null && !l.isEmpty(); )
                if (l.toLowerCase().startsWith("range: bytes=")) from = Integer.parseInt(l.substring(13).split("-")[0].trim());
            OutputStream out = c.getOutputStream();
            if (path.startsWith("/ir/")) {
                out.write(("HTTP/1.1 302 Found\r\nLocation: /" + path.substring(4) + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return;
            }
            if (path.equals("/mudo.mp4")) { Thread.sleep(3000); return; }
            InputStream f = getClass().getResourceAsStream(path);
            if (f == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = f.read(buf)) > 0; ) b.write(buf, 0, n);
            byte[] all = b.toByteArray();
            out.write(("HTTP/1.1 " + (from > 0 ? "206 Partial Content\r\nContent-Range: bytes " + from + "-" + (all.length - 1) + "/" + all.length : "200 OK")
                    + "\r\nAccept-Ranges: bytes\r\nContent-Length: " + (all.length - from) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(all, from, all.length - from);
        } catch (Exception ignored) {
        }
    }

    private void read(String path) {
        got = null;
        DurationReader.read(RuntimeEnvironment.getApplication(), "http://127.0.0.1:" + server.getLocalPort() + path, "teste", s -> got = s);
    }

    private double await() throws Exception {
        for (int i = 0; i < 500 && got == null; i++) { Thread.sleep(10); ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS); }
        assertNotNull("sem resposta", got);
        return got;
    }

    @Test public void mp4() throws Exception { read("/tempo.mp4"); assertEquals(95, await(), 1.1); }
    @Test public void mkv() throws Exception { read("/tempo.mkv"); assertEquals(95, await(), 1.1); }
    @Test public void avi() throws Exception { read("/tempo.avi"); assertEquals(95, await(), 1.1); }
    @Test public void segueRedirecionamento() throws Exception { read("/ir/tempo.mkv"); assertEquals(95, await(), 1.1); }
    @Test public void arquivoQueNaoExiste() throws Exception { read("/nada.mp4"); assertEquals(0, await(), 0); }

    @Test public void cancelarRespondeNaHora() {
        read("/mudo.mp4");
        assertNull(got);
        DurationReader.cancel();
        assertEquals(0, got, 0);
    }
}
