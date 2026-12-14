package local.isipompasi;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import org.json.JSONObject;

/**
 * 15 dakikada bir tek ölçüm: evde doğrudan cihazdan (≈1 sn), dışarıda buluttan. Sonucu
 * EnergyLog'a yazar. Uygulama ekranı açıkken atlanır (ekran zaten dakikada bir kaydediyor).
 */
public final class SampleJob extends JobService {
    private static final int JOB_ID = 1501;

    static void schedule(Context c) {
        Arkaplan.alarmKur(c); // asıl tetikleyici: telefon derin uykudayken de çalışır
        JobScheduler js = c.getSystemService(JobScheduler.class); // yedek tetikleyici
        if (js == null) return;
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID) return; // zaten kurulu
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, SampleJob.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true) // telefon yeniden başlasa da sürer
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (PumpLink.active) return false; // ekran açık: o kaydediyor
        Context app = getApplicationContext();
        new Thread(() -> {
            try {
                olc(app);
            } finally {
                jobFinished(params, false);
            }
        }, "isipompasi-olcum").start();
        return true;
    }

    /**
     * Tek ölçüm (çağıran iş parçacığında, ağ beklenebilir): kaydeder, arızaya bakar, hava kompanzasyonunu
     * çalıştırır, kopyayı ve Drive yedeğini günceller. Hem bu iş hem de derin uykuda da çalışan alarm
     * (Arkaplan) bunu çağırır; aynı anı iki kez kaydetme EnergyLog'da engellenir.
     */
    static void olc(Context app) {
        try {
            // cihaz bu uygulamanın Tuya hesabındaysa her şey kitten geçer (kit yerel ağı kendisi seçer)
            final Remote remote = Ids.remote(app);
            boolean local = onWifi(app) && !Ids.tuyaPaired(app) && !Ids.tuyaBuild();
            JSONObject dps = local ? localSnapshot(app) : null;
            if (dps == null) { local = false; dps = remote.readDps(); } // dışarıda ya da yerel başarısızsa
            EnergyLog.record(app, dps);
            Ariza.observe(app, dps); // yeni arızada bildirim
            final boolean viaLocal = local;
            // oda termostatı: gerekirse su hedefini yazar (evde doğrudan, dışarıda bulut üzerinden)
            Thermo.evaluate(app, dps, json -> {
                if (viaLocal && localSend(app, json)) return true;
                try { remote.send(json); return true; } catch (Exception e) { return false; }
            });
            remote.close();
        } catch (Exception ignored) {
        }
        try {
            Kayit.kopyala(app); // kayıtların incelenebilir kopyası
            Yedek.auto(app); // Drive yedeği: son yedek bir günden eskiyse
        } catch (Exception ignored) {
        }
    }

    @Override
    public boolean onStopJob(JobParameters params) { return false; }

    /** Ev ağında tek sorgu; yanıt gelmezse null. */
    private static JSONObject localSnapshot(Context c) {
        String ip = c.getSharedPreferences("cihaz", Context.MODE_PRIVATE).getString("ip", Device.DEFAULT_IP);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, Device.PORT), 3000);
            s.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            Tuya t = new Tuya(Ids.localKey(c));
            t.negotiate(in, out);
            out.write(t.queryFrame());
            out.flush();
            long end = System.currentTimeMillis() + 6000;
            JSONObject all = new JSONObject();
            while (System.currentTimeMillis() < end) {
                String json = t.decrypt(t.read(in));
                if (!json.startsWith("{")) continue;
                JSONObject o = new JSONObject(json);
                JSONObject d = o.optJSONObject("dps");
                if (d == null && o.optJSONObject("data") != null) d = o.getJSONObject("data").optJSONObject("dps");
                if (d == null) continue;
                for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) {
                    String k = it.next();
                    all.put(k, d.get(k));
                }
                if (all.has("128") && all.has("129") && all.has("127") && all.has("103") && all.has("181")) return all;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Ev ağında tek komut; cihaz yanıtlarsa true. */
    private static boolean localSend(Context c, String dpsJson) {
        String ip = c.getSharedPreferences("cihaz", Context.MODE_PRIVATE).getString("ip", Device.DEFAULT_IP);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, Device.PORT), 3000);
            s.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            Tuya t = new Tuya(Ids.localKey(c));
            t.negotiate(in, out);
            out.write(t.controlFrame(dpsJson));
            out.flush();
            t.read(in); // onay çerçevesi
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean onWifi(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
        return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
}
