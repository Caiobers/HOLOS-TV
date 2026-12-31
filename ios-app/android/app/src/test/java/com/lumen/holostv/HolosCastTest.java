package com.lumen.holostv;

import static org.junit.Assert.*;

import android.app.NotificationManager;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Celular controlando uma TV de mentira (o mesmo protocolo HTTP do Holos TV). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class HolosCastTest {
    private ServerSocket srv;
    private final List<String> cmds = Collections.synchronizedList(new ArrayList<>());
    private final List<JSONObject> states = new ArrayList<>();
    private volatile JSONObject tv;
    private volatile boolean down;
    private volatile int slow;
    private HolosCast c;

    private static JSONObject film() throws Exception {
        return new JSONObject().put("state", "playing").put("open", true).put("kind", "movie").put("id", "7").put("title", "Filme")
                .put("position", 100).put("duration", 5400).put("volume", 0.4).put("volumeMax", 25);
    }

    private static JSONObject idle(boolean open) throws Exception { return new JSONObject().put("state", "idle").put("open", open); }

    private void serve(Socket s) {
        try (Socket k = s) {
            InputStream in = k.getInputStream();
            StringBuilder h = new StringBuilder();
            while (h.indexOf("\r\n\r\n") < 0) {
                int b = in.read();
                if (b < 0) return;
                h.append((char) b);
            }
            String head = h.toString();
            int len = 0;
            for (String l : head.split("\r\n")) if (l.toLowerCase().startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
            byte[] body = new byte[len];
            for (int n = 0; n < len; ) n += in.read(body, n, len - n);
            if (down) return;
            String r = "{\"ok\":true}";
            if (head.startsWith("GET /state")) {
                r = tv.toString();
            } else {
                JSONObject o = new JSONObject(new String(body, "UTF-8"));
                if (slow > 0) Thread.sleep(slow);
                cmds.add(head.split(" ")[1] + " " + o);
                String a = o.optString("action");
                if (head.startsWith("POST /play")) tv = film().put("id", o.getString("id")).put("title", o.getString("title"));
                if (a.equals("pause")) tv.put("state", "paused");
                if (a.equals("play")) tv.put("state", "playing");
                if (a.equals("seek")) tv.put("position", o.getDouble("value"));
                if (a.equals("volume")) tv.put("volume", o.getDouble("value"));
                if (a.equals("stop")) tv = idle(false);
            }
            byte[] z = r.getBytes("UTF-8");
            k.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + z.length + "\r\nConnection: close\r\n\r\n").getBytes());
            k.getOutputStream().write(z);
            k.getOutputStream().flush();
        } catch (Exception ignored) {
            // o app desistiu do pedido
        }
    }

    private void run(int ms) throws Exception {
        for (int i = 0; i < ms / 250; i++) {
            ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS);
            Thread.sleep(25);
        }
    }

    @Before
    public void up() throws Exception {
        tv = idle(false);
        srv = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!srv.isClosed()) {
                try {
                    Socket s = srv.accept();
                    new Thread(() -> serve(s)).start();
                } catch (Exception e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        c = HolosCast.get(RuntimeEnvironment.getApplication());
        c.events = new HolosCast.Events() {
            @Override public void devices(JSONArray l) {}
            @Override public void state(JSONObject st) { states.add(st); }
        };
        c.front(true);
        c.found(new HolosCast.Tv("Sala", "127.0.0.1", srv.getLocalPort()));
    }

    @After
    public void down() throws Exception {
        c.end(false);
        srv.close();
    }

    private JSONObject lastState() { return states.get(states.size() - 1); }

    private void play() throws Exception {
        String[] err = {"sem resposta"};
        c.play("holos:Sala", new JSONObject().put("kind", "movie").put("id", "7").put("title", "Filme"), "Filme", "", 100, (j, e) -> err[0] = e);
        run(1500);
        assertNull(err[0]);
    }

    @Test
    public void mandaEControla() throws Exception {
        assertEquals("Sala", c.devices().getJSONObject(0).getString("name"));
        play();
        assertTrue(cmds.get(0).startsWith("/play"));
        run(1500);
        assertEquals("playing", lastState().getString("state"));
        assertTrue(lastState().getBoolean("active"));
        c.control("seek", 200);
        run(1500);
        assertEquals(200, lastState().getDouble("position"), 0.1);
        c.control("pause", 0);
        run(1500);
        assertEquals("paused", lastState().getString("state"));
        c.control("stop", 0);
        run(500);
        assertFalse(lastState().getBoolean("active"));
        assertTrue(lastState().getBoolean("ended"));
        assertNull(c.current);
    }

    @Test
    public void volumeVaiUmPorVez() throws Exception {
        play();
        slow = 120;
        for (int i = 0; i < 20; i++) c.control("volume", i / 25.0);
        run(3000);
        assertEquals(19 / 25.0, tv.getDouble("volume"), 0.001);
        assertTrue(cmds.toString(), cmds.size() <= 4);
        assertEquals(19 / 25.0, lastState().getDouble("volume"), 0.001);
    }

    @Test
    public void assumeELarga() throws Exception {
        String[] err = {null};
        c.join("holos:Sala", "", (j, e) -> err[0] = e);
        run(500);
        assertEquals("A TV não está passando nada agora", err[0]);
        tv = film();
        JSONObject[] got = {null};
        c.join("holos:Sala", "", (j, e) -> got[0] = j);
        run(500);
        assertEquals("Filme", got[0].getString("title"));
        assertTrue("assumir não manda nada para a TV", cmds.isEmpty());
        c.end(false);
        run(500);
        assertEquals("playing", tv.getString("state"));
        assertTrue(cmds.isEmpty());
    }

    @Test
    public void tvOcupadaNaoPerdeOControle() throws Exception {
        play();
        run(1500);
        down = true;
        run(20000);
        assertNotNull(c.current);
        assertTrue(lastState().getBoolean("waiting"));
        down = false;
        run(2500);
        assertFalse(lastState().getBoolean("waiting"));
        tv = idle(true); // contagem do próximo episódio
        run(20000);
        assertNotNull(c.current);
        tv = film().put("id", "8").put("title", "Outro");
        run(2500);
        assertEquals("Outro", lastState().getString("title"));
        tv = idle(false);
        run(9000);
        assertNull(c.current);
    }

    @Test
    public void cartaoDaTelaBloqueada() throws Exception {
        play();
        Context app = RuntimeEnvironment.getApplication();
        android.content.Intent i = new android.content.Intent().putExtra("title", "Filme");
        CastNotice n = Robolectric.buildService(CastNotice.class, i).create().startCommand(0, 1).get();
        run(2000);
        android.app.Notification card = app.getSystemService(NotificationManager.class).getActiveNotifications()[0].getNotification();
        assertEquals("Filme", card.extras.getString("android.title"));
        assertEquals("Na TV Sala", card.extras.getString("android.text"));
        assertEquals(3, card.actions.length);
        n.onStartCommand(new android.content.Intent().putExtra("cmd", "toggle"), 0, 2);
        run(1500);
        assertEquals("paused", tv.getString("state"));
        c.end(false);
        assertEquals("sem controle, sem cartão", 0, app.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }
}
