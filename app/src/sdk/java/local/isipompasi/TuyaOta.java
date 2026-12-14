package local.isipompasi;

import android.content.Context;
import com.thingclips.smart.android.device.bean.UpgradeInfoBean;
import com.thingclips.smart.home.sdk.ThingHomeSdk;
import com.thingclips.smart.sdk.api.IGetOtaInfoCallback;
import com.thingclips.smart.sdk.api.IOtaListener;
import com.thingclips.smart.sdk.api.IThingOta;
import com.thingclips.smart.sdk.bean.OTAErrorMessageBean;
import java.util.ArrayList;
import java.util.List;

/** Tuya kitiyle ısı pompasının yazılım güncellemesi: sürüm sorgusu ve kullanıcının onayıyla kurulum. */
public final class TuyaOta implements Firmware {
    private final IThingOta ota;

    public TuyaOta(Context c) {
        ota = ThingHomeSdk.newOTAInstance(Ids.devId(c));
    }

    @Override
    public void check(InfoCallback cb) {
        ota.getOtaInfo(new IGetOtaInfoCallback() {
            @Override public void onSuccess(List<UpgradeInfoBean> list) {
                List<Part> out = new ArrayList<>();
                if (list != null) {
                    for (UpgradeInfoBean b : list) {
                        Part p = new Part();
                        p.name = name(b);
                        p.current = b.getCurrentVersion();
                        p.latest = b.getVersion();
                        p.desc = b.getDesc();
                        int st = b.getUpgradeStatus();
                        p.available = st == UpgradeInfoBean.UPGRADE_STATUS_READY;
                        p.upgrading = st == UpgradeInfoBean.UPGRADE_STATUS_UPGRADING
                                || st == UpgradeInfoBean.UPGRADE_STAUS_COMMAND_SEND
                                || st == UpgradeInfoBean.UPGRADE_STATUS_PENDING
                                || st == UpgradeInfoBean.UPGRADE_STATUS_PREPARE;
                        out.add(p);
                    }
                }
                cb.onInfo(out);
            }

            @Override public void onFailure(String code, String msg) {
                cb.onError(msg != null && !msg.isEmpty() ? msg : "Sorgu başarısız (" + code + ")");
            }
        });
    }

    /** Tuya'nın parça türleri: 0 Wi-Fi modülü, 1 Bluetooth, 9 cihazın kendi kartı (MCU). */
    private static String name(UpgradeInfoBean b) {
        switch (b.getType()) {
            case 0: return "Wi-Fi modülü";
            case 1: return "Bluetooth modülü";
            case 9: return "Isı pompası kartı";
            default:
                String d = b.getTypeDesc();
                return d != null && !d.isEmpty() ? d : "Parça " + b.getType();
        }
    }

    @Override
    public void start(ProgressCallback cb) {
        ota.setOtaListener(new IOtaListener() {
            @Override public void onSuccess(int type) { cb.onDone(); }
            @Override public void onFailure(int type, String code, String msg) {
                cb.onError(msg != null && !msg.isEmpty() ? msg : "Güncelleme başarısız (" + code + ")");
            }
            @Override public void onFailureWithText(int type, String code, OTAErrorMessageBean m) {
                String t = m == null ? null : m.getText();
                cb.onError(t != null && !t.isEmpty() ? t : "Güncelleme başarısız (" + code + ")");
            }
            @Override public void onProgress(int type, int progress) { cb.onProgress(progress); }
            @Override public void onTimeout(int type) { cb.onError("Isı pompası zamanında yanıt vermedi"); }
            @Override public void onStatusChanged(int status, int type) {}
        });
        ota.startOta();
    }

    @Override
    public void close() {
        ota.onDestroy();
    }
}
