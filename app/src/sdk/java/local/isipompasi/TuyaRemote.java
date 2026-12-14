package local.isipompasi;

import android.content.Context;
import com.thingclips.smart.home.sdk.ThingHomeSdk;
import com.thingclips.smart.home.sdk.bean.HomeBean;
import com.thingclips.smart.home.sdk.callback.IThingHomeResultCallback;
import com.thingclips.smart.sdk.api.IDevListener;
import com.thingclips.smart.sdk.api.IResultCallback;
import com.thingclips.smart.sdk.api.IThingDevice;
import com.thingclips.smart.sdk.bean.DeviceBean;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Cihaz bu uygulamanın Tuya hesabına eşlendikten sonraki bağlantı yolu. Kit, evde cihaza yerel ağdan,
 * dışarıda buluttan bağlanır; değişiklikler anında (onDpUpdate) gelir. Ana koddan Ids.remote() ile
 * yansıma yoluyla oluşturulur. Arka plan iş parçacıklarından çağrılmalı (bekleyen çağrılar var).
 */
public final class TuyaRemote implements Remote {
    private static final long WAIT_S = 15;
    /** Kitin anlık bildirimlerine ek olarak tam durumu buluttan tazeleme aralığı. */
    private static final long REFRESH_MS = 120_000;

    private final Context app;
    private final String devId;
    private final IThingDevice dev;
    private final JSONObject cache = new JSONObject();
    private volatile long refreshedAt;

    public TuyaRemote(Context c) {
        app = c.getApplicationContext();
        devId = TuyaHesap.prefs(app).getString("dev_id", null);
        dev = ThingHomeSdk.newDeviceInstance(devId);
        dev.registerDevListener(new IDevListener() {
            @Override public void onDpUpdate(String id, String dpStr) { merge(dpStr); }
            @Override public void onRemoved(String id) { TuyaHesap.forgetDevice(app); }
            @Override public void onStatusChanged(String id, boolean online) {}
            @Override public void onNetworkStatusChanged(String id, boolean status) {}
            @Override public void onDevInfoUpdate(String id) {}
        });
    }

    @Override
    public JSONObject readDps() throws IOException {
        if (!TuyaHesap.loggedIn()) throw new Cloud.CloudError("Tuya hesabına giriş yapılmamış");
        if (System.currentTimeMillis() - refreshedAt > REFRESH_MS) refresh();
        synchronized (cache) {
            try {
                return new JSONObject(cache.toString());
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }

    @Override
    public boolean online() {
        DeviceBean b = bean();
        return b != null && (Boolean.TRUE.equals(b.getIsOnline()) || Boolean.TRUE.equals(b.getIsLocalOnline()));
    }

    @Override
    public boolean localOnline() {
        DeviceBean b = bean();
        return b != null && Boolean.TRUE.equals(b.getIsLocalOnline());
    }

    @Override
    public boolean live() { return true; }

    @Override
    public void send(String dpsJson) throws IOException {
        CountDownLatch done = new CountDownLatch(1);
        String[] err = new String[1];
        dev.publishDps(dpsJson, new IResultCallback() {
            @Override public void onSuccess() { done.countDown(); }
            @Override public void onError(String code, String msg) {
                err[0] = (msg != null ? msg : "") + (code != null ? " (" + code + ")" : "");
                done.countDown();
            }
        });
        await(done, "Komut iletilemedi (zaman aşımı)");
        if (err[0] != null) throw new Cloud.CloudError("Komut iletilemedi: " + err[0]);
        merge(dpsJson); // kit onayladı; ekran beklemeden yeni değeri göstersin
    }

    @Override
    public void close() {
        try {
            dev.unRegisterDevListener();
            dev.onDestroy();
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------------------------

    private DeviceBean bean() {
        try {
            return ThingHomeSdk.getDataInstance().getDeviceBean(devId);
        } catch (Exception e) {
            return null;
        }
    }

    /** Evin ayrıntısını buluttan çeker: cihazın son bildirdiği tüm DP'ler, çevrimiçi durumu ve güncel local key. */
    private void refresh() throws IOException {
        long homeId = TuyaHesap.prefs(app).getLong("home_id", 0);
        CountDownLatch done = new CountDownLatch(1);
        HomeBean[] got = new HomeBean[1];
        String[] err = new String[1];
        ThingHomeSdk.newHomeInstance(homeId).getHomeDetail(new IThingHomeResultCallback() {
            @Override public void onSuccess(HomeBean h) { got[0] = h; done.countDown(); }
            @Override public void onError(String code, String msg) { err[0] = msg; done.countDown(); }
        });
        await(done, "Tuya'ya ulaşılamadı");
        if (got[0] == null) throw new Cloud.CloudError("Tuya: " + (err[0] != null ? err[0] : "ev bilgisi alınamadı"));
        DeviceBean d = null;
        List<DeviceBean> list = got[0].getDeviceList();
        if (list != null) for (DeviceBean x : list) if (devId.equals(x.getDevId())) d = x;
        if (d == null) throw new Cloud.CloudError("Isı pompası Tuya hesabında bulunamadı");
        TuyaHesap.remember(app, homeId, d);
        Map<String, Object> dps = d.getDps();
        if (dps != null) {
            synchronized (cache) {
                for (Map.Entry<String, Object> e : dps.entrySet()) {
                    try {
                        cache.put(e.getKey(), e.getValue());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        refreshedAt = System.currentTimeMillis();
    }

    private void merge(String dpStr) {
        try {
            JSONObject o = new JSONObject(dpStr);
            synchronized (cache) {
                for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    cache.put(k, o.get(k));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void await(CountDownLatch l, String timeoutMsg) throws IOException {
        try {
            if (!l.await(WAIT_S, TimeUnit.SECONDS)) throw new IOException(timeoutMsg);
        } catch (InterruptedException e) {
            throw new IOException(timeoutMsg);
        }
    }
}
