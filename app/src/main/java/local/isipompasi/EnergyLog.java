package local.isipompasi;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Calendar;
import org.json.JSONObject;

/**
 * Enerji kaydı: her ölçüm bir satır ("zaman_sn,süre_sn,elektrik_W,ısı_W").
 * Süre, bir önceki ölçümden bu yana geçen zamandır (en çok 30 dk); enerji = güç × süre.
 * Buz çözme ve bekleme dahil her an sayılır; böylece dönem COP'u gerçek ortalamaya (SPF) yaklaşır.
 * Kaynaklar: ekran açıkken dakikada bir, kapalıyken 15 dakikada bir arka plan ölçümü.
 */
final class EnergyLog {
    static final long MAX_GAP_SEC = 30 * 60;
    static final String FILE = "enerji.csv";
    static final Object LOCK = new Object();

    /** Bir dönemin toplamları. */
    static final class Totals {
        double elecWh, heatWh, coveredSec;
        long spanSec;
        Totals prev; // önceki dönemin aynı noktasına kadarki toplam (yalnızca periods())
        float cop() { return elecWh > 1 ? (float) (heatWh / elecWh) : -1; }
        /** Ölçülen süredeki ortalama elektrik gücü (W); ölçüm yoksa -1. */
        double avgW() { return coveredSec >= 600 ? elecWh * 3600 / coveredSec : -1; }
        /** Kıyas için yeterli ölçüm var mı: en az 10 dk ve dönemin %40'ı. */
        boolean comparable() { return coveredSec >= 600 && spanSec > 0 && coveredSec >= 0.4 * spanSec; }
    }

    private EnergyLog() {}

    /** Isı pompasının o anki değerlerinden bir ölçüm ekler. Eksik veri varsa hiçbir şey yazmaz. */
    static void record(Context c, JSONObject dps) {
        Kayit.detay(c, dps); // bütün değerler (inceleme için)
        recordTemps(c, dps);
        if (!dps.has("128") || !dps.has("129")) return;
        long now = System.currentTimeMillis() / 1000;
        int w = Math.round(dps.optInt("128") * dps.optInt("129") / 10f);
        int q = 0;
        if (dps.optBoolean("1", false) && dps.has("127") && dps.has("106") && dps.has("107")) {
            float flow = dps.optInt("127") / 10f;
            float dT = (dps.optInt("107") - dps.optInt("106")) / 10f;   // çıkış − giriş
            if (dps.optString("109", "heat").startsWith("cool")) dT = -dT; // soğutmada çekilen ısı
            q = Math.round(flow * 1.163f * dT * 1000f); // buz çözmede eksi olur: doğru, sudan ısı çekilir
        }
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), FILE);
            long last = c.getSharedPreferences("enerji", Context.MODE_PRIVATE).getLong("son", 0);
            long dt = last == 0 ? 0 : Math.min(now - last, MAX_GAP_SEC);
            if (last != 0 && now - last < 20) return; // aynı anı iki kez sayma
            try (FileWriter fw = new FileWriter(f, true)) {
                fw.write(now + "," + dt + "," + w + "," + q + "\n");
            } catch (IOException ignored) {
                return;
            }
            c.getSharedPreferences("enerji", Context.MODE_PRIVATE).edit().putLong("son", now).apply();
        }
    }

    // ---- Sıcaklık geçmişi: "zaman_sn,iç_onda,dış_onda" (değer yoksa boş), en çok dakikada bir ----
    static final String TEMP_FILE = "sicaklik.csv";
    private static final long TEMP_KEEP_SEC = 7 * 24 * 3600;

    /** Zaman sırasına göre iç (181) ve dış (118) sıcaklıklar; onda bir °C, yoksa Integer.MIN_VALUE. */
    static final class Temps {
        final long[] ts; final int[] room, amb;
        Temps(long[] ts, int[] room, int[] amb) { this.ts = ts; this.room = room; this.amb = amb; }
    }

    private static void recordTemps(Context c, JSONObject dps) {
        if (!dps.has("181") && !dps.has("118")) return;
        long now = System.currentTimeMillis() / 1000;
        synchronized (LOCK) {
            android.content.SharedPreferences sp = c.getSharedPreferences("enerji", Context.MODE_PRIVATE);
            if (now - sp.getLong("sicaklik_son", 0) < 50) return;
            File f = new File(c.getFilesDir(), TEMP_FILE);
            try (FileWriter fw = new FileWriter(f, true)) {
                fw.write(now + "," + (dps.has("181") ? dps.optInt("181") : "")
                        + "," + (dps.has("118") ? dps.optInt("118") : "") + "\n");
            } catch (IOException ignored) {
                return;
            }
            sp.edit().putLong("sicaklik_son", now).apply();
            if (f.length() > 300_000) trimTemps(f, now - TEMP_KEEP_SEC);
        }
    }

    private static void trimTemps(File f, long from) {
        StringBuilder keep = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String line; (line = r.readLine()) != null; ) {
                int i = line.indexOf(',');
                if (i > 0 && Long.parseLong(line.substring(0, i)) >= from) keep.append(line).append('\n');
            }
        } catch (Exception e) {
            return;
        }
        try (FileWriter fw = new FileWriter(f, false)) {
            fw.write(keep.toString());
        } catch (IOException ignored) {
        }
    }

    /** Son {@code sec} saniyenin sıcaklık kayıtları. */
    static Temps temps(Context c, long sec) {
        long from = System.currentTimeMillis() / 1000 - sec;
        java.util.ArrayList<long[]> rows = new java.util.ArrayList<>();
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), TEMP_FILE);
            if (f.exists()) {
                try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                    for (String line; (line = r.readLine()) != null; ) {
                        String[] p = line.split(",", -1);
                        if (p.length < 3) continue;
                        try {
                            long ts = Long.parseLong(p[0]);
                            if (ts < from) continue;
                            rows.add(new long[]{ts,
                                    p[1].isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(p[1]),
                                    p[2].isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(p[2])});
                        } catch (NumberFormatException ignored) {
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        }
        int n = rows.size();
        long[] ts = new long[n]; int[] room = new int[n], amb = new int[n];
        for (int i = 0; i < n; i++) { long[] r = rows.get(i); ts[i] = r[0]; room[i] = (int) r[1]; amb[i] = (int) r[2]; }
        return new Temps(ts, room, amb);
    }

    /** Elektrik faturasının geldiği an: her ayın 25'i, 17:00. "Bu ay" buradan başlar. */
    static final int FATURA_GUN = 25, FATURA_SAAT = 17;

    /** {@code now} anına göre içinde bulunulan fatura ayının başlangıcı. */
    static Calendar billStart(Calendar now) {
        Calendar b = (Calendar) now.clone();
        b.set(Calendar.DAY_OF_MONTH, FATURA_GUN);
        b.set(Calendar.HOUR_OF_DAY, FATURA_SAAT);
        b.set(Calendar.MINUTE, 0); b.set(Calendar.SECOND, 0); b.set(Calendar.MILLISECOND, 0);
        if (b.after(now)) b.add(Calendar.MONTH, -1);
        return b;
    }

    /**
     * Bugün, bu hafta (Pazartesi'den), bu ay (fatura ayı: 25'i 17:00'den), bu yıl. Her birinin {@code prev}
     * alanı önceki dönemin aynı noktasına kadarki toplamdır (dün aynı saate kadar, geçen hafta aynı güne/saate
     * kadar…), böylece yarım dönem tam dönemle kıyaslanmaz.
     */
    static Totals[] periods(Context c) {
        Calendar cal = Calendar.getInstance();
        long now = cal.getTimeInMillis() / 1000;
        Calendar dayC = (Calendar) cal.clone();
        dayC.set(Calendar.HOUR_OF_DAY, 0); dayC.set(Calendar.MINUTE, 0);
        dayC.set(Calendar.SECOND, 0); dayC.set(Calendar.MILLISECOND, 0);
        Calendar weekC = (Calendar) dayC.clone();
        weekC.add(Calendar.DAY_OF_MONTH, -((weekC.get(Calendar.DAY_OF_WEEK) + 5) % 7)); // Pazartesi = 0
        Calendar monthC = billStart(cal);
        Calendar yearC = (Calendar) dayC.clone();
        yearC.set(Calendar.DAY_OF_YEAR, 1);
        Calendar[] startC = {dayC, weekC, monthC, yearC};
        int[][] back = {{Calendar.DAY_OF_MONTH, -1}, {Calendar.DAY_OF_MONTH, -7}, {Calendar.MONTH, -1}, {Calendar.YEAR, -1}};

        Totals[] t = new Totals[4];
        long[] start = new long[4], pStart = new long[4], pEnd = new long[4];
        for (int i = 0; i < 4; i++) {
            start[i] = startC[i].getTimeInMillis() / 1000;
            Calendar pc = (Calendar) startC[i].clone();
            pc.add(back[i][0], back[i][1]);
            pStart[i] = pc.getTimeInMillis() / 1000;
            pEnd[i] = Math.min(pStart[i] + (now - start[i]), start[i]); // önceki dönem kısaysa onun sonuna kadar
            t[i] = new Totals();
            t[i].prev = new Totals();
        }
        long from = pStart[3];
        long first = -1;
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), FILE);
            if (f.exists()) {
                try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                    for (String line; (line = r.readLine()) != null; ) {
                        String[] p = line.split(",");
                        if (p.length < 4) continue;
                        long ts = Long.parseLong(p[0]), dt = Long.parseLong(p[1]);
                        if (first < 0) first = ts;
                        if (ts < from || dt <= 0) continue;
                        double ew = Integer.parseInt(p[2]) * dt / 3600.0;
                        double hw = Integer.parseInt(p[3]) * dt / 3600.0;
                        for (int i = 0; i < 4; i++) {
                            Totals x = ts >= start[i] ? t[i] : ts >= pStart[i] && ts < pEnd[i] ? t[i].prev : null;
                            if (x != null) { x.elecWh += ew; x.heatWh += hw; x.coveredSec += dt; }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
        // kayıt dönem ortasında başladıysa kapsam oranı kaydın başından hesaplanır
        for (int i = 0; i < 4; i++) {
            long s0 = first > 0 ? Math.max(start[i], first) : start[i];
            t[i].spanSec = Math.max(1, now - s0);
            long p0 = first > 0 ? Math.max(pStart[i], first) : pStart[i];
            t[i].prev.spanSec = Math.max(0, pEnd[i] - p0);
        }
        return t;
    }
}
