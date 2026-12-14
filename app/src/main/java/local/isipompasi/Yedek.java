package local.isipompasi;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Kullanıcının seçtiği yerdeki (Google Drive) yedek dosyası: enerji.csv, sicaklik.csv ve ayarlar.json
 * (fatura fiyatı, oda termostatı ayarları ve işlem geçmişi). Yer bir kez seçilir; sonra dosya günde bir
 * kez kendiliğinden güncellenir. Tuya hesabı ve cihaz anahtarı yedeğe konmaz: yeni telefonda bir kez
 * giriş yapılır. Android'in kendi Google yedeği (res/xml/yedek_kurallari.xml) bunun yanında ayrıca çalışır.
 */
final class Yedek {
    static final String MIME = "application/zip";
    private static final String P = "yedek";
    private static final String META = "ayarlar.json";
    private static final long DAY_MS = 24 * 3600 * 1000L, RETRY_MS = 3600 * 1000L;
    private static final long MAX_BYTES = 64L << 20;
    private static final int RW = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    /** Yedeklenen ayar dosyaları ("enerji" ayrıca, kayıtlarla birlikte ele alınır). */
    private static final String[] PREFS = {"fatura", "otomasyon", "ariza"};
    /** Oda termostatının anlık çalışma durumu: başka telefona taşınmaz, iki telefon aynı anda yazmasın diye. */
    private static final Set<String> RUNTIME = new HashSet<>(Arrays.asList(
            "acik", "duraklat", "asama", "son_yazilan", "son_yazma", "onayli", "not", "oda_ort", "olcumler",
            "aktif", // "aktif": o telefonun gördüğü anlık arıza durumu
            "egri_acik", "egri_hedef", "egri_zaman", "dis_olcumler")); // hava kompanzasyonu: açık/anlık durum
    private static final int HISTORY_MAX = 40; // Thermo.log ile aynı

    private Yedek() {}

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    static Uri target(Context c) {
        String s = sp(c).getString("uri", null);
        return s == null ? null : Uri.parse(s);
    }

    static long lastOk(Context c) { return sp(c).getLong("son", 0); }

    /** Son denemenin hatası; son başarılı yedekten sonra olduysa. */
    static String lastError(Context c) {
        SharedPreferences s = sp(c);
        return s.getLong("hata_zaman", 0) > s.getLong("son", 0) ? s.getString("hata", null) : null;
    }

    /** Telefonun adıyla dosya adı: iki telefon birbirinin yedeğinin üzerine yazmasın. */
    static String defaultName(Context c) {
        String n = Settings.Global.getString(c.getContentResolver(), Settings.Global.DEVICE_NAME);
        if (n == null || n.trim().isEmpty()) n = android.os.Build.MODEL;
        n = n.replaceAll("[^A-Za-z0-9 ._-]", "").trim().replaceAll("\\s+", "-");
        return "IsiPompasi-yedek" + (n.isEmpty() ? "" : "-" + n) + ".zip";
    }

    /** Yeni yedek yeri (null: yedeklemeyi kapat). Önceki yerin izni bırakılır. */
    static synchronized void setTarget(Context c, Uri uri) {
        ContentResolver cr = c.getContentResolver();
        Uri old = target(c);
        if (old != null && !old.equals(uri)) {
            try { cr.releasePersistableUriPermission(old, RW); } catch (Exception ignored) {}
        }
        if (uri == null) {
            sp(c).edit().clear().commit();
            return;
        }
        cr.takePersistableUriPermission(uri, RW);
        sp(c).edit().clear().putString("uri", uri.toString()).commit();
    }

    /** Yer seçilmişse ve son yedek bir günden eskiyse yedekler (hata olursa en erken 1 saat sonra yine dener). */
    static synchronized void auto(Context c) {
        if (target(c) == null) return;
        long now = System.currentTimeMillis();
        if (now - lastOk(c) < DAY_MS && now >= lastOk(c)) return;
        long tried = sp(c).getLong("hata_zaman", 0);
        if (now - tried < RETRY_MS && now >= tried) return;
        try {
            backupNow(c);
        } catch (IOException ignored) {
            // hata ayarlara yazıldı, Ayarlar ekranında görünür
        }
    }

    static synchronized void backupNow(Context c) throws IOException {
        Uri uri = target(c);
        if (uri == null) throw new IOException("Yedek yeri seçilmedi");
        try {
            write(c, uri, pack(c));
            sp(c).edit().putLong("son", System.currentTimeMillis()).remove("hata").remove("hata_zaman").commit();
        } catch (IOException | RuntimeException e) {
            String m = message(e);
            sp(c).edit().putString("hata", m).putLong("hata_zaman", System.currentTimeMillis()).commit();
            throw new IOException(m, e);
        }
    }

    static String message(Throwable e) {
        if (e instanceof FileNotFoundException) return "Yedek dosyası bulunamadı (silinmiş olabilir); yeri yeniden seç";
        if (e instanceof SecurityException) return "Yedek dosyasına erişim izni yok; yeri yeniden seç";
        if (e.getCause() != null && e.getMessage() != null && e.getMessage().equals(e.getCause().toString())) {
            return message(e.getCause());
        }
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private static void write(Context c, Uri uri, byte[] data) throws IOException {
        ContentResolver cr = c.getContentResolver();
        OutputStream out;
        try {
            out = cr.openOutputStream(uri, "wt");
        } catch (SecurityException e) {
            throw e;
        } catch (Exception e) {
            try {
                out = cr.openOutputStream(uri, "w"); // bazı sağlayıcılar "wt" kipini tanımıyor
            } catch (Exception e2) {
                if (e instanceof IOException) throw (IOException) e;
                throw new IOException(message(e), e);
            }
        }
        if (out == null) throw new IOException("Yedek dosyası açılamadı");
        try (OutputStream o = out) {
            o.write(data);
            o.flush();
        }
    }

    // ---- paketleme ----

    static byte[] pack(Context c) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            synchronized (EnergyLog.LOCK) {
                for (String name : new String[]{EnergyLog.FILE, EnergyLog.TEMP_FILE}) {
                    File f = new File(c.getFilesDir(), name);
                    if (!f.exists()) continue;
                    z.putNextEntry(new ZipEntry(name));
                    z.write(readAll(new FileInputStream(f), MAX_BYTES));
                    z.closeEntry();
                }
            }
            JSONObject prefs = new JSONObject();
            for (String p : PREFS) prefs.put(p, dumpPrefs(c.getSharedPreferences(p, Context.MODE_PRIVATE)));
            JSONObject meta = new JSONObject()
                    .put("uygulama", "isipompasi")
                    .put("surum", 1)
                    .put("zaman", System.currentTimeMillis())
                    .put("cihaz", defaultName(c))
                    .put("ayarlar", prefs);
            z.putNextEntry(new ZipEntry(META));
            z.write(meta.toString(1).getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        } catch (JSONException e) {
            throw new IOException("Ayarlar paketlenemedi", e);
        }
        return bos.toByteArray();
    }

    private static JSONObject dumpPrefs(SharedPreferences sp) throws JSONException {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            Object v = e.getValue();
            String t;
            Object jv = v;
            if (v instanceof Boolean) t = "b";
            else if (v instanceof Integer) t = "i";
            else if (v instanceof Long) t = "l";
            else if (v instanceof Float) { t = "f"; jv = ((Float) v).doubleValue(); }
            else if (v instanceof String) t = "s";
            else if (v instanceof Set) { t = "S"; jv = new JSONArray((Set<?>) v); }
            else continue;
            o.put(e.getKey(), new JSONObject().put("t", t).put("v", jv));
        }
        return o;
    }

    private static void putPref(SharedPreferences.Editor ed, String k, JSONObject tv) throws JSONException {
        String t = tv.getString("t");
        switch (t) {
            case "b": ed.putBoolean(k, tv.getBoolean("v")); break;
            case "i": ed.putInt(k, tv.getInt("v")); break;
            case "l": ed.putLong(k, tv.getLong("v")); break;
            case "f": ed.putFloat(k, (float) tv.getDouble("v")); break;
            case "s": ed.putString(k, tv.getString("v")); break;
            case "S": {
                JSONArray a = tv.getJSONArray("v");
                Set<String> s = new HashSet<>();
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                ed.putStringSet(k, s);
                break;
            }
            default: throw new JSONException("tür " + t);
        }
    }

    // ---- geri yükleme ----

    /**
     * Yedeği bu telefondakilerle birleştirir; hiçbir şey silinmez. Kayıtlarda bu telefonun kendi kaydı
     * esastır: yedekten yalnızca bu telefonun kayıt aralığının dışında kalan satırlar alınır (iki telefon
     * aynı saatleri kaydettiyse enerji iki kez sayılmaz). Ayarlar yalnızca bu telefonda yoksa alınır.
     * Kullanıcıya gösterilecek özeti döner.
     */
    static String restore(Context c, Uri uri) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Dosya açılamadı");
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(in)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String n = e.getName();
                if (!n.equals(META) && !n.equals(EnergyLog.FILE) && !n.equals(EnergyLog.TEMP_FILE)) continue;
                byte[] b = readAll(z, MAX_BYTES - total);
                total += b.length;
                files.put(n, b);
            }
        }
        byte[] metaBytes = files.get(META);
        JSONObject meta;
        try {
            meta = metaBytes == null ? null : new JSONObject(new String(metaBytes, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            meta = null;
        }
        if (meta == null || !"isipompasi".equals(meta.optString("uygulama"))) {
            throw new IOException("Bu dosya bir Isı Pompası yedeği değil");
        }

        int[] addedE = {0}, addedT = {0};
        synchronized (EnergyLog.LOCK) {
            long lastE = mergeFile(c, EnergyLog.FILE, files.get(EnergyLog.FILE), true, addedE);
            long lastT = mergeFile(c, EnergyLog.TEMP_FILE, files.get(EnergyLog.TEMP_FILE), false, addedT);
            SharedPreferences en = c.getSharedPreferences("enerji", Context.MODE_PRIVATE);
            en.edit().putLong("son", Math.max(en.getLong("son", 0), lastE))
                    .putLong("sicaklik_son", Math.max(en.getLong("sicaklik_son", 0), lastT)).commit();
        }
        int settings;
        try {
            settings = mergePrefs(c, meta.optJSONObject("ayarlar"));
        } catch (JSONException e) {
            throw new IOException("Yedekteki ayarlar okunamadı", e);
        }

        StringBuilder s = new StringBuilder();
        if (addedE[0] == 0 && addedT[0] == 0 && settings == 0) {
            s.append("Yedekte bu telefonda olmayan bir kayıt ya da ayar yoktu; hiçbir şey değişmedi.");
        } else {
            s.append("Enerji kaydına ").append(addedE[0]).append(" ölçüm, sıcaklık geçmişine ")
                    .append(addedT[0]).append(" satır eklendi.");
            if (settings > 0) s.append(" Bu telefonda olmayan ").append(settings).append(" ayar yedekten alındı.");
        }
        if (!Thermo.enabled(c)) s.append("\n\nOda termostatı bu telefonda kapalı; açmak istersen Otomasyon sekmesinden aç.");
        return s.toString();
    }

    /** Birleştirir ve dosyaya yazar; birleşik kaydın son zamanını döner (kayıt yoksa 0). */
    private static long mergeFile(Context c, String name, byte[] backup, boolean energy, int[] added)
            throws IOException {
        File f = new File(c.getFilesDir(), name);
        String local = f.exists() ? new String(readAll(new FileInputStream(f), MAX_BYTES), StandardCharsets.UTF_8) : "";
        String merged = backup == null ? null
                : mergeCsv(local, new String(backup, StandardCharsets.UTF_8), energy, added);
        if (merged != null && added[0] > 0) {
            File tmp = new File(c.getFilesDir(), name + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(merged.getBytes(StandardCharsets.UTF_8));
                o.getFD().sync();
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException(name + " yazılamadı");
            }
            local = merged;
        }
        long last = 0;
        for (Row r : rows(local)) last = Math.max(last, r.ts);
        return last;
    }

    private static final class Row {
        final long ts, prevTs;
        final String line;
        Row(long ts, long prevTs, String line) { this.ts = ts; this.prevTs = prevTs; this.line = line; }
    }

    private static List<Row> rows(String text) {
        List<Row> out = new ArrayList<>();
        long prev = -1;
        for (String line : text.split("\n")) {
            line = line.trim();
            int i = line.indexOf(',');
            if (i <= 0) continue;
            long ts;
            try {
                ts = Long.parseLong(line.substring(0, i));
            } catch (NumberFormatException e) {
                continue;
            }
            out.add(new Row(ts, prev, line));
            prev = ts;
        }
        return out;
    }

    /**
     * İki kaydı birleştirir (saf Java; masaüstünde de sınanabilir). Bu telefonun satırları olduğu gibi
     * kalır; yedekten yalnızca bu telefonun ilk ve son kaydı arasının dışındaki satırlar eklenir.
     * Enerji kaydında, öncülü değişen satırın süresi EnergyLog'un kuralıyla (en çok 30 dk) yeniden
     * hesaplanır. Eklenen satır sayısı added[0]'a yazılır.
     */
    static String mergeCsv(String local, String backup, boolean energy, int[] added) {
        List<Row> mine = rows(local), theirs = rows(backup);
        long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
        for (Row r : mine) { lo = Math.min(lo, r.ts); hi = Math.max(hi, r.ts); }
        List<Row> all = new ArrayList<>(mine);
        int n = 0;
        for (Row r : theirs) {
            if (r.ts < lo || r.ts > hi) { all.add(r); n++; }
        }
        added[0] = n;
        if (n == 0) return local;
        Collections.sort(all, (a, b) -> Long.compare(a.ts, b.ts)); // kararlı sıralama
        StringBuilder sb = new StringBuilder();
        long prev = -1;
        for (Row r : all) {
            if (r.ts == prev) continue; // aynı an iki kez sayılmasın
            String line = r.line;
            if (energy && prev >= 0 && r.prevTs != prev) {
                String[] p = line.split(",", -1);
                if (p.length >= 4) {
                    p[1] = Long.toString(Math.min(r.ts - prev, EnergyLog.MAX_GAP_SEC));
                    line = String.join(",", p);
                }
            }
            sb.append(line).append('\n');
            prev = r.ts;
        }
        return sb.toString();
    }

    /** Ayarlar: bu telefonda olmayanlar alınır; işlem geçmişi birleştirilir. Değişen ayar sayısını döner. */
    private static int mergePrefs(Context c, JSONObject all) throws JSONException {
        if (all == null) return 0;
        int n = 0;
        for (String p : PREFS) {
            JSONObject o = all.optJSONObject(p);
            if (o == null) continue;
            SharedPreferences sp = c.getSharedPreferences(p, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();
            boolean changed = false;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                if (RUNTIME.contains(k)) continue;
                JSONObject tv = o.getJSONObject(k);
                if ("otomasyon".equals(p) && "gecmis".equals(k)) {
                    synchronized (Thermo.class) { // Thermo.log ile aynı kilit
                        String mine = sp.getString("gecmis", "[]");
                        String merged = mergeHistory(mine, tv.optString("v", "[]"), "m", HISTORY_MAX);
                        if (!merged.equals(mine)) { ed.putString("gecmis", merged); changed = true; n++; }
                    }
                    continue;
                }
                if ("ariza".equals(p) && "kayit".equals(k)) {
                    synchronized (Ariza.class) { // Ariza.observe ile aynı kilit
                        String mine = sp.getString("kayit", "[]");
                        String merged = mergeHistory(mine, tv.optString("v", "[]"), "k", Ariza.LOG_MAX);
                        if (!merged.equals(mine)) { ed.putString("kayit", merged); changed = true; n++; }
                    }
                    continue;
                }
                if (sp.contains(k)) continue; // bu telefondaki ayar korunur
                putPref(ed, k, tv);
                changed = true;
                n++;
            }
            if (changed) ed.commit();
        }
        return n;
    }

    /** İki kaydı zamana göre (en yeni başta) birleştirir, tekrarları (t + alan + d) atar, en çok max tutar. */
    static String mergeHistory(String mine, String theirs, String field, int max) throws JSONException {
        JSONArray a = new JSONArray(mine), b = new JSONArray(theirs);
        List<JSONObject> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int fromMine = 0;
        for (JSONArray arr : new JSONArray[]{a, b}) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (seen.add(o.optLong("t") + "|" + o.optString(field) + "|" + o.optString("d"))) list.add(o);
            }
            if (arr == a) fromMine = list.size();
        }
        if (list.size() == fromMine) return mine; // yedekte yeni satır yok
        Collections.sort(list, (x, y) -> Long.compare(y.optLong("t"), x.optLong("t")));
        JSONArray out = new JSONArray();
        for (int i = 0; i < list.size() && i < max; i++) out.put(list.get(i));
        return out.toString();
    }

    private static byte[] readAll(InputStream in, long max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        try {
            for (int r; (r = in.read(buf)) > 0; ) {
                b.write(buf, 0, r);
                if (b.size() > max) throw new IOException("Dosya beklenenden büyük");
            }
        } finally {
            if (!(in instanceof ZipInputStream)) in.close();
        }
        return b.toByteArray();
    }
}
