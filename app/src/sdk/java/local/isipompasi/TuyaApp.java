package local.isipompasi;

import android.app.Application;
import com.thingclips.smart.home.sdk.ThingHomeSdk;

/** Yalnızca Tuya kitli sürümde: uygulama açılırken Tuya kitini başlatır (anahtarlar manifest meta-data'sında). */
public class TuyaApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        ThingHomeSdk.init(this);
        ThingHomeSdk.setDebugMode(false);
    }
}
