package local.isipompasi;

import java.util.List;

/**
 * Isı pompasının yazılım güncellemesi (OTA). Yalnızca Tuya kitli sürümde vardır (TuyaOta);
 * ortak kod ona Ids.firmware() ile, yansıma yoluyla ulaşır. Geri çağrılar ana iş parçacığında gelir.
 */
interface Firmware {
    /** Bir yazılım parçası (Wi-Fi modülü, cihaz kartı …). */
    final class Part {
        String name, current, latest, desc;
        /** Güncelleme kurulabilir durumda mı. */
        boolean available;
        /** Şu an güncelleniyor mu. */
        boolean upgrading;
    }

    interface InfoCallback {
        void onInfo(List<Part> parts);
        void onError(String message);
    }

    interface ProgressCallback {
        void onProgress(int percent);
        void onDone();
        void onError(String message);
    }

    void check(InfoCallback cb);

    void start(ProgressCallback cb);

    void close();
}
