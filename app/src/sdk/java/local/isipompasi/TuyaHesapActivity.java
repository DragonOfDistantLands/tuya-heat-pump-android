package local.isipompasi;

import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thingclips.smart.android.user.api.ILoginCallback;
import com.thingclips.smart.android.user.api.ILogoutCallback;
import com.thingclips.smart.android.user.api.IRegisterCallback;
import com.thingclips.smart.android.user.bean.User;
import com.thingclips.smart.home.sdk.ThingHomeSdk;
import com.thingclips.smart.home.sdk.bean.HomeBean;
import com.thingclips.smart.home.sdk.callback.IThingGetHomeListCallback;
import com.thingclips.smart.home.sdk.callback.IThingHomeResultCallback;
import com.thingclips.smart.sdk.api.IResultCallback;
import com.thingclips.smart.sdk.bean.DeviceBean;
import java.util.ArrayList;
import java.util.List;

/**
 * Tuya hesabı ekranı: e-posta ile giriş / kayıt, hesaptaki evler ve cihazlar.
 * Şifre ve doğrulama kodu yalnızca Tuya'ya gönderilir; uygulama hiçbirini saklamaz.
 */
public class TuyaHesapActivity extends TuyaEkran {
    private EditText email, pass, code;
    private LinearLayout codeBox;
    private TextView pairBtn;

    /** Eşleme ekranından dönünce cihaz listesi yenilensin. */
    @Override
    protected void onRestart() {
        super.onRestart();
        if (TuyaHesap.loggedIn()) show();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        show();
    }

    // =====================================================================================
    // Ekranlar

    private void show() {
        header("Tuya hesabı");

        if (TuyaHesap.loggedIn()) showAccount();
        else showLogin();
    }

    private void showLogin() {
        LinearLayout c = card();
        TextView intro = text(14, cSub, false);
        intro.setText("Bu uygulamanın kendi Tuya hesabı. Smart Life hesabından ayrıdır; aynı e-postayı "
                + "kullanabilirsin ama şifresi ve cihazları ayrı tutulur. Hesabın yoksa önce kayıt ol.");
        intro.setLineSpacing(0, 1.15f);
        c.addView(intro);

        email = field("E-posta", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        c.addView(email);
        pass = field("Şifre", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c.addView(pass);

        TextView login = button("Giriş yap", true);
        login.setOnClickListener(v -> login());
        c.addView(login);

        TextView reg = button("Kayıt için doğrulama kodu gönder", false);
        reg.setOnClickListener(v -> sendCode());
        c.addView(reg);

        codeBox = new LinearLayout(this);
        codeBox.setOrientation(LinearLayout.VERTICAL);
        codeBox.setVisibility(View.GONE);
        code = field("E-postana gelen kod", InputType.TYPE_CLASS_NUMBER);
        codeBox.addView(code);
        TextView doReg = button("Kayıt ol", true);
        doReg.setOnClickListener(v -> register());
        codeBox.addView(doReg);
        c.addView(codeBox);

        status = text(13, cSub, false);
        status.setPadding(0, dp(12), 0, 0);
        c.addView(status);
    }

    private void showAccount() {
        LinearLayout c = card();
        TextView who = text(16, cText, false);
        who.setText("Giriş yapıldı");
        c.addView(who);
        TextView mail = text(13, cSub, false);
        mail.setText(TuyaHesap.who());
        mail.setPadding(0, dp(4), 0, 0);
        c.addView(mail);

        LinearLayout dc = card();
        TextView dt = text(13, cSub, true);
        dt.setText("Cihazlar");
        dc.addView(dt);
        status = text(14, cText, false);
        status.setPadding(0, dp(10), 0, 0);
        status.setText("Yükleniyor…");
        status.setLineSpacing(0, 1.15f);
        dc.addView(status);
        pairBtn = button("Isı pompasını eşle", true);
        pairBtn.setVisibility(View.GONE);
        pairBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, TuyaEslemeActivity.class)));
        dc.addView(pairBtn);

        TextView out = button("Çıkış yap", false);
        out.setOnClickListener(v -> logout());
        LinearLayout oc = card();
        oc.addView(out);

        loadDevices();
    }

    // =====================================================================================
    // Hesap işlemleri

    private String mailText() { return email.getText().toString().trim(); }

    private void login() {
        String m = mailText(), p = pass.getText().toString();
        if (m.isEmpty() || p.isEmpty()) { say("E-posta ve şifreyi gir."); return; }
        say("Giriş yapılıyor…");
        ThingHomeSdk.getUserInstance().loginWithEmail(TuyaHesap.COUNTRY, m, p, new ILoginCallback() {
            @Override public void onSuccess(User user) { runOnUiThread(() -> show()); }
            @Override public void onError(String c, String e) { fail("Giriş olmadı", c, e); }
        });
    }

    private void sendCode() {
        String m = mailText();
        if (m.isEmpty()) { say("Önce e-posta adresini yaz."); return; }
        say("Kod gönderiliyor…");
        ThingHomeSdk.getUserInstance().sendVerifyCodeWithUserName(m, "", TuyaHesap.COUNTRY, 1,
                new IResultCallback() {
                    @Override public void onSuccess() {
                        runOnUiThread(() -> {
                            codeBox.setVisibility(View.VISIBLE);
                            say("Kod e-postana gönderildi. Kodu ve yeni hesabın şifresini girip \"Kayıt ol\"a bas.");
                        });
                    }
                    @Override public void onError(String c, String e) { fail("Kod gönderilemedi", c, e); }
                });
    }

    private void register() {
        String m = mailText(), p = pass.getText().toString(), k = code.getText().toString().trim();
        if (m.isEmpty() || p.isEmpty() || k.isEmpty()) { say("E-posta, şifre ve kodu gir."); return; }
        say("Kayıt yapılıyor…");
        ThingHomeSdk.getUserInstance().registerAccountWithEmail(TuyaHesap.COUNTRY, m, p, k,
                new IRegisterCallback() {
                    @Override public void onSuccess(User user) { runOnUiThread(() -> show()); }
                    @Override public void onError(String c, String e) { fail("Kayıt olmadı", c, e); }
                });
    }

    private void logout() {
        ThingHomeSdk.getUserInstance().logout(new ILogoutCallback() {
            @Override public void onSuccess() {
                TuyaHesap.forget(TuyaHesapActivity.this);
                runOnUiThread(() -> show());
            }
            @Override public void onError(String c, String e) { fail("Çıkış olmadı", c, e); }
        });
    }

    // =====================================================================================
    // Evler ve cihazlar

    private void loadDevices() {
        ThingHomeSdk.getHomeManagerInstance().queryHomeList(new IThingGetHomeListCallback() {
            @Override public void onSuccess(List<HomeBean> homes) {
                if (homes == null || homes.isEmpty()) createHome();
                else loadHome(homes.get(0).getHomeId());
            }
            @Override public void onError(String c, String e) { fail("Evler alınamadı", c, e); }
        });
    }

    /** Yeni hesapta ev yoktur; cihaz eşlemek için bir ev gerekir. */
    private void createHome() {
        ThingHomeSdk.getHomeManagerInstance().createHome("Evim", 0, 0, "", new ArrayList<>(),
                new IThingHomeResultCallback() {
                    @Override public void onSuccess(HomeBean home) { loadHome(home.getHomeId()); }
                    @Override public void onError(String c, String e) { fail("Ev oluşturulamadı", c, e); }
                });
    }

    private void loadHome(long homeId) {
        TuyaHesap.setHome(this, homeId);
        ThingHomeSdk.newHomeInstance(homeId).getHomeDetail(new IThingHomeResultCallback() {
            @Override public void onSuccess(HomeBean home) {
                List<DeviceBean> list = home.getDeviceList();
                StringBuilder sb = new StringBuilder();
                DeviceBean pump = null;
                if (list != null) {
                    for (DeviceBean d : list) {
                        boolean ours = TuyaHesap.PRODUCT_ID.equals(d.getProductId());
                        if (ours && pump == null) pump = d;
                        sb.append(ours ? "✓ " : "• ").append(d.getName())
                                .append(Boolean.TRUE.equals(d.getIsOnline()) ? " · çevrimiçi" : " · çevrimdışı")
                                .append('\n');
                    }
                }
                if (pump != null) {
                    TuyaHesap.remember(TuyaHesapActivity.this, homeId, pump);
                    sb.append("\nIsı pompası bu hesapta. Uygulama ona Tuya üzerinden bağlanıyor "
                            + "(evde yerel ağdan, dışarıda buluttan).");
                } else {
                    TuyaHesap.forgetDevice(TuyaHesapActivity.this);
                    sb.append(sb.length() == 0 ? "Bu hesapta henüz cihaz yok.\n\n" : "\n")
                            .append("Isı pompası eşlenene kadar uygulama eskisi gibi (bulut projesi ve yerel "
                                    + "bağlantıyla) çalışır.");
                }
                String s = sb.toString().trim();
                boolean showPair = pump == null;
                runOnUiThread(() -> {
                    status.setText(s);
                    if (showPair && pairBtn != null) pairBtn.setVisibility(View.VISIBLE);
                });
            }
            @Override public void onError(String c, String e) { fail("Ev bilgisi alınamadı", c, e); }
        });
    }
}
