package com.lumen.play.util;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import com.lumen.play.data.Prefs;
import com.lumen.play.data.Store;
import com.lumen.play.data.Sync;

import java.util.Calendar;

/**
 * Atualiza a lista sozinho de madrugada (por volta das 4h): um alarme diário acorda o {@link Receiver}, que pede ao
 * sistema um {@link Job} com rede; o job baixa catálogo e guia em segundo plano, sem abrir nada na tela.
 * Também renova as capas da Minha Lista. Se a TV estiver desligada da tomada nessa hora, a lista velha se atualiza quando
 * a TV ficar parada: em descanso (o segundo job) ou com o app aberto sem ninguém mexer (MainActivity).
 */
public final class Nightly {
    private Nightly() {}

    private static final int JOB_ID = 4004, JOB_IDLE = 4005;
    /** Passou disto, a atualização da madrugada falhou (ela sempre roda a menos de 25 h da anterior). */
    public static final long OLD_MS = 26L * 3600_000;

    /** (Re)programa o alarme diário, ou cancela se a opção estiver desligada. */
    public static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Receiver.class).setAction("com.lumen.play.NIGHTLY"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        if (!Prefs.nightly(c)) return;
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, 4);
        at.set(Calendar.MINUTE, (int) (Math.random() * 30)); // espalha um pouco a hora
        at.set(Calendar.SECOND, 0);
        if (at.getTimeInMillis() <= System.currentTimeMillis() + 60_000) at.add(Calendar.DAY_OF_YEAR, 1);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, at.getTimeInMillis(), AlarmManager.INTERVAL_DAY, pi);
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) js.schedule(new JobInfo.Builder(JOB_IDLE, new ComponentName(c, Job.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresDeviceIdle(true)
                .build());
    }

    /** Alarme das 4h e TV religada (BOOT_COMPLETED): agenda o job ou reprograma o alarme. */
    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) {
                schedule(c);
                return;
            }
            if (!Prefs.nightly(c) || !Store.configured(c)) return;
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, Job.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setOverrideDeadline(2 * 3600_000L)
                    .build());
        }
    }

    /** Baixa a lista e o guia numa thread própria. */
    public static final class Job extends JobService {
        private volatile Thread worker;
        /** A lista já foi baixada: se o sistema encerrar o job agora, não precisa repetir tudo. */
        private volatile boolean updated;

        @Override
        public boolean onStartJob(JobParameters params) {
            final Context c = getApplicationContext();
            if (params.getJobId() == JOB_IDLE && (!Store.configured(c) || System.currentTimeMillis() - Store.lastSync(c) < OLD_MS)) return false;
            worker = new Thread(() -> {
                boolean retry = false;
                try {
                    Sync.run(c, msg -> {});
                    Sync.guide(c, msg -> {});
                    com.lumen.play.data.NewEps.check(c);
                    Sync.refreshMyListArt(c); // capas da Minha Lista sempre com o link mais novo, em alta
                    updated = true;
                    EpDur.overnight(c, 5 * 60_000L); // tempos dos episódios; o sistema dá 10 min para o job todo
                } catch (InterruptedException e) {
                    return; // o sistema encerrou o job: o que faltou fica para a próxima
                } catch (Exception e) {
                    retry = true; // sem rede/servidor fora: o sistema tenta de novo mais tarde
                }
                jobFinished(params, retry);
            }, "holos-nightly");
            worker.start();
            return true;
        }

        @Override
        public boolean onStopJob(JobParameters params) {
            Thread t = worker;
            if (t != null) t.interrupt();
            return !updated;
        }
    }
}
