package local.isipompasi;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thingclips.smart.android.ble.api.LeScanSetting;
import com.thingclips.smart.android.ble.api.ScanDeviceBean;
import com.thingclips.smart.android.ble.api.ScanType;
import com.thingclips.smart.home.sdk.ThingHomeSdk;
import com.thingclips.smart.home.sdk.builder.ActivatorBuilder;
import com.thingclips.smart.sdk.api.IMultiModeActivator;
import com.thingclips.smart.sdk.api.IMultiModeActivatorListener;
import com.thingclips.smart.sdk.api.IThingActivator;
import com.thingclips.smart.sdk.api.IThingActivatorGetToken;
import com.thingclips.smart.sdk.api.IThingSmartActivatorListener;
import com.thingclips.smart.sdk.bean.DeviceBean;
import com.thingclips.smart.sdk.bean.MultiModeActivatorBean;
import com.thingclips.smart.sdk.enums.ActivatorModelEnum;

/**
 * Isı pompasını bu uygulamanın Tuya hesabına ekler.
 * Ana yol (HomeDirect / Smart Life'taki gibi): ısı pompası eşleme modundayken (kumandada AP MODE)
 * Bluetooth ile kendini duyurur; ekran onu kendiliğinden bulur, Wi-Fi adı ve şifresi Bluetooth ile
 * iletilir, ısı pompası ev ağına bağlanıp hesaba eklenir. Telefon kendi ağında kalır.
 * Yedek yollar: Wi-Fi hızlı mod (EZ) ve uyumlu mod (AP; telefon cihazın ağına geçer).
 * Wi-Fi şifresi yalnızca cihaza iletilir; uygulama saklamaz (ağ adı hatırlanır).
 */
public class TuyaEslemeActivity extends TuyaEkran {
    private static final int TIMEOUT_S = 120;
    private static final long SCAN_MS = 60_000;
    private static final int REQ_PERM = 7, REQ_BT = 8;
    private static final String[] PERMS = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText ssid, pass;
    private TextView findBtn, modeEz, modeAp, apHelp, startBtn;
    private boolean ez = true;

    // Bluetooth ile bulma
    private boolean scanning, askedPerm, askedBt;
    private ScanDeviceBean found;

    // Eşleme
    private IThingActivator activator;   // Wi-Fi yolları
    private IMultiModeActivator multi;   // Bluetooth yolu
    private String multiUuid;
    private boolean finished;
    private long deadline;
    private String stepText = "";

    /**
     * Eşleme anahtarı ekran açılırken (internet varken) alınır: uyumlu modda telefon cihazın internetsiz
     * ağına geçtiğinde Tuya'ya ulaşılamaz. Anahtar Tuya'ya göre 10 dk geçerli; 8 dk sonra yenilenir.
     */
    private static final long TOKEN_MS = 8 * 60_000;
    private String token;
    private long tokenAt;
    private boolean fetching;
    /** Anahtar gelince yapılacak iş (eşlemeyi başlat); null: yalnızca hazırla. */
    private Runnable afterToken;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (activator == null && multi == null) return;
            long left = Math.max(0, (deadline - System.currentTimeMillis()) / 1000);
            say(stepText + "\nKalan süre: " + left + " sn");
            if (left > 0) ui.postDelayed(this, 1000);
        }
    };

    private final Runnable scanEnd = () -> {
        stopScan();
        if (found == null && !busy() && !finished) {
            say("Isı pompası Bluetooth ile bulunamadı.\nKumandada AP MODE açık mı, telefon ısı pompasına yakın mı? "
                    + "Tekrar ara ya da aşağıdaki Wi-Fi yöntemlerini dene.");
            findBtn.setText("Tekrar ara");
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        header("Isı pompasını eşle");

        LinearLayout prep = card();
        TextView t1 = text(13, cSub, true);
        t1.setText("Hazırlık");
        prep.addView(t1);
        para(prep, "1. Isı pompası Smart Life'tan kaldırılmış olsun.", false);
        para(prep, "2. Isı pompasının kumandasında WLAN SET → AP MODE → OK ile eşleme modunu aç.", false);
        para(prep, "3. Telefonun Bluetooth'u açık olsun; bu ekran ısı pompasını kendisi bulur. Aşağıya ısı "
                + "pompasının bağlanacağı 2,4 GHz ağın adını ve şifresini yaz, bulununca \"Ekle\"ye bas.", false);

        LinearLayout wifi = card();
        TextView t2 = text(13, cSub, true);
        t2.setText("Isı pompasının Wi-Fi ağı");
        wifi.addView(t2);
        ssid = field("Ağ adı (SSID)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        String last = TuyaHesap.prefs(this).getString("wifi_ssid", null);
        ssid.setText(last != null ? last : currentSsid());
        wifi.addView(ssid);
        pass = field("Wi-Fi şifresi", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        wifi.addView(pass);

        LinearLayout find = card();
        TextView t3 = text(13, cSub, true);
        t3.setText("Isı pompasını bul");
        find.addView(t3);
        status = text(14, cText, false);
        status.setLineSpacing(0, 1.15f);
        status.setPadding(0, dp(10), 0, 0);
        status.setText("Hazırlanıyor…");
        find.addView(status);
        findBtn = button("Aranıyor…", true);
        findBtn.setOnClickListener(v -> onFindButton());
        find.addView(findBtn);

        LinearLayout alt = card();
        TextView t4 = text(13, cSub, true);
        t4.setText("Bulunamazsa: Wi-Fi ile eşle");
        alt.addView(t4);
        LinearLayout modes = new LinearLayout(this);
        modeEz = button("Hızlı mod", true);
        modeAp = button("Uyumlu mod", false);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1);
        l1.topMargin = dp(12);
        l1.rightMargin = dp(6);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1);
        l2.topMargin = dp(12);
        l2.leftMargin = dp(6);
        modes.addView(modeEz, l1);
        modes.addView(modeAp, l2);
        modeEz.setOnClickListener(v -> setMode(true));
        modeAp.setOnClickListener(v -> setMode(false));
        alt.addView(modes);
        apHelp = para(alt, "Uyumlu mod: ısı pompası kendi Wi-Fi ağını açtıysa (adı genelde \"SmartLife-…\") "
                + "telefonun Wi-Fi ayarlarından o ağa bağlan (\"internet yok\" uyarısında bağlı kal), buraya "
                + "dönüp başlat. Yukarıdaki ad ve şifre yine EVİN ağına ait olmalı.", true);
        apHelp.setVisibility(View.GONE);
        startBtn = button("Wi-Fi ile başlat", false);
        startBtn.setOnClickListener(v -> {
            if (finished) finish();
            else if (busy()) stopPairing("Eşleme durduruldu.");
            else startWifi();
        });
        alt.addView(startBtn);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (busy() || finished) return;
        if (!tokenFresh()) fetchToken(null);
        if (found == null && !scanning) ensureScan(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (scanning) {
            stopScan();
            if (found == null && !busy()) findBtn.setText("Aranıyor…"); // dönünce yeniden aranır
        }
    }

    @Override
    protected void onDestroy() {
        stopScan();
        release();
        super.onDestroy();
    }

    private boolean busy() {
        return activator != null || multi != null || afterToken != null;
    }

    // =====================================================================================
    // Bluetooth ile bulma

    private void onFindButton() {
        if (finished) finish();
        else if (busy()) stopPairing("Eşleme durduruldu.");
        else if (found != null) startBle();
        else if (!scanning) ensureScan(true);
    }

    /** İzinler, Bluetooth ve konum tamamsa taramayı başlatır; değilse ister (kendiliğinden yalnızca bir kez). */
    private void ensureScan(boolean byUser) {
        for (String p : PERMS) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                if (byUser || !askedPerm) {
                    askedPerm = true;
                    say("Isı pompasını bulmak için Bluetooth ve konum izni gerekiyor.");
                    requestPermissions(PERMS, REQ_PERM);
                } else {
                    noScan("İzin verilmedi: Bluetooth ile bulunamaz. \"Tekrar ara\"ya basıp izin ver ya da "
                            + "aşağıdaki Wi-Fi yöntemlerini kullan.");
                }
                return;
            }
        }
        if (!ThingHomeSdk.getBleOperator().isBluetoothOpened()) {
            if (byUser || !askedBt) {
                askedBt = true;
                say("Bluetooth kapalı.");
                try {
                    startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT);
                } catch (Exception e) {
                    noScan("Bluetooth kapalı: telefonun Bluetooth'unu açıp \"Tekrar ara\"ya bas.");
                }
            } else {
                noScan("Bluetooth kapalı: telefonun Bluetooth'unu açıp \"Tekrar ara\"ya bas.");
            }
            return;
        }
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm != null && !lm.isLocationEnabled()) {
            noScan("Telefonun konumu (GPS) kapalı: Android, Bluetooth taramasında cihazları ancak konum açıkken "
                    + "gösteriyor. Hızlı ayarlardan Konum'u açıp \"Tekrar ara\"ya bas.");
            return;
        }
        startScan();
    }

    private void noScan(String msg) {
        say(msg);
        findBtn.setText("Tekrar ara");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code != REQ_PERM) return;
        boolean ok = res.length > 0;
        for (int r : res) ok &= r == PackageManager.PERMISSION_GRANTED;
        if (ok) ensureScan(false);
        else noScan("İzin verilmedi: Bluetooth ile bulunamaz. \"Tekrar ara\"ya basıp izin ver ya da aşağıdaki "
                + "Wi-Fi yöntemlerini kullan.");
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_BT) return;
        if (result == RESULT_OK) ensureScan(false);
        else noScan("Bluetooth kapalı: telefonun Bluetooth'unu açıp \"Tekrar ara\"ya bas.");
    }

    private void startScan() {
        found = null;
        scanning = true;
        findBtn.setText("Aranıyor…");
        say("Isı pompası Bluetooth ile aranıyor… (kumandada AP MODE açık olmalı)");
        try {
            LeScanSetting s = new LeScanSetting.Builder()
                    .setTimeout(SCAN_MS)
                    .addScanType(ScanType.SINGLE)
                    .build();
            ThingHomeSdk.getBleOperator().startLeScan(s, bean -> runOnUiThread(() -> onFound(bean)));
        } catch (Exception e) {
            scanning = false;
            noScan("Bluetooth taraması başlatılamadı: " + e.getMessage());
            return;
        }
        ui.postDelayed(scanEnd, SCAN_MS + 500);
    }

    private void stopScan() {
        ui.removeCallbacks(scanEnd);
        if (!scanning) return;
        scanning = false;
        try {
            ThingHomeSdk.getBleOperator().stopLeScan();
        } catch (Exception ignored) {
        }
    }

    private static boolean ours(ScanDeviceBean b) {
        return b != null && TuyaHesap.PRODUCT_ID.equals(b.getProductId());
    }

    /** Birden çok cihaz duyulursa: önce bizim model, sonra en güçlü sinyal. */
    private void onFound(ScanDeviceBean b) {
        if (!scanning || b == null || busy() || finished) return;
        boolean better = found == null
                || (ours(b) && !ours(found))
                || (ours(b) == ours(found) && b.getRssi() > found.getRssi());
        if (!better) return;
        found = b;
        String name = b.getName() != null && !b.getName().isEmpty() ? b.getName() : "Tuya cihazı";
        say(ours(b) ? "✓ Isı pompası bulundu (" + name + ", sinyal " + b.getRssi() + " dBm).\n"
                        + "Şifreyi yazdıysan \"Ekle\"ye bas."
                : "Bir Tuya cihazı bulundu: " + name + " (sinyal " + b.getRssi() + " dBm).\n"
                        + "Model bilgisi ısı pompasıyla eşleşmiyor; yine de yakındaki tek cihaz buysa ekleyebilirsin.");
        findBtn.setText("Ekle");
    }

    // =====================================================================================
    // Eşleme

    private boolean readWifi(String[] out) {
        String name = ssid.getText().toString().trim();
        if (name.isEmpty()) { say("Isı pompasının bağlanacağı Wi-Fi ağının adını yaz."); return false; }
        if (pass.getText().length() == 0) { say("Wi-Fi şifresini yaz."); return false; }
        TuyaHesap.prefs(this).edit().putString("wifi_ssid", name).apply();
        out[0] = name;
        out[1] = pass.getText().toString();
        return true;
    }

    private long homeId() {
        long id = TuyaHesap.prefs(this).getLong("home_id", 0);
        if (id == 0) say("Ev bilgisi yok: önce Tuya hesabı ekranını açıp cihaz listesinin yüklenmesini bekle.");
        return id;
    }

    private void startBle() {
        String[] w = new String[2];
        if (!readWifi(w)) return;
        long homeId = homeId();
        if (homeId == 0) return;
        stopScan();
        ScanDeviceBean dev = found;
        findBtn.setText("Durdur");
        fetchToken(() -> beginBle(homeId, dev, w[0], w[1]));
    }

    private void beginBle(long homeId, ScanDeviceBean dev, String name, String pw) {
        MultiModeActivatorBean m = new MultiModeActivatorBean(dev);
        m.ssid = name;
        m.pwd = pw;
        m.uuid = dev.getUuid();
        m.deviceType = dev.getDeviceType();
        m.mac = dev.getMac();
        m.address = dev.getAddress();
        m.homeId = homeId;
        m.token = token;
        m.timeout = TIMEOUT_S * 1000L;
        m.phase1Timeout = 60_000;
        multiUuid = dev.getUuid();
        multi = ThingHomeSdk.getActivator().newMultiModeActivator();
        multi.startActivator(m, new IMultiModeActivatorListener() {
            @Override public void onSuccess(DeviceBean d) {
                runOnUiThread(() -> {
                    multi = null; // tamamlandı: durdurmaya gerek yok
                    done(homeId, d);
                });
            }
            @Override public void onFailure(int code, String msg, Object handle) {
                runOnUiThread(() -> stopPairing("Eşleme olmadı: " + (msg != null ? msg : "") + " (" + code + ")"
                        + "\nWi-Fi adı ve şifresi doğru mu, ağ 2,4 GHz mi? Kumandada AP MODE'u yeniden açıp tekrar dene."));
            }
        });
        stepText = "Wi-Fi bilgileri ısı pompasına Bluetooth ile gönderiliyor; ısı pompası ağa bağlanıp "
                + "hesaba ekleniyor…";
        deadline = System.currentTimeMillis() + TIMEOUT_S * 1000L;
        ui.post(ticker);
    }

    private void startWifi() {
        String[] w = new String[2];
        if (!readWifi(w)) return;
        long homeId = homeId();
        if (homeId == 0) return;
        stopScan();
        startBtn.setText("Durdur");
        fetchToken(() -> beginWifi(w[0], w[1]));
    }

    private void beginWifi(String name, String pw) {
        long homeId = TuyaHesap.prefs(this).getLong("home_id", 0);
        ActivatorBuilder b = new ActivatorBuilder()
                .setContext(this)
                .setSsid(name)
                .setPassword(pw)
                .setActivatorModel(ez ? ActivatorModelEnum.THING_EZ : ActivatorModelEnum.THING_AP)
                .setTimeOut(TIMEOUT_S)
                .setToken(token)
                .setListener(new IThingSmartActivatorListener() {
                    @Override public void onStep(String step, Object data) {
                        runOnUiThread(() -> {
                            if ("device_find".equals(step)) stepText = "Isı pompası bulundu, hesaba ekleniyor…";
                            else if ("device_bind_success".equals(step)) stepText = "Hesaba eklendi, son kontroller…";
                        });
                    }
                    @Override public void onActiveSuccess(DeviceBean d) { runOnUiThread(() -> done(homeId, d)); }
                    @Override public void onError(String code, String msg) {
                        runOnUiThread(() -> stopPairing("Eşleme olmadı: " + (msg != null ? msg : "")
                                + (code != null ? " (" + code + ")" : "")
                                + (ez ? "\nIsı pompası kendi Wi-Fi ağını yayınlıyorsa uyumlu modu kullan."
                                      : "\nTelefon ısı pompasının ağına bağlı mıydı? Bağlıyken tekrar başlat.")));
                    }
                });
        activator = ez ? ThingHomeSdk.getActivatorInstance().newMultiActivator(b)
                : ThingHomeSdk.getActivatorInstance().newActivator(b);
        stepText = ez ? "Wi-Fi bilgileri ısı pompasına gönderiliyor…" : "Isı pompasının ağı üzerinden bağlanılıyor…";
        deadline = System.currentTimeMillis() + TIMEOUT_S * 1000L;
        activator.start();
        ui.post(ticker);
    }

    private void done(long homeId, DeviceBean d) {
        release();
        finished = true;
        boolean ours = TuyaHesap.PRODUCT_ID.equals(d.getProductId());
        if (ours) TuyaHesap.remember(this, homeId, d);
        say(ours ? "✓ Eşlendi: " + d.getName() + "\nUygulama artık ısı pompasına bu hesap üzerinden bağlanıyor."
                : "Eşlendi: " + d.getName() + "\nAma bu cihaz bizim ısı pompası modeli değil; ekranlar onu göstermez.");
        findBtn.setText("Bitti");
        startBtn.setText("Bitti");
    }

    private void stopPairing(String msg) {
        afterToken = null;
        release();
        findBtn.setText(found != null ? "Ekle" : "Tekrar ara");
        startBtn.setText("Wi-Fi ile başlat");
        say(msg);
    }

    private void release() {
        ui.removeCallbacks(ticker);
        if (activator != null) {
            try {
                activator.stop();
                activator.onDestroy();
            } catch (Exception ignored) {
            }
            activator = null;
        }
        if (multi != null) {
            try {
                multi.stopActivator(multiUuid);
            } catch (Exception ignored) {
            }
            multi = null;
        }
    }

    // =====================================================================================
    // Eşleme anahtarı

    private boolean tokenFresh() {
        return token != null && System.currentTimeMillis() - tokenAt < TOKEN_MS;
    }

    /** Anahtarı alır (ya da tazeyse olanı kullanır); then null değilse ardından çalışır. */
    private void fetchToken(Runnable then) {
        if (tokenFresh()) {
            if (then != null) then.run();
            return;
        }
        if (then != null) afterToken = then;
        if (fetching) return;
        long homeId = TuyaHesap.prefs(this).getLong("home_id", 0);
        if (homeId == 0) {
            afterToken = null;
            say("Ev bilgisi yok: önce Tuya hesabı ekranını açıp cihaz listesinin yüklenmesini bekle.");
            return;
        }
        fetching = true;
        ThingHomeSdk.getActivatorInstance().getActivatorToken(homeId, new IThingActivatorGetToken() {
            @Override public void onSuccess(String t) {
                runOnUiThread(() -> {
                    fetching = false;
                    token = t;
                    tokenAt = System.currentTimeMillis();
                    Runnable r = afterToken;
                    afterToken = null;
                    if (r != null) r.run();
                });
            }
            @Override public void onFailure(String code, String msg) {
                runOnUiThread(() -> {
                    fetching = false;
                    boolean waiting = afterToken != null;
                    afterToken = null;
                    if (!waiting) return; // ön hazırlık: başlatınca yeniden denenir
                    stopPairing("Eşleme anahtarı alınamadı: " + (msg != null ? msg : "")
                            + (code != null ? " (" + code + ")" : "")
                            + "\nBunun için telefon internete bağlı olmalı: evin Wi-Fi'sine dön ve tekrar dene.");
                });
            }
        });
    }

    // =====================================================================================

    private void setMode(boolean quick) {
        ez = quick;
        TextView on = quick ? modeEz : modeAp, off = quick ? modeAp : modeEz;
        on.setTextColor(0xFFFFFFFF);
        on.setBackground(shape(ACCENT, 22));
        off.setTextColor(ACCENT);
        android.graphics.drawable.GradientDrawable g = shape(0, 22);
        g.setStroke(dp(1), (ACCENT & 0x00FFFFFF) | 0x66000000);
        off.setBackground(g);
        apHelp.setVisibility(quick ? View.GONE : View.VISIBLE);
    }

    private String currentSsid() {
        try {
            WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            String s = info == null ? null : info.getSSID();
            if (s == null || s.contains("unknown")) return "";
            if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
            return s;
        } catch (Exception e) {
            return "";
        }
    }
}
