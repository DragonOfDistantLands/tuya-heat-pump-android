package local.isipompasi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Arıza defteri: ısı pompasının bildirdiği arıza kodları (DP 6 bit eşlemi, DP 130 "arıza var")
 * değiştikçe başlangıç ve bitiş zamanlarını kaydeder; yeni arızada telefona bildirim gönderir.
 * Hem ekran açıkken (MainActivity) hem 15 dakikalık arka plan ölçümünde (SampleJob) çağrılır.
 *
 * Kodların anlamları: Arçelik AHPH-MM10 kullanım kılavuzu, 13. bölüm "Sorun giderme" (s. 105–111),
 * kısaltılarak. Isı pompası Tuya'ya yalnızca 30 kod bildirebiliyor (E01–E16, P01–P14); uygulama bu
 * etiketlerin duvar kumandasındaki kodlarla aynı olduğunu varsayar.
 */
final class Ariza {
    static final String DP_FAULT = "6", DP_FAULT_FLAG = "130";
    /** DP 6'nın bitleri, sırayla (Tuya ürün tanımı). */
    static final String[] BITS = {"E01", "E02", "E03", "E04", "E05", "E06", "E07", "E08", "E09", "E10",
            "E11", "E12", "E13", "E14", "E15", "E16", "P01", "P02", "P03", "P04", "P05", "P06", "P07", "P08", "P09",
            "P10", "P11", "P12", "P13", "P14"};
    /** DP 130 "arıza var" derken hiçbir kod biti yanmıyorsa kayda geçen ad. */
    static final String NO_CODE = "Kodsuz";

    /** {kod, anlam, kısa açıklama (boş olabilir)} — kılavuzdaki sırayla. */
    static final String[][] PROTECTION = {
            {"P01", "Su akışı koruması", "Su az, akış anahtarı arızalı ya da devre tıkalı: vanalar açık mı, filtre temiz mi?"},
            {"P02", "Yüksek basınç koruması", "Su debisi düşük, basınç anahtarı arızalı, devre tıkalı ya da genleşme vanası kilitli."},
            {"P03", "Düşük basınç koruması", "Soğutucu gaz eksik, tıkanma ya da dış hava / su sıcaklığı çalışma aralığı dışında."},
            {"P04", "Yoğuşturucu aşırı ısınma koruması", "Fanın hava akışı engelli, yoğuşturucu kirli ya da T3 sensörü arızalı."},
            {"P05", "Basma (çıkış gazı) sıcaklığı koruması", "Soğutucu gaz eksik ya da basma sıcaklık sensörü arızalı."},
            {"P06", "Çıkış suyu donma koruması", "Su debisi düşük, eşanjör ya da Y filtre tıkalı veya ısı ihtiyacı çok az."},
            {"P07", "Yoğuşturucu borusu donma koruması", "Soğutucu gaz eksik ya da su / gaz devresinde tıkanma."},
            {"P08", "Orta basınç koruması", "Orta basınç anahtarının devresi açık."},
            {"P10", "Düşük basınç sensörü koruması", "Soğutucu gaz eksik, tıkanma ya da çalışma aralığı dışında."},
            {"P11", "DC fan 1 arızası", "Fan arızalı ya da sıkışmış, veya ana kart arızalı."},
            {"P13", "4 yollu vana arızası", "Giriş / çıkış suyu sensörleri yer değiştirmiş, vana ya da kart arızalı."},
            {"P21", "DC su pompası arızası", "Pompa arızalı ya da sıkışmış, su az veya vana kapalı."},
            {"P25", "Çıkış basıncı sensörü arızası", "Sensör kablosu, sensör ya da ana kart arızalı."},
    };
    static final String[][] ERRORS = {
            {"E01", "Kumanda ile iletişim hatası", "Kumanda kablosu, kumanda ya da ana kart."},
            {"E02", "TP basma sıcaklık sensörü arızası", ""},
            {"E03", "T3 serpantin sıcaklık sensörü arızası", ""},
            {"E04", "T4 dış hava sıcaklık sensörü arızası", ""},
            {"E05", "T5 sıvı borusu sıcaklık sensörü arızası", ""},
            {"E06", "TH dönüş havası sıcaklık sensörü arızası", ""},
            {"E07", "TW su tankı sıcaklık sensörü arızası", ""},
            {"E08", "T6 giriş suyu sıcaklık sensörü arızası", ""},
            {"E09", "T7 çıkış suyu sıcaklık sensörü arızası", ""},
            {"E10", "Ana kart ile sürücü kartı arasında iletişim arızası", ""},
            {"E14", "Düşük basınç sensörü (LPS) arızası", ""},
            {"E15", "DC bara voltajı çok düşük", "Kablolama ya da IPM modülü."},
            {"E16", "DC bara voltajı çok yüksek", ""},
            {"E17", "AC giriş akımı koruması", ""},
            {"E18", "IPM modülü anormal", ""},
            {"E19", "PFC anormal", ""},
            {"E20", "Kompresör çalıştırılamıyor", "Kablolama ya da IPM modülü."},
            {"E21", "Kompresör faz kaybı", ""},
            {"E22", "IPM modülü sıfırlandı", ""},
            {"E23", "Kompresörde aşırı akım", ""},
            {"E24", "PFC modülü aşırı sıcak", ""},
            {"E25", "Akım ölçme devresi arızası", ""},
            {"E26", "Kompresör adım kaçırdı", ""},
            {"E27", "PFC sıcaklık sensörü anormal", ""},
            {"E28", "İletişim arızası", ""},
            {"E29", "IPM modülü aşırı sıcak", ""},
            {"E30", "IPM sıcaklık sensörü arızası", ""},
            {"E34", "AC giriş voltajı anormal", ""},
            {"E35", "Sürücü kartı EEPROM hatası", ""},
            {"E36", "Elektrik kesilmesi sonrası sıfırlama", ""},
    };

    private static final String P = "ariza";
    static final int LOG_MAX = 100;
    private static final String CHANNEL = "ariza";
    private static final int NOTE_ID = 6130;
    static final String EXTRA_OPEN = "ariza_defteri";

    private Ariza() {}

    /** Kodun kılavuzdaki anlamı; kılavuzda yoksa null. */
    static String meaning(String code) {
        for (String[][] t : new String[][][]{PROTECTION, ERRORS}) {
            for (String[] r : t) if (r[0].equals(code)) return r[1];
        }
        return null;
    }

    /** Isı pompasının 30 kodundan biri mi (uygulamaya ulaşabilir mi), yoksa yalnız kumandada mı görünür. */
    static boolean reportable(String code) {
        for (String b : BITS) if (b.equals(code)) return true;
        return false;
    }

    /** Şu an etkin arızalar; DP'ler yoksa null (bilinmiyor). */
    static List<String> active(JSONObject dps) {
        if (!dps.has(DP_FAULT) && !dps.has(DP_FAULT_FLAG)) return null;
        List<String> out = new ArrayList<>();
        long bits = dps.optLong(DP_FAULT, 0);
        for (int i = 0; i < BITS.length; i++) if ((bits >> i & 1) != 0) out.add(BITS[i]);
        if (out.isEmpty() && dps.optBoolean(DP_FAULT_FLAG, false)) out.add(NO_CODE);
        return out;
    }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    /** Değişen arızaları deftere yazar, yenisi varsa bildirir. */
    static void observe(Context c, JSONObject dps) {
        List<String> now = active(dps);
        if (now == null) return;
        List<String> started = new ArrayList<>(), ended = new ArrayList<>();
        synchronized (Ariza.class) {
            SharedPreferences s = sp(c);
            if (!s.contains("basla")) s.edit().putLong("basla", System.currentTimeMillis()).commit();
            String before = s.getString("aktif", "");
            String after = join(now);
            if (after.equals(before)) return;
            List<String> old = before.isEmpty() ? new ArrayList<>() : split(before);
            for (String k : now) if (!old.contains(k)) started.add(k);
            for (String k : old) if (!now.contains(k)) ended.add(k);
            long t = System.currentTimeMillis();
            try {
                JSONArray log = new JSONArray(s.getString("kayit", "[]"));
                JSONArray out = new JSONArray();
                for (String k : started) out.put(new JSONObject().put("t", t).put("k", k).put("d", 1));
                for (String k : ended) out.put(new JSONObject().put("t", t).put("k", k).put("d", 0));
                for (int i = 0; i < log.length() && out.length() < LOG_MAX; i++) out.put(log.get(i));
                s.edit().putString("aktif", after).putString("kayit", out.toString()).commit();
            } catch (Exception e) {
                return;
            }
        }
        if (!started.isEmpty()) notifyFault(c, now);
        else if (now.isEmpty()) cancelNote(c);
    }

    /** Defter, en yeni başta: her öğe {t: ms, k: kod, d: 1 başladı / 0 bitti}. */
    static JSONArray log(Context c) {
        try {
            return new JSONArray(sp(c).getString("kayit", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    /** Defterin tutulmaya başladığı an (0: henüz değil). */
    static long since(Context c) { return sp(c).getLong("basla", 0); }

    static String describe(String code) {
        if (NO_CODE.equals(code)) return "Arıza var, kod bildirilmedi";
        String m = meaning(code);
        return m != null ? m : "Kılavuzda yok; duvar kumandasındaki koda bakın";
    }

    private static void notifyFault(Context c, List<String> now) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Isı pompası arızası",
                NotificationManager.IMPORTANCE_HIGH));
        StringBuilder title = new StringBuilder("Isı pompası arıza verdi: ");
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < now.size(); i++) {
            String k = now.get(i);
            title.append(i > 0 ? ", " : "").append(k);
            body.append(body.length() > 0 ? "\n" : "").append(k).append(" · ").append(describe(k));
        }
        Intent open = new Intent(c, MainActivity.class).putExtra(EXTRA_OPEN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, NOTE_ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_log)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ERROR)
                .build();
        nm.notify(NOTE_ID, n);
    }

    private static void cancelNote(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(NOTE_ID);
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() > 0 ? "," : "").append(s);
        return b.toString();
    }

    private static List<String> split(String s) {
        List<String> l = new ArrayList<>();
        for (String p : s.split(",")) if (!p.isEmpty()) l.add(p);
        return l;
    }
}
