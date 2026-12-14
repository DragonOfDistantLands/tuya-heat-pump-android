package local.isipompasi;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Tuya ekranlarının (hesap, eşleme) ortak görünümü: ana ekranla aynı renkler, kartlar ve düğmeler. */
abstract class TuyaEkran extends Activity {
    static final int ACCENT = 0xFFF2622E;

    boolean night;
    int cBg, cCard, cText, cSub, cLine;
    LinearLayout root;
    TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        cBg = night ? 0xFF101113 : 0xFFF4F3F0;
        cCard = night ? 0xFF1C1D21 : 0xFFFFFFFF;
        cText = night ? 0xFFEDEDED : 0xFF1A1A1A;
        cSub = night ? 0xFF9A9CA3 : 0xFF6E6E6E;
        cLine = night ? 0xFF2A2C31 : 0xFFECEAE6;
        Window w = getWindow();
        w.setStatusBarColor(cBg);
        w.setNavigationBarColor(cBg);
        w.getDecorView().setSystemUiVisibility(night ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        sv.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(24));
        sv.addView(root);
        setContentView(sv);
    }

    /** Ekranı temizler ve "‹ Başlık" satırını koyar. */
    void header(String title) {
        root.removeAllViews();
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text(26, cText, false);
        back.setText("‹");
        back.setPadding(dp(4), 0, dp(14), dp(4));
        back.setOnClickListener(v -> finish());
        head.addView(back);
        TextView t = text(22, cText, true);
        t.setText(title);
        head.addView(t);
        root.addView(head);
    }

    void say(String s) { if (status != null) status.setText(s); }

    void fail(String what, String code, String msg) {
        runOnUiThread(() -> say(what + ": " + (msg != null ? msg : "") + (code != null ? " (" + code + ")" : "")));
    }

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    GradientDrawable shape(int fill, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    TextView para(LinearLayout parent, String s, boolean sub) {
        TextView t = text(sub ? 13 : 14, sub ? cSub : cText, false);
        t.setText(s);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(0, dp(8), 0, 0);
        parent.addView(t);
        return t;
    }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(shape(cCard, 22));
        c.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(c, lp);
        return c;
    }

    EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        // setSingleLine giriş türünü sıfırlayıp şifre gizlemeyi kaldırıyor: önce o, sonra giriş türü
        e.setSingleLine(true);
        e.setInputType(type);
        if ((type & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD)
            e.setTransformationMethod(PasswordTransformationMethod.getInstance());
        e.setTextSize(16);
        e.setTextColor(cText);
        e.setHintTextColor(cSub);
        GradientDrawable g = shape(0, 14);
        g.setStroke(dp(1), cLine);
        e.setBackground(g);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        e.setLayoutParams(lp);
        return e;
    }

    TextView button(String s, boolean primary) {
        TextView b = text(15, primary ? 0xFFFFFFFF : ACCENT, true);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        if (primary) {
            b.setBackground(shape(ACCENT, 22));
        } else {
            GradientDrawable g = shape(0, 22);
            g.setStroke(dp(1), (ACCENT & 0x00FFFFFF) | 0x66000000);
            b.setBackground(g);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }
}
