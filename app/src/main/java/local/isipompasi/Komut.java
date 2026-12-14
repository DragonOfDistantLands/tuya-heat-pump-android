package local.isipompasi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Bilgisayardan (adb) ekrana dokunmadan ısıtma su hedefini yazmak için. Manifestte
 * android.permission.DUMP şartı var: yalnızca adb kabuğu ve sistem gönderebilir, başka uygulamalar
 * gönderemez. Yalnızca DP 103'ü, 25–55 °C arasında yazar; başka hiçbir ayara dokunmaz.
 *
 *   adb shell am broadcast -n com.aslabs.isipompasi/local.isipompasi.Komut -a local.isipompasi.HEDEF --ei c 35
 *   adb shell am broadcast -n com.aslabs.isipompasi/local.isipompasi.Komut -a local.isipompasi.OLCUM
 *
 * Sonuç kodu: 1 yazıldı, 2 geçersiz değer, 3 iletilemedi (ayrıntı sonuç metninde).
 */
public final class Komut extends BroadcastReceiver {
    static final String ACTION_HEDEF = "local.isipompasi.HEDEF";
    private static final int MIN_C = 25, MAX_C = 55;

    /** Hemen bir ölçüm al ve kaydet (ekran kapalıyken dakikalık kayıt gerektiğinde): hiçbir şey yazmaz. */
    static final String ACTION_OLCUM = "local.isipompasi.OLCUM";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (ACTION_OLCUM.equals(a)) {
            final Context app0 = c.getApplicationContext();
            final PendingResult pr0 = goAsync();
            new Thread(() -> {
                try {
                    SampleJob.olc(app0);
                    pr0.setResultCode(1);
                    pr0.setResultData("olculdu");
                } finally {
                    pr0.finish();
                }
            }, "isipompasi-komut-olcum").start();
            return;
        }
        if (!ACTION_HEDEF.equals(a)) return;
        final int deg = i.getIntExtra("c", -1);
        if (deg < MIN_C || deg > MAX_C) {
            setResultCode(2);
            setResultData("gecersiz deger: " + MIN_C + "-" + MAX_C + " arasi olmali");
            return;
        }
        final Context app = c.getApplicationContext();
        final PendingResult pr = goAsync();
        new Thread(() -> {
            Remote remote = null;
            try {
                remote = Ids.remote(app);
                remote.readDps(); // Tuya kiti cihazı tanısın (ev bilgisi yüklenir), sonra komut
                remote.send("{\"" + MainActivity.DP_HEAT_SET + "\":" + (deg * 10) + "}");
                Thermo.log(app, "Su hedefi → " + deg + " °C (bilgisayardan)");
                pr.setResultCode(1);
                pr.setResultData("tamam " + deg);
            } catch (Exception e) {
                pr.setResultCode(3);
                pr.setResultData("hata: " + e.getMessage());
            } finally {
                if (remote != null) remote.close();
                pr.finish();
            }
        }, "isipompasi-komut").start();
    }
}
