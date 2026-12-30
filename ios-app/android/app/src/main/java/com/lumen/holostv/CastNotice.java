package com.lumen.holostv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Celular como controle da TV: cartão de mídia na tela bloqueada e nas notificações (pausa, ±10 s e a barra do
 * filme), com os botões de volume do aparelho mexendo no volume da TV. Só existe enquanto a TV toca algo.
 *
 * Bateria: o relógio da barra anda sozinho no sistema; a TV só é consultada com a tela acesa (a cada 5 s) e logo
 * depois de um comando. Com a tela apagada não há nenhuma consulta.
 */
public final class CastNotice extends Service {
    private static final String CHANNEL = "cast", CMD = "cmd", TITLE = "title";
    private static final int ID = 77;
    private static final long POLL = 5000, SOON = 700;
    /** Sem nada tocando por este tempo, o cartão some (a troca de episódio fica parada por alguns segundos). */
    private static final long IDLE_MS = 30000;
    /** Com o player ainda aberto na TV (contagem do próximo episódio), espera mais. */
    private static final long OPEN_MS = 180000;
    /** TV sem responder (consulta a cada 5 s com a tela acesa): só desiste depois de uns 5 minutos. */
    private static final int MISSES = 60;

    private static CastNotice running;

    /** Mostra o cartão. Chamar com o app na tela (o Android não deixa começar do segundo plano). */
    static void start(Context c, String title) {
        if (HolosCast.get(c).current == null) return;
        if (title == null && running != null) return;
        Intent i = new Intent(c.getApplicationContext(), CastNotice.class);
        if (title != null) i.putExtra(TITLE, title);
        try {
            c.getApplicationContext().startForegroundService(i);
        } catch (RuntimeException e) {
            android.util.Log.w("HolosCast", "cartão: " + e.getClass().getSimpleName()); // o controle dentro do app segue igual
        }
    }

    static void stop() {
        CastNotice n = running;
        if (n != null) n.end();
    }

    /** Comando dado dentro do app: o cartão mostra o mesmo na hora. */
    static void sync(String a, double v) {
        CastNotice n = running;
        if (n == null || n.ended || "stop".equals(a)) return;
        n.show(a, v);
        n.soon(SOON);
    }

    private static void post(HolosCast.Tv to, String a, double v) throws Exception {
        HolosCast.call(to, "POST", "/control", HolosCast.command(a, v), 4000);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Uma thread só: os comandos chegam à TV na ordem dos toques. */
    private final ExecutorService net = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cast-notice");
        t.setDaemon(true);
        return t;
    });
    private final Runnable poll = this::poll;
    private MediaSession session;
    private PowerManager.WakeLock wake;
    private BroadcastReceiver screen;
    private boolean ended;

    private HolosCast.Tv tv;
    private String title = "", subtitle = "", state = "buffering", artTitle, shown = "";
    private Bitmap art;
    private double pos, dur;
    private long posAt, activeAt;
    private int misses, asked;

    private VolumeProvider volume;
    private int volMax, volWanted = -1;
    private long volUntil;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Controle da TV", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Pausa, avançar e volume da TV enquanto você transmite");
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "holos:cast");
        wake.setReferenceCounted(false);

        session = new MediaSession(this, "HolosCast");
        session.setSessionActivity(openApp());
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { command("play", 0); }
            @Override public void onPause() { command("pause", 0); }
            @Override public void onStop() { command("pause", 0); }
            @Override public void onSeekTo(long ms) { command("seek", ms / 1000.0); }
            @Override public void onRewind() { skip(-10); }
            @Override public void onFastForward() { skip(10); }
            @Override public void onCustomAction(String a, Bundle b) { act(a); }
        }, main);

        screen = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                main.removeCallbacks(poll);
                if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) poll();
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, f);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String cmd = i == null ? null : i.getStringExtra(CMD);
        if (cmd != null) {
            if (tv == null || ended) stopSelf();
            else act(cmd);
            return START_NOT_STICKY;
        }
        tv = HolosCast.get(this).current;
        String t = i == null ? null : i.getStringExtra(TITLE);
        if (t != null) {
            // Título novo mandado agora: esquece o anterior até a TV responder.
            title = t;
            subtitle = "";
            state = "buffering";
            pos = dur = 0;
        }
        posAt = SystemClock.elapsedRealtime();
        activeAt = posAt;
        misses = 0;
        asked++;
        shown = "";
        loadArt(t);
        session.setActive(true);
        publish();
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, card(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(ID, card());
        if (tv == null) end();
        else soon(SOON);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        end();
        if (running == this) running = null;
        unregisterReceiver(screen);
        net.shutdown();
        super.onDestroy();
    }

    private void end() {
        if (ended) return;
        ended = true;
        if (running == this) running = null;
        main.removeCallbacksAndMessages(null);
        session.setActive(false);
        session.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // ---------- comandos ----------

    private void act(String a) {
        if ("back".equals(a)) skip(-10);
        else if ("fwd".equals(a)) skip(10);
        else if ("toggle".equals(a)) command("paused".equals(state) ? "play" : "pause", 0);
    }

    private double now() {
        double p = pos + ("playing".equals(state) ? (SystemClock.elapsedRealtime() - posAt) / 1000.0 : 0);
        return dur > 0 ? Math.min(dur, p) : p;
    }

    private void skip(int s) {
        if (dur <= 0) return; // ao vivo
        command("seek", Math.max(0, Math.min(dur - 1, now() + s)));
    }

    /** Manda para a TV e já mostra o resultado; a consulta logo depois confirma. */
    private void command(String a, double v) {
        if (ended || tv == null || "seek".equals(a) && dur <= 0) return;
        show(a, v);
        final HolosCast.Tv to = tv;
        send(() -> post(to, a, v));
        soon(SOON);
    }

    private void show(String a, double v) {
        if ("seek".equals(a)) {
            pos = v;
        } else {
            pos = now();
            state = "play".equals(a) ? "playing" : "paused";
        }
        posAt = SystemClock.elapsedRealtime();
        asked++;
        publish();
    }

    private interface Call { void run() throws Exception; }

    private void send(Call c) {
        wake.acquire(8000); // com a tela apagada o aparelho dormiria antes de o comando sair
        net.execute(() -> {
            try {
                c.run();
            } catch (Exception ignored) {
                // a próxima consulta mostra o estado de verdade
            }
        });
    }

    // ---------- estado ----------

    private void soon(long ms) {
        main.removeCallbacks(poll);
        main.postDelayed(poll, ms);
    }

    private void poll() {
        if (ended || tv == null) return;
        final HolosCast.Tv to = tv;
        final int n = asked;
        net.execute(() -> {
            JSONObject s = null;
            try {
                s = HolosCast.call(to, "GET", "/state", null, 4000);
            } catch (Exception ignored) {
                // TV fora do ar: conta abaixo
            }
            final JSONObject fs = s;
            main.post(() -> {
                if (ended) return;
                if (n == asked) apply(fs); // resposta de antes de um comando não vale mais
                if (!ended && getSystemService(PowerManager.class).isInteractive()) soon(n == asked ? POLL : SOON);
            });
        });
    }

    private void apply(JSONObject s) {
        long t = SystemClock.elapsedRealtime();
        if (s == null || !s.has("state")) {
            if (++misses >= MISSES) end();
            return;
        }
        misses = 0;
        if (!HolosCast.active(s)) {
            if (t - activeAt >= (s.optBoolean("open") ? OPEN_MS : IDLE_MS)) {
                end();
                return;
            }
            if ("playing".equals(state)) {
                pos = now();
                posAt = t;
            }
            state = "buffering";
            publish();
            return;
        }
        activeAt = t;
        state = s.optString("state");
        pos = s.optDouble("position", 0);
        dur = s.optDouble("duration", 0);
        posAt = t;
        String nt = s.optString("title", "");
        if (!nt.isEmpty()) title = nt;
        subtitle = s.optString("subtitle", "");
        // Outro título começou na própria TV: a capa que temos não é a dele.
        if (artTitle != null && !artTitle.equals(title)) {
            art = null;
            artTitle = null;
        }
        volume(s, t);
        publish();
    }

    /** Capa do último título mandado daqui. */
    private void loadArt(String forTitle) {
        if (forTitle == null) return;
        art = null;
        artTitle = null;
        final String url = HolosCast.get(this).image;
        if (url == null || !url.startsWith("http")) return;
        net.execute(() -> {
            final Bitmap b = image(url);
            main.post(() -> {
                if (ended || b == null || !url.equals(HolosCast.get(this).image)) return;
                art = b;
                artTitle = forTitle;
                shown = "";
                publish();
            });
        });
    }

    /** Capa em até ~600 px: o cartão é pequeno e o sistema copia a imagem a cada mudança. */
    private static Bitmap image(String url) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(4000);
            h.setReadTimeout(6000);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && o.size() < 8_000_000) o.write(buf, 0, n);
            } finally {
                h.disconnect();
            }
            byte[] d = o.toByteArray();
            BitmapFactory.Options q = new BitmapFactory.Options();
            q.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(d, 0, d.length, q);
            int s = 1;
            while (Math.max(q.outWidth, q.outHeight) / (s * 2) >= 512) s *= 2;
            q = new BitmapFactory.Options();
            q.inSampleSize = s;
            return BitmapFactory.decodeByteArray(d, 0, d.length, q);
        } catch (Exception | OutOfMemoryError e) {
            return null; // sem capa: o cartão fica só com o texto
        }
    }

    // ---------- volume da TV pelos botões do celular ----------

    private void volume(JSONObject s, long t) {
        if (!s.has("volume")) return;
        int max = s.optInt("volumeMax", 15); // TV com versão antiga não diz quantos degraus tem
        if (max <= 0) return;
        int v = (int) Math.round(s.optDouble("volume", 0) * max);
        if (volume == null || max != volMax) {
            volMax = max;
            volume = new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, max, v) {
                @Override public void onSetVolumeTo(int to) { main.post(() -> setVolume(to)); }
                @Override public void onAdjustVolume(int dir) {
                    if (dir != 0) main.post(() -> setVolume(getCurrentVolume() + dir * Math.max(1, Math.round(volMax / 30f))));
                }
            };
            session.setPlaybackToRemote(volume);
        } else if (t >= volUntil && v != volume.getCurrentVolume()) {
            volume.setCurrentVolume(v);
        }
    }

    private void setVolume(int v) {
        if (ended || volume == null) return;
        v = Math.max(0, Math.min(volMax, v));
        volume.setCurrentVolume(v);
        volUntil = SystemClock.elapsedRealtime() + 2000;
        boolean waiting = volWanted >= 0;
        volWanted = v;
        if (waiting) return; // botão segurado: um pedido por vez, sempre com o valor mais novo
        pushVolume();
    }

    private void pushVolume() {
        final HolosCast.Tv to = tv;
        final int v = volWanted;
        final double part = v / (double) volMax;
        send(() -> {
            try {
                post(to, "volume", part);
            } finally {
                main.post(() -> {
                    if (ended) return;
                    if (volWanted != v) pushVolume();
                    else volWanted = -1;
                });
            }
        });
    }

    // ---------- cartão ----------

    private void publish() {
        if (ended) return;
        boolean seek = dur > 0, playing = "playing".equals(state);
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE;
        if (seek) actions |= PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD;
        PlaybackState.Builder b = new PlaybackState.Builder().setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING : "paused".equals(state) ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_BUFFERING,
                        (long) (pos * 1000), playing ? 1f : 0f, posAt);
        if (seek) {
            b.addCustomAction("back", "Voltar 10 segundos", R.drawable.ic_cast_back10);
            b.addCustomAction("fwd", "Avançar 10 segundos", R.drawable.ic_cast_fwd10);
        }
        session.setPlaybackState(b.build());

        // O resto só muda com o título, a capa ou o play/pausa.
        String key = title + "|" + subtitle + "|" + (long) dur + "|" + "paused".equals(state) + "|" + (art != null);
        if (key.equals(shown)) return;
        shown = key;
        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title.isEmpty() ? "Holos TV" : title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, line())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, seek ? (long) (dur * 1000) : -1);
        if (art != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(m.build());
        getSystemService(NotificationManager.class).notify(ID, card());
    }

    private String line() {
        String on = tv == null ? "" : tv.where();
        return subtitle.isEmpty() ? on : subtitle + " · " + on;
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Action button(int icon, String name, String cmd, int code) {
        Intent i = new Intent(this, CastNotice.class).putExtra(CMD, cmd);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), name,
                PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
    }

    /** No Android 13+ o sistema monta os botões pela sessão; antes disso, por estas ações. */
    private Notification card() {
        boolean paused = "paused".equals(state);
        Notification.MediaStyle style = new Notification.MediaStyle().setMediaSession(session.getSessionToken());
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_cast_tv)
                .setContentTitle(title.isEmpty() ? "Holos TV" : title)
                .setContentText(line())
                .setContentIntent(openApp())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setShowWhen(false).setOngoing(true).setOnlyAlertOnce(true);
        if (Build.VERSION.SDK_INT >= 31) n.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (art != null) n.setLargeIcon(art);
        Notification.Action pp = button(paused ? R.drawable.ic_cast_play : R.drawable.ic_cast_pause, paused ? "Continuar" : "Pausar", "toggle", 1);
        if (dur > 0) {
            n.addAction(button(R.drawable.ic_cast_back10, "Voltar 10 segundos", "back", 2));
            n.addAction(pp);
            n.addAction(button(R.drawable.ic_cast_fwd10, "Avançar 10 segundos", "fwd", 3));
            style.setShowActionsInCompactView(0, 1, 2);
        } else {
            n.addAction(pp);
            style.setShowActionsInCompactView(0);
        }
        return n.setStyle(style).build();
    }
}
