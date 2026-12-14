package local.isipompasi;

/**
 * The one device this app talks to. Nothing here is hard-coded: every value comes from
 * secrets.properties at build time (see secrets.properties.example), so the repository never
 * carries a device id, local key or cloud secret.
 *
 * Only the "lite" build reads these. In the "sdk" build the heat pump is paired to the signed-in
 * Tuya account and Ids takes its id and local key from there.
 */
final class Device {
    /** Tuya device id (gwId). */
    static final String ID = BuildConfig.DEVICE_ID;
    /** 16-character local key of the device, used for protocol 3.4 session negotiation. */
    static final String LOCAL_KEY = BuildConfig.DEVICE_LOCAL_KEY;
    /** Last known LAN address; if DHCP moves the device, PumpLink finds it again from its UDP broadcast. */
    static final String DEFAULT_IP = BuildConfig.DEVICE_IP;
    static final int PORT = 6668;

    /** Away from home: a Tuya IoT cloud project (OpenAPI) that the device is linked to. */
    static final String CLOUD_ENDPOINT = BuildConfig.CLOUD_ENDPOINT;
    static final String CLOUD_CLIENT_ID = BuildConfig.CLOUD_CLIENT_ID;
    static final String CLOUD_SECRET = BuildConfig.CLOUD_SECRET;

    private Device() {}
}
