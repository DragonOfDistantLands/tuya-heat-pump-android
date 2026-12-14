package local.isipompasi;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Oda termostatı otomasyonu. Cihazı kapatıp açmaz; ısıtma su hedefini (DP 103) değiştirir:
 *  - iç sıcaklık ≤ alt eşik → "Isıtıyor": su hedefi = ısıtma değeri (ör. 49 °C)
 *  - iç sıcaklık ≥ üst eşik → "Koruyor": su hedefi = koruma değeri (ör. 44 °C)
 *  - arada: son aşama sürer (histerezis).
 * İç sıcaklık son 3 ölçümün ortancasıdır (45 dk'dan eski ölçümler atılır), tek sıçrama karar değiştirmez.
 * Su hedefi başka yerden değiştirilirse otomasyon kendini duraklatır.
 * Ekran açıkken dakikada bir (MainActivity), kapalıyken 15 dakikada bir (SampleJob) çağrılır.
 */
final class Thermo {
    interface Sender { boolean send(String json); }

    static final String DP_SET = "103", DP_ROOM = "181";
    static final String HEAT = "heat", HOLD = "hold";
    private static final String P = "otomasyon";
    private static final long SAMPLE_MS = 55_000, MAX_AGE_MS = 45 * 60_000, CONFIRM_MS = 3 * 60_000;
    private static final Locale TR = new Locale("tr", "TR");

    private Thermo() {}

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    // ---- ayarlar (onda bir °C) ----
    static boolean enabled(Context c) { return sp(c).getBoolean("acik", false); }
    static int lo(Context c) { return sp(c).getInt("alt", 225); }
    static int hi(Context c) { return sp(c).getInt("ust", 232); }
    static int heatW(Context c) { return sp(c).getInt("isitma_su", 490); }
    static int holdW(Context c) { return sp(c).getInt("koruma_su", 440); }
    static String phase(Context c) { return sp(c).getString("asama", ""); }
    static String paused(Context c) { return sp(c).getString("duraklat", null); }
    /** Son kararın ortanca iç sıcaklığı; yoksa Integer.MIN_VALUE. */
    static int room(Context c) { return sp(c).getInt("oda_ort", Integer.MIN_VALUE); }
    static String note(Context c) { return sp(c).getString("not", ""); }

    static void setParam(Context c, String key, int v) { sp(c).edit().putInt(key, v).apply(); }

    static void setEnabled(Context c, boolean on) {
        boolean curveWasOn = on && curveOn(c);
        SharedPreferences.Editor e = sp(c).edit().putBoolean("acik", on).remove("duraklat")
                .remove("asama").putInt("son_yazilan", 0).putBoolean("onayli", false);
        if (on) e.putBoolean("egri_acik", false).remove("egri_hedef"); // ikisi aynı anda su hedefi yazmasın
        e.apply();
        log(c, on ? "Oda termostatı açıldı" + (curveWasOn ? " (hava kompanzasyonu kapatıldı)" : "")
                : "Oda termostatı kapatıldı");
    }

    // ---- hava kompanzasyonu (iklim eğrisi): su hedefi dış sıcaklığa göre ----
    static final String DP_AIR = "118";
    /** Dış sıcaklık son 1 saatin ortalaması; su hedefi en sık 30 dakikada bir değişir (kumandadaki t_T4_FRESH_H gibi). */
    static final long AIR_WINDOW_MS = 60 * 60_000, CURVE_REFRESH_MS = 30 * 60_000;
    /** İç sıcaklık hedeften her 1 °C saparsa su 2 °C değişir, en çok ±3 °C. */
    static final int ROOM_GAIN = 2, ROOM_MAX = 3;

    static boolean curveOn(Context c) { return sp(c).getBoolean("egri_acik", false); }
    /** Eğrinin iki noktası, onda bir °C: soğuk gün (t1 → s1) ve ılık gün (t2 → s2). */
    static int cT1(Context c) { return sp(c).getInt("egri_t1", -50); }
    static int cS1(Context c) { return sp(c).getInt("egri_s1", 500); }
    static int cT2(Context c) { return sp(c).getInt("egri_t2", 150); }
    static int cS2(Context c) { return sp(c).getInt("egri_s2", 380); }
    /** Oda düzeltmesinin hedef iç sıcaklığı (onda bir °C); 0 = düzeltme kapalı. */
    static int cRoom(Context c) { return sp(c).getInt("egri_oda", 230); }

    /** Ayar değişince eğri hedefi beklemeden yeniden hesaplansın. */
    static void setCurveParam(Context c, String key, int v) {
        sp(c).edit().putInt(key, v).remove("egri_hedef").apply();
    }

    static void setCurveOn(Context c, boolean on) {
        boolean thermoWasOn = on && enabled(c);
        SharedPreferences.Editor e = sp(c).edit().putBoolean("egri_acik", on).remove("duraklat").remove("egri_hedef")
                .putInt("son_yazilan", 0).putBoolean("onayli", false);
        if (on) e.putBoolean("acik", false).remove("asama");
        e.apply();
        log(c, on ? "Hava kompanzasyonu açıldı" + (thermoWasOn ? " (oda termostatı kapatıldı)" : "")
                : "Hava kompanzasyonu kapatıldı");
    }

    /** Eğrinin bu dış sıcaklıktaki değeri (onda bir °C); noktaların dışında düz devam eder. */
    static float curveAt(Context c, int air) {
        int t1 = cT1(c), t2 = cT2(c), s1 = cS1(c), s2 = cS2(c);
        if (air <= t1) return s1;
        if (air >= t2) return s2;
        return s1 + (float) (air - t1) * (s2 - s1) / (t2 - t1);
    }

    /** Oda düzeltmesi (tam °C): iç sıcaklık hedefin altındaysa artı, üstündeyse eksi. */
    static int roomCorr(Context c, int room) {
        int tgt = cRoom(c);
        if (tgt == 0 || room == Integer.MIN_VALUE) return 0;
        int v = Math.round((tgt - room) / 10f * ROOM_GAIN);
        return Math.max(-ROOM_MAX, Math.min(ROOM_MAX, v));
    }

    /** Yazılacak su hedefi: eğri + oda düzeltmesi, tam dereceye yuvarlanmış, 25–55 °C (evin tamamı yerden ısıtma). */
    static int curveTarget(Context c, int air, int room) {
        int w = Math.round(curveAt(c, air) / 10f) + roomCorr(c, room);
        return Math.max(25, Math.min(55, w)) * 10;
    }

    /** Şu an geçerli eğri hedefi (onda bir °C); henüz hesaplanmadıysa 0. */
    static int curveHeld(Context c) { return sp(c).getInt("egri_hedef", 0); }
    /** Eğri hedefinin son değiştiği an (ms). */
    static long curveSince(Context c) { return sp(c).getLong("egri_zaman", 0); }

    /** Son 1 saatteki dış sıcaklık ortalaması (onda bir °C); ölçüm yoksa Integer.MIN_VALUE. */
    static int air(Context c) { return airAvg(sp(c), System.currentTimeMillis()); }

    private static void addAir(SharedPreferences s, long now, int v) {
        String raw = s.getString("dis_olcumler", "");
        StringBuilder b = new StringBuilder();
        long lastT = 0;
        if (!raw.isEmpty()) for (String p : raw.split(";")) {
            String[] q = p.split(":");
            long t = Long.parseLong(q[0]);
            if (now - t > AIR_WINDOW_MS) continue;
            b.append(p).append(';');
            lastT = t;
        }
        if (now - lastT < SAMPLE_MS) return;
        b.append(now).append(':').append(v);
        s.edit().putString("dis_olcumler", b.toString()).apply();
    }

    private static int airAvg(SharedPreferences s, long now) {
        String raw = s.getString("dis_olcumler", "");
        if (raw.isEmpty()) return Integer.MIN_VALUE;
        long sum = 0;
        int n = 0;
        for (String p : raw.split(";")) {
            String[] q = p.split(":");
            if (now - Long.parseLong(q[0]) > AIR_WINDOW_MS) continue;
            sum += Integer.parseInt(q[1]);
            n++;
        }
        return n == 0 ? Integer.MIN_VALUE : Math.round((float) sum / n);
    }

    static void resume(Context c) {
        sp(c).edit().remove("duraklat").putInt("son_yazilan", 0).putBoolean("onayli", false).apply();
        log(c, "Otomasyon devam ediyor");
    }

    static void pause(Context c, String why) {
        if ((!enabled(c) && !curveOn(c)) || paused(c) != null) return;
        sp(c).edit().putString("duraklat", why).apply();
        log(c, "Duraklatıldı: " + why);
    }

    /** Bir ölçümle karar verir; gerekirse su hedefini gönderir. */
    static synchronized void evaluate(Context c, JSONObject dps, Sender out) {
        SharedPreferences s = sp(c);
        long now = System.currentTimeMillis();
        if (dps.has(DP_ROOM)) addSample(s, now, dps.optInt(DP_ROOM));
        if (dps.has(DP_AIR)) addAir(s, now, dps.optInt(DP_AIR));
        int r = median(s, now);
        if (r != s.getInt("oda_ort", Integer.MIN_VALUE)) s.edit().putInt("oda_ort", r).apply();
        boolean curve = curveOn(c);
        if (!enabled(c) && !curve) return;
        if (paused(c) != null) { setNote(s, ""); return; }
        if (curve) {
            int a = airAvg(s, now);
            if (a == Integer.MIN_VALUE || !dps.has(DP_SET)) { setNote(s, "Dış sıcaklık bekleniyor"); return; }
            if (!heatingNow(s, dps)) return;
            int want = curveTarget(c, a, r), held = s.getInt("egri_hedef", 0);
            if (held == 0 || (want != held && now - s.getLong("egri_zaman", 0) >= CURVE_REFRESH_MS)) {
                s.edit().putInt("egri_hedef", want).putLong("egri_zaman", now).apply();
                held = want;
            }
            write(c, s, dps, held, now, out, String.format(TR, " (dış %.1f °C)", a / 10f));
            return;
        }
        if (r == Integer.MIN_VALUE || !dps.has(DP_SET)) { setNote(s, "İç sıcaklık bekleniyor"); return; }

        String ph = phase(c);
        String np = r <= lo(c) ? HEAT : r >= hi(c) ? HOLD : ph.isEmpty() ? (r < hi(c) ? HEAT : HOLD) : ph;
        if (!np.equals(ph)) {
            s.edit().putString("asama", np).apply();
            log(c, String.format(TR, "İç %.1f °C → %s", r / 10f, np.equals(HEAT) ? "ısıtma" : "koruma"));
        }

        if (!heatingNow(s, dps)) return;
        write(c, s, dps, np.equals(HEAT) ? heatW(c) : holdW(c), now, out, "");
    }

    /** Cihaz açık ve ısıtıyorsa true; değilse nedenini not eder. */
    private static boolean heatingNow(SharedPreferences s, JSONObject dps) {
        if (!dps.optBoolean("1", false)) { setNote(s, "Cihaz kapalı, su hedefi değiştirilmiyor"); return false; }
        String mode = dps.optString("109", "");
        if (!mode.equals("heat") && !mode.equals("heat_hot_water")) {
            setNote(s, "Cihaz ısıtma modunda değil, su hedefi değiştirilmiyor");
            return false;
        }
        setNote(s, "");
        return true;
    }

    /** Su hedefini gerekirse gönderir; başka yerden değiştirildiyse otomasyonu duraklatır. */
    private static void write(Context c, SharedPreferences s, JSONObject dps, int target, long now, Sender out,
                              String why) {
        int cur = dps.optInt(DP_SET);
        int last = s.getInt("son_yazilan", 0);
        if (last > 0) {
            if (cur == last) {
                s.edit().putBoolean("onayli", true).apply();
            } else if (s.getBoolean("onayli", false)) {
                pause(c, String.format(TR, "su hedefi başka yerden %d °C yapıldı", Math.round(cur / 10f)));
                return;
            } else if (now - s.getLong("son_yazma", 0) < CONFIRM_MS) {
                return; // gönderildi, cihazın onaylaması bekleniyor
            }
        }
        if (cur == target && last == target) return;
        if (cur == target) { s.edit().putInt("son_yazilan", target).putBoolean("onayli", true).apply(); return; }
        if (out.send("{\"" + DP_SET + "\":" + target + "}")) {
            s.edit().putInt("son_yazilan", target).putLong("son_yazma", now).putBoolean("onayli", false).apply();
            log(c, String.format(TR, "Su hedefi %d → %d °C", Math.round(cur / 10f), target / 10) + why);
        }
    }

    private static void setNote(SharedPreferences s, String n) {
        if (!n.equals(s.getString("not", ""))) s.edit().putString("not", n).apply();
    }

    private static void addSample(SharedPreferences s, long now, int v) {
        String raw = s.getString("olcumler", "");
        String[] parts = raw.isEmpty() ? new String[0] : raw.split(";");
        if (parts.length > 0) {
            String[] lastP = parts[parts.length - 1].split(":");
            if (now - Long.parseLong(lastP[0]) < SAMPLE_MS) return;
        }
        StringBuilder b = new StringBuilder();
        int from = Math.max(0, parts.length - 2);
        for (int i = from; i < parts.length; i++) b.append(parts[i]).append(';');
        b.append(now).append(':').append(v);
        s.edit().putString("olcumler", b.toString()).apply();
    }

    private static int median(SharedPreferences s, long now) {
        String raw = s.getString("olcumler", "");
        if (raw.isEmpty()) return Integer.MIN_VALUE;
        int[] v = new int[3];
        int n = 0;
        for (String p : raw.split(";")) {
            String[] q = p.split(":");
            if (now - Long.parseLong(q[0]) > MAX_AGE_MS) continue;
            v[n++] = Integer.parseInt(q[1]);
        }
        if (n == 0) return Integer.MIN_VALUE;
        int[] w = Arrays.copyOf(v, n);
        Arrays.sort(w);
        return n == 2 ? Math.round((w[0] + w[1]) / 2f) : w[n / 2];
    }

    // ---- işlem geçmişi (en yeni başta, en çok 40) ----
    static synchronized void log(Context c, String msg) {
        try {
            JSONArray a = new JSONArray(sp(c).getString("gecmis", "[]"));
            JSONArray b = new JSONArray();
            b.put(new JSONObject().put("t", System.currentTimeMillis()).put("m", msg));
            for (int i = 0; i < a.length() && i < 39; i++) b.put(a.get(i));
            sp(c).edit().putString("gecmis", b.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** "12.12 10:42 · İç 23,2 °C → koruma" biçiminde satırlar. */
    static String[] history(Context c, int max) {
        try {
            JSONArray a = new JSONArray(sp(c).getString("gecmis", "[]"));
            int n = Math.min(max, a.length());
            String[] out = new String[n];
            SimpleDateFormat today = new SimpleDateFormat("HH:mm", TR), other = new SimpleDateFormat("d MMM HH:mm", TR);
            String todayKey = new SimpleDateFormat("yyyyMMdd", TR).format(new Date());
            SimpleDateFormat key = new SimpleDateFormat("yyyyMMdd", TR);
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(i);
                Date d = new Date(o.getLong("t"));
                out[i] = (key.format(d).equals(todayKey) ? today : other).format(d) + "  ·  " + o.getString("m");
            }
            return out;
        } catch (Exception e) {
            return new String[0];
        }
    }
}
