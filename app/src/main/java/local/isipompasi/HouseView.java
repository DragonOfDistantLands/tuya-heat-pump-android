package local.isipompasi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Ana sayfadaki hareketli ev çizimi: iki katlı villa (üstte 3 oda, altta salon + Amerikan mutfak),
 * sağda dış ünite. Su hattı pompadan çıkar, önce alt katın, sonra üst katın döşemesini dolaşıp döner.
 * Renk moda göre (ısıtma turuncu, soğutma mavi, otomatik yeşil, sıcak su mor, kapalı gri).
 * Fan pervanesi çalışırken döner, ünitenin yanından rüzgâr çizgileri akar.
 * Çizim 360 x 316 birimlik sanal bir alanda yapılır ve ekrana ölçeklenir.
 */
public class HouseView extends View {
    private static final float VW = 360, VH = 316, SHIFT_Y = -4;
    private static final int SEGMENTS = 70;
    private static final float DASH = 8, GAP = 8;

    // Yükseklikler (sanal birim)
    private static final float UP_T = 80, UP_B = 170;      // üst kat odaları
    private static final float SLAB_B = 184;               // üst kat döşeme bandı 170-184
    private static final float GR_B = 284;                 // alt kat odası 184-284
    private static final float GROUND = 300;               // alt kat döşeme bandı 284-300, zemin

    // Ev yatayda %8 geniş çizilir (x=14 sabit); dış ünite %80 boyutta, sağda.
    private static final float HOUSE_SX = 1.08f;
    private static final float UNIT_S = 0.80f, UNIT_X = 14 + (258 - 14) * HOUSE_SX; // ünitenin sol kenarı
    /** Ünite içindeki bir y değerinin ev (ölçeksiz dikey) koordinatındaki karşılığı. */
    private static float unitY(float y) { return GROUND - (GROUND - y) * UNIT_S; }

    // ---- durum ----
    private boolean on, running, defrost, pump;
    private int mode = 0xFFF2622E;
    private boolean coolMode;
    private float flow;
    private int fanRpm;

    // ---- tema ----
    private boolean night;
    private int cSub = 0xFF6E6E6E;

    // ---- animasyon ----
    private float fanAngle, flowOffset, windPhase, glowPhase;
    private long lastFrame;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pipe = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tmp = new Path();
    private final RectF r = new RectF();

    private final Path[] segPaths = new Path[SEGMENTS];
    private final float[] segStart = new float[SEGMENTS];

    public HouseView(Context c) {
        super(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        pipe.setStyle(Paint.Style.STROKE);
        pipe.setStrokeCap(Paint.Cap.ROUND);
        pipe.setStrokeJoin(Paint.Join.ROUND);
        buildPipe();
        setContentDescription("Ev ve ısı pompası çizimi");
    }

    /** Su hattı (gidiş yönünde): pompa → alt kat döşemesi → yükselme → üst kat döşemesi → dönüş → pompa. */
    private void buildPipe() {
        Path p = new Path();
        p.moveTo(258, unitY(286));
        p.lineTo(242, unitY(286));
        p.lineTo(242, 295);
        p.lineTo(24, 295);      // alt kat, 1. sıra (sola)
        p.lineTo(24, 289);
        p.lineTo(226, 289);     // alt kat, 2. sıra (sağa)
        p.lineTo(226, 180);     // üst kata yükselme (duvar içinde)
        p.lineTo(24, 180);      // üst kat, 1. sıra (sola)
        p.lineTo(24, 174);
        p.lineTo(232, 174);     // üst kat, 2. sıra (sağa)
        p.lineTo(232, unitY(262)); // dönüş hattı aşağı
        p.lineTo(258, unitY(262)); // pompaya dönüş
        PathMeasure pm = new PathMeasure(p, false);
        float len = pm.getLength();
        for (int i = 0; i < SEGMENTS; i++) {
            float a = len * i / SEGMENTS, b = len * (i + 1) / SEGMENTS + 0.6f;
            Path s = new Path();
            pm.getSegment(a, Math.min(b, len), s, true);
            segPaths[i] = s;
            segStart[i] = a;
        }
    }

    public void setPalette(boolean night, int text, int sub) {
        this.night = night;
        cSub = sub;
        invalidate();
    }

    public void setState(boolean on, int modeColor, boolean coolMode, boolean running, boolean defrost,
                         boolean pump, float flowM3h, int fanRpm) {
        if (!animating()) lastFrame = 0;
        this.on = on;
        this.mode = modeColor;
        this.coolMode = coolMode;
        this.running = running;
        this.defrost = defrost;
        this.pump = pump;
        this.flow = flowM3h;
        this.fanRpm = fanRpm;
        invalidate();
    }

    private boolean fanSpinning() { return on && !defrost && (fanRpm > 0 || running); }
    private boolean waterFlowing() { return on && (flow > 0.05f || pump); }
    private boolean animating() { return fanSpinning() || waterFlowing() || (on && running); }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        float d = getResources().getDisplayMetrics().density;
        int h = Math.round(Math.min(w * VH / VW, 400 * d));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onVisibilityChanged(View v, int visibility) {
        super.onVisibilityChanged(v, visibility);
        lastFrame = 0;
        if (visibility == VISIBLE) invalidate();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        lastFrame = 0;
        if (visibility == VISIBLE) invalidate();
    }

    // =====================================================================================

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        advance(dt);

        float s = Math.min(getWidth() / VW, getHeight() / VH);
        float ox = (getWidth() - VW * s) / 2, oy = (getHeight() - VH * s) / 2;

        drawSky(c);
        c.save();
        c.translate(ox, oy);
        c.scale(s, s);
        c.translate(0, SHIFT_Y);
        drawGround(c);
        c.save();
        c.translate(14, 0);
        c.scale(HOUSE_SX, 1);
        c.translate(-14, 0);
        drawHouse(c);
        drawPipe(c);
        drawUpstairs(c);
        drawLiving(c);
        drawKitchen(c);
        c.restore();
        c.save();
        c.translate(UNIT_X, GROUND);
        c.scale(UNIT_S, UNIT_S);
        c.translate(-258, -GROUND);
        drawUnit(c);
        drawWind(c);
        c.restore();
        c.restore();

        if (animating() && isShown()) postInvalidateDelayed(33); // ~30 kare/sn; görünmezken durur
    }

    private void advance(float dt) {
        if (fanSpinning()) {
            float degPerSec = fanRpm > 0 ? Math.min(760, 220 + fanRpm * 0.6f) : 420;
            fanAngle = (fanAngle + degPerSec * dt) % 360;
            windPhase = (windPhase + dt / 1.6f) % 1f;
        }
        if (waterFlowing()) {
            float speed = 18 + Math.min(3f, Math.max(flow, 0.4f)) * 26; // birim/sn
            flowOffset = (flowOffset + speed * dt) % (DASH + GAP);
        }
        glowPhase = (glowPhase + dt / 3.2f) % 1f;
    }

    // ---- renkler ----
    private static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24); }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }

    private int theme() { return on ? (defrost ? 0xFF5FB4E8 : mode) : 0xFF9A9A9A; }
    private int wallFill() { return night ? 0xFF25272C : 0xFFFBF9F6; }
    private int wallLine() { return night ? 0xFF4A4D55 : 0xFFD6D0C6; }
    private int roomFill() { return night ? 0xFF1E2024 : 0xFFF3EFE9; }
    private int ink() { return night ? 0xFFA3A6AE : 0xFF6F6A63; }
    private int wood() { return night ? 0xFF6A5442 : 0xFFD2B089; }
    private int woodDark() { return night ? 0xFF54412F : 0xFFB89670; }
    private int fabric() { return night ? 0xFF4B5A74 : 0xFF8FA6C8; }
    private int fabricDark() { return night ? 0xFF3C4960 : 0xFF7790B5; }
    private int counter() { return night ? 0xFF9A9DA4 : 0xFFE9E6E1; }
    private int steel() { return night ? 0xFF5E626A : 0xFFDDE0E5; }
    private int linen() { return night ? 0xFF3F4249 : 0xFFFFFFFF; }

    /** Dolgu + ince kontur ile dikdörtgen (köşe yarıçaplı). */
    private void box(Canvas c, float l, float t, float rr, float b, float rad, int col) {
        r.set(l, t, rr, b);
        fill.setColor(col);
        c.drawRoundRect(r, rad, rad, fill);
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.1f);
        c.drawRoundRect(r, rad, rad, stroke);
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2, float w) {
        stroke.setColor(ink());
        stroke.setStrokeWidth(w);
        c.drawLine(x1, y1, x2, y2, stroke);
    }

    // ---- gökyüzü ve zemin ----
    /**
     * Dış hava rengi: ünite çalışırken dışarısı içerinin tersi renkte gösterilir.
     * Isıtmada (ve sıcak suda) dış hava soğuktur → mavi; soğutmada dış hava sıcaktır → turuncu.
     * Kapalıyken gri, buz çözmede buz mavisi.
     */
    private int outside() {
        if (!on) return 0xFF9A9A9A;
        if (defrost) return 0xFF5FB4E8;
        return coolMode ? 0xFFF2A12E : 0xFF4A9FE0;
    }

    private void drawSky(Canvas c) {
        int col = outside();
        int top = alpha(col, night ? 0x3A : 0x2C);
        fill.setShader(new LinearGradient(0, 0, 0, getHeight(), top, alpha(col, 0x06), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, getWidth(), getHeight(), fill);
        fill.setShader(null);
    }

    private void drawGround(Canvas c) {
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(alpha(cSub, 0x70));
        c.drawLine(4, GROUND + 0.6f, 356, GROUND + 0.6f, stroke);
        stroke.setColor(alpha(cSub, 0x45));
        for (float x : new float[]{6, 268, 352}) {
            c.drawLine(x, GROUND, x - 1.5f, GROUND - 4, stroke);
            c.drawLine(x + 2, GROUND, x + 2.5f, GROUND - 4.5f, stroke);
            c.drawLine(x + 4, GROUND, x + 5.5f, GROUND - 3.5f, stroke);
        }
    }

    // ---- ev gövdesi ----
    private void drawHouse(Canvas c) {
        // baca
        fill.setColor(night ? 0xFF3A3D44 : 0xFF8A8F98);
        c.drawRect(184, 28, 198, 54, fill);
        fill.setColor(night ? 0xFF4A4D55 : 0xFF6E737C);
        c.drawRect(182, 25, 200, 29, fill);

        fill.setColor(wallFill());
        c.drawRect(14, 74, 236, GROUND, fill);

        float[][] rooms = {{20, UP_T, 86, UP_B}, {92, UP_T, 158, UP_B}, {164, UP_T, 230, UP_B}, {20, SLAB_B + 6, 230, GR_B}};
        float glow = 0.5f - 0.5f * (float) Math.cos(glowPhase * 2 * Math.PI);
        for (float[] rm : rooms) {
            fill.setColor(roomFill());
            c.drawRect(rm[0], rm[1], rm[2], rm[3], fill);
            if (waterFlowing() && !defrost) {
                // döşemeden yükselen ılık/serin hava: odanın alt kısmı moda göre renklenir, yavaşça nefes alır
                int a0 = Math.round((night ? 0x30 : 0x22) + glow * 0x18);
                fill.setShader(new LinearGradient(0, rm[3], 0, rm[1], alpha(mode, a0), alpha(mode, 0), Shader.TileMode.CLAMP));
                c.drawRect(rm[0], rm[1], rm[2], rm[3], fill);
                fill.setShader(null);
            }
        }

        // döşeme bantları (şap)
        fill.setColor(night ? 0xFF2E3036 : 0xFFE8E2D8);
        c.drawRect(14, UP_B, 236, SLAB_B, fill);
        c.drawRect(14, GR_B, 236, GROUND, fill);
        // parke çizgisi
        fill.setColor(alpha(wood(), 0x90));
        c.drawRect(20, UP_B - 1.6f, 230, UP_B, fill);
        c.drawRect(20, GR_B - 1.6f, 230, GR_B, fill);

        stroke.setColor(wallLine());
        stroke.setStrokeWidth(1.4f);
        c.drawRect(14, 74, 236, GROUND, stroke);
        c.drawLine(14, UP_B, 236, UP_B, stroke);
        c.drawLine(14, SLAB_B, 236, SLAB_B, stroke);
        c.drawLine(14, GR_B, 236, GR_B, stroke);
        fill.setColor(wallFill());
        c.drawRect(86, UP_T, 92, UP_B, fill);
        c.drawRect(158, UP_T, 164, UP_B, fill);
        for (float x : new float[]{86, 92, 158, 164}) c.drawLine(x, UP_T, x, UP_B, stroke);

        // pencereler
        window(c, 40, 96, 66, 126);
        window(c, 112, 96, 138, 126);
        window(c, 184, 96, 210, 126);
        window(c, 26, 200, 74, 238);

        // çatı
        tmp.reset();
        tmp.moveTo(4, 78);
        tmp.lineTo(125, 14);
        tmp.lineTo(246, 78);
        tmp.lineTo(238, 78);
        tmp.lineTo(125, 21);
        tmp.lineTo(12, 78);
        tmp.close();
        fill.setColor(night ? 0xFF3E4148 : 0xFF575C64);
        c.drawPath(tmp, fill);
        tmp.reset();
        tmp.moveTo(16, 74);
        tmp.lineTo(125, 22);
        tmp.lineTo(234, 74);
        tmp.close();
        fill.setColor(night ? 0xFF2B2D32 : 0xFFEDE8E0);
        c.drawPath(tmp, fill);
        c.save();
        c.scale(1 / HOUSE_SX, 1, 125, 52);
        fill.setColor(night ? 0xFF2E3A48 : 0xFFDCE8F3);
        c.drawCircle(125, 52, 8, fill);
        stroke.setColor(wallLine());
        stroke.setStrokeWidth(1.4f);
        c.drawCircle(125, 52, 8, stroke);
        c.drawLine(117, 52, 133, 52, stroke);
        c.drawLine(125, 44, 125, 60, stroke);
        c.restore();
    }

    private void window(Canvas c, float l, float t, float rr, float b) {
        fill.setColor(night ? 0xFF2E3A48 : 0xFFDCE8F3);
        c.drawRect(l, t, rr, b, fill);
        stroke.setColor(night ? 0x22FFFFFF : 0x88FFFFFF);
        stroke.setStrokeWidth(2.2f);
        c.drawLine(l + 4, b - 6, l + 11, t + 6, stroke);
        stroke.setColor(wallLine());
        stroke.setStrokeWidth(1.4f);
        c.drawRect(l, t, rr, b, stroke);
        c.drawLine((l + rr) / 2, t, (l + rr) / 2, b, stroke);
        stroke.setStrokeWidth(2f);
        c.drawLine(l - 2, b + 1.5f, rr + 2, b + 1.5f, stroke);
    }

    // ---- su hattı ----
    private void drawPipe(Canvas c) {
        int supply, ret;
        if (!on) { supply = 0xFF9A9A9A; ret = 0xFFB8B8B8; }
        else if (defrost) { supply = 0xFF4FA8E0; ret = 0xFF9AD3F5; }
        else { supply = mode; ret = mix(mode, coolMode ? 0xFFBFE3FF : 0xFFFFD27A, 0.55f); }

        pipe.setPathEffect(new CornerPathEffect(2.5f));
        pipe.setStrokeWidth(3.8f);
        for (int i = 0; i < SEGMENTS; i++) {
            pipe.setColor(alpha(mix(supply, ret, i / (float) (SEGMENTS - 1)), on ? 0x55 : 0x40));
            c.drawPath(segPaths[i], pipe);
        }
        if (!waterFlowing()) { pipe.setPathEffect(null); return; }
        float period = DASH + GAP;
        pipe.setStrokeWidth(2.3f);
        float[] iv = {DASH, GAP};
        for (int i = 0; i < SEGMENTS; i++) {
            float phase = ((segStart[i] - flowOffset) % period + period) % period;
            pipe.setPathEffect(new DashPathEffect(iv, phase));
            pipe.setColor(mix(supply, ret, i / (float) (SEGMENTS - 1)));
            c.drawPath(segPaths[i], pipe);
        }
        pipe.setPathEffect(null);
    }

    // ---- üst kat: 3 oda ----
    private void drawUpstairs(Canvas c) {
        bed(c, 24, 58, true);   // ebeveyn odası: çift kişilik yatak
        bed(c, 96, 44, false);  // çocuk odası: tek kişilik yatak
        // komodin + abajur
        box(c, 142, 154, 154, UP_B, 1.2f, wood());
        line(c, 142, 161, 154, 161, 0.9f);
        line(c, 148, 154, 148, 147, 1.1f);
        tmp.reset();
        tmp.moveTo(143, 147); tmp.lineTo(145, 139); tmp.lineTo(151, 139); tmp.lineTo(153, 147); tmp.close();
        fill.setColor(on ? mix(theme(), 0xFFFFE6B0, 0.5f) : counter());
        c.drawPath(tmp, fill);
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.1f);
        c.drawPath(tmp, stroke);

        // çalışma odası: masa, monitör, sandalye, raf
        box(c, 170, 148, 216, 152, 1, wood());
        line(c, 173, 152, 173, UP_B, 1.4f);
        line(c, 213, 152, 213, UP_B, 1.4f);
        box(c, 182, 133, 202, 145, 1.5f, night ? 0xFF15171B : 0xFF3A3F47);
        line(c, 192, 145, 192, 148, 1.4f);
        line(c, 187, 148, 197, 148, 1.4f);
        // sandalye (yandan)
        box(c, 200, 157, 210, 160, 1, fabric());
        line(c, 209, 160, 211, 144, 1.6f);
        line(c, 205, 160, 205, 168, 1.3f);
        line(c, 201, 169, 209, 169, 1.3f);
        // duvar rafı + kitaplar
        line(c, 168, 132, 180, 132, 1.3f);
        int[] books = {fabric(), wood(), fabricDark()};
        for (int i = 0; i < 3; i++) {
            fill.setColor(books[i]);
            c.drawRect(169.5f + i * 3.3f, 124 + (i == 1 ? 1.5f : 0), 172 + i * 3.3f, 132, fill);
        }
    }

    private void bed(Canvas c, float x, float w, boolean dbl) {
        box(c, x, 136, x + 5, UP_B, 1.5f, wood());                 // başlık
        box(c, x + 5, 152, x + w, 161, 2, linen());                // şilte
        fill.setColor(dbl ? fabric() : mix(fabric(), wood(), 0.5f));
        r.set(x + 18, 151, x + w + 1, 160);
        c.drawRoundRect(r, 2.5f, 2.5f, fill);                        // yorgan
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.1f);
        c.drawRoundRect(r, 2.5f, 2.5f, stroke);
        box(c, x + 7, 146, x + 17, 152, 2.5f, linen());              // yastık
        box(c, x + 3, 161, x + w + 1, 165, 1, woodDark());           // karyola
        line(c, x + 6, 165, x + 6, UP_B, 1.4f);
        line(c, x + w - 2, 165, x + w - 2, UP_B, 1.4f);
        line(c, x + w + 1, 158, x + w + 1, UP_B, 1.6f);              // ayak ucu
    }

    // ---- alt kat: salon ----
    private void drawLiving(Canvas c) {
        // halı
        fill.setColor(alpha(fabric(), night ? 0x55 : 0x45));
        r.set(22, GR_B - 3.2f, 128, GR_B + 0.4f);
        c.drawRoundRect(r, 1.6f, 1.6f, fill);

        // kanepe (yandan; TV'ye, yani sağa bakıyor)
        box(c, 24, 240, 34, 277, 4, fabricDark());          // sırtlık
        box(c, 30, 264, 70, 277, 3, fabricDark());          // gövde
        box(c, 33, 256, 64, 265, 3, fabric());              // oturma minderi
        box(c, 33, 244, 41, 258, 3, fabric());              // sırt minderi
        box(c, 62, 252, 71, 277, 3.5f, fabricDark());       // kolçak
        fill.setColor(mix(theme(), fabric(), 0.35f));
        r.set(36, 246, 44, 256);
        c.drawRoundRect(r, 3, 3, fill);                     // kırlent
        line(c, 31, 277, 31, GR_B - 3, 1.6f);
        line(c, 67, 277, 67, GR_B - 3, 1.6f);

        // sehpa + kupa
        box(c, 74, 268, 88, 271, 1, wood());
        line(c, 76, 271, 76, GR_B - 3, 1.3f);
        line(c, 86, 271, 86, GR_B - 3, 1.3f);
        fill.setColor(alpha(theme(), 0xC0));
        c.drawCircle(81, 265.6f, 2.3f, fill);

        // TV ünitesi: eğimli ayaklı sehpa, ekran kanepeye (sola) dönük
        tmp.reset();
        tmp.moveTo(94, 262); tmp.lineTo(124, 262); tmp.lineTo(122, 268); tmp.lineTo(96, 268); tmp.close();
        fill.setColor(wood());
        c.drawPath(tmp, fill);
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.1f);
        c.drawPath(tmp, stroke);
        box(c, 97, 268, 121, 276, 1, woodDark());           // çekmece
        line(c, 109, 268, 109, 276, 0.9f);
        line(c, 99, 276, 96, GR_B - 3, 1.6f);                // eğimli ayaklar
        line(c, 119, 276, 122, GR_B - 3, 1.6f);
        line(c, 110, 256, 110, 262, 2f);                     // ekran ayağı
        line(c, 105, 262, 115, 262, 2f);
        // ekran (perspektif: sağ kenar yakın/uzun, sol kenar uzak/kısa → kanepeye dönük)
        tmp.reset();
        tmp.moveTo(99, 233); tmp.lineTo(121, 227); tmp.lineTo(121, 257); tmp.lineTo(99, 253); tmp.close();
        fill.setColor(night ? 0xFF0F1115 : 0xFF2C3036);
        c.drawPath(tmp, fill);
        if (on) {
            fill.setShader(new LinearGradient(99, 233, 121, 257, alpha(theme(), 0x70), alpha(theme(), 0x10), Shader.TileMode.CLAMP));
            c.drawPath(tmp, fill);
            fill.setShader(null);
        }
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.6f);
        c.drawPath(tmp, stroke);
        stroke.setColor(0x44FFFFFF);
        stroke.setStrokeWidth(1.2f);
        c.drawLine(103, 249, 108, 234, stroke);

        // saksı bitkisi
        box(c, 126, 270, 133, GR_B - 3, 1, wood());
        stroke.setColor(0xFF4E9A63);
        stroke.setStrokeWidth(1.8f);
        c.drawLine(129.5f, 270, 129.5f, 258, stroke);
        c.drawLine(129.5f, 264, 124, 257, stroke);
        c.drawLine(129.5f, 262, 135, 255, stroke);
        c.drawLine(129.5f, 259, 127, 252, stroke);
    }

    // ---- alt kat: Amerikan mutfak ----
    private void drawKitchen(Canvas c) {
        // sarkıt lamba (adanın üstünde)
        line(c, 155, SLAB_B, 155, 228, 1.1f);
        if (on) {
            fill.setShader(new RadialGradient(155, 236, 22, alpha(0xFFFFE2A8, night ? 0x50 : 0x40), 0x00FFE2A8, Shader.TileMode.CLAMP));
            c.drawCircle(155, 236, 22, fill);
            fill.setShader(null);
        }
        tmp.reset();
        tmp.moveTo(148, 236); tmp.lineTo(151, 228); tmp.lineTo(159, 228); tmp.lineTo(162, 236); tmp.close();
        fill.setColor(night ? 0xFF2E3036 : 0xFF4A4E55);
        c.drawPath(tmp, fill);

        // ada: salona bakan tezgâh, önünde bar taburesi
        box(c, 143, 258, 167, GR_B - 0.5f, 1, wood());
        line(c, 155, 262, 155, GR_B - 4, 0.9f);
        box(c, 139, 254, 170, 258, 1, counter());
        box(c, 135, 262, 142, 265, 1.5f, fabricDark());     // tabure
        line(c, 138.5f, 265, 138.5f, GR_B - 2, 1.4f);
        line(c, 136, 276, 141, 276, 1.1f);
        line(c, 136, GR_B - 2, 141, GR_B - 2, 1.4f);
        fill.setColor(alpha(theme(), 0xD0));                // meyve kâsesi
        c.drawCircle(160, 252, 2.2f, fill);
        fill.setColor(0xFF6DB36F);
        c.drawCircle(163.5f, 252.5f, 1.8f, fill);

        // duvar tezgâhı: alt dolaplar, tezgâh, ocak, evye
        box(c, 175, 258, 206, GR_B - 0.5f, 1, wood());
        line(c, 185.3f, 258, 185.3f, GR_B - 0.5f, 0.9f);
        line(c, 195.6f, 258, 195.6f, GR_B - 0.5f, 0.9f);
        for (float x : new float[]{182.5f, 188, 198.5f}) line(c, x, 264, x, 270, 1.2f); // kulplar
        box(c, 173, 254, 208, 258, 1, counter());
        line(c, 191, 253.2f, 199, 253.2f, 1.6f);            // ocak
        stroke.setColor(ink());
        stroke.setStrokeWidth(1.3f);
        tmp.reset();                                         // musluk
        tmp.moveTo(179, 254); tmp.lineTo(179, 246); tmp.quadTo(179, 243.5f, 182, 243.5f); tmp.lineTo(183, 246);
        c.drawPath(tmp, stroke);
        tmp.reset();                                         // davlumbaz
        tmp.moveTo(187, 234); tmp.lineTo(191, 226); tmp.lineTo(199, 226); tmp.lineTo(203, 234); tmp.close();
        fill.setColor(steel());
        c.drawPath(tmp, fill);
        stroke.setStrokeWidth(1.1f);
        c.drawPath(tmp, stroke);
        box(c, 192.5f, SLAB_B, 197.5f, 226, 0.5f, steel());
        box(c, 173, 200, 186, 222, 1, wood());               // üst dolap
        line(c, 179.5f, 200, 179.5f, 222, 0.9f);
        box(c, 209, 206, 223, GR_B - 0.5f, 2, steel());      // buzdolabı
        line(c, 209, 232, 223, 232, 1.1f);
        line(c, 211.5f, 222, 211.5f, 229, 1.6f);
        line(c, 211.5f, 236, 211.5f, 246, 1.6f);
    }

    // ---- dış ünite ----
    private void drawUnit(Canvas c) {
        float l = 258, t = 240, rr = 336, b = 292;
        fill.setColor(night ? 0xFF4A4D55 : 0xFFB9B3AA);
        c.drawRect(264, b, 270, GROUND, fill);
        c.drawRect(324, b, 330, GROUND, fill);
        r.set(l, t, rr, b);
        fill.setColor(night ? 0xFF2F3137 : 0xFFFFFFFF);
        c.drawRoundRect(r, 5, 5, fill);
        stroke.setColor(on ? alpha(theme(), 0xD0) : wallLine());
        stroke.setStrokeWidth(1.6f);
        c.drawRoundRect(r, 5, 5, stroke);
        stroke.setStrokeWidth(1.1f);
        stroke.setColor(alpha(cSub, 0x90));
        for (float y = 250; y <= 284; y += 4) c.drawLine(312, y, 328, y, stroke);
        float cx = 284, cy = 266, rad = 20;
        fill.setColor(on ? alpha(theme(), night ? 0x40 : 0x26) : (night ? 0xFF26282D : 0xFFF2F0EC));
        c.drawCircle(cx, cy, rad, fill);
        stroke.setColor(alpha(cSub, 0xA0));
        stroke.setStrokeWidth(1.2f);
        c.drawCircle(cx, cy, rad, stroke);
        c.save();
        c.rotate(fanAngle, cx, cy);
        fill.setColor(on ? theme() : 0xFF9A9A9A);
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(i * 120, cx, cy);
            tmp.reset();
            tmp.moveTo(cx, cy);
            tmp.cubicTo(cx + 3.5f, cy - 7, cx + 13, cy - 16.5f, cx + 4.5f, cy - 18);
            tmp.cubicTo(cx - 3.5f, cy - 18.5f, cx - 6, cy - 9, cx, cy);
            tmp.close();
            c.drawPath(tmp, fill);
            c.restore();
        }
        c.restore();
        fill.setColor(night ? 0xFF2F3137 : 0xFFFFFFFF);
        c.drawCircle(cx, cy, 3, fill);
        c.drawCircle(cx, cy, 3, stroke);
        stroke.setColor(alpha(cSub, 0x45));
        c.drawCircle(cx, cy, rad - 6, stroke);
        c.drawLine(cx - rad, cy, cx + rad, cy, stroke);
        c.drawLine(cx, cy - rad, cx, cy + rad, stroke);

        fill.setColor(!on ? 0xFF9A9A9A : running ? 0xFF2EAD5B : 0xFFF2A12E);
        c.drawCircle(330, 245, 1.9f, fill);

        if (defrost) snowflake(c, 297, 226);
    }

    private void snowflake(Canvas c, float x, float y) {
        stroke.setColor(0xFF4FA8E0);
        stroke.setStrokeWidth(1.4f);
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(i * 60, x, y);
            c.drawLine(x, y - 7, x, y + 7, stroke);
            c.drawLine(x, y - 4.5f, x - 2, y - 6.5f, stroke);
            c.drawLine(x, y - 4.5f, x + 2, y - 6.5f, stroke);
            c.drawLine(x, y + 4.5f, x - 2, y + 6.5f, stroke);
            c.drawLine(x, y + 4.5f, x + 2, y + 6.5f, stroke);
            c.restore();
        }
    }

    /** Fan dönerken ünitenin yanından dalgalı hava akar: ısıtmada dışarı atılan hava soğuktur (mavi), soğutmada ılıktır (turuncu). */
    private void drawWind(Canvas c) {
        if (!fanSpinning()) return;
        int col = coolMode ? 0xFFF2A12E : 0xFF5FB4E8;
        float[] ys = {250, 260, 271, 282};
        float[] lag = {0f, 0.45f, 0.2f, 0.7f};
        stroke.setStrokeWidth(1.6f);
        for (int i = 0; i < ys.length; i++) {
            float p = (windPhase + lag[i]) % 1f;
            float x0 = 339 + p * 7;
            float len = 7 + 2.5f * (float) Math.sin(p * Math.PI);
            stroke.setColor(alpha(col, Math.round(255 * (float) Math.sin(p * Math.PI) * 0.85f)));
            tmp.reset();
            float y = ys[i];
            tmp.moveTo(x0, y);
            tmp.cubicTo(x0 + len * 0.33f, y - 2.4f, x0 + len * 0.66f, y + 2.4f, x0 + len, y);
            c.drawPath(tmp, stroke);
        }
    }
}
