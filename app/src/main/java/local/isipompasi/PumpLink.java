package local.isipompasi;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Isı pompasıyla tek TCP bağlantısını yöneten arka plan iş parçacığı. Yalnızca ekran açıkken
 * çalışır (MainActivity onStart/onStop). Gelen DP değerlerini ana iş parçacığına iletir.
 */
final class PumpLink {
    interface Listener {
        void onLink(int state, String detail);
        void onDps(JSONObject dps);
    }

    /** CONNECTED: ev ağında doğrudan; CLOUD: ev dışında Tuya bulutu üzerinden. */
    static final int CONNECTING = 0, CONNECTED = 1, SEARCHING = 2, FAILED = 3, CLOUD = 4;

    private static final long CLOUD_POLL_MS = 5_000;
    /** Gönderilen değer bulutun gölgesine bu süre içinde yansımazsa ekrandaki değer geri döner. */
    private static final long CLOUD_PENDING_MS = 20_000;

    private static final long KEEPALIVE_MS = 15_000;

    private final Context app;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> outbox = new LinkedBlockingQueue<>();
    private final SharedPreferences prefs;
    private volatile boolean running;
    private volatile Socket socket;
    private volatile boolean cloudActive;
    private Thread thread;

    PumpLink(Context c, Listener l) {
        app = c.getApplicationContext();
        listener = l;
        prefs = app.getSharedPreferences("cihaz", Context.MODE_PRIVATE);
    }

    /** Ekran açık ve bağlantı yönetiliyor mu (arka plan ölçümü bu sırada atlanır). */
    static volatile boolean active;

    void start() {
        running = true;
        active = true;
        if (thread != null && thread.isAlive()) return; // eski iş parçacığı henüz çıkmadıysa devam eder
        thread = new Thread(this::loop, "isipompasi-link");
        thread.start();
    }

    /** Bekleyen komut varsa önce gönderilir (en çok ~1 sn), sonra bağlantı kapanır. */
    void stop() {
        running = false;
        active = false;
        if (outbox.isEmpty()) {
            Socket s = socket;
            if (s != null) try { s.close(); } catch (IOException ignored) {}
            if (thread != null) thread.interrupt();
        }
    }

    /** dpsJson örn. {"1":true} — bağlı değilken gönderilmez, false döner. */
    boolean send(String dpsJson) {
        if (socket == null && !cloudActive) return false;
        outbox.offer(dpsJson);
        return true;
    }

    private void post(int state, String detail) {
        main.post(() -> listener.onLink(state, detail));
    }

    private void loop() {
        int failures = 0;
        while (running) {
            if (Ids.tuyaPaired(app) || Ids.tuyaBuild()) {
                // cihaz bu uygulamanın Tuya hesabında: kit evde yerel ağı, dışarıda bulutu kendisi seçer;
                // cihaza ikinci bir yerel bağlantı açılmaz. Henüz giriş yapılmadıysa "giriş yap" uyarısı çıkar.
                cloudSession(Ids.remote(app), onWifi(), true);
                continue;
            }
            if (!onWifi()) {
                // mobil veri: ev ağındaki cihaza doğrudan ulaşılamaz, bulutu kullan
                cloudSession(Ids.remote(app), false, false);
                continue;
            }
            String ip = prefs.getString("ip", Device.DEFAULT_IP);
            post(CONNECTING, ip);
            try {
                session(ip);
                failures = 0;
            } catch (IOException e) {
                if (!running) break;
                failures++;
                if ("anahtar".equals(e.getMessage())) {
                    post(FAILED, "Cihaz şifresi kabul edilmedi");
                    sleep(30_000);
                    continue;
                }
                if (failures >= 2) {
                    post(SEARCHING, null);
                    String found = discover();
                    if (found != null && !found.equals(ip)) {
                        prefs.edit().putString("ip", found).apply();
                        continue;
                    }
                }
                // başka bir Wi-Fi'deyiz ya da cihaz yerelde yanıt vermiyor: bir süre bulut
                if (running) cloudSession(Ids.remote(app), true, false);
            }
        }
    }

    private void session(String ip) throws IOException {
        Socket s = new Socket();
        socket = null;
        try {
            s.connect(new InetSocketAddress(ip, Device.PORT), 3000);
            s.setSoTimeout(5000);
            s.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            Tuya t = new Tuya(Ids.localKey(app));
            t.negotiate(in, out);
            s.setSoTimeout(300);
            socket = s;
            outbox.clear();
            post(CONNECTED, ip);
            out.write(t.queryFrame());
            out.flush();
            long lastSend = System.currentTimeMillis();
            long lastRecv = lastSend;
            while (running || !outbox.isEmpty()) {
                String cmd = outbox.poll();
                if (cmd != null) {
                    out.write(t.controlFrame(cmd));
                    out.flush();
                    lastSend = System.currentTimeMillis();
                }
                int b0;
                try {
                    b0 = in.read(); // kısa bekleme: hiçbir bayt tüketilmeden zaman aşımına düşebilir
                } catch (SocketTimeoutException e) {
                    b0 = -2; // okunacak bir şey yok; gönderilecek komut var mı diye döngü sürer
                }
                if (b0 == -1) throw new IOException("baglanti kapandi");
                if (b0 >= 0) {
                    s.setSoTimeout(5000); // çerçevenin geri kalanı için uzun bekleme
                    Tuya.Frame f = t.read(in, b0);
                    s.setSoTimeout(300);
                    lastRecv = System.currentTimeMillis();
                    String json = t.decrypt(f);
                    if (json.startsWith("{")) deliver(json);
                }
                long now = System.currentTimeMillis();
                if (now - lastSend > KEEPALIVE_MS) {
                    out.write(t.queryFrame());
                    out.flush();
                    lastSend = now;
                }
                if (now - lastRecv > 3 * KEEPALIVE_MS) throw new IOException("cihaz sessiz");
            }
        } finally {
            socket = null;
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    // ---------------------------------------------------------------------------------
    // Bulut

    /**
     * Bulut (ya da Tuya kiti) üzerinden okur/yazar. Bulut projesinde Wi-Fi'deyken 45 sn sonra yerel
     * bağlantı yeniden denensin diye döner; diğer durumlarda ağ türü değişene kadar sürer.
     * tuya: cihaz bu uygulamanın Tuya hesabında; kit evde yerel ağdan bağlıysa durum "Bağlı" görünür.
     */
    private void cloudSession(Remote cloud, boolean startedOnWifi, boolean tuya) {
        long end = startedOnWifi && !tuya ? System.currentTimeMillis() + 45_000 : Long.MAX_VALUE;
        long pollMs = cloud.live() ? 1_000 : CLOUD_POLL_MS;
        Map<String, Object> pending = new HashMap<>();
        Map<String, Long> pendingUntil = new HashMap<>();
        try {
            JSONObject first = cloud.readDps();
            if (!cloud.online()) {
                post(FAILED, "Isı pompası buluta bağlı değil");
                sleep(15_000);
                return;
            }
            cloudActive = true;
            outbox.clear();
            boolean local = tuya && cloud.localOnline();
            post(local ? CONNECTED : CLOUD, null);
            deliverDps(first);
            long nextPoll = System.currentTimeMillis() + pollMs;
            long nextOnline = System.currentTimeMillis() + 60_000;
            while ((running || !outbox.isEmpty()) && System.currentTimeMillis() < end) {
                if (running && onWifi() != startedOnWifi) break; // ağ değişti: yerel yolu dene
                String cmd;
                try {
                    cmd = outbox.poll(400, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    cmd = outbox.poll();
                }
                if (cmd != null) {
                    cloud.send(cmd);
                    JSONObject c = new JSONObject(cmd);
                    long until = System.currentTimeMillis() + CLOUD_PENDING_MS;
                    for (Iterator<String> it = c.keys(); it.hasNext(); ) {
                        String k = it.next();
                        pending.put(k, c.get(k));
                        pendingUntil.put(k, until);
                    }
                    nextPoll = System.currentTimeMillis() + 1_500;
                }
                if (!running) continue;
                long now = System.currentTimeMillis();
                if (now >= nextPoll) {
                    JSONObject d = cloud.readDps();
                    // komut gölgeye yansıyana kadar gönderilen değeri göster (ekranda geri zıplamasın)
                    for (Iterator<Map.Entry<String, Object>> it = pending.entrySet().iterator(); it.hasNext(); ) {
                        Map.Entry<String, Object> e = it.next();
                        Object got = d.opt(e.getKey());
                        boolean same = got != null && String.valueOf(got).equals(String.valueOf(e.getValue()));
                        if (same || now > pendingUntil.get(e.getKey())) it.remove();
                        else d.put(e.getKey(), e.getValue());
                    }
                    deliverDps(d);
                    nextPoll = now + pollMs;
                    if (tuya && cloud.localOnline() != local) {
                        local = !local;
                        post(local ? CONNECTED : CLOUD, null);
                    }
                }
                if (now >= nextOnline) {
                    if (!cloud.online()) {
                        post(FAILED, "Isı pompası buluta bağlı değil");
                        break;
                    }
                    nextOnline = now + 60_000;
                }
            }
        } catch (Cloud.CloudError e) {
            post(FAILED, e.getMessage());
            cloudActive = false;
            sleep(15_000);
        } catch (Exception e) {
            if (running) {
                post(FAILED, startedOnWifi ? "Isı pompasına ulaşılamadı" : "İnternete ulaşılamadı");
                cloudActive = false;
                sleep(5_000);
            }
        } finally {
            cloudActive = false;
            cloud.close();
        }
    }

    private boolean onWifi() {
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        if (cm == null) return true;
        Network n = cm.getActiveNetwork();
        NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
        return c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    private void deliverDps(JSONObject dps) {
        if (dps.length() > 0) main.post(() -> listener.onDps(dps));
    }

    private void deliver(String json) {
        try {
            JSONObject o = new JSONObject(json);
            JSONObject dps = o.optJSONObject("dps");
            if (dps == null) {
                JSONObject data = o.optJSONObject("data");
                if (data != null) dps = data.optJSONObject("dps");
            }
            if (dps == null || dps.length() == 0) return;
            JSONObject copy = new JSONObject();
            for (Iterator<String> it = dps.keys(); it.hasNext(); ) {
                String k = it.next();
                copy.put(k, dps.get(k));
            }
            main.post(() -> listener.onDps(copy));
        } catch (Exception ignored) {
        }
    }

    /** UDP 6667 yayınlarını en çok 8 sn dinleyip bu cihazın güncel IP'sini bulur. */
    private String discover() {
        WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wm == null ? null : wm.createMulticastLock("isipompasi");
        DatagramSocket ds = null;
        try {
            if (lock != null) lock.acquire();
            ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.setBroadcast(true);
            ds.bind(new InetSocketAddress(6667));
            ds.setSoTimeout(1000);
            byte[] buf = new byte[1024];
            long end = System.currentTimeMillis() + 8000;
            while (running && System.currentTimeMillis() < end) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    ds.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                String txt = Tuya.decodeBroadcast(p.getData(), p.getLength());
                if (txt == null) continue;
                JSONObject o = new JSONObject(txt);
                if (Ids.devId(app).equals(o.optString("gwId"))) return o.optString("ip", p.getAddress().getHostAddress());
            }
        } catch (Exception ignored) {
        } finally {
            if (ds != null) ds.close();
            if (lock != null && lock.isHeld()) lock.release();
        }
        return null;
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
