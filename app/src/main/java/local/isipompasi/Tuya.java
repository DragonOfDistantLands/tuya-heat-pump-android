package local.isipompasi;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Tuya yerel protokolü, sürüm 3.4: oturum anahtarı pazarlığı, çerçeveleme (HMAC-SHA256),
 * AES-ECB şifreleme. Yalnızca bu uygulamanın kullandığı komutlar var.
 */
final class Tuya {
    static final int CMD_SESS_START = 3;
    static final int CMD_SESS_RESP = 4;
    static final int CMD_SESS_FINISH = 5;
    static final int CMD_STATUS = 8;
    static final int CMD_CONTROL_NEW = 0x0d;
    static final int CMD_DP_QUERY_NEW = 0x10;

    private static final int PREFIX = 0x000055AA;
    private static final int SUFFIX = 0x0000AA55;
    private static final byte[] VERSION_HEADER = new byte[15];
    static {
        VERSION_HEADER[0] = '3'; VERSION_HEADER[1] = '.'; VERSION_HEADER[2] = '4';
    }

    static final class Frame {
        final int cmd;
        final byte[] payload; // şifreli yük (dönüş kodu ayıklanmış)
        Frame(int cmd, byte[] payload) { this.cmd = cmd; this.payload = payload; }
    }

    private final byte[] localKey;
    private byte[] key;       // önce localKey, pazarlıktan sonra oturum anahtarı
    private int seq = 1;

    Tuya(String localKey) {
        this.localKey = localKey.getBytes(StandardCharsets.US_ASCII);
        this.key = this.localKey;
    }

    // ---------- oturum ----------

    /** Oturum anahtarını kurar. Yanlış anahtarda IOException("anahtar") atar. */
    void negotiate(DataInputStream in, OutputStream out) throws IOException {
        key = localKey;
        byte[] localNonce = new byte[16];
        SecureRandom r = new SecureRandom();
        for (int i = 0; i < 16; i++) localNonce[i] = (byte) "0123456789abcdef".charAt(r.nextInt(16));

        out.write(frame(CMD_SESS_START, aes(localKey, localNonce, true)));
        out.flush();
        Frame f = read(in);
        if (f.cmd != CMD_SESS_RESP) throw new IOException("beklenmeyen yanit " + f.cmd);
        byte[] plain = unaes(localKey, f.payload);
        if (plain.length < 48) throw new IOException("kisa yanit");
        byte[] remoteNonce = Arrays.copyOfRange(plain, 0, 16);
        byte[] check = Arrays.copyOfRange(plain, 16, 48);
        if (!MessageDigest.isEqual(check, hmac(localKey, localNonce))) throw new IOException("anahtar");

        out.write(frame(CMD_SESS_FINISH, aes(localKey, hmac(localKey, remoteNonce), true)));
        out.flush();
        byte[] x = new byte[16];
        for (int i = 0; i < 16; i++) x[i] = (byte) (localNonce[i] ^ remoteNonce[i]);
        key = aes(localKey, x, false);
    }

    byte[] queryFrame() {
        return frame(CMD_DP_QUERY_NEW, aes(key, "{}".getBytes(StandardCharsets.UTF_8), true));
    }

    /** dpsJson örn. {"103":410} */
    byte[] controlFrame(String dpsJson) {
        String body = "{\"protocol\":5,\"t\":" + (System.currentTimeMillis() / 1000)
                + ",\"data\":{\"dps\":" + dpsJson + "}}";
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        byte[] p = new byte[VERSION_HEADER.length + b.length];
        System.arraycopy(VERSION_HEADER, 0, p, 0, VERSION_HEADER.length);
        System.arraycopy(b, 0, p, VERSION_HEADER.length, b.length);
        return frame(CMD_CONTROL_NEW, aes(key, p, true));
    }

    /** Çerçevenin yükünü çözer; "3.4" sürüm başlığını atar. Boş yükte "" döner. */
    String decrypt(Frame f) throws IOException {
        if (f.payload.length == 0) return "";
        byte[] p = unaes(key, f.payload);
        int off = (p.length >= 15 && p[0] == '3' && p[1] == '.' && p[2] == '4') ? 15 : 0;
        return new String(p, off, p.length - off, StandardCharsets.UTF_8);
    }

    // ---------- çerçeve ----------

    private byte[] frame(int cmd, byte[] payload) {
        ByteBuffer bb = ByteBuffer.allocate(16 + payload.length + 36);
        bb.putInt(PREFIX).putInt(seq++).putInt(cmd).putInt(payload.length + 36).put(payload);
        byte[] head = Arrays.copyOf(bb.array(), 16 + payload.length);
        bb.put(hmac(key, head)).putInt(SUFFIX);
        return bb.array();
    }

    Frame read(DataInputStream in) throws IOException {
        int b0 = in.read();
        if (b0 < 0) throw new IOException("baglanti kapandi");
        return read(in, b0);
    }

    /** İlk baytı zaten okunmuş bir çerçeveyi okur (zaman aşımının çerçeve ortasına düşmemesi için). */
    Frame read(DataInputStream in, int firstByte) throws IOException {
        byte[] head = new byte[16];
        head[0] = (byte) firstByte;
        in.readFully(head, 1, 15);
        ByteBuffer h = ByteBuffer.wrap(head);
        if (h.getInt() != PREFIX) throw new IOException("bozuk cerceve");
        h.getInt(); // seq
        int cmd = h.getInt();
        int len = h.getInt();
        if (len < 36 || len > 64 * 1024) throw new IOException("bozuk uzunluk " + len);
        byte[] rest = new byte[len];
        in.readFully(rest);
        byte[] payload = Arrays.copyOfRange(rest, 0, len - 36);
        byte[] mac = Arrays.copyOfRange(rest, len - 36, len - 4);
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        signed.write(head, 0, 16);
        signed.write(payload, 0, payload.length);
        if (!MessageDigest.isEqual(mac, hmac(key, signed.toByteArray()))) throw new IOException("imza tutmadi");
        if (payload.length % 16 == 4) payload = Arrays.copyOfRange(payload, 4, payload.length); // dönüş kodu
        return new Frame(cmd, payload);
    }

    // ---------- kripto ----------

    static byte[] aes(byte[] k, byte[] data, boolean pad) {
        try {
            Cipher c = Cipher.getInstance(pad ? "AES/ECB/PKCS5Padding" : "AES/ECB/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, "AES"));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] unaes(byte[] k, byte[] data) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IOException("cozulemedi", e);
        }
    }

    static byte[] hmac(byte[] k, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(k, "HmacSHA256"));
            return m.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Cihazların UDP 6667 yayınını çözer (sabit, herkesçe bilinen anahtar). */
    static String decodeBroadcast(byte[] b, int n) {
        try {
            if (n < 28) return null;
            ByteBuffer h = ByteBuffer.wrap(b, 0, n);
            if (h.getInt() != PREFIX) return null;
            h.getInt();
            h.getInt();
            int len = h.getInt();
            if (16 + len > n) return null;
            int start = 20, end = 16 + len - 8;
            if ((end - start) % 16 != 0) return null;
            byte[] k = MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".getBytes(StandardCharsets.US_ASCII));
            return new String(unaes(k, Arrays.copyOfRange(b, start, end)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
