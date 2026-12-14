package local.isipompasi;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Tuya OpenAPI istemcisi (ev dışındayken). Yalnızca bu cihazın gölge değerlerini okur ve
 * kullanıcının verdiği komutları iletir. Bloklayıcıdır: arka plan iş parçacığından çağrılır.
 */
final class Cloud implements Remote {
    /** Bulutun döndürdüğü hata; mesaj kullanıcıya gösterilecek Türkçe metindir. */
    static final class CloudError extends IOException {
        CloudError(String m) { super(m); }
    }

    private String token;
    private long tokenUntil;
    /** dp numarası → bulut kodu ("103" → "heat_temp_set"), ilk okumada dolar. */
    private final Map<String, String> codes = new HashMap<>();

    /** Cihazın tüm DP değerlerini yerel protokoldeki biçimde ({"1":true,"103":450,...}) döndürür. */
    public JSONObject readDps() throws IOException {
        JSONObject r = call("GET", "/v2.0/cloud/thing/" + Device.ID + "/shadow/properties", null);
        JSONObject dps = new JSONObject();
        try {
            JSONArray props = r.getJSONObject("result").getJSONArray("properties");
            for (int i = 0; i < props.length(); i++) {
                JSONObject p = props.getJSONObject(i);
                String id = String.valueOf(p.getInt("dp_id"));
                codes.put(id, p.getString("code"));
                Object v = p.opt("value");
                if (v != null && v != JSONObject.NULL) dps.put(id, v);
            }
        } catch (Exception e) {
            throw new IOException("bulut yanıtı okunamadı");
        }
        return dps;
    }

    /** Cihaz bulutla bağlı mı (evde internet/Wi-Fi kesikse false). */
    public boolean online() throws IOException {
        JSONObject r = call("GET", "/v2.0/cloud/thing/" + Device.ID, null);
        JSONObject res = r.optJSONObject("result");
        return res != null && res.optBoolean("is_online", false);
    }

    /** dpsJson örn. {"103":450} → bulut koduna çevrilip cihaza gönderilir. */
    public void send(String dpsJson) throws IOException {
        if (codes.isEmpty()) readDps();
        try {
            JSONObject in = new JSONObject(dpsJson);
            JSONObject props = new JSONObject();
            for (Iterator<String> it = in.keys(); it.hasNext(); ) {
                String k = it.next();
                String code = codes.get(k);
                if (code == null) throw new CloudError("Bilinmeyen ayar: " + k);
                props.put(code, in.get(k));
            }
            JSONObject body = new JSONObject();
            body.put("properties", props.toString()); // Tuya bunu metin olarak bekler
            call("POST", "/v2.0/cloud/thing/" + Device.ID + "/shadow/properties/issue", body.toString());
        } catch (org.json.JSONException e) {
            throw new IOException("komut hazırlanamadı");
        }
    }

    // ---------------------------------------------------------------------------------

    private JSONObject call(String method, String path, String body) throws IOException {
        if (token == null || System.currentTimeMillis() > tokenUntil) fetchToken();
        try {
            return request(method, path, body, token);
        } catch (CloudError e) {
            // token geçersiz olduysa bir kez yenile
            if (e.getMessage() != null && e.getMessage().startsWith("token")) {
                fetchToken();
                return request(method, path, body, token);
            }
            throw e;
        }
    }

    private void fetchToken() throws IOException {
        token = null;
        JSONObject r = request("GET", "/v1.0/token?grant_type=1", null, "");
        JSONObject res = r.optJSONObject("result");
        if (res == null) throw new IOException("bulut oturumu açılamadı");
        token = res.optString("access_token", null);
        long sec = res.optLong("expire_time", 3600);
        tokenUntil = System.currentTimeMillis() + Math.max(60, sec - 120) * 1000L;
    }

    private JSONObject request(String method, String path, String body, String tok) throws IOException {
        String t = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String b = body == null ? "" : body;
        String sts = method + "\n" + sha256(b) + "\n\n" + path;
        String sign = hmac(Device.CLOUD_SECRET, Device.CLOUD_CLIENT_ID + tok + t + nonce + sts);

        HttpURLConnection c = (HttpURLConnection) new URL(Device.CLOUD_ENDPOINT + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestMethod(method);
        c.setRequestProperty("client_id", Device.CLOUD_CLIENT_ID);
        c.setRequestProperty("sign", sign);
        c.setRequestProperty("t", t);
        c.setRequestProperty("nonce", nonce);
        c.setRequestProperty("sign_method", "HMAC-SHA256");
        if (!tok.isEmpty()) c.setRequestProperty("access_token", tok);
        try {
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(b.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            String txt = in == null ? "" : readAll(in);
            JSONObject r;
            try {
                r = new JSONObject(txt);
            } catch (Exception e) {
                throw new IOException("bulut yanıtı okunamadı (" + code + ")");
            }
            if (!r.optBoolean("success", false)) throw new CloudError(explain(r.optInt("code"), r.optString("msg")));
            return r;
        } finally {
            c.disconnect();
        }
    }

    /** Sık görülen Tuya hata kodlarını anlaşılır Türkçeye çevirir. */
    private static String explain(int code, String msg) {
        switch (code) {
            case 1010: case 1011: return "token geçersiz";
            case 28841002: case 28841101: case 1106:
                return "Tuya bulut deneme süresi doldu (IoT Core'u uzat)";
            case 2017: case 2009: return "Cihaz bulutta bulunamadı";
            default: return "Bulut hatası " + code + (msg == null || msg.isEmpty() ? "" : ": " + msg);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String sha256(String s) throws IOException {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    private static String hmac(String key, String msg) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(m.doFinal(msg.getBytes(StandardCharsets.UTF_8))).toUpperCase();
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
