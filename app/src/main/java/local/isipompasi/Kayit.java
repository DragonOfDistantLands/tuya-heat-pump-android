package local.isipompasi;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONObject;

/**
 * Ayrıntılı kayıt: her ölçümde ısı pompasının bütün değerleri tek satır JSON ("detay.jsonl";
 * ekran açıkken dakikada bir, kapalıyken 15 dakikada bir). Ayrıca enerji/sıcaklık kayıtlarının ve
 * otomasyon/arıza geçmişinin bir kopyası. Hepsi uygulamanın harici klasöründe durur
 * (Android/data/com.aslabs.isipompasi/files): başka uygulamalar okuyamaz, bilgisayardan adb ile
 * okunup incelenebilir. Tuya oturumu ve anahtarlar buraya yazılmaz.
 */
final class Kayit {
    static final String DETAY = "detay.jsonl";
    private static final long KEEP_SEC = 21L * 24 * 3600;   // üç hafta
    private static final long MAX_BYTES = 12_000_000;

    private Kayit() {}

    /** Bütün DP'lerin o anki hâli; en çok 50 sn'de bir satır. */
    static void detay(Context c, JSONObject dps) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null || dps == null || dps.length() == 0) return;
        long now = System.currentTimeMillis() / 1000;
        synchronized (EnergyLog.LOCK) {
            SharedPreferences sp = c.getSharedPreferences("enerji", Context.MODE_PRIVATE);
            if (now - sp.getLong("detay_son", 0) < 50) return;
            File f = new File(dir, DETAY);
            try (FileWriter fw = new FileWriter(f, true)) {
                JSONObject o = new JSONObject();
                o.put("t", now);
                for (Iterator<String> it = dps.keys(); it.hasNext(); ) {
                    String k = it.next();
                    o.put(k, dps.get(k));
                }
                fw.write(o.toString());
                fw.write('\n');
            } catch (Exception e) {
                return;
            }
            sp.edit().putLong("detay_son", now).apply();
            if (f.length() > MAX_BYTES) trim(f, now - KEEP_SEC);
        }
    }

    /** Eski satırları atar; dosya yine büyükse son yarısını tutar. */
    private static void trim(File f, long from) {
        java.util.ArrayList<String> keep = new java.util.ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String line; (line = r.readLine()) != null; ) {
                int i = line.indexOf(',');
                int j = line.indexOf(':');
                long t;
                try { t = Long.parseLong(line.substring(j + 1, i)); } catch (Exception e) { continue; }
                if (t >= from) keep.add(line);
            }
        } catch (Exception e) {
            return;
        }
        int start = 0;
        long size = 0;
        for (String s : keep) size += s.length() + 1;
        while (size > MAX_BYTES / 2 && start < keep.size()) size -= keep.get(start++).length() + 1;
        try (FileWriter fw = new FileWriter(f, false)) {
            for (int k = start; k < keep.size(); k++) { fw.write(keep.get(k)); fw.write('\n'); }
        } catch (IOException ignored) {
        }
    }

    /** enerji.csv, sicaklik.csv ve otomasyon/arıza geçmişinin kopyası (incelemek için). */
    static void kopyala(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return;
        synchronized (EnergyLog.LOCK) {
            copy(new File(c.getFilesDir(), EnergyLog.FILE), new File(dir, EnergyLog.FILE));
            copy(new File(c.getFilesDir(), EnergyLog.TEMP_FILE), new File(dir, EnergyLog.TEMP_FILE));
        }
        try {
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis() / 1000);
            for (String p : new String[]{"otomasyon", "ariza", "enerji"}) {
                JSONObject s = new JSONObject();
                for (Map.Entry<String, ?> e : c.getSharedPreferences(p, Context.MODE_PRIVATE).getAll().entrySet())
                    s.put(e.getKey(), String.valueOf(e.getValue()));
                o.put(p, s);
            }
            try (FileWriter fw = new FileWriter(new File(dir, "gecmis.json"), false)) {
                fw.write(o.toString(1));
            }
        } catch (Exception ignored) {
        }
    }

    private static void copy(File from, File to) {
        if (!from.exists()) return;
        File tmp = new File(to.getPath() + ".tmp");
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to); }
    }
}
