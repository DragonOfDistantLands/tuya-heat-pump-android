package local.isipompasi;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Hangi cihaza, hangi anahtarla, hangi yoldan bağlanılacağı. Tuya kitli sürümde cihaz bu uygulamanın
 * hesabına eşlendiyse bilgiler TuyaHesap'ın kaydettiği "tuya" ayarlarından gelir; değilse (eski sürüm
 * ya da henüz eşlenmemiş) Device sabitleri ve Tuya bulut projesi kullanılır.
 */
final class Ids {
    private Ids() {}

    private static SharedPreferences tuya(Context c) {
        return c.getSharedPreferences("tuya", Context.MODE_PRIVATE);
    }

    /** Cihaz bu uygulamanın Tuya hesabında mı (eşleme yapıldı mı). */
    static boolean tuyaPaired(Context c) {
        return tuya(c).getString("dev_id", null) != null;
    }

    static String devId(Context c) {
        String v = tuya(c).getString("dev_id", null);
        return v != null ? v : Device.ID;
    }

    static String localKey(Context c) {
        String v = tuya(c).getString("local_key", null);
        return v != null && !v.isEmpty() ? v : Device.LOCAL_KEY;
    }

    private static Boolean tuyaBuild;

    /** Tuya kitli sürüm mü (TuyaRemote sınıfı derlemede var mı). */
    static boolean tuyaBuild() {
        if (tuyaBuild == null) {
            try {
                Class.forName("local.isipompasi.TuyaRemote");
                tuyaBuild = true;
            } catch (ClassNotFoundException e) {
                tuyaBuild = false;
            }
        }
        return tuyaBuild;
    }

    /**
     * Bağlantı yolu: eşlendiyse Tuya kiti (yansıma ile, eski sürüm derlenebilsin). Tuya kitli sürümde
     * henüz giriş yapılmadıysa hiçbir yol yok: ısı pompası artık bu uygulamanın Tuya hesabında olduğundan
     * eski bulut projesi onun yalnızca donmuş son değerlerini döndürür, bunlar canlıymış gibi gösterilmez.
     * Eski sürümde (kitsiz) bulut projesi.
     */
    static Remote remote(Context c) {
        if (tuyaPaired(c)) {
            try {
                return (Remote) Class.forName("local.isipompasi.TuyaRemote")
                        .getConstructor(Context.class).newInstance(c.getApplicationContext());
            } catch (Exception ignored) {
            }
        }
        if (tuyaBuild()) return NOT_LINKED;
        return new Cloud();
    }

    /** Yazılım güncellemesi: yalnızca Tuya kitli sürümde ve ısı pompası bu hesaptayken; yoksa null. */
    static Firmware firmware(Context c) {
        if (!tuyaPaired(c)) return null;
        try {
            return (Firmware) Class.forName("local.isipompasi.TuyaOta")
                    .getConstructor(Context.class).newInstance(c.getApplicationContext());
        } catch (Exception e) {
            return null;
        }
    }

    private static final String LOGIN_MSG ="Tuya hesabına giriş yap: Ayarlar → Tuya hesabı";

    private static final Remote NOT_LINKED = new Remote() {
        @Override public org.json.JSONObject readDps() throws java.io.IOException {
            throw new Cloud.CloudError(LOGIN_MSG);
        }
        @Override public boolean online() { return false; }
        @Override public void send(String dpsJson) throws java.io.IOException {
            throw new Cloud.CloudError(LOGIN_MSG);
        }
    };
}
