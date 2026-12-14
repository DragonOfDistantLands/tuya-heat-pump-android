package local.isipompasi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.Locale;

/**
 * Hava kompanzasyonu eğrisi: yatayda dış sıcaklık, dikeyde su hedefi. İki nokta arasında düz çizgi,
 * dışında yatay devam eder. Turuncu nokta şu anki dış sıcaklık ve uygulanan (ya da uygulanacak) hedef;
 * oda düzeltmesi varsa eğriden o noktaya kesikli çizgi iner/çıkar.
 */
final class CurveView extends View {
    private static final int X_MIN = -15, X_MAX = 20, Y_MIN = 20, Y_MAX = 60; // °C
    private static final Locale TR = new Locale("tr", "TR");

    private int t1 = -50, s1 = 500, t2 = 150, s2 = 380;          // onda bir °C
    private int air = Integer.MIN_VALUE, base, target;             // onda bir °C; 0 = yok
    private int lineColor, dotColor, textColor, subColor, gridColor, cardColor;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG),
            label = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    CurveView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.6f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        grid.setStrokeWidth(1f * d);
        label.setTextSize(11.5f * d);
        setContentDescription("Hava kompanzasyonu eğrisi");
    }

    void setColors(int lineC, int dot, int text, int sub, int gridC, int card) {
        lineColor = lineC; dotColor = dot; textColor = text; subColor = sub; gridColor = gridC; cardColor = card;
        invalidate();
    }

    void setCurve(int t1, int s1, int t2, int s2, int air, int base, int target) {
        this.t1 = t1; this.s1 = s1; this.t2 = t2; this.s2 = s2;
        this.air = air; this.base = base; this.target = target;
        setContentDescription(String.format(TR, "Hava kompanzasyonu eğrisi: dış %d °C'de su %d °C, dış %d °C'de su %d °C",
                t1 / 10, s1 / 10, t2 / 10, s2 / 10));
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(196 * d));
    }

    private float left, top, right, bottom;

    private float x(float tenths) {
        float c = Math.max(X_MIN, Math.min(X_MAX, tenths / 10f));
        return left + (c - X_MIN) / (X_MAX - X_MIN) * (right - left);
    }

    private float y(float tenths) {
        float c = Math.max(Y_MIN, Math.min(Y_MAX, tenths / 10f));
        return bottom - (c - Y_MIN) / (Y_MAX - Y_MIN) * (bottom - top);
    }

    @Override
    protected void onDraw(Canvas cv) {
        left = 34 * d; right = getWidth() - 10 * d; top = 20 * d; bottom = getHeight() - 26 * d;

        // ızgara ve eksen yazıları
        grid.setColor(gridColor);
        label.setColor(subColor);
        label.setTextAlign(Paint.Align.RIGHT);
        for (int w = Y_MIN; w <= Y_MAX; w += 10) {
            float yy = y(w * 10);
            cv.drawLine(left, yy, right, yy, grid);
            cv.drawText(w + "°", left - 6 * d, yy + 4 * d, label);
        }
        label.setTextAlign(Paint.Align.CENTER);
        for (int t = -10; t <= X_MAX; t += 10) {
            float xx = x(t * 10);
            cv.drawLine(xx, bottom, xx, bottom + 4 * d, grid);
            cv.drawText(t + "°", xx, bottom + 17 * d, label);
        }
        label.setTextAlign(Paint.Align.LEFT);
        cv.drawText("su", 4 * d, top - 8 * d, label);
        label.setTextAlign(Paint.Align.RIGHT);
        cv.drawText("dış", right, top - 8 * d, label);

        // eğri
        Path p = new Path();
        p.moveTo(left, y(s1));
        p.lineTo(x(t1), y(s1));
        p.lineTo(x(t2), y(s2));
        p.lineTo(right, y(s2));
        line.setColor(lineColor);
        line.setPathEffect(null);
        cv.drawPath(p, line);
        for (int i = 0; i < 2; i++) {
            float px = x(i == 0 ? t1 : t2), py = y(i == 0 ? s1 : s2);
            fill.setColor(cardColor);
            cv.drawCircle(px, py, 5 * d, fill);
            cv.drawCircle(px, py, 5 * d, line);
        }

        // şu an
        if (air == Integer.MIN_VALUE || target == 0) return;
        float cx = x(air), cy = y(target);
        if (base != 0 && Math.abs(base - target) >= 5) {
            Paint dash = new Paint(line);
            dash.setColor(dotColor);
            dash.setStrokeWidth(1.6f * d);
            dash.setPathEffect(new DashPathEffect(new float[]{4 * d, 4 * d}, 0));
            cv.drawLine(cx, y(base), cx, cy, dash);
        }
        fill.setColor(cardColor);
        cv.drawCircle(cx, cy, 8 * d, fill);
        fill.setColor(dotColor);
        cv.drawCircle(cx, cy, 6 * d, fill);
        String s = String.format(TR, "şimdi %d°", Math.round(target / 10f));
        label.setColor(textColor);
        float tw = label.measureText(s);
        boolean toLeft = cx + 10 * d + tw > right;
        label.setTextAlign(toLeft ? Paint.Align.RIGHT : Paint.Align.LEFT);
        float ty = cy - 10 * d < top ? cy + 18 * d : cy - 10 * d;
        cv.drawText(s, toLeft ? cx - 10 * d : cx + 10 * d, ty, label);
    }
}
