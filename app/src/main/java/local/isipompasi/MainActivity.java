package local.isipompasi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Üç sekme, alttaki menüyle: Ana (oda, durum, aç/kapa, su), Ayarlar (hedef sıcaklık, mod,
 * Sessiz/Tatil), Performans (güç ve tüm çalışma değerleri). Dönmeye, geniş ekrana ve büyük
 * yazı boyutuna uyum sağlar.
 */
public final class MainActivity extends Activity implements PumpLink.Listener {

    // ---- veri noktaları (bkz. DP-HARITASI.md) ----
    static final String DP_POWER = "1", DP_FAULT = "6", DP_MUTE = "101", DP_MODE = "109", DP_HOLIDAY = "165";
    static final String DP_COOL_SET = "102", DP_HEAT_SET = "103", DP_DHW_SET = "104", DP_AUTO_SET = "105";
    static final String DP_IN = "106", DP_OUT = "107", DP_TANK = "108", DP_AMB = "118", DP_ROOM = "181";
    static final String DP_DISC = "119", DP_SUCT = "120", DP_FREQ = "121", DP_MEEV = "122", DP_AEEV = "123";
    static final String DP_ACFAN = "124", DP_FAN1 = "125", DP_FAN2 = "126", DP_FLOW = "127";
    static final String DP_VOLT = "128", DP_AMP = "129", DP_PUMP = "116", DP_VALVE = "117", DP_DEFROST = "115";
    static final String DP_FREEZE = "114", DP_PROTECT = "110", DP_FAULT_FLAG = "130";

    static final String[] FAULT_LABELS = {"E01", "E02", "E03", "E04", "E05", "E06", "E07", "E08", "E09", "E10",
            "E11", "E12", "E13", "E14", "E15", "E16", "P01", "P02", "P03", "P04", "P05", "P06", "P07", "P08", "P09",
            "P10", "P11", "P12", "P13", "P14"};

    static final String[] MODES = {"heat", "cool", "auto", "hot_water", "heat_hot_water", "cool_hot_water", "auto_dhw"};

    static String modeName(String m) {
        switch (m) {
            case "heat": return "Isıtma";
            case "cool": return "Soğutma";
            case "auto": return "Otomatik";
            case "hot_water": return "Sıcak su";
            case "heat_hot_water": return "Isıtma + Sıcak su";
            case "cool_hot_water": return "Soğutma + Sıcak su";
            case "auto_dhw": return "Otomatik + Sıcak su";
            default: return m;
        }
    }

    static String targetDp(String mode) {
        if (mode.startsWith("cool")) return DP_COOL_SET;
        if (mode.startsWith("heat")) return DP_HEAT_SET;
        if (mode.startsWith("auto")) return DP_AUTO_SET;
        return DP_DHW_SET;
    }

    static boolean withDhw(String m) {
        return m.equals("heat_hot_water") || m.equals("cool_hot_water") || m.equals("auto_dhw");
    }

    static int[] range(String dp) {
        switch (dp) {
            case DP_COOL_SET: return new int[]{70, 250};
            case DP_HEAT_SET: return new int[]{250, 650};
            case DP_DHW_SET: return new int[]{250, 600};
            default: return new int[]{70, 600};
        }
    }

    static int modeColor(String m) {
        if (m.equals("hot_water")) return DHW;
        if (m.startsWith("cool")) return COOL;
        if (m.startsWith("auto")) return AUTO;
        return HEAT;
    }

    // ---- renkler ----
    private boolean night;
    private int cBg, cCard, cText, cSub, cLine, cBar;
    private static final int HEAT = 0xFFF2622E, COOL = 0xFF2B8BE6, AUTO = 0xFF14A38B, DHW = 0xFF8E5BD9,
            OFF = 0xFF8A8A8A, BAD = 0xFFE53935, OK = 0xFF2EAD5B, WAIT = 0xFFF2A12E;

    // Alt menü sırası: Ana Sayfa | Performans (orta) | Ayarlar
    static final int TAB_HOME = 0, TAB_AUTO = 1, TAB_PERF = 2, TAB_SETTINGS = 3, TABS = 4;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final JSONObject dps = new JSONObject();
    private PumpLink link;
    private boolean connected;
    private int linkColor = WAIT;
    private String linkLabel = "Bağlanıyor…";
    private long lastUpdate;
    private int tab = TAB_HOME;
    private final TargetEdit[] edits = new TargetEdit[2];

    // ---- görünümler (her yeniden kurulumda yenilenir) ----
    private ScrollView scroll;
    private final View[] pages = new View[TABS];
    private final View[] tabItems = new View[TABS];
    private TextView linkText, roomTemp, ambTemp, statusText, statusSub, footer;
    private View linkDot, statusDot;
    private TextView powerBtn;
    private LinearLayout targets, modeList, waterGrid, perfBox;
    private HouseView house;
    private TextView perfPower, perfSub, copLabel, copValue, copStar, copTail, copSub, copNote;
    /** Küçük yazıyı, büyük yıldızla aynı dikey ortaya getiren kaydırma (ölçülerek bulundu). */
    private static final float TAIL_SHIFT_DP = -9;

    // ---- COP: son 10 dakikadaki geçerli örneklerin ortalaması ----
    private static final long COP_WINDOW_MS = 600_000;
    /** {zaman ms, ısı çıkışı W, elektrik W} */
    private final java.util.ArrayDeque<long[]> copSamples = new java.util.ArrayDeque<>();
    /** Su pompası çalışırken debi örnekleri {zaman, debi×10}; Su kartındaki açıklama için. */
    private final java.util.ArrayDeque<long[]> flowSamples = new java.util.ArrayDeque<>();
    private long lastFlowSample;
    private TextView waterNote;
    private long lastCopSample;

    // ---- dönemsel (günlük/haftalık/aylık/yıllık) verim ----
    private long lastLogWrite;
    private Switch muteSw, holidaySw;
    private boolean bindingSwitches;
    private final List<View> controls = new ArrayList<>();
    private String targetsKey = "", modesKey = "";
    private final TextView[] targetVal = new TextView[2], targetHint = new TextView[2];
    private final String[] targetKey = new String[2];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (b != null) { tab = b.getInt("tab", TAB_HOME); periodOpen = b.getInt("donem", PERIOD_NONE); }
        link = new PumpLink(this, this);
        SampleJob.schedule(this); // ekran kapalıyken 15 dk'da bir enerji ölçümü
        if (Thermo.enabled(this)) Thermo.setEnabled(this, false); // oda termostatı kaldırıldı: arka planda da çalışmasın
        rebuild();
        askLocalNetwork();
        askNotifications();
        if (getIntent().getBooleanExtra(Ariza.EXTRA_OPEN, false)) openFaultLog();
    }

    /** Arıza bildiriminden açılınca (uygulama zaten açıksa) defteri göster. */
    @Override
    protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getBooleanExtra(Ariza.EXTRA_OPEN, false)) openFaultLog();
    }

    /** Arıza bildirimi için izni bir kez sorar (Android 13+); cevabı kullanıcı verir. Bu bilgi yedeğe girmez. */
    private void askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) return;
        android.content.SharedPreferences p = getSharedPreferences("yerel", MODE_PRIVATE);
        if (p.getBoolean("bildirim_soruldu", false)) return;
        p.edit().putBoolean("bildirim_soruldu", true).apply();
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 61);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putInt("donem", periodOpen);
    }

    /** Döndürme, koyu/açık tema veya yazı boyutu değişince ekranı yeniden kurar; bağlantı kopmaz. */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        rebuild();
    }

    private void rebuild() {
        Configuration c = getResources().getConfiguration();
        night = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        cBg = night ? 0xFF101113 : 0xFFF4F3F0;
        cCard = night ? 0xFF1C1D21 : 0xFFFFFFFF;
        cBar = night ? 0xFF17181B : 0xFFFFFFFF;
        cText = night ? 0xFFEDEDED : 0xFF1A1A1A;
        cSub = night ? 0xFF9A9CA3 : 0xFF6E6E6E;
        cLine = night ? 0xFF2A2C31 : 0xFFECEAE6;
        Window w = getWindow();
        w.setStatusBarColor(cBg);
        w.setNavigationBarColor(cBar);
        w.getDecorView().setSystemUiVisibility(night ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        controls.clear();
        targetsKey = "";
        modesKey = "";
        targetVal[0] = targetVal[1] = null;
        setContentView(build());
        showTab(tab);
        render();
        if (periodOpen != PERIOD_NONE) openPeriods(periodOpen); // döndürme/tema değişince yeni renklerle yeniden aç
    }

    @Override
    protected void onStart() {
        super.onStart();
        refreshTuyaHint();
        refreshBackupHint();
        refreshFirmwareHint();
        link.start();
        ui.post(ticker);
        android.content.Context app = getApplicationContext();
        new Thread(() -> Kayit.kopyala(app), "isipompasi-kopya").start(); // incelenebilir kopya güncel olsun
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkBackground();
    }

    private AlertDialog backgroundDlg;

    /**
     * Arka plan ölçümü ve hava kompanzasyonu ekran kapalıyken de sürsün diye: pil optimizasyonu açıksa
     * ya da arka plan "Kısıtlı" ise izin verilene kadar her açılışta (kurulumdan ve güncellemeden sonra
     * da) bu pencere çıkar; kapatılamaz. İzni sistem penceresinde kullanıcı verir.
     */
    private void checkBackground() {
        boolean battery = Arkaplan.pilOptimize(this), restricted = Arkaplan.arkaplanKisitli(this);
        if (!battery && !restricted) {
            if (backgroundDlg != null) { backgroundDlg.dismiss(); backgroundDlg = null; }
            Arkaplan.bildirimiKaldir(this);
            return;
        }
        if (backgroundDlg != null && backgroundDlg.isShowing()) return;
        String msg = "Uygulama, ekran kapalıyken de 10–15 dakikada bir ısı pompasını ölçüyor; hava kompanzasyonu da su "
                + "hedefini bu sırada ayarlıyor. Android'in pil tasarrufu uygulamayı durdurursa ölçümler kesilir ve "
                + "su hedefi güncellenmez.\n\n"
                + (battery ? "Açılacak pencerede İzin ver'e dokun (pil kullanımı: Kısıtsız)."
                           : "Pil kullanımı \"Kısıtlı\" görünüyor. Açılacak sayfada Pil → Kısıtsız seç.");
        backgroundDlg = new AlertDialog.Builder(this)
                .setTitle("Arka planda kısıtsız çalışma gerekli")
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton(battery ? "İzin ver" : "Ayarları aç", (d, w) -> { backgroundDlg = null; openBatterySettings(battery); })
                .setNegativeButton("Uygulamayı kapat", (d, w) -> { backgroundDlg = null; finish(); })
                .show();
    }

    private void openBatterySettings(boolean battery) {
        android.net.Uri pkg = android.net.Uri.parse("package:" + getPackageName());
        android.content.Intent i = battery
                ? new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
                : new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg);
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        for (TargetEdit e : edits) if (e != null) e.flush();
        link.stop();
        ui.removeCallbacks(ticker);
        connected = false;
        // Drive yedeği: son yedek bir günden eskiyse (ekran açıkken arka plan ölçümü çalışmadığı için burada da)
        android.content.Context app = getApplicationContext();
        new Thread(() -> { Kayit.kopyala(app); Yedek.auto(app); }, "isipompasi-yedek").start();
    }

    @Override
    public void onBackPressed() {
        if (tab != TAB_HOME) showTab(TAB_HOME);
        else super.onBackPressed();
    }

    private void askLocalNetwork() {
        String p = "android.permission.ACCESS_LOCAL_NETWORK";
        try {
            getPackageManager().getPermissionInfo(p, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{p}, 1);
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateFooter();
            ui.postDelayed(this, 1000);
        }
    };

    // =====================================================================================
    // PumpLink.Listener

    @Override
    public void onLink(int state, String detail) {
        connected = state == PumpLink.CONNECTED || state == PumpLink.CLOUD;
        switch (state) {
            case PumpLink.CONNECTED: linkColor = OK; linkLabel = "Bağlı"; break;
            case PumpLink.CLOUD: linkColor = OK; linkLabel = "Bağlı · uzaktan"; break;
            case PumpLink.CONNECTING: linkColor = WAIT; linkLabel = "Bağlanıyor…"; break;
            case PumpLink.SEARCHING: linkColor = WAIT; linkLabel = "Ağda aranıyor…"; break;
            default: linkColor = BAD; linkLabel = detail != null ? detail : "Bağlantı yok";
        }
        render();
    }

    @Override
    public void onDps(JSONObject in) {
        try {
            for (Iterator<String> it = in.keys(); it.hasNext(); ) {
                String k = it.next();
                boolean held = false;
                for (TargetEdit e : edits) if (e != null && e.holds(k)) held = true;
                if (!held) dps.put(k, in.get(k));
            }
        } catch (Exception ignored) {
        }
        lastUpdate = System.currentTimeMillis();
        sampleCop();
        // oda termostatı (Otomasyon sekmesi): kullanıcı su hedefini düzenlerken araya girmez
        boolean editing = false;
        for (TargetEdit e : edits) if (e != null && e.holds(DP_HEAT_SET)) editing = true;
        if (!editing && (has(DP_ROOM) || has(DP_AMB))) { // oda termostatı ya da hava kompanzasyonu
            Thermo.evaluate(this, dps, json -> {
                if (!link.send(json)) return false;
                try { JSONObject o = new JSONObject(json); dps.put(DP_HEAT_SET, o.getInt(DP_HEAT_SET)); } catch (Exception ignored) {}
                return true;
            });
        }
        Ariza.observe(this, dps);
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastLogWrite >= 60_000 && has(DP_VOLT)) { // ekran açıkken dakikada bir kayıt
            lastLogWrite = nowMs;
            EnergyLog.record(this, dps);
        }
        render();
    }

    /** Suya verilen ısı (W). Debi m³/sa × 1,163 kWh/(m³·K) × ΔT. Hesaplanamıyorsa -1. */
    private int heatOutW() {
        if (!has(DP_FLOW) || !has(DP_IN) || !has(DP_OUT)) return -1;
        float flow = num(DP_FLOW) / 10f;                         // m³/sa
        float dT = Math.abs(num(DP_OUT) - num(DP_IN)) / 10f;     // K
        return Math.round(flow * 1.163f * dT * 1000f);
    }

    /** COP için o anki değerler anlamlıysa örnek ekler (en çok 5 sn'de bir). */
    private void sampleCop() {
        long now = System.currentTimeMillis();
        if (now - lastFlowSample >= 5_000) {
            while (!flowSamples.isEmpty() && now - flowSamples.peekFirst()[0] > COP_WINDOW_MS) flowSamples.pollFirst();
            // yalnızca kompresör çalışırken: beklemede pompa düşük devirde (kumandada 1.5) döner, o debi ölçüt değil
            if (bool(DP_PUMP) && num(DP_FREQ) > 0 && !bool(DP_DEFROST) && has(DP_FLOW)) {
                lastFlowSample = now;
                flowSamples.addLast(new long[]{now, num(DP_FLOW)});
            }
        }
        if (now - lastCopSample < 5_000) return;
        while (!copSamples.isEmpty() && now - copSamples.peekFirst()[0] > COP_WINDOW_MS) copSamples.pollFirst();
        int w = watts(), q = heatOutW();
        boolean valid = bool(DP_POWER) && !bool(DP_DEFROST) && num(DP_FREQ) > 0 && w >= 300
                && num(DP_FLOW) > 0 && Math.abs(num(DP_OUT) - num(DP_IN)) >= 5 && q > 0;
        if (!valid) return;
        lastCopSample = now;
        copSamples.addLast(new long[]{now, q, w});
    }

    // =====================================================================================
    // Değer yardımcıları

    private boolean has(String k) { return dps.has(k); }
    private boolean bool(String k) { return dps.optBoolean(k, false); }
    private int num(String k) { return dps.optInt(k, 0); }
    private String str(String k) { return dps.optString(k, ""); }

    private static final Locale TR = Locale.forLanguageTag("tr");

    private static String t1(int tenths) { return String.format(TR, "%.1f°", tenths / 10f); }
    /** Ana sayfa sıcaklığı: sayıdan sonra boşluk, sonra °C ("23,3 °C"). */
    private static String heroTemp(int tenths) { return String.format(TR, "%.1f °C", tenths / 10f); }

    private static String t0(int tenths) { return Math.round(tenths / 10f) + "°"; }

    private String mode() { return has(DP_MODE) ? str(DP_MODE) : "heat"; }

    private int accent() {
        if (has(DP_POWER) && !bool(DP_POWER)) return OFF;
        return modeColor(mode());
    }

    private int watts() { return Math.round(num(DP_VOLT) * num(DP_AMP) / 10f); }

    private String faults() {
        int f = num(DP_FAULT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < FAULT_LABELS.length; i++) {
            if ((f >> i & 1) != 0) sb.append(sb.length() > 0 ? ", " : "").append(FAULT_LABELS[i]);
        }
        return sb.toString();
    }

    // =====================================================================================
    // Komutlar

    private void send(String key, Object value) {
        try {
            JSONObject o = new JSONObject();
            o.put(key, value);
            if (link.send(o.toString())) {
                dps.put(key, value);
                render();
            }
        } catch (Exception ignored) {
        }
    }

    private void confirm(String msg, String yes, Runnable r) {
        new AlertDialog.Builder(this)
                .setMessage(msg)
                .setPositiveButton(yes, (d, w) -> r.run())
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    private void onPowerTap() {
        if (!has(DP_POWER)) return;
        if (bool(DP_POWER)) confirm("Isı pompası kapatılsın mı?", "Kapat", () -> send(DP_POWER, false));
        else send(DP_POWER, true);
    }

    private void onModeTap(String m) {
        if (m.equals(mode())) return;
        new AlertDialog.Builder(this)
                .setTitle("Emin misiniz?")
                .setMessage("\"" + modeName(m) + "\" modunu seçeceksiniz.\nŞu anki mod: " + modeName(mode()) + ".")
                .setPositiveButton("Evet, seç", (d, w) -> send(DP_MODE, m))
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    /** − / + basışlarını biriktirip 0,7 sn sessizlikten sonra tek komut gönderir. */
    private final class TargetEdit {
        String dp;
        int value;
        boolean pending;
        long holdUntil;
        final Runnable commit = this::flush;

        boolean holds(String k) {
            return k.equals(dp) && (pending || SystemClock.uptimeMillis() < holdUntil);
        }

        void bump(String dp, int delta) {
            if (!dp.equals(this.dp) || !pending) {
                this.dp = dp;
                value = num(dp);
            }
            int[] r = range(dp);
            value = Math.max(r[0], Math.min(r[1], value + delta));
            pending = true;
            try { dps.put(dp, value); } catch (Exception ignored) {}
            ui.removeCallbacks(commit);
            ui.postDelayed(commit, 700);
            render();
        }

        void flush() {
            ui.removeCallbacks(commit);
            if (!pending) return;
            pending = false;
            holdUntil = SystemClock.uptimeMillis() + 3000;
            if (dp.equals(DP_HEAT_SET) && (Thermo.enabled(MainActivity.this) || Thermo.curveOn(MainActivity.this)))
                Thermo.pause(MainActivity.this, "su hedefi elle " + (value / 10) + " °C yapıldı");
            send(dp, value);
        }
    }

    // =====================================================================================
    // Arayüz yardımcıları

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int fill, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void tint(View v, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
    }

    private static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (a << 24); }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView light(float sp, int color) {
        TextView t = text(sp, color, false);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(shape(cCard, 22));
        c.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    private TextView label(LinearLayout parent, String s) {
        TextView t = text(13, cSub, true);
        t.setText(s);
        parent.addView(t);
        return t;
    }

    private View dot(int sizeDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Geniş ekranda iki sütun, dar ekranda tek sütun döner. */
    private LinearLayout[] columns(LinearLayout parent, boolean wide) {
        if (!wide) return new LinearLayout[]{parent, parent};
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        LinearLayout a = column(), b = column();
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, -2, 1);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(0, -2, 1);
        lb.leftMargin = dp(12);
        row.addView(a, la);
        row.addView(b, lb);
        parent.addView(row);
        return new LinearLayout[]{a, b};
    }

    // =====================================================================================
    // Kurulum

    private View build() {
        Configuration cfg = getResources().getConfiguration();
        boolean wide = cfg.screenWidthDp >= 600;
        int maxW = Math.min(cfg.screenWidthDp, wide ? 840 : 600);

        LinearLayout root = column();
        root.setBackgroundColor(cBg);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout center = new FrameLayout(this);
        scroll.addView(center);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(14), dp(16), dp(24));
        center.addView(col, new FrameLayout.LayoutParams(dp(maxW), -2, Gravity.CENTER_HORIZONTAL));

        // başlık (her sekmede)
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(6), dp(4), dp(2));
        TextView title = text(20, cText, true);
        title.setText("Isı Pompası");
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        linkDot = dot(8);
        head.addView(linkDot);
        linkText = text(13, cSub, false);
        linkText.setPadding(dp(6), 0, 0, 0);
        head.addView(linkText);
        col.addView(head);

        pages[TAB_HOME] = buildHome(col, wide);
        pages[TAB_SETTINGS] = buildSettings(col, wide);
        pages[TAB_PERF] = buildPerf(col, wide);
        pages[TAB_AUTO] = buildAuto(col, wide);

        // "Son veri" satırı bilerek gösterilmiyor (footer null kalır).
        root.addView(buildBar());
        return root;
    }

    private View buildHome(LinearLayout col, boolean wide) {
        LinearLayout page = column();
        col.addView(page);

        // Hareketli ev çizimi en üstte; dereceler kartı onun altında.
        LinearLayout hc = card(page);
        hc.setPadding(0, 0, 0, 0);
        hc.setClipToOutline(true);
        house = new HouseView(this);
        house.setPalette(night, cText, cSub);
        hc.addView(house, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout hero = card(page); // geniş ekranda da tam genişlik
        hero.setPadding(dp(22), dp(22), dp(22), dp(20));
        // İç | Dış: aynı büyüklükte, ortada çizgide buluşur; etiketler hemen altlarında.
        LinearLayout tr = new LinearLayout(this);
        tr.setGravity(Gravity.CENTER_VERTICAL);
        tr.setBaselineAligned(false);
        LinearLayout left = column();
        left.setGravity(Gravity.END);
        roomTemp = light(44, cText);
        roomTemp.setMaxLines(1);
        roomTemp.setGravity(Gravity.END);
        roomTemp.setText("—");
        left.addView(roomTemp);
        TextView rl = text(13, cSub, false);
        rl.setGravity(Gravity.END);
        rl.setText("İç ortam");
        rl.setPadding(0, dp(8), dp(2), 0);
        left.addView(rl);
        tr.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        TextView sep = light(44, cLine);
        sep.setText("|");
        sep.setPadding(dp(14), 0, dp(14), dp(22));
        tr.addView(sep);
        LinearLayout right = column();
        right.setGravity(Gravity.START);
        ambTemp = light(44, cText);
        ambTemp.setMaxLines(1);
        ambTemp.setText("—");
        right.addView(ambTemp);
        TextView al = text(13, cSub, false);
        al.setText("Dış ortam");
        al.setPadding(dp(2), dp(8), 0, 0);
        right.addView(al);
        tr.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        hero.addView(tr);
        // sıcaklıklara dokununca 24 saatlik iç/dış grafik ekranı açılır
        tr.setContentDescription("İç ve dış sıcaklık, 24 saatlik grafik");
        tr.setOnClickListener(v -> openPeriods(PERIOD_TEMP));
        android.util.TypedValue rip = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, rip, true);
        tr.setForeground(getDrawable(rip.resourceId));
        // İki sıcaklık her ekran genişliğinde aynı ve sığan en büyük boyda olsun.
        left.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) fitHeroTemps(r - l, sep);
        });

        LinearLayout st = new LinearLayout(this);
        st.setGravity(Gravity.CENTER_VERTICAL);
        st.setGravity(Gravity.CENTER);
        statusDot = dot(10);
        st.addView(statusDot);
        statusText = text(16, cText, true);
        statusText.setPadding(dp(10), 0, 0, 0);
        st.addView(statusText);
        // durum + altında ortalı küçük açıklama (ör. bekleme sırasında)
        LinearLayout sb = column();
        sb.setGravity(Gravity.CENTER_HORIZONTAL);
        sb.setPadding(0, dp(22), 0, dp(20));
        sb.addView(st);
        statusSub = text(13, cSub, false);
        statusSub.setGravity(Gravity.CENTER);
        statusSub.setPadding(0, dp(6), 0, 0);
        statusSub.setTranslationX(dp(10)); // noktanın yarısı kadar: yazının tam altında ortalansın
        statusSub.setVisibility(View.GONE);
        sb.addView(statusSub);
        hero.addView(sb, new LinearLayout.LayoutParams(-1, -2));

        powerBtn = text(17, Color.WHITE, true);
        powerBtn.setGravity(Gravity.CENTER);
        powerBtn.setMinHeight(dp(54));
        powerBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        powerBtn.setOnClickListener(v -> onPowerTap());
        hero.addView(powerBtn, new LinearLayout.LayoutParams(-1, -2));
        controls.add(powerBtn);
        return page;
    }

    /** "-88,8°C" yarım genişliğe sığana kadar 64 sp'den küçültür; iki sıcaklık ve çizgi aynı boyda. */
    private void fitHeroTemps(int halfWidthPx, TextView sep) {
        if (halfWidthPx <= 0) return;
        android.graphics.Paint p = new android.graphics.Paint();
        p.setTypeface(roomTemp.getTypeface());
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        float sp = 64;
        while (sp > 24) {
            p.setTextSize(sp * scaled);
            if (p.measureText("-88,8 °C") <= halfWidthPx) break;
            sp -= 1;
        }
        final float px = sp * scaled;
        ui.post(() -> {
            roomTemp.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
            ambTemp.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
            sep.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
        });
    }

    private View buildSettings(LinearLayout col, boolean wide) {
        LinearLayout page = column();
        col.addView(page);
        LinearLayout[] cs = columns(page, wide);

        targets = column();
        cs[0].addView(targets);

        LinearLayout mc = card(cs[1]);
        mc.setPadding(dp(20), dp(18), dp(12), dp(8));
        label(mc, "Mod");
        modeList = column();
        modeList.setPadding(0, dp(6), 0, 0);
        mc.addView(modeList);

        LinearLayout sc = card(page);
        sc.setPadding(dp(20), dp(6), dp(14), dp(6));
        muteSw = switchRow(sc, "Sessiz", "Daha düşük çalışma sesi", DP_MUTE);
        View line = new View(this);
        line.setBackgroundColor(cLine);
        sc.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        holidaySw = switchRow(sc, "Tatil", "Evde yokken koruma modu", DP_HOLIDAY);

        // Tuya hesabı: yalnızca Tuya kitiyle derlenen sürümde (com.aslabs.isipompasi) bulunur.
        if (hasClass(TUYA_ACCOUNT_SCREEN)) {
            LinearLayout tc = card(page);
            tc.setPadding(dp(20), dp(6), dp(14), dp(6));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));
            LinearLayout tx = column();
            TextView n = text(16, cText, false);
            n.setText("Tuya hesabı");
            tx.addView(n);
            tuyaHint = text(12, cSub, false);
            tuyaHint.setPadding(0, dp(4), 0, 0);
            tx.addView(tuyaHint);
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            TextView arrow = text(22, cSub, false);
            arrow.setText("›");
            row.addView(arrow);
            android.util.TypedValue rip = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, rip, true);
            row.setForeground(getDrawable(rip.resourceId));
            row.setOnClickListener(v -> startActivity(
                    new android.content.Intent().setClassName(this, TUYA_ACCOUNT_SCREEN)));
            tc.addView(row);
            refreshTuyaHint();
        }

        // Yedek: Google Drive'daki dosya (günde bir kendiliğinden) ve ondan geri yükleme
        LinearLayout bc = card(page);
        bc.setPadding(dp(20), dp(6), dp(14), dp(6));
        backupHint = navRow(bc, "Google Drive'a yedekle", this::onBackupTap);
        View bl = new View(this);
        bl.setBackgroundColor(cLine);
        bc.addView(bl, new LinearLayout.LayoutParams(-1, dp(1)));
        navRow(bc, "Yedekten geri yükle", this::pickRestoreFile)
                .setText("Drive'daki yedek dosyasını seç; kayıtlar bu telefondakilerle birleştirilir");
        refreshBackupHint();

        // Isı pompasının kendi yazılımı: yeni sürüm sorgusu; kurulum yalnızca onayla
        if (Ids.tuyaBuild()) {
            LinearLayout fc = card(page);
            fc.setPadding(dp(20), dp(6), dp(14), dp(6));
            fwHint = navRow(fc, "Yazılım güncellemesi", this::onFirmwareTap);
            refreshFirmwareHint();
        }
        buildDeviceInfo(page);
        if (Hakkinda.GELISTIRICI_SATIRI) buildAbout(page);
        return page;
    }

    /** Başlık + açıklama + "›" satırı; açıklama TextView'ını döner. */
    private TextView navRow(LinearLayout parent, String title, Runnable onTap) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout tx = column();
        TextView n = text(16, cText, false);
        n.setText(title);
        tx.addView(n);
        TextView hint = text(12, cSub, false);
        hint.setPadding(0, dp(4), 0, 0);
        tx.addView(hint);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = text(22, cSub, false);
        arrow.setText("›");
        row.addView(arrow);
        android.util.TypedValue rip = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, rip, true);
        row.setForeground(getDrawable(rip.resourceId));
        row.setOnClickListener(v -> onTap.run());
        parent.addView(row);
        return hint;
    }

    // =====================================================================================
    // Yedek

    private static final int REQ_BACKUP_TARGET = 41, REQ_RESTORE = 42;
    private TextView backupHint;
    private boolean backupBusy;

    private void refreshBackupHint() {
        if (backupHint == null) return;
        String s;
        if (backupBusy) s = "Yedekleniyor…";
        else if (Yedek.target(this) == null) s = "Kapalı · dokun, yedek dosyasının yerini seç";
        else {
            String err = Yedek.lastError(this);
            long ok = Yedek.lastOk(this);
            if (err != null) s = "Son deneme başarısız: " + err;
            else if (ok > 0) s = "Açık · son yedek " + new SimpleDateFormat("d MMM HH:mm", TR).format(new Date(ok))
                    + " · günde bir kendiliğinden";
            else s = "Açık · ilk yedek bekleniyor";
        }
        backupHint.setText(s);
    }

    private void onBackupTap() {
        if (Yedek.target(this) == null) {
            pickBackupTarget();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Google Drive yedeği")
                .setItems(new String[]{"Şimdi yedekle", "Yedek yerini değiştir", "Yedeklemeyi kapat"}, (d, which) -> {
                    if (which == 0) runBackup();
                    else if (which == 1) pickBackupTarget();
                    else confirm("Drive'a yedekleme kapatılsın mı?",
                            "Drive'daki dosya silinmez, yalnızca artık güncellenmez. Android'in kendi Google yedeği sürer.",
                            "Kapat", () -> { Yedek.setTarget(this, null); refreshBackupHint(); });
                })
                .show();
    }

    private void pickBackupTarget() {
        new AlertDialog.Builder(this)
                .setTitle("Yedek dosyasının yeri")
                .setMessage("Açılan pencerede sol üstteki menüden Drive'ı seç, istediğin klasöre gir ve Kaydet'e bas. "
                        + "Sonra uygulama bu dosyayı günde bir kez kendisi günceller.")
                .setPositiveButton("Devam", (d, w) -> {
                    android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                            .setType(Yedek.MIME)
                            .putExtra(android.content.Intent.EXTRA_TITLE, Yedek.defaultName(this));
                    try {
                        startActivityForResult(i, REQ_BACKUP_TARGET);
                    } catch (android.content.ActivityNotFoundException e) {
                        info("Dosya seçici açılamadı", e.toString());
                    }
                })
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    private void pickRestoreFile() {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(android.content.Intent.EXTRA_MIME_TYPES, new String[]{Yedek.MIME, "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_RESTORE);
        } catch (android.content.ActivityNotFoundException e) {
            info("Dosya seçici açılamadı", e.toString());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        if (req == REQ_BACKUP_TARGET) {
            try {
                Yedek.setTarget(this, uri);
            } catch (Exception e) {
                info("Yedek yeri kaydedilemedi", Yedek.message(e));
                return;
            }
            runBackup();
        } else if (req == REQ_RESTORE) {
            confirm("Yedekten geri yüklensin mi?",
                    "Yedekteki enerji ve sıcaklık kayıtları bu telefondakilerle birleştirilir; bu telefonda olan "
                            + "hiçbir kayıt silinmez. Fatura fiyatı ve oda termostatı ayarları yalnızca bu telefonda "
                            + "yoksa yedekten alınır. Oda termostatı bu telefonda kapalıysa kapalı kalır.",
                    "Geri yükle", () -> runRestore(uri));
        }
    }

    private void runBackup() {
        if (backupBusy) return;
        backupBusy = true;
        refreshBackupHint();
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String err = null;
            try {
                Yedek.backupNow(app);
            } catch (Exception e) {
                err = Yedek.message(e);
            }
            final String fe = err;
            ui.post(() -> {
                backupBusy = false;
                refreshBackupHint();
                if (isFinishing() || isDestroyed()) return;
                if (fe == null) info("Yedeklendi", "Yedek dosyası kaydedildi. Bundan sonra günde bir kez kendiliğinden güncellenir.");
                else info("Yedeklenemedi", fe);
            });
        }, "isipompasi-yedek").start();
    }

    private void runRestore(android.net.Uri uri) {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String msg, title;
            try {
                msg = Yedek.restore(app, uri);
                title = "Geri yüklendi";
            } catch (Exception e) {
                msg = Yedek.message(e);
                title = "Geri yüklenemedi";
            }
            final String fm = msg, ft = title;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                rebuild(); // dönemsel tüketim ve otomasyon yeni verilerle
                info(ft, fm);
            });
        }, "isipompasi-geri-yukle").start();
    }

    private void confirm(String title, String msg, String yes, Runnable r) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton(yes, (d, w) -> r.run())
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    private void info(String title, String msg) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("Tamam", null).show();
    }

    // =====================================================================================
    // Arıza defteri ve kod açıklamaları

    /** Tam ekran, kaydırılabilir sayfa: başlık + (varsa) sağ üst düğme; içerik sütununu döner. */
    private LinearLayout screenDialog(String title, String intro, View rightButton, android.app.Dialog[] out) {
        android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        out[0] = d;
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(cBg);
        FrameLayout center = new FrameLayout(this);
        sc.addView(center);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(10), dp(16), dp(28));
        int maxW = Math.min(getResources().getConfiguration().screenWidthDp, 600);
        center.addView(col, new FrameLayout.LayoutParams(dp(maxW), -2, Gravity.CENTER_HORIZONTAL));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text(26, cText, false);
        back.setText("←");
        back.setPadding(dp(4), dp(8), dp(16), dp(8));
        back.setContentDescription("Geri");
        back.setOnClickListener(v -> d.dismiss());
        head.addView(back);
        TextView t = text(20, cText, true);
        t.setText(title);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (rightButton != null) head.addView(rightButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        col.addView(head);
        if (intro != null) {
            TextView i = text(13, cSub, false);
            i.setText(intro);
            i.setPadding(dp(4), dp(4), dp(4), dp(4));
            col.addView(i);
        }
        d.setContentView(sc);
        Window w = d.getWindow();
        if (w != null) {
            w.setStatusBarColor(cBg);
            w.setNavigationBarColor(cBg);
            w.getDecorView().setSystemUiVisibility(night ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        return col;
    }

    private void openFaultLog() {
        TextView help = text(20, accent(), true);
        help.setText("?");
        help.setGravity(Gravity.CENTER);
        help.setBackground(shape(alpha(accent(), night ? 0x40 : 0x26), 22));
        help.setContentDescription("Arıza kodları ve anlamları");
        help.setOnClickListener(v -> openFaultHelp());
        android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout col = screenDialog("Arıza kayıtları",
                "Isı pompası bir arıza bildirdiğinde başlangıcı ve bitişi buraya yazılır; yeni arızada telefona "
                        + "bildirim gelir. Uygulama açıkken anında, kapalıyken 10–15 dakikada bir bakılır.", help, d);
        LinearLayout card = card(col);
        org.json.JSONArray log = Ariza.log(this);
        if (log.length() == 0) {
            TextView e = text(15, cText, false);
            e.setText("Kayıtlı arıza yok.");
            card.addView(e);
            TextView s = text(12, cSub, false);
            long since = Ariza.since(this);
            s.setText(since == 0 ? "Henüz ısı pompasından arıza bilgisi alınmadı."
                    : "Kayıt " + new SimpleDateFormat("d MMMM yyyy HH:mm", TR).format(new Date(since)) + " itibarıyla tutuluyor.");
            s.setPadding(0, dp(6), 0, 0);
            card.addView(s);
        } else {
            SimpleDateFormat f = new SimpleDateFormat("d MMM yyyy  HH:mm", TR);
            for (int i = 0; i < log.length(); i++) {
                org.json.JSONObject o = log.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("k");
                boolean start = o.optInt("d", 1) == 1;
                LinearLayout r = column();
                r.setPadding(0, i == 0 ? 0 : dp(12), 0, 0);
                LinearLayout top = new LinearLayout(this);
                TextView when = text(13, cSub, false);
                when.setText(f.format(new Date(o.optLong("t"))));
                top.addView(when, new LinearLayout.LayoutParams(0, -2, 1));
                TextView st = text(13, start ? BAD : OK, true);
                st.setText((Ariza.NO_CODE.equals(k) ? "" : k + " · ") + (start ? "başladı" : "bitti"));
                top.addView(st);
                r.addView(top);
                TextView m = text(14, cText, false);
                m.setText(Ariza.describe(k));
                m.setPadding(0, dp(3), 0, 0);
                r.addView(m);
                card.addView(r);
            }
        }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            TextView n = text(13, cSub, false);
            n.setText("Bildirim izni kapalı: arıza olunca telefona bildirim gelmez, yalnızca buraya yazılır. "
                    + "Açmak için dokun.");
            n.setPadding(dp(4), dp(16), dp(4), 0);
            n.setOnClickListener(v -> startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())));
            col.addView(n);
        }
        d[0].show();
    }

    private void openFaultHelp() {
        android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout col = screenDialog("Arıza kodları",
                "Kaynak: Arçelik AHPH-MM10 kullanım kılavuzu, 13. bölüm \"Sorun giderme\". Isı pompası uygulamaya "
                        + "yalnızca E01–E16 ve P01–P14 kodlarını bildirebiliyor; işaretli olanlar yalnızca duvar "
                        + "kumandasının ekranında görünür. Kesin kod için kumandaya bakın.", null, d);
        helpSection(col, "Koruma kodları (P)", Ariza.PROTECTION);
        helpSection(col, "Arıza kodları (E)", Ariza.ERRORS);
        LinearLayout other = card(col);
        TextView t = text(13, cSub, false);
        t.setText("Kılavuzda karşılığı olmayanlar: E11, E12, E13, P09, P12, P14. E31–E33 ve E37–E38 kılavuzda "
                + "\"rezerve\". Koruma kodları çoğu zaman koşul düzelince kendiliğinden kalkar; sensör, kart, "
                + "kompresör ve gaz devresi arızaları yetkili servis işidir.");
        other.addView(t);
        d[0].show();
    }

    private void helpSection(LinearLayout col, String title, String[][] rows) {
        LinearLayout c = card(col);
        label(c, title);
        for (String[] r : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, dp(12), 0, 0);
            TextView code = text(14, cText, true);
            code.setText(r[0]);
            code.setMinWidth(dp(48));
            row.addView(code);
            LinearLayout tx = column();
            TextView m = text(14, cText, false);
            m.setText(r[1] + (Ariza.reportable(r[0]) ? "" : "  ·  yalnız kumandada"));
            tx.addView(m);
            if (!r[2].isEmpty()) {
                TextView s = text(12, cSub, false);
                s.setText(r[2]);
                s.setPadding(0, dp(2), 0, 0);
                tx.addView(s);
            }
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            c.addView(row);
        }
    }

    // =====================================================================================
    // Isı pompası yazılımı (OTA)

    private TextView fwHint;

    private void refreshFirmwareHint() {
        if (fwHint == null) return;
        android.content.SharedPreferences p = getSharedPreferences("yazilim", MODE_PRIVATE);
        long t = p.getLong("kontrol", 0);
        String s = p.getString("ozet", null);
        if (!Ids.tuyaPaired(this)) fwHint.setText("Önce Tuya hesabına giriş yap");
        else if (t == 0 || s == null) fwHint.setText("Dokun: yeni sürüm var mı bakılır");
        else fwHint.setText(s + " · " + new SimpleDateFormat("d MMM HH:mm", TR).format(new Date(t)));
    }

    private void onFirmwareTap() {
        Firmware fw = Ids.firmware(this);
        if (fw == null) {
            info("Yazılım güncellemesi", "Bunun için ısı pompasının bu uygulamanın Tuya hesabında olması gerekiyor: "
                    + "Ayarlar → Tuya hesabı.");
            return;
        }
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("Isı pompası yazılımı")
                .setMessage("Yeni sürüm var mı bakılıyor…").setCancelable(false).show();
        fw.check(new Firmware.InfoCallback() {
            @Override public void onInfo(List<Firmware.Part> parts) {
                wait.dismiss();
                showFirmware(fw, parts);
            }

            @Override public void onError(String message) {
                wait.dismiss();
                fw.close();
                if (!isFinishing()) info("Bakılamadı", message);
            }
        });
    }

    private void showFirmware(Firmware fw, List<Firmware.Part> parts) {
        boolean any = false, busy = false;
        StringBuilder msg = new StringBuilder();
        for (Firmware.Part p : parts) {
            msg.append(msg.length() > 0 ? "\n\n" : "").append(p.name).append(": ").append(p.current == null ? "?" : p.current);
            if (p.available) {
                any = true;
                msg.append("\nYeni sürüm: ").append(p.latest);
                if (p.desc != null && !p.desc.trim().isEmpty()) msg.append("\n").append(p.desc.trim());
            } else if (p.upgrading) {
                busy = true;
                msg.append("\nŞu an güncelleniyor");
            } else {
                msg.append(" · güncel");
            }
        }
        if (parts.isEmpty()) msg.append("Isı pompası sürüm bilgisi vermedi.");
        String summary = any ? "Yeni sürüm var" : busy ? "Güncelleniyor" : "Güncel";
        StringBuilder vs = new StringBuilder();
        for (Firmware.Part p : parts) if (p.current != null) vs.append(vs.length() > 0 ? ", " : "").append(p.current);
        getSharedPreferences("yazilim", MODE_PRIVATE).edit().putLong("kontrol", System.currentTimeMillis())
                .putString("ozet", summary + (vs.length() > 0 ? " · sürüm " + vs : "")).apply();
        saveVersions(parts);
        refreshFirmwareHint();
        refreshDeviceInfo();
        if (isFinishing()) { fw.close(); return; }
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Isı pompası yazılımı").setMessage(msg);
        if (any) {
            b.setPositiveButton("Güncelle", (x, w) -> confirm("Güncelleme kurulsun mu?",
                    "Kurulum birkaç dakika sürebilir. Bu sırada ısı pompası kısa süre çalışmayabilir ve bağlantı "
                            + "kopabilir. Isı pompasının elektriğini kesmeyin, Wi-Fi'si açık kalsın. Kurulum başlayınca "
                            + "geri alınamaz.",
                    "Kur", () -> runFirmwareUpdate(fw)));
            b.setNegativeButton("Şimdi değil", (x, w) -> fw.close());
        } else {
            b.setPositiveButton("Tamam", (x, w) -> fw.close());
        }
        b.setOnCancelListener(x -> fw.close());
        b.show();
    }

    // =====================================================================================
    // Cihaz bilgileri (Ayarlar): kılavuzdaki değerler + ısı pompasının bildirdiği yazılım sürümleri

    private LinearLayout fwVersions;
    private boolean fwQuietTried;
    private int fwQuietTries;
    private String fwQuietErr;

    private void buildDeviceInfo(LinearLayout page) {
        LinearLayout c = card(page);
        label(c, "Cihaz bilgileri");
        String[][] rows = {
                {"Model", "Arçelik AHPH-MM10"},
                {"Tür", "Hava-su ısı pompası · monoblok · inverter"},
                {"Isıtma kapasitesi", "10 kW"},
                {"Soğutucu gaz", "R32"},
                {"Elektrikli yedek ısıtıcı", "3 kW"},
                {"Stok kodu", "8510541100"},
                {"Üretim yeri", "Çin"},
                {"Su debisi aralığı", "10–35 L/dk"},
                {"Isıtma suyu", "12–65 °C"},
                {"Soğutma suyu", "5–25 °C"},
                {"Su basıncı", "1–3 bar (dolumda ≈ 2 bar)"},
                {"En az sistem suyu", "40 L"},
                {"Bağlantı", "Wi-Fi · Tuya 3.4"},
        };
        for (String[] r : rows) infoRow(c, r[0], r[1]);
        if (Ids.tuyaBuild()) {
            fwVersions = column();
            c.addView(fwVersions);
            refreshDeviceInfo();
        }
        TextView src = text(12, cSub, false);
        src.setText("Değerler kullanım kılavuzundan; yazılım sürümleri ısı pompasının kendisinden okunur.");
        src.setPadding(0, dp(14), 0, 0);
        c.addView(src);
    }

    /** Geliştiricinin GitHub profili; Ayarlar sekmesinin sonundaki satıra dokununca tarayıcıda açılır. */
    static final String GITHUB_PROFILE = "https://github.com/DragonOfDistantLands";

    private void buildAbout(LinearLayout page) {
        LinearLayout c = card(page);
        c.setPadding(dp(20), dp(6), dp(14), dp(6));
        navRow(c, "Geliştirici", () -> {
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(GITHUB_PROFILE)));
            } catch (Exception e) {
                android.widget.Toast.makeText(this, GITHUB_PROFILE, android.widget.Toast.LENGTH_LONG).show();
            }
        }).setText("github.com/DragonOfDistantLands");
    }

    private TextView infoRow(LinearLayout parent, String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(12), 0, 0);
        TextView n = text(14, cSub, false);
        n.setText(name);
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text(14, cText, false);
        v.setText(value);
        v.setGravity(Gravity.END);
        v.setPadding(dp(12), 0, 0, 0);
        row.addView(v);
        parent.addView(row);
        return v;
    }

    private void refreshDeviceInfo() {
        if (fwVersions == null) return;
        fwVersions.removeAllViews();
        String s = getSharedPreferences("yazilim", MODE_PRIVATE).getString("surumler", "");
        if (s.isEmpty()) {
            boolean paired = Ids.tuyaPaired(this);
            infoRow(fwVersions, "Yazılım sürümü", !paired ? "Tuya hesabı gerekli" : fwQuietErr != null ? "okunamadı" : "okunuyor…");
            if (paired) quietFirmwareCheck();
            return;
        }
        for (String line : s.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) infoRow(fwVersions, line.substring(0, tab) + " yazılımı", line.substring(tab + 1));
        }
    }

    /** Sürümleri bir kez sessizce sorar (yalnızca okur; güncelleme kurmaz). */
    private void quietFirmwareCheck() {
        if (fwQuietTried) return;
        fwQuietTried = true;
        Firmware fw = Ids.firmware(this);
        if (fw == null) { fwQuietErr = "yok"; refreshDeviceInfo(); return; }
        fw.check(new Firmware.InfoCallback() {
            @Override public void onInfo(List<Firmware.Part> parts) {
                fw.close();
                fwQuietErr = null;
                saveVersions(parts);
                if (!isFinishing()) refreshDeviceInfo();
            }

            @Override public void onError(String message) {
                fw.close();
                if (++fwQuietTries < 4) { // açılışta Tuya cihaz listesi henüz yüklenmemiş olabilir: biraz sonra yeniden dene
                    ui.postDelayed(() -> { fwQuietTried = false; if (!isFinishing()) refreshDeviceInfo(); }, 15_000);
                    return;
                }
                fwQuietErr = message == null ? "?" : message;
                if (!isFinishing()) refreshDeviceInfo();
            }
        });
    }

    private void saveVersions(List<Firmware.Part> parts) {
        StringBuilder sv = new StringBuilder();
        for (Firmware.Part p : parts) if (p.current != null) sv.append(p.name).append('\t').append(p.current).append('\n');
        if (sv.length() > 0) getSharedPreferences("yazilim", MODE_PRIVATE).edit().putString("surumler", sv.toString()).apply();
    }

    private void runFirmwareUpdate(Firmware fw) {
        AlertDialog prog = new AlertDialog.Builder(this).setTitle("Güncelleniyor")
                .setMessage("Başlatılıyor… Isı pompasının elektriğini kesmeyin.").setCancelable(false).show();
        fw.start(new Firmware.ProgressCallback() {
            @Override public void onProgress(int percent) {
                prog.setMessage("%" + percent + " · Isı pompasının elektriğini kesmeyin.");
            }

            @Override public void onDone() {
                prog.dismiss();
                fw.close();
                getSharedPreferences("yazilim", MODE_PRIVATE).edit().remove("ozet").remove("kontrol").remove("surumler").apply();
                refreshFirmwareHint();
                fwQuietTried = false;
                refreshDeviceInfo();
                if (!isFinishing()) info("Güncellendi", "Isı pompasının yazılımı güncellendi.");
            }

            @Override public void onError(String message) {
                prog.dismiss();
                fw.close();
                if (!isFinishing()) info("Güncellenemedi", message);
            }
        });
    }

    private static final String TUYA_ACCOUNT_SCREEN = "local.isipompasi.TuyaHesapActivity";
    private TextView tuyaHint;

    private static boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** "Giriş yapılmadı" / "e-posta · cihaz" özeti; Tuya sınıfı yansıma ile çağrılır (eski sürüm derlenebilsin). */
    private void refreshTuyaHint() {
        if (tuyaHint == null) return;
        String s;
        try {
            s = (String) Class.forName("local.isipompasi.TuyaHesap")
                    .getMethod("summary", android.content.Context.class).invoke(null, this);
        } catch (Exception e) {
            s = "Hesap ve cihaz eşleme";
        }
        tuyaHint.setText(s);
    }

    private View buildPerf(LinearLayout col, boolean wide) {
        LinearLayout page = column();
        col.addView(page);
        LinearLayout[] cs = columns(page, wide);

        // Sıra: Çalışma değerleri, Su, Anlık güç, COP (geniş ekranda sol: değerler, sağ: diğerleri)
        LinearLayout dc = card(cs[0]);
        label(dc, "Çalışma değerleri");
        perfBox = column();
        dc.addView(perfBox);

        LinearLayout wc = card(cs[1]);
        label(wc, "Su");
        waterGrid = column();
        wc.addView(waterGrid);
        waterNote = text(12, cSub, false);
        waterNote.setPadding(0, dp(14), 0, 0);
        wc.addView(waterNote);

        LinearLayout pc = card(cs[1]);
        pc.setPadding(dp(22), dp(20), dp(22), dp(22));
        label(pc, "Anlık güç");
        LinearLayout pr = new LinearLayout(this);
        pr.setGravity(Gravity.CENTER_VERTICAL);
        pr.setPadding(0, dp(10), 0, 0);
        perfPower = light(56, cText);
        perfPower.setMaxLines(1);
        pr.addView(perfPower, new LinearLayout.LayoutParams(0, -2, 1));
        pr.addView(trendButton("Dönemsel tüketim", PERIOD_ENERGY), new LinearLayout.LayoutParams(dp(52), dp(52)));
        pc.addView(pr);
        perfSub = text(14, cSub, false);
        perfSub.setPadding(0, dp(10), 0, 0);
        pc.addView(perfSub);

        LinearLayout cc = card(cs[1]);
        cc.setPadding(dp(22), dp(20), dp(22), dp(22));
        copLabel = label(cc, "COP");
        LinearLayout vr = new LinearLayout(this);
        vr.setGravity(Gravity.CENTER_VERTICAL);
        vr.setPadding(0, dp(10), 0, 0);
        copValue = light(56, cText);
        copValue.setMaxLines(1);
        vr.addView(copValue);
        // "* (son 10 dk)": sayının sağ üstünde; yıldız ve yazı aynı yatay hizada
        LinearLayout tail = new LinearLayout(this);
        tail.setGravity(Gravity.TOP);
        tail.setPadding(dp(3), 0, 0, 0);
        copStar = text(26, cText, false);
        copStar.setPadding(0, dp(6), 0, 0);
        tail.addView(copStar);
        copTail = text(13, cSub, false);
        copTail.setPadding(dp(5), 0, 0, 0);
        copTail.setTranslationY(dp(TAIL_SHIFT_DP)); // yazının ortası yıldızın ortasına gelsin
        tail.addView(copTail);
        tail.setClipChildren(false);
        vr.setClipChildren(false);
        vr.setClipToPadding(false);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.gravity = Gravity.TOP;
        vr.addView(tail, tl);
        vr.addView(trendButton("Dönemsel verim", PERIOD_COP), new LinearLayout.LayoutParams(dp(52), dp(52)));
        cc.addView(vr);
        copSub = text(14, cSub, false);
        copSub.setPadding(0, dp(10), 0, 0);
        cc.addView(copSub);
        copNote = text(12, cSub, false);
        copNote.setPadding(0, dp(8), 0, 0);
        cc.addView(copNote);
        return page;
    }

    // =====================================================================================
    // Otomasyon sekmesi: yalnızca hava kompanzasyonu (oda termostatı kullanıcı isteğiyle kaldırıldı, 12 Ara)

    private LinearLayout autoLog;
    private String autoLogKey;

    private View buildAuto(LinearLayout col, boolean wide) {
        LinearLayout page = column();
        col.addView(page);
        buildCurve(page);

        LinearLayout lc = card(page);
        label(lc, "Son işlemler");
        autoLog = column();
        autoLog.setPadding(0, dp(6), 0, 0);
        lc.addView(autoLog);
        TextView foot = text(12, cSub, false);
        foot.setText("Uygulama açıkken dakikada bir, kapalıyken 10–15 dakikada bir kontrol edilir. Su hedefini elle değiştirirseniz hava kompanzasyonu duraklar; Devam et ile sürer.");
        foot.setPadding(dp(4), dp(14), dp(4), 0);
        page.addView(foot);
        return page;
    }

    private TextView smallBtn(String s) {
        TextView b = text(22, accent(), false);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(alpha(accent(), night ? 0x33 : 0x1F));
        b.setBackground(g);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return b;
    }

    /** Ayar değişince beklemeden karar ver (bağlıysa). */
    private void runThermo() {
        if (!connected || (!has(DP_ROOM) && !has(DP_AMB))) return;
        Thermo.evaluate(this, dps, json -> {
            if (!link.send(json)) return false;
            try { JSONObject o = new JSONObject(json); dps.put(DP_HEAT_SET, o.getInt(DP_HEAT_SET)); } catch (Exception ignored) {}
            return true;
        });
    }

    /** "Son işlemler" listesi. */
    private void renderAuto() {
        if (autoLog == null) return;
        String[] hist = Thermo.history(this, 12);
        String key = String.join("\n", hist);
        if (!key.equals(autoLogKey)) {
            autoLogKey = key;
            autoLog.removeAllViews();
            if (hist.length == 0) {
                TextView e = text(13, cSub, false);
                e.setText("Henüz işlem yok.");
                autoLog.addView(e);
            }
            for (String line : hist) {
                TextView e = text(13, cText, false);
                e.setText(line);
                e.setPadding(0, dp(5), 0, dp(5));
                autoLog.addView(e);
            }
        }
    }

    // =====================================================================================
    // Otomasyon sekmesi: hava kompanzasyonu (Thermo'nun eğri kipi)

    private Switch curveSw;
    private TextView curveState, curveSub, curveResume;
    private CurveView curveView;
    private final TextView[] curveVals = new TextView[5];
    private static final String[] CURVE_KEYS = {"egri_t1", "egri_s1", "egri_t2", "egri_s2", "egri_oda"};

    private int curveParam(int i) {
        switch (i) {
            case 0: return Thermo.cT1(this);
            case 1: return Thermo.cS1(this);
            case 2: return Thermo.cT2(this);
            case 3: return Thermo.cS2(this);
            default: return Thermo.cRoom(this);
        }
    }

    private static String curveFmt(int i, int v) {
        if (i == 4) return v == 0 ? "Kapalı" : String.format(TR, "%.1f °C", v / 10f);
        return (v / 10) + " °C";
    }

    /** Dış sıcaklık: son 1 saatin ortalaması, yoksa anlık değer (onda bir °C). */
    private int airNow() {
        int a = Thermo.air(this);
        return a != Integer.MIN_VALUE ? a : has(DP_AMB) ? num(DP_AMB) : Integer.MIN_VALUE;
    }

    private int roomNow() {
        int r = Thermo.room(this);
        return r != Integer.MIN_VALUE ? r : has(DP_ROOM) ? num(DP_ROOM) : Integer.MIN_VALUE;
    }

    private void buildCurve(LinearLayout page) {
        LinearLayout c = card(page);
        LinearLayout hr = new LinearLayout(this);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tx = column();
        TextView t = text(18, cText, true);
        t.setText("Hava kompanzasyonu");
        tx.addView(t);
        TextView h = text(12, cSub, false);
        h.setText("Su hedefini dış sıcaklığa göre ayarlar: soğukta daha sıcak, ılıkta daha ılık su. Cihazı kapatmaz.");
        h.setPadding(0, dp(4), dp(8), 0);
        tx.addView(h);
        hr.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        curveSw = new Switch(this);
        curveSw.setChecked(Thermo.curveOn(this));
        curveSw.setOnCheckedChangeListener((b, on) -> {
            if (bindingSwitches) return;
            if (!on) { Thermo.setCurveOn(this, false); render(); return; }
            bindingSwitches = true;
            curveSw.setChecked(false); // onaydan sonra açılır
            bindingSwitches = false;
            int air = airNow();
            String msg = "Hava kompanzasyonu açılsın mı?\n\n";
            if (air == Integer.MIN_VALUE) msg += "Dış sıcaklık okununca su hedefi eğriye göre ayarlanacak.";
            else msg += String.format(TR, "Dış sıcaklık %.1f °C; su hedefi %d °C yapılacak", air / 10f,
                    Thermo.curveTarget(this, air, roomNow()) / 10)
                    + (has(DP_HEAT_SET) ? " (şu an " + num(DP_HEAT_SET) / 10 + " °C)." : ".");
            msg += " Sonra dış sıcaklıkla birlikte en sık 30 dakikada bir değişir. Su hedefini uygulama kendisi değiştirecek.";
            confirm(msg, "Aç", () -> { Thermo.setCurveOn(this, true); runThermo(); render(); });
        });
        hr.addView(curveSw);
        c.addView(hr);

        View line = new View(this);
        line.setBackgroundColor(cLine);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.topMargin = dp(16);
        lp.bottomMargin = dp(14);
        c.addView(line, lp);
        curveState = text(17, cText, true);
        c.addView(curveState);
        curveSub = text(13, cSub, false);
        curveSub.setPadding(0, dp(6), 0, 0);
        c.addView(curveSub);
        curveResume = text(15, Color.WHITE, true);
        curveResume.setText("Devam et");
        curveResume.setGravity(Gravity.CENTER);
        curveResume.setPadding(dp(20), dp(10), dp(20), dp(10));
        curveResume.setOnClickListener(v -> { Thermo.resume(this); runThermo(); render(); });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
        rp.topMargin = dp(12);
        c.addView(curveResume, rp);
        curveView = new CurveView(this);
        curveView.setColors(accent(), ROOM_LINE, cText, cSub, cLine, cCard);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2);
        gp.topMargin = dp(16);
        c.addView(curveView, gp);
        TextView note = text(12, cSub, false);
        note.setText("Kumandanın kendi ayarı kapalı kalmalı: 6.2 = 0 (su hedefi elle) ve 3.1 = 0. 12 Aralık'ta ikisi de 0'dı.");
        note.setPadding(0, dp(10), 0, 0);
        c.addView(note);

        LinearLayout pc = card(page);
        pc.setPadding(dp(20), dp(8), dp(14), dp(8));
        String[] names = {"Soğuk gün: dış", "Soğuk gün: su", "Ilık gün: dış", "Ilık gün: su", "Oda düzeltmesi"};
        String[] hints = {"Bu ve daha soğukta su en sıcak", "O zamanki su hedefi", "Bu ve daha ılıkta su en ılık",
                "O zamanki su hedefi", "İç sıcaklık bundan 1 °C saparsa su 2 °C değişir (en çok ±3)"};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            curveVals[i] = paramRow(pc, i == 0, names[i], hints[i], () -> bumpCurve(k, -1), () -> bumpCurve(k, 1));
        }
    }

    private TextView paramRow(LinearLayout pc, boolean first, String name, String hint, Runnable down, Runnable up) {
        if (!first) {
            View l = new View(this);
            l.setBackgroundColor(cLine);
            pc.addView(l, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout rt = column();
        TextView n = text(15, cText, false);
        n.setText(name);
        rt.addView(n);
        TextView hh = text(12, cSub, false);
        hh.setText(hint);
        hh.setPadding(0, dp(3), 0, 0);
        rt.addView(hh);
        row.addView(rt, new LinearLayout.LayoutParams(0, -2, 1));
        TextView minus = smallBtn("−"), plus = smallBtn("+");
        TextView v = text(16, cText, true);
        v.setGravity(Gravity.CENTER);
        v.setMinWidth(dp(78));
        minus.setOnClickListener(x -> down.run());
        plus.setOnClickListener(x -> up.run());
        row.addView(minus);
        row.addView(v);
        row.addView(plus);
        pc.addView(row);
        return v;
    }

    private void bumpCurve(int i, int dir) {
        int v = curveParam(i), t1 = Thermo.cT1(this), t2 = Thermo.cT2(this), s1 = Thermo.cS1(this), s2 = Thermo.cS2(this);
        switch (i) {
            case 0: v = Math.max(-200, Math.min(v + dir * 10, t2 - 50)); break; // iki nokta arası en az 5 °C
            case 1: v = Math.max(Math.max(s2, 300), Math.min(v + dir * 10, 550)); break; // yerden ısıtma: en çok 55 °C
            case 2: v = Math.min(200, Math.max(v + dir * 10, t1 + 50)); break;
            case 3: v = Math.max(250, Math.min(v + dir * 10, s1)); break;   // ılık gün suyu soğuk gününkünü aşmaz
            default:                                                         // oda: Kapalı, 18,0 … 25,0 °C
                if (v == 0) v = dir > 0 ? 180 : 0;
                else { v += dir * 5; if (v < 180) v = 0; v = Math.min(v, 250); }
        }
        Thermo.setCurveParam(this, CURVE_KEYS[i], v);
        runThermo();
        render();
    }

    private void renderCurve() {
        if (curveSw == null) return;
        boolean on = Thermo.curveOn(this);
        bindingSwitches = true;
        curveSw.setChecked(on);
        bindingSwitches = false;
        int air = airNow(), room = roomNow(), held = Thermo.curveHeld(this);
        boolean known = air != Integer.MIN_VALUE;
        int base = known ? Math.round(Thermo.curveAt(this, air)) : 0;
        int want = known ? Thermo.curveTarget(this, air, room) : 0;
        String paused = Thermo.paused(this), note = Thermo.note(this);
        String as = known ? String.format(TR, "%.1f °C", air / 10f) : "—";
        String st, sub;
        if (!on) {
            st = "Kapalı";
            sub = !known ? "Dış sıcaklık bekleniyor." : "Dış " + as + " · açınca su hedefi " + want / 10 + " °C olur.";
        } else if (paused != null) {
            st = "Duraklatıldı";
            sub = "Neden: " + paused + ".";
        } else if (held == 0 || !known) {
            st = "Başlıyor…";
            sub = "Dış sıcaklık bekleniyor.";
        } else {
            st = "Çalışıyor · su hedefi " + held / 10 + " °C";
            int corr = Thermo.roomCorr(this, room);
            sub = "Dış " + as + " (son 1 saat) · eğri " + Math.round(base / 10f) + " °C";
            if (corr != 0) sub += String.format(TR, ", iç %.1f °C olduğu için %+d °C", room / 10f, corr);
            if (want != held) {
                long left = Thermo.CURVE_REFRESH_MS - (System.currentTimeMillis() - Thermo.curveSince(this));
                sub += " · " + Math.max(1, (left + 59_999) / 60_000) + " dk içinde " + want / 10 + " °C olacak";
            }
            sub += ".";
        }
        if (on && paused == null && !note.isEmpty()) sub = note + ". " + sub;
        curveState.setText(st);
        curveState.setTextColor(on && paused == null ? accent() : cText);
        curveSub.setText(sub);
        curveResume.setVisibility(on && paused != null ? View.VISIBLE : View.GONE);
        curveResume.setBackground(shape(accent(), 22));
        for (int i = 0; i < 5; i++) curveVals[i].setText(curveFmt(i, curveParam(i)));
        curveView.setColors(accent(), ROOM_LINE, cText, cSub, cLine, cCard);
        curveView.setCurve(Thermo.cT1(this), Thermo.cS1(this), Thermo.cT2(this), Thermo.cS2(this),
                air, base, on && held != 0 ? held : want);
    }

    private View buildBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(cBar);
        bar.setGravity(Gravity.CENTER);
        boolean shortScreen = getResources().getConfiguration().screenHeightDp < 480;
        bar.setPadding(dp(8), dp(shortScreen ? 4 : 8), dp(8), dp(shortScreen ? 4 : 10));
        int[] icons = new int[TABS];
        String[] names = new String[TABS];
        icons[TAB_AUTO] = R.drawable.ic_tab_auto;      names[TAB_AUTO] = "Otomasyon";
        icons[TAB_HOME] = R.drawable.ic_tab_home;      names[TAB_HOME] = "Ana Sayfa";
        icons[TAB_PERF] = R.drawable.ic_tab_perf;      names[TAB_PERF] = "Performans";
        icons[TAB_SETTINGS] = R.drawable.ic_tab_settings; names[TAB_SETTINGS] = "Ayarlar";
        for (int i = 0; i < TABS; i++) {
            final int t = i;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, dp(2), 0, dp(2));
            FrameLayout pill = new FrameLayout(this);
            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            pill.addView(icon, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
            item.addView(pill, new LinearLayout.LayoutParams(dp(64), dp(32)));
            TextView n = text(12, cSub, true);
            n.setText(names[i]);
            n.setPadding(0, dp(4), 0, 0);
            n.setMaxLines(1);
            n.setGravity(Gravity.CENTER);
            // uzun ad ("Bilgilendirme Ekranı") dar ekranda kesilmesin: gerekirse yazı küçülür
            n.setHeight(dp(16 * getResources().getConfiguration().fontScale + 4));
            n.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            // kısa ekranda (yatay telefon) yalnızca simgeler: içerik için yer kalsın
            if (getResources().getConfiguration().screenHeightDp < 480) n.setVisibility(View.GONE);
            item.addView(n);
            item.setOnClickListener(v -> showTab(t));
            item.setContentDescription(names[i]);
            bar.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
            tabItems[i] = item;
        }
        return bar;
    }

    private void showTab(int t) {
        tab = t;
        for (int i = 0; i < TABS; i++) {
            pages[i].setVisibility(i == t ? View.VISIBLE : View.GONE);
            LinearLayout item = (LinearLayout) tabItems[i];
            FrameLayout pill = (FrameLayout) item.getChildAt(0);
            ImageView icon = (ImageView) pill.getChildAt(0);
            TextView n = (TextView) item.getChildAt(1);
            int c = i == t ? accent() : cSub;
            icon.setImageTintList(ColorStateList.valueOf(c));
            n.setTextColor(i == t ? cText : cSub);
            pill.setBackground(i == t ? shape(alpha(accent(), night ? 0x40 : 0x26), 16) : null);
        }
        scroll.scrollTo(0, 0);
    }

    private Switch switchRow(LinearLayout parent, String name, String hint, String key) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout tx = column();
        TextView n = text(16, cText, false);
        n.setText(name);
        tx.addView(n);
        TextView h = text(12, cSub, false);
        h.setText(hint);
        h.setPadding(0, dp(4), 0, 0);
        tx.addView(h);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        Switch s = new Switch(this);
        s.setOnCheckedChangeListener((b, on) -> {
            if (!bindingSwitches) send(key, on);
        });
        row.addView(s);
        parent.addView(row);
        controls.add(s);
        return s;
    }

    // =====================================================================================
    // Çizim

    private void render() {
        if (powerBtn == null) return;
        boolean known = has(DP_POWER);
        boolean on = bool(DP_POWER);
        int acc = accent();
        String m = mode();

        linkText.setText(linkLabel);
        tint(linkDot, linkColor);

        roomTemp.setText(has(DP_ROOM) ? heroTemp(num(DP_ROOM)) : "—");
        house.setState(known && on, modeColor(m), m.startsWith("cool"), num(DP_FREQ) > 0, bool(DP_DEFROST),
                bool(DP_PUMP), num(DP_FLOW) / 10f, num(DP_FAN1));
        ambTemp.setText(has(DP_AMB) ? heroTemp(num(DP_AMB)) : "—");

        // durum satırı
        String status, sub = null;
        int sc = acc;
        String f = faults();
        if (!known) {
            status = "Bilgi bekleniyor…";
            sub = "(Cihazdan veri alınıyor \uD83D\uDCE1)";
            sc = OFF;
        } else if (!on) {
            status = "Kapalı";
            sub = "(Cihaz şu anda uyuyor \uD83D\uDE34)";
        } else if (bool(DP_FAULT_FLAG) || !f.isEmpty()) {
            status = "Arıza" + (f.isEmpty() ? "" : ": " + f);
            sub = "(Cihaz biraz ilgi bekliyor \uD83D\uDEE0\uFE0F)";
            sc = BAD;
        } else if (bool(DP_DEFROST)) {
            status = "Buz çözüyor";
            sub = "(Dış ünite üzerindeki buzu eritiyor \u2744\uFE0F)";
        } else if (num(DP_FREQ) > 0) {
            // güç burada gösterilmiyor; Performans sekmesinde var
            status = m.startsWith("cool") ? "Soğutuyor" : m.equals("hot_water") ? "Su ısıtıyor"
                    : m.startsWith("auto") ? "Çalışıyor" : "Isıtıyor";
            sub = m.startsWith("cool") ? "(Cihaz evi serinletiyor \uD83D\uDE0E)"
                    : m.equals("hot_water") ? "(Cihaz sıcak su hazırlıyor \uD83D\uDEBF)"
                    : m.startsWith("auto") ? "(Cihaz evi dengede tutuyor \u2696\uFE0F)"
                    : "(Cihaz evi ısıtıyor \uD83D\uDD25)";
        } else {
            boolean byRoom = Thermo.enabled(this) && Thermo.paused(this) == null && Thermo.HOLD.equals(Thermo.phase(this));
            status = byRoom ? "Bekliyor · Hedef iç sıcaklığa ulaşıldı" : "Bekliyor · Hedef su sıcaklığına ulaşıldı";
            sub = "(Cihaz şu anda dinleniyor \uD83D\uDE42)";
        }
        statusText.setText(status);
        statusSub.setText(sub);
        statusSub.setVisibility(sub == null ? View.GONE : View.VISIBLE);
        tint(statusDot, sc);

        if (on) {
            powerBtn.setText("Açık");
            powerBtn.setTextColor(Color.WHITE);
            powerBtn.setBackground(shape(acc, 27));
        } else {
            powerBtn.setText(known ? "Kapalı — açmak için dokun" : "—");
            powerBtn.setTextColor(cText);
            GradientDrawable g = shape(Color.TRANSPARENT, 27);
            g.setStroke(dp(1.5f), cLine);
            powerBtn.setBackground(g);
        }

        renderWater();
        renderTargets(acc, m);
        renderModes(m);

        bindingSwitches = true;
        muteSw.setChecked(bool(DP_MUTE));
        holidaySw.setChecked(bool(DP_HOLIDAY));
        bindingSwitches = false;

        renderPerf();
        renderAuto();
        renderCurve();
        updateFooter();
        for (View v : controls) {
            v.setEnabled(connected);
            v.setAlpha(connected ? 1f : 0.45f);
        }
        showTabColors();
    }

    /** Alt menüdeki seçili sekmenin rengi moda göre değişir. */
    private void showTabColors() {
        LinearLayout item = (LinearLayout) tabItems[tab];
        FrameLayout pill = (FrameLayout) item.getChildAt(0);
        ((ImageView) pill.getChildAt(0)).setImageTintList(ColorStateList.valueOf(accent()));
        pill.setBackground(shape(alpha(accent(), night ? 0x40 : 0x26), 16));
    }

    private void renderWater() {
        waterGrid.removeAllViews();
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        r1.setPadding(0, dp(12), 0, 0);
        r2.setPadding(0, dp(14), 0, 0);
        tile(r1, "Giriş", has(DP_IN) ? t1(num(DP_IN)) : "—");
        tile(r1, "Çıkış", has(DP_OUT) ? t1(num(DP_OUT)) : "—");
        // sıcak su termosifondan; ısı pompasının depo sensörü kullanılmıyor, yerine giriş-çıkış farkı
        tile(r2, "Giriş-çıkış farkı", has(DP_IN) && has(DP_OUT)
                ? String.format(TR, "%.1f°", Math.abs(num(DP_OUT) - num(DP_IN)) / 10f) : "—");
        tile(r2, "Debi", has(DP_FLOW) ? String.format(TR, "%.1f m³/sa", num(DP_FLOW) / 10f) : "—");
        if (has(DP_FLOW)) star((TextView) ((LinearLayout) r2.getChildAt(1)).getChildAt(0));
        waterGrid.addView(r1);
        waterGrid.addView(r2);
        waterNote.setText(flowExplain());
        waterNote.setVisibility(has(DP_FLOW) ? View.VISIBLE : View.GONE);
    }

    /** Değerin sonuna küçük, yukarıda bir "*" ekler (açıklaması kartın altında). */
    private void star(TextView v) {
        android.text.SpannableString sp = new android.text.SpannableString(v.getText() + " *");
        int i = sp.length() - 1;
        sp.setSpan(new android.text.style.RelativeSizeSpan(0.75f), i, i + 1, 0);
        sp.setSpan(new android.text.style.SuperscriptSpan(), i, i + 1, 0);
        v.setText(sp);
    }

    /** Son 10 dakikada kompresör çalışırken ölçülen ortalama debi (m³/sa); örnek yoksa -1. */
    private float flowAvg() {
        long now = System.currentTimeMillis(), sum = 0;
        int n = 0;
        for (long[] x : flowSamples) if (now - x[0] <= COP_WINDOW_MS) { sum += x[1]; n++; }
        return n == 0 ? -1 : sum / 10f / n;
    }

    /**
     * Debiye göre değişen açıklama. Kılavuz (AHPH-MM10, s. 17): 10 kW için 10–35 litre/dk.
     * Yıllık bakım (s. 99): basınç 1 barın altındaysa su eklenir (doldurma ~2 bar, s. 66), filtre temizlenir.
     */
    private String flowExplain() {
        if (!has(DP_FLOW)) return "";
        StringBuilder s = new StringBuilder("* ");
        float avg = flowAvg();
        boolean heating = bool(DP_PUMP) && num(DP_FREQ) > 0;
        if (!heating) {
            if (bool(DP_PUMP)) s.append(String.format(TR, "Kompresör şu an duruyor; su pompası bekleme devrinde dakikada "
                    + "yaklaşık %d litre döndürüyor. ", Math.round(num(DP_FLOW) / 10f * 1000f / 60f)));
            else s.append("Su pompası duruyor. ");
            if (avg < 0) {
                s.append("Debi kompresör çalışırken değerlendirilir; kılavuz bu model için dakikada 10–35 litre istiyor.");
            } else {
                s.append(String.format(TR, "Son ısıtmada dakikada ortalama %d litreydi; ", Math.round(avg * 1000f / 60f)));
                s.append(flowVerdict(avg));
            }
        } else {
            float f = avg >= 0 ? avg : num(DP_FLOW) / 10f;
            s.append(String.format(TR, "Dakikada yaklaşık %d litre su dolaşıyor%s. Kılavuz bu model için 10–35 litre istiyor; ",
                    Math.round(f * 1000f / 60f), avg >= 0 ? " (son 10 dk ısıtma ortalaması)" : ""));
            s.append(flowVerdict(f));
            if (has(DP_IN) && has(DP_OUT)) {
                float dT = Math.abs(num(DP_OUT) - num(DP_IN)) / 10f;
                if (dT > 8) s.append(String.format(TR, "\nGiriş-çıkış farkı %.1f°: büyük; su yavaş dolaşıyor.", dT));
                else if (dT >= 2) s.append(String.format(TR, "\nGiriş-çıkış farkı %.1f°: yerden ısıtma için uygun "
                        + "(genelde 3–7°).", dT));
            }
        }
        s.append("\nYılda bir bakım: basınç 1 barın altındaysa su eklenir (doldurma yaklaşık 2 bar), su filtresi "
                + "temizlenir, emniyet ventili denenir.");
        return s.toString();
    }

    /** Kılavuzdaki 10–35 L/dk aralığına göre debi yorumu (m³/sa). */
    private static String flowVerdict(float f) {
        if (f < 0.6f) return "debi alt sınırın altında. Böyle sürerse ısı pompası su akışı korumasına (P01) geçebilir ve "
                + "verim düşer: vanaların açık, basıncın 1 barın üstünde ve filtrenin temiz olduğuna bakılmalı.";
        if (f < 0.9f) return "debi alt sınıra yakın. Debi düşükken giriş-çıkış farkı büyür ve verim düşer; basınç ve filtre "
                + "kontrol edilmeli. Debi sayacı düşük debide eksik de gösteriyor olabilir.";
        if (f <= 2.1f) return "debi normal.";
        return "debi üst sınırın üstünde; kumandada 1.6 RUN-PWMout biraz düşürülebilir.";
    }

    private void tile(LinearLayout row, String name, String value) {
        LinearLayout t = column();
        TextView v = light(22, cText);
        v.setText(value);
        v.setMaxLines(1);
        t.addView(v);
        TextView n = text(12, cSub, false);
        n.setText(name);
        n.setPadding(0, dp(4), 0, 0);
        t.addView(n);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
    }

    // Hedef kartları yalnızca mod/renk/bağlantı değişince yeniden kurulur; aksi halde sadece
    // yazılar güncellenir (cihaz her 1-2 sn durum gönderir; kurulum sırasında dokunuş kaybolmasın).
    private void renderTargets(int acc, String m) {
        List<String> list = new ArrayList<>();
        list.add(targetDp(m));
        if (withDhw(m)) list.add(DP_DHW_SET);
        String key = m + acc + connected;
        if (!key.equals(targetsKey)) {
            targetsKey = key;
            targets.removeAllViews();
            targetVal[1] = null;
            for (int i = 0; i < list.size(); i++) {
                if (edits[i] == null) edits[i] = new TargetEdit();
                String k = list.get(i);
                final TargetEdit e = edits[i];
                targetKey[i] = k;
                LinearLayout c = card(targets);
                String base = m.replace("_hot_water", "").replace("_dhw", "");
                label(c, k.equals(DP_DHW_SET) ? "Sıcak su hedefi" : "Hedef su sıcaklığı · " + modeName(base));
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBaselineAligned(false);
                row.setPadding(0, dp(10), 0, 0);
                TextView minus = roundBtn("−", acc);
                TextView plus = roundBtn("+", acc);
                TextView val = light(48, cText);
                val.setGravity(Gravity.CENTER);
                val.setMaxLines(1);
                minus.setOnClickListener(v -> e.bump(k, -10));
                plus.setOnClickListener(v -> e.bump(k, 10));
                minus.setContentDescription("Bir derece azalt");
                plus.setContentDescription("Bir derece artır");
                row.addView(minus);
                row.addView(val, new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(plus);
                c.addView(row);
                TextView hint = text(12, cSub, false);
                hint.setGravity(Gravity.CENTER);
                hint.setPadding(0, dp(8), 0, 0);
                c.addView(hint);
                for (View b : new View[]{minus, plus}) {
                    b.setEnabled(connected);
                    b.setAlpha(connected ? 1f : 0.45f);
                }
                targetVal[i] = val;
                targetHint[i] = hint;
            }
        }
        for (int i = 0; i < 2; i++) {
            if (targetVal[i] == null) continue;
            String k = targetKey[i];
            boolean busy = edits[i] != null && edits[i].pending && k.equals(edits[i].dp);
            targetVal[i].setText(has(k) ? t0(num(k)) : "—");
            targetVal[i].setTextColor(busy ? acc : cText);
            int[] r = range(k);
            targetHint[i].setText(busy ? "gönderiliyor…" : (r[0] / 10) + "–" + (r[1] / 10) + " °C");
        }
    }

    private TextView roundBtn(String s, int acc) {
        TextView b = text(28, acc, false);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(alpha(acc, night ? 0x33 : 0x1F));
        b.setBackground(g);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        return b;
    }

    /** Yedi modun hepsi alt alta; seçili olan kendi renginde işaretli. */
    private void renderModes(String m) {
        boolean off = has(DP_POWER) && !bool(DP_POWER);
        String key = m + connected + off;
        if (key.equals(modesKey)) return;
        modesKey = key;
        modeList.removeAllViews();
        for (String k : MODES) {
            boolean sel = k.equals(m);
            int mc = off ? OFF : modeColor(k);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(13), dp(10), dp(13));
            row.setMinimumHeight(dp(48));
            row.setBackground(sel ? shape(alpha(mc, night ? 0x33 : 0x1F), 14) : null);
            View d = dot(10);
            tint(d, modeColor(k));
            row.addView(d);
            TextView n = text(16, cText, sel);
            n.setText(modeName(k));
            n.setPadding(dp(14), 0, 0, 0);
            row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            TextView check = text(18, mc, true);
            check.setText(sel ? "✓" : "");
            row.addView(check);
            row.setOnClickListener(v -> onModeTap(k));
            row.setEnabled(connected);
            row.setAlpha(connected ? 1f : 0.45f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(2);
            modeList.addView(row, lp);
        }
    }

    private void renderCop() {
        boolean cooling = mode().startsWith("cool");
        copLabel.setText(cooling ? "Verim (EER)" : "Verim (COP)");
        long now = System.currentTimeMillis();
        long q = 0, w = 0;
        int n = 0;
        for (long[] s : copSamples) {
            if (now - s[0] > COP_WINDOW_MS) continue;
            q += s[1]; w += s[2]; n++;
        }
        if (n == 0 || w == 0) {
            copValue.setText("—");
            copTail.setText("");
            copStar.setText("");
            copSub.setText(!bool(DP_POWER) ? "Isı pompası kapalı"
                    : bool(DP_DEFROST) ? "Buz çözme sırasında hesaplanmaz"
                    : num(DP_FREQ) == 0 ? "Kompresör çalışmıyor"
                    : "Ölçüm bekleniyor…");
            copNote.setText("");
            return;
        }
        float cop = (float) q / w;
        copValue.setText(String.format(TR, "%.1f", cop));
        copStar.setText("*");
        copTail.setText("(son " + (COP_WINDOW_MS / 60_000) + " dk)");
        copSub.setText(String.format(TR, "%s %.1f kW · elektrik %.1f kW",
                cooling ? "Soğutma" : "Isı çıkışı", q / 1000f / n, w / 1000f / n));
        copNote.setText(copExplain(cop, cooling));
    }

    /**
     * Isıtmada bu dış hava ve su sıcaklığında beklenen yaklaşık COP. Carnot sınırının ~%45'i;
     * buharlaştırıcı dış havadan ~6° soğuk, yoğuşturucu çıkış suyundan ~3° sıcak varsayılır.
     * Hava-su ısı pompalarının katalog değerleriyle (örn. 7°C / 45°C → ~3,2) uyumlu bir kaba tahmin.
     */
    private float expectedCop() {
        if (!has(DP_AMB) || !has(DP_OUT)) return -1;
        float hot = num(DP_OUT) / 10f + 3f + 273.15f;
        float cold = num(DP_AMB) / 10f - 6f + 273.15f;
        if (hot - cold < 10) return -1;
        return 0.45f * hot / (hot - cold);
    }

    /** Değere ve koşullara göre değişen, sıradan biri için kısa açıklama. */
    private String copExplain(float cop, boolean cooling) {
        StringBuilder s = new StringBuilder("* ");
        if (cooling) {
            s.append(String.format(TR, "Harcanan her 1 kWh elektrikle evden yaklaşık %.1f kWh ısı çekiliyor.", cop));
        } else {
            s.append(String.format(TR, "Harcanan her 1 kWh elektrikle yaklaşık %.1f kWh ısı üretiliyor; "
                    + "elektrikli ısıtıcıdan %.1f kat verimli.", cop, cop));
            float exp = expectedCop();
            if (exp > 0) {
                String amb = t0(num(DP_AMB)), water = t0(num(DP_OUT));
                s.append(String.format(TR, "\nŞu koşullarda (dışarı %s, su %s) beklenen yaklaşık %.1f–%.1f. ",
                        amb, water, exp * 0.85f, exp * 1.1f));
                float r = cop / exp;
                if (r >= 0.85f) s.append("Değer normal.");
                else if (r >= 0.7f) s.append("Biraz düşük: yeni çalışmaya başladıysa ya da az önce buz çözdüyse kısa süre düşük olabilir.");
                else s.append("Düşük: uzun süre böyle kalırsa su debisi, filtre ve dış ünitenin hava akışı kontrol edilmeli.");
                s.append(" Dış hava ısındıkça ve su sıcaklığı düştükçe COP yükselir.");
            }
        }
        s.append("\nAnlık: son 10 dakikanın ortalaması; debi ve sıcaklık farkından hesaplanan yaklaşık değer.");
        return s.toString();
    }

    private void renderPerf() {
        int w = watts();
        perfPower.setText(has(DP_VOLT) ? (w >= 1000 ? String.format(TR, "%.2f kW", w / 1000f) : w + " W") : "—");
        perfSub.setText(has(DP_VOLT)
                ? String.format(TR, "%d V · %.1f A · kompresör %d Hz", num(DP_VOLT), num(DP_AMP) / 10f, num(DP_FREQ))
                : "");
        renderCop();
        perfBox.removeAllViews();
        detail("Giriş / çıkış suyu", has(DP_IN) ? t1(num(DP_IN)) + " / " + t1(num(DP_OUT)) : "—");
        detail("Su debisi", has(DP_FLOW) ? String.format(TR, "%.1f m³/sa", num(DP_FLOW) / 10f) : "—");
        detail("Basma / emiş", has(DP_DISC) ? t1(num(DP_DISC)) + " / " + t1(num(DP_SUCT)) : "—");
        detail("Genleşme vanası (ana / yrd.)", num(DP_MEEV) + " / " + num(DP_AEEV) + " adım");
        String ac = str(DP_ACFAN);
        detail("AC fan", ac.equals("close") ? "Kapalı" : ac.equals("low_spd") ? "Düşük" : ac.equals("high_spd") ? "Yüksek" : "—");
        detail("DC fan 1 / 2", num(DP_FAN1) + " / " + num(DP_FAN2) + " d/dk");
        detail("Su pompası", bool(DP_PUMP) ? "Çalışıyor" : "Duruyor");
        detail("4 yollu vana", bool(DP_VALVE) ? "Açık" : "Kapalı");
        detail("Buz çözme", bool(DP_DEFROST) ? "Evet" : "Hayır");
        detail("Antifriz koruması", bool(DP_FREEZE) ? "Devrede" : "Değil");
        detail("Koruma", bool(DP_PROTECT) ? "Devrede" : "Değil");
        String f = faults();
        faultRow(f.isEmpty() ? (bool(DP_FAULT_FLAG) ? "Var (kodsuz)" : "Yok") : f);
    }

    /** "Arıza kodu ............ [defter] Yok": deftere dokununca arıza kayıtları açılır. */
    private void faultRow(String value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        TextView n = text(14, cSub, false);
        n.setText("Arıza kodu");
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView book = new ImageView(this);
        book.setImageResource(R.drawable.ic_log);
        book.setColorFilter(accent());
        book.setPadding(dp(6), dp(2), dp(6), dp(2));
        book.setContentDescription("Arıza kayıtları");
        row.addView(book, new LinearLayout.LayoutParams(dp(32), dp(26)));
        TextView v = text(14, value.equals("Yok") ? cText : BAD, !value.equals("Yok"));
        v.setText(value);
        v.setGravity(Gravity.END);
        v.setPadding(dp(4), 0, 0, 0);
        row.addView(v);
        row.setOnClickListener(x -> openFaultLog());
        perfBox.addView(row);
    }

    // ---- Dönemsel ekranlar (kartlardaki grafik düğmesiyle açılır) ----
    static final int PERIOD_NONE = -1, PERIOD_COP = 0, PERIOD_ENERGY = 1, PERIOD_TEMP = 2;
    private android.app.Dialog periodDialog;
    private int periodOpen = PERIOD_NONE;

    /** Değerin sağında, dikeyde ortalı yuvarlak grafik düğmesi. */
    private View trendButton(String desc, int kind) {
        FrameLayout tb = new FrameLayout(this);
        tb.setBackground(shape(alpha(accent(), night ? 0x40 : 0x26), 26));
        tb.setContentDescription(desc);
        tb.setOnClickListener(v -> openPeriods(kind));
        ImageView ti = new ImageView(this);
        ti.setImageResource(R.drawable.ic_trend);
        ti.setColorFilter(accent());
        tb.addView(ti, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        return tb;
    }

    private void openPeriods(int kind) {
        periodOpen = kind;
        if (periodDialog != null) periodDialog.dismiss();
        android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        periodDialog = d;
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(cBg);
        FrameLayout center = new FrameLayout(this);
        sc.addView(center);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(10), dp(16), dp(28));
        int maxW = Math.min(getResources().getConfiguration().screenWidthDp, 600);
        center.addView(col, new FrameLayout.LayoutParams(dp(maxW), -2, Gravity.CENTER_HORIZONTAL));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text(26, cText, false);
        back.setText("\u2190");
        back.setPadding(dp(4), dp(8), dp(16), dp(8));
        back.setContentDescription("Geri");
        back.setOnClickListener(v -> d.dismiss());
        head.addView(back);
        TextView title = text(20, cText, true);
        title.setText(kind == PERIOD_COP ? "Dönemsel verim" : kind == PERIOD_TEMP ? "Sıcaklık · son 24 saat" : "Dönemsel tüketim");
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(head);
        TextView intro = text(13, cSub, false);
        intro.setText(kind == PERIOD_COP
                ? "Üretilen toplam ısının harcanan toplam elektriğe oranı. Buz çözme ve bekleme dahil."
                : kind == PERIOD_TEMP
                ? "Isı pompasının iç ortam ve dış hava sensörleri. Bir ana dokunup parmağınızı kaydırarak o saatin değerlerini görün."
                : "Isı pompasının harcadığı elektrik. Buz çözme ve bekleme dahil.");
        intro.setPadding(dp(4), dp(4), dp(4), dp(4));
        col.addView(intro);

        LinearLayout box = column();
        col.addView(box);
        TextView note = text(12, cSub, false);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        col.addView(note);
        if (kind == PERIOD_ENERGY) {
            // sağ üstte fatura hesabı: 1 kWh fiyatı girilir, kartlara TL tutarı yazılır
            // hap biçiminde düğme: hesap makinesi simgesi + ₺
            LinearLayout bb = new LinearLayout(this);
            bb.setGravity(Gravity.CENTER);
            bb.setPadding(dp(14), 0, dp(16), 0);
            bb.setBackground(shape(alpha(accent(), night ? 0x40 : 0x26), 22));
            bb.setContentDescription("Fatura hesapla");
            bb.setOnClickListener(v -> askPrice(() -> {
                billShown = true;
                if (periodDialog == d && periodTotals != null) fillPeriods(box, note, periodTotals, kind);
            }));
            ImageView bi = new ImageView(this);
            bi.setImageResource(R.drawable.ic_bill);
            bi.setColorFilter(accent());
            bb.addView(bi, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView tl = text(20, accent(), true);
            tl.setText("\u20BA");
            tl.setPadding(dp(7), 0, 0, 0);
            bb.addView(tl);
            head.addView(bb, new LinearLayout.LayoutParams(-2, dp(44)));
        }
        TextView wait = text(14, cSub, false);
        wait.setText("Hesaplanıyor…");
        wait.setPadding(dp(4), dp(20), 0, 0);
        box.addView(wait);

        d.setContentView(sc);
        Window w = d.getWindow();
        if (w != null) {
            w.setStatusBarColor(cBg);
            w.setNavigationBarColor(cBg);
            w.getDecorView().setSystemUiVisibility(night ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        // kullanıcı ekrandan çıkınca TL tutarları gizlenir; döndürmede (yeniden açılışta) korunur
        d.setOnDismissListener(x -> { if (periodDialog == d) { periodOpen = PERIOD_NONE; periodDialog = null; billShown = false; } });
        d.show();

        final android.content.Context app = getApplicationContext();
        if (kind == PERIOD_TEMP) {
            new Thread(() -> {
                EnergyLog.Temps t = EnergyLog.temps(app, TempChart.SPAN_SEC);
                ui.post(() -> { if (periodDialog == d) fillTemps(box, note, t); });
            }, "isipompasi-sicaklik").start();
            return;
        }
        new Thread(() -> {
            EnergyLog.Totals[] t = EnergyLog.periods(app);
            ui.post(() -> { if (periodDialog == d) { periodTotals = t; fillPeriods(box, note, t, kind); } });
        }, "isipompasi-donem").start();
    }

    static final int ROOM_LINE = 0xFFF2622E, AMB_LINE = 0xFF2B8BE6;

    /** 24 saatlik sıcaklık ekranı: grafik kartı + iki serinin şimdi/en düşük/en yüksek/ortalama değerleri. */
    private void fillTemps(LinearLayout box, TextView note, EnergyLog.Temps t) {
        box.removeAllViews();
        LinearLayout gc = card(box);
        gc.setPadding(dp(14), dp(16), dp(16), dp(10));
        TempChart chart = new TempChart(this);
        chart.setColors(ROOM_LINE, AMB_LINE, cText, cSub, cLine, cCard);
        chart.setData(t);
        gc.addView(chart, new LinearLayout.LayoutParams(-1, -2));

        String[] names = {"İç ortam", "Dış ortam"};
        int[] colors = {ROOM_LINE, AMB_LINE};
        for (int k = 0; k < 2; k++) {
            int[] v = k == 0 ? t.room : t.amb;
            int mn = Integer.MAX_VALUE, mx = Integer.MIN_VALUE, last = Integer.MIN_VALUE;
            long sum = 0; int cnt = 0;
            for (int x : v) {
                if (x == Integer.MIN_VALUE) continue;
                mn = Math.min(mn, x); mx = Math.max(mx, x); sum += x; cnt++; last = x;
            }
            LinearLayout c = card(box);
            LinearLayout hr = new LinearLayout(this);
            hr.setGravity(Gravity.CENTER_VERTICAL);
            View sw = new View(this);
            tint(sw, colors[k]);
            hr.addView(sw, new LinearLayout.LayoutParams(dp(12), dp(12)));
            TextView nm = text(15, cText, true);
            nm.setText(names[k]);
            nm.setPadding(dp(10), 0, 0, 0);
            hr.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
            TextView now = light(30, cText);
            now.setText(cnt == 0 ? "—" : heroTemp(last));
            hr.addView(now);
            c.addView(hr);
            LinearLayout sr = new LinearLayout(this);
            sr.setPadding(0, dp(12), 0, 0);
            String[] lab = {"En düşük", "En yüksek", "Ortalama"};
            int[] val = {mn, mx, cnt == 0 ? 0 : Math.round(sum / (float) cnt)};
            for (int j = 0; j < 3; j++) {
                LinearLayout cell = column();
                TextView a = text(12, cSub, false);
                a.setText(lab[j]);
                cell.addView(a);
                TextView b = text(16, cText, true);
                b.setText(cnt == 0 ? "—" : heroTemp(val[j]));
                b.setPadding(0, dp(4), 0, 0);
                cell.addView(b);
                sr.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
            }
            c.addView(sr);
        }
        long first = t.ts.length > 0 ? t.ts[0] : 0;
        long hours = first > 0 ? (System.currentTimeMillis() / 1000 - first) / 3600 : 0;
        note.setText(first == 0
                ? "Sıcaklıklar uygulama açıkken dakikada bir, kapalıyken 10–15 dakikada bir kaydediliyor. Grafik zamanla dolacak."
                : (hours < 23 ? "Kayıt " + new SimpleDateFormat("d MMMM HH:mm", TR).format(new Date(first * 1000))
                        + "'de başladı; grafik 24 saate ulaşana kadar dolmaya devam edecek. " : "")
                + "Uygulama açıkken dakikada bir, kapalıyken 10–15 dakikada bir ölçülür.");
    }

    private EnergyLog.Totals[] periodTotals;
    /** TL tutarları yalnızca bu ekranda "Hesapla"ya basıldıktan sonra görünür; fiyat ise bir sonraki giriş için saklanır. */
    private boolean billShown;

    /** Kayıtlı 1 kWh fiyatı (TL, vergiler dahil); girilmediyse 0. */
    private float priceTl() { return getSharedPreferences("fatura", MODE_PRIVATE).getFloat("tl_kwh", 0f); }

    private void askPrice(Runnable after) {
        LinearLayout f = column();
        f.setPadding(dp(24), dp(8), dp(24), 0);
        TextView hint = text(13, cSub, false);
        hint.setText("Faturanızdaki birim fiyatı yazın: vergiler ve fonlar dahil, 1 kWh için ödenen TL. "
                + "Faturadaki toplam tutarı toplam kWh'e bölerek de bulabilirsiniz.");
        hint.setPadding(0, 0, 0, dp(10));
        f.addView(hint);
        android.widget.EditText e = new android.widget.EditText(this);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789,."));
        e.setHint("örn. 3,45");
        e.setSingleLine(true);
        float cur = priceTl();
        if (cur > 0) e.setText(String.format(TR, "%.2f", cur));
        e.setSelectAllOnFocus(true);
        f.addView(e, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("1 kWh fiyatı (TL)")
                .setView(f)
                .setPositiveButton("Hesapla", null)
                .setNegativeButton("Vazgeç", null)
                .create();
        dlg.setOnShowListener(x -> {
            e.requestFocus();
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                float val;
                try { val = Float.parseFloat(e.getText().toString().trim().replace(',', '.')); }
                catch (NumberFormatException ex) { val = -1; }
                if (!(val > 0 && val < 1000)) { e.setError("Geçerli bir fiyat yazın"); return; }
                getSharedPreferences("fatura", MODE_PRIVATE).edit().putFloat("tl_kwh", val).apply();
                dlg.dismiss();
                after.run();
            });
        });
        if (dlg.getWindow() != null)
            dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
    }

    private void fillPeriods(LinearLayout box, TextView note, EnergyLog.Totals[] periods, int kind) {
        box.removeAllViews();
        String[] names = {"Bugün", "Bu hafta", "Bu ay", "Bu yıl"};
        int acc = accent();
        boolean any = false;
        for (int i = 0; i < 4; i++) {
            EnergyLog.Totals t = periods[i];
            boolean ok = t.coveredSec >= 600 && (kind == PERIOD_ENERGY || t.cop() > 0);
            any |= ok;
            LinearLayout c = card(box);
            c.setPadding(dp(22), dp(18), dp(22), dp(20));
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = text(15, cText, true);
            Long chg = ok ? comparePct(t, kind) : null;
            if (chg == null) n.setText(names[i]);
            else { // örn. "Bugün  (dünden %6 az)": iyiyse yeşil (daha az tüketim / daha yüksek COP), kötüyse kırmızı
                boolean good = kind == PERIOD_COP ? chg > 0 : chg < 0;
                int col = chg == 0 ? cSub : good ? OK : BAD;
                android.text.SpannableStringBuilder ns = new android.text.SpannableStringBuilder(
                        names[i] + "  (" + compareText(chg, kind, i) + ")");
                ns.setSpan(new android.text.style.RelativeSizeSpan(0.87f), names[i].length(), ns.length(), 0);
                ns.setSpan(new android.text.style.ForegroundColorSpan(col), names[i].length(), ns.length(), 0);
                ns.setSpan(new android.text.style.StyleSpan(Typeface.NORMAL), names[i].length(), ns.length(), 0);
                n.setText(ns);
            }
            top.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            int cover = (int) Math.min(100, Math.round(100.0 * t.coveredSec / Math.max(1, t.spanSec)));
            TextView chip = text(12, cSub, false);
            chip.setText(ok ? "%" + cover + "'i ölçüldü" : "ölçüm bekleniyor");
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setBackground(shape(cLine, 12));
            top.addView(chip);
            c.addView(top);

            TextView v = light(48, ok ? cText : cSub);
            v.setPadding(0, dp(10), 0, 0);
            if (ok) {
                String num = kind == PERIOD_COP ? String.format(TR, "%.1f", t.cop())
                        : t.elecWh >= 10_000 ? String.format(TR, "%.0f", t.elecWh / 1000) : String.format(TR, "%.1f", t.elecWh / 1000);
                android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(num + (kind == PERIOD_COP ? "  COP" : "  kWh"));
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.3f), num.length(), sb.length(), 0);
                sb.setSpan(new android.text.style.ForegroundColorSpan(cSub), num.length(), sb.length(), 0);
                v.setText(sb);
            } else {
                v.setText("—");
            }
            float price = billShown ? priceTl() : 0;
            if (ok && kind == PERIOD_ENERGY && price > 0) {
                // kWh solda, tutar aynı satırda sağa hizalı
                LinearLayout vr = new LinearLayout(this);
                vr.setBaselineAligned(true);
                vr.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
                String tl = String.format(TR, "%,.2f", t.elecWh / 1000 * price);
                android.text.SpannableStringBuilder ps = new android.text.SpannableStringBuilder(tl + " TL");
                ps.setSpan(new android.text.style.RelativeSizeSpan(0.6f), tl.length(), ps.length(), 0);
                ps.setSpan(new android.text.style.ForegroundColorSpan(cSub), tl.length(), ps.length(), 0);
                TextView pv = light(30, cText);
                pv.setGravity(Gravity.END);
                pv.setMaxLines(1);
                pv.setText(ps);
                vr.addView(pv, new LinearLayout.LayoutParams(-2, -2));
                c.addView(vr);
            } else {
                c.addView(v);
            }

            TextView sub = text(13, cSub, false);
            sub.setPadding(0, dp(8), 0, 0);
            String line;
            if (!ok) line = "Bu dönem için henüz yeterli ölçüm yok";
            else if (kind == PERIOD_COP) line = String.format(TR, "Elektrik %s · ısı %s", kwh(t.elecWh), kwh(t.heatWh));
            else {
                line = String.format(TR, "Ortalama %.2f kW · üretilen ısı %s", t.elecWh / (t.coveredSec / 3600.0) / 1000, kwh(t.heatWh));
                if (cover < 95) line += "\nÖlçülmeyen süre de aynı tempoda geçtiyse toplam ≈ " + kwh(t.elecWh * 100.0 / Math.max(1, cover));
            }
            sub.setText(line);
            c.addView(sub);

            // kapsam çubuğu
            FrameLayout bar = new FrameLayout(this);
            bar.setBackground(shape(cLine, 3));
            View fill = new View(this);
            fill.setBackground(shape(acc, 3));
            bar.addView(fill, new FrameLayout.LayoutParams(0, -1));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(5));
            bl.topMargin = dp(14);
            c.addView(bar, bl);
            final int pct = ok ? cover : 0;
            bar.post(() -> {
                FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) fill.getLayoutParams();
                fl.width = bar.getWidth() * pct / 100;
                fill.setLayoutParams(fl);
            });
        }
        note.setText("* Ekran kapalıyken 10–15 dakikada bir, açıkken dakikada bir ölçülür; aradaki süre o ölçümle doldurulur. "
                + "\"%… ölçüldü\": dönemin ne kadarında ölçüm alınabildiği. Telefon kapalıyken ya da internetsizken "
                + "(30 dakikayı aşan boşluklar) ölçülemeyen süre sayılmaz; oran düştükçe değer daha az kesindir. "
                + "Kayıt 12 Aralık 2026'da başladı." + (any ? "" : "\nİlk değerler birkaç saat içinde oluşur.")
                + "\n\"Bu ay\" fatura ayıdır: her ayın " + EnergyLog.FATURA_GUN + "'i saat " + EnergyLog.FATURA_SAAT + ":00'de başlar. "
                + "Parantezdeki karşılaştırma (yeşil iyi, kırmızı kötü) önceki dönemin aynı noktasına kadardır (dün aynı saate, geçen hafta aynı güne ve saate kadar); "
                + (kind == PERIOD_COP ? "verimde COP kıyaslanır." : "tüketimde ölçülen saatlerin ortalaması kıyaslanır, böylece ölçülemeyen boşluklar sonucu bozmaz.")
                + (kind == PERIOD_ENERGY && billShown && priceTl() > 0
                    ? String.format(TR, "\nTutar: ölçülen kWh × %.2f TL (girdiğiniz birim fiyat). Ölçülemeyen süre tutara eklenmez.", priceTl())
                    : ""));
    }

    private static final String[] PREV_FROM = {"dünden", "geçen haftadan", "geçen aydan", "geçen yıldan"};
    private static final String[] PREV_SAME = {"dünle aynı", "geçen haftayla aynı", "geçen ayla aynı", "geçen yılla aynı"};

    /**
     * Önceki dönemin aynı noktasına göre değişim (%), yeterli ölçüm yoksa null. Tüketimde ölçülen süredeki
     * ortalama güç kıyaslanır (ölçülemeyen boşluklar sonucu bozmasın), verimde COP.
     */
    private static Long comparePct(EnergyLog.Totals t, int kind) {
        EnergyLog.Totals p = t.prev;
        if (p == null || !p.comparable() || t.coveredSec < 600) return null;
        double a, b;
        if (kind == PERIOD_COP) { a = t.cop(); b = p.cop(); }
        else { a = t.avgW(); b = p.avgW(); }
        if (a <= 0 || b <= 0) return null;
        return Math.round((a / b - 1) * 100);
    }

    /** Örn. "dünden %19 fazla" (tüketim) ya da "dünden %8 yüksek" (verim). */
    private static String compareText(long pct, int kind, int i) {
        if (pct == 0) return PREV_SAME[i];
        String word = kind == PERIOD_COP ? (pct > 0 ? "yüksek" : "düşük") : (pct > 0 ? "fazla" : "az");
        return PREV_FROM[i] + " %" + Math.abs(pct) + " " + word;
    }

    private static String kwh(double wh) {
        return wh >= 10_000 ? String.format(TR, "%.0f kWh", wh / 1000) : String.format(TR, "%.1f kWh", wh / 1000);
    }

    private void detail(String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(12), 0, 0);
        TextView n = text(14, cSub, false);
        n.setText(name);
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text(14, cText, false);
        v.setText(value);
        v.setGravity(Gravity.END);
        v.setPadding(dp(12), 0, 0, 0);
        row.addView(v);
        perfBox.addView(row);
    }

    private void updateFooter() {
        if (footer == null) return;
        if (lastUpdate == 0) {
            footer.setText("");
            return;
        }
        long ago = (System.currentTimeMillis() - lastUpdate) / 1000;
        String t = new SimpleDateFormat("HH:mm:ss", TR).format(new Date(lastUpdate));
        footer.setText("Son veri " + t + (ago > 30 ? " (" + ago + " sn önce)" : ""));
    }
}
