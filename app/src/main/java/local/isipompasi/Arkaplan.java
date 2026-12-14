package local.isipompasi;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.PowerManager;

/**
 * Arka plan ölçümünün sürmesi için: telefon yeniden başlayınca ya da uygulama güncellenince
 * 15 dakikalık işi yeniden kurar; pil optimizasyonu açıksa (ya da arka plan kısıtlıysa) bildirim
 * gösterir, dokununca uygulama açılır ve izni ister. İzni yalnızca kullanıcı verir.
 */
public final class Arkaplan extends BroadcastReceiver {
    private static final String CHANNEL = "arkaplan";
    private static final int NOTE_ID = 7302;

    static final String ACTION_OLC = "local.isipompasi.OLC";
    private static final long ARALIK_MS = 10 * 60 * 1000L; // sistem en çok ~%75 geciktirir: 10–17 dk

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        Context app = c.getApplicationContext();
        if (ACTION_OLC.equals(a)) {
            alarmKur(app); // bir sonraki ölçüm
            if (PumpLink.active) return; // ekran açık: o dakikada bir kaydediyor
            PendingResult pr = goAsync();
            new Thread(() -> {
                try {
                    SampleJob.olc(app);
                } finally {
                    pr.finish();
                }
            }, "isipompasi-alarm").start();
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        SampleJob.schedule(app);
        if (kisitli(app)) bildir(app);
    }

    /**
     * 10 dakika sonrasına ölçüm alarmı (sistem birkaç dakika kaydırabilir). JobScheduler işi, telefon gece hareketsiz kalıp derin uykuya
     * (Doze) girince pil izni olsa bile saatlerce ertelendi (13 Ara 02:01–07:02 boşluğu); "boştayken de
     * çalış" alarmı derin uykuda da gelir. Tam zamanlı alarm izni gerekmez (birkaç dakika kayabilir).
     */
    static void alarmKur(Context c) {
        android.app.AlarmManager am = c.getSystemService(android.app.AlarmManager.class);
        if (am == null) return;
        Intent i = new Intent(c, Arkaplan.class).setAction(ACTION_OLC);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1502, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + ARALIK_MS, pi);
    }

    /** Pil optimizasyonu açık ya da arka plan "Kısıtlı" ise true. */
    static boolean kisitli(Context c) {
        return pilOptimize(c) || arkaplanKisitli(c);
    }

    static boolean pilOptimize(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        return pm != null && !pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    static boolean arkaplanKisitli(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        return am != null && am.isBackgroundRestricted();
    }

    private static void bildir(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Arka planda çalışma",
                NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, NOTE_ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String body = "Pil tasarrufu uygulamayı arka planda durduruyor; ölçümler ve hava kompanzasyonu kesilir. "
                + "Dokun ve izin ver.";
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_log)
                .setContentTitle("Isı pompası: arka plan izni gerekli")
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(NOTE_ID, n);
    }

    static void bildirimiKaldir(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(NOTE_ID);
    }
}
