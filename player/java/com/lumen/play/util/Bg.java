package com.lumen.play.util;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Threads de baixa prioridade. {@link #run} é para o banco local (rápido); {@link #net} para rede,
 * que pode demorar: assim um servidor lento nunca trava as listas da tela.
 */
public final class Bg {
    private Bg() {}

    public static final Handler UI = new Handler(Looper.getMainLooper());

    private static ExecutorService pool(int n, String name) {
        return Executors.newFixedThreadPool(n, r -> {
            Thread t = new Thread(() -> {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, name);
            t.setDaemon(true);
            return t;
        });
    }

    private static final ExecutorService EX = pool(2, "play-bg"), NET = pool(3, "play-net");
    /** Filas só das capas: abrir as que já estão no disco não espera nem os downloads, nem o resto da rede. */
    private static final ExecutorService ART = pool(2, "play-art"), ART_NET = pool(4, "play-art-net");

    /** Sincronização longa (catálogo, guia): thread própria, fora dos dois pools. */
    public static void thread(Runnable r) {
        Thread t = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "play-sync");
        t.setDaemon(true);
        t.start();
    }

    /** O trabalho todo vale para quem está assistindo agora ({@link com.lumen.play.data.Users#pin}). */
    public static void run(Runnable r) { EX.execute(com.lumen.play.data.Users.pin(r)); }

    public static void net(Runnable r) { NET.execute(com.lumen.play.data.Users.pin(r)); }

    /** Capa que já está no disco: ler e decodificar. */
    public static void art(Runnable r) { ART.execute(r); }

    /** Capa que ainda precisa ser baixada. */
    public static void artNet(Runnable r) { ART_NET.execute(r); }

    public static void ui(Runnable r) { UI.post(r); }
}
