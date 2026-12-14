package local.isipompasi;

import android.content.Context;
import android.content.SharedPreferences;
import com.thingclips.smart.android.user.bean.User;
import com.thingclips.smart.home.sdk.ThingHomeSdk;
import com.thingclips.smart.sdk.bean.DeviceBean;

/** Tuya hesabı ve hesaptaki ısı pompası bilgisi (prefs "tuya"). Ana kod bu sınıfa yalnızca yansıma ile erişir. */
public final class TuyaHesap {
    /** Türkiye telefon kodu: Tuya bölge/veri merkezini buna göre seçer. */
    static final String COUNTRY = "90";
    /** Arçelik AHPH-MM10'un Tuya ürün kimliği (DP haritası bu modele göre). */
    static final String PRODUCT_ID = "tqblumvrofibvcs8";

    private TuyaHesap() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tuya", Context.MODE_PRIVATE);
    }

    static boolean loggedIn() {
        try {
            return ThingHomeSdk.getUserInstance().isLogin();
        } catch (Exception e) {
            return false;
        }
    }

    static String who() {
        User u = ThingHomeSdk.getUserInstance().getUser();
        if (u == null) return "";
        if (u.getEmail() != null && !u.getEmail().isEmpty()) return u.getEmail();
        return u.getUsername() != null ? u.getUsername() : "";
    }

    /** Ayarlar sekmesindeki satırın alt yazısı. MainActivity yansıma ile çağırır (bu yüzden public). */
    public static String summary(Context c) {
        if (!loggedIn()) return "Giriş yapılmadı · hesap ve cihaz eşleme";
        String dev = prefs(c).getString("dev_name", null);
        return who() + " · " + (dev != null ? dev : "cihaz eşlenmedi");
    }

    /** Eşleme bu eve yapılır. */
    static void setHome(Context c, long homeId) {
        prefs(c).edit().putLong("home_id", homeId).apply();
    }

    /**
     * Hesapta bulunan ısı pompasını kaydeder; bu andan sonra uygulama ona Tuya kiti üzerinden bağlanır
     * (Ids.tuyaPaired). local_key, kitin kendi bağlantısı dışında kalan durumlar için saklanır.
     * (DeviceBean.getIp() cihazın internet çıkış adresidir, ev ağı adresi değildir; kullanılmaz.)
     */
    static void remember(Context c, long homeId, DeviceBean d) {
        prefs(c).edit()
                .putLong("home_id", homeId)
                .putString("dev_id", d.getDevId())
                .putString("dev_name", d.getName())
                .putString("local_key", d.getLocalKey())
                .apply();
    }

    /** Cihaz hesaptan kaldırıldı: uygulama eski yola (bulut projesi / sabit anahtar) döner. */
    static void forgetDevice(Context c) {
        prefs(c).edit().remove("dev_id").remove("dev_name").remove("local_key").apply();
    }

    /** Çıkış yapıldı. */
    static void forget(Context c) {
        prefs(c).edit().clear().apply();
    }
}
