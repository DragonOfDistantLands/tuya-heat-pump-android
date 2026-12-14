package local.isipompasi;

import java.io.IOException;
import org.json.JSONObject;

/**
 * Isı pompasına yerel TCP dışındaki yol: eski sürümde Tuya bulut projesi (Cloud), Tuya kitli sürümde
 * cihaz bu uygulamanın hesabına eşlendikten sonra Tuya kiti (TuyaRemote; evde kendisi yerel ağı da kullanır).
 */
interface Remote {
    /** Cihazın tüm DP değerleri, yerel protokoldeki biçimde ({"1":true,"103":450,...}). */
    JSONObject readDps() throws IOException;

    /** Cihaz şu an erişilebilir mi (bulut ya da yerel ağ üzerinden). */
    boolean online() throws IOException;

    /** dpsJson örn. {"103":450}. */
    void send(String dpsJson) throws IOException;

    /** Değişiklikler anında geliyor mu (Tuya kiti); öyleyse okuma sık ve ucuzdur. */
    default boolean live() { return false; }

    /** Kit cihaza ev ağından doğrudan mı bağlı ("Bağlı" / "Bağlı · uzaktan" ayrımı için). */
    default boolean localOnline() { return false; }

    default void close() {}
}
