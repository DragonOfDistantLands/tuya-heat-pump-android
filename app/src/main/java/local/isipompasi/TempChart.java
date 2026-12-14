package local.isipompasi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Son 24 saatin iç ve dış sıcaklık çizgileri. Parmakla basılı tutup kaydırınca o anın
 * saatini ve iki değeri gösterir. Kayıt arası 40 dakikayı aşan yerlerde çizgi kesilir.
 */
final class TempChart extends View {
    static final long SPAN_SEC = 24 * 3600;
    private static final long GAP_SEC = 40 * 60;
    private static final Locale TR = new Locale("tr", "TR");

    private EnergyLog.Temps data;
    private long end;
    private int roomColor, ambColor, textColor, subColor, lineColor, cardColor;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG),
            label = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private float touchX = -1;
    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", TR);

    TempChart(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.4f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        grid.setStrokeWidth(1f * d);
        label.setTextSize(11.5f * d);
        setContentDescription("24 saatlik iç ve dış sıcaklık grafiği");
    }

    void setColors(int room, int amb, int text, int sub, int lineC, int card) {
        roomColor = room; ambColor = amb; textColor = text; subColor = sub; lineColor = lineC; cardColor = card;
        invalidate();
    }

    void setData(EnergyLog.Temps t) {
        data = t;
        end = System.currentTimeMillis() / 1000;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        // −10…45 °C sabit ölçek: çizgiler düz görünmesin diye uzun (kullanıcı isteği, 13 Ara)
        setMeasuredDimension(width, (int) Math.min(width * 1.3f, 540 * d));
    }

    // grafik alanı
    private float left, right, top, bottom;
    private int lo, hi; // tam °C

    private float xOf(long ts) { return left + (right - left) * (ts - (end - SPAN_SEC)) / (float) SPAN_SEC; }
    private float yOf(int tenths) { return bottom - (bottom - top) * (tenths / 10f - lo) / (hi - lo); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        label.setTypeface(Typeface.DEFAULT);
        label.setTextSize(11.5f * d);
        top = 26 * d; bottom = h - 26 * d;
        right = w - 6 * d;

        // ölçek sabit: −10 … 45 °C (kullanıcı isteği, 13 Ara); ızgara 5 °C'de bir, etiket 10 °C'de bir
        int n = data == null ? 0 : data.ts.length;
        int step = 5;
        lo = -10;
        hi = 45;

        // sol etiket genişliği
        float lw = 0;
        for (int v = lo; v <= hi; v += step) lw = Math.max(lw, label.measureText(v + "°"));
        left = lw + 10 * d;

        // yatay ızgara + derece etiketleri
        label.setColor(subColor);
        label.setTextAlign(Paint.Align.RIGHT);
        grid.setColor(lineColor);
        for (int v = lo; v <= hi; v += step) {
            float y = yOf(v * 10);
            c.drawLine(left, y, right, y, grid);
            if (v % 10 == 0 || v == hi) c.drawText(v + "°", left - 6 * d, y + 4 * d, label);
        }
        // dikey: her 6 saatte bir saat etiketi
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis((end - SPAN_SEC) * 1000);
        cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.HOUR_OF_DAY, 1);
        while (cal.get(Calendar.HOUR_OF_DAY) % 6 != 0) cal.add(Calendar.HOUR_OF_DAY, 1);
        label.setTextAlign(Paint.Align.CENTER);
        grid.setPathEffect(new DashPathEffect(new float[]{3 * d, 4 * d}, 0));
        for (long t = cal.getTimeInMillis() / 1000; t < end; t += 6 * 3600) {
            float x = xOf(t);
            c.drawLine(x, top, x, bottom, grid);
            c.drawText(hm.format(new Date(t * 1000)), x, bottom + 17 * d, label);
        }
        grid.setPathEffect(null);

        if (n == 0) {
            label.setColor(subColor);
            label.setTextSize(13 * d);
            c.drawText("Henüz kayıt yok — veriler birikiyor", (left + right) / 2, (top + bottom) / 2, label);
            return;
        }
        drawSeries(c, data.room, roomColor);
        drawSeries(c, data.amb, ambColor);

        // dokunulan an
        if (touchX >= 0) {
            int best = -1; float bd = Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                float dx = Math.abs(xOf(data.ts[i]) - touchX);
                if (dx < bd) { bd = dx; best = i; }
            }
            if (best >= 0 && bd < 30 * d) drawMarker(c, best);
        }
    }

    private void drawSeries(Canvas c, int[] v, int color) {
        Path p = new Path();
        boolean open = false;
        long prev = 0;
        float lastX = 0, lastY = 0;
        int count = 0;
        for (int i = 0; i < v.length; i++) {
            long ts = data.ts[i];
            if (ts < end - SPAN_SEC || v[i] == Integer.MIN_VALUE) { open = false; continue; }
            float x = xOf(ts), y = yOf(v[i]);
            if (!open || ts - prev > GAP_SEC) { p.moveTo(x, y); count++; } else p.lineTo(x, y);
            open = true; prev = ts; lastX = x; lastY = y;
        }
        line.setColor(color);
        c.save();
        c.clipRect(left, top - 4 * d, right, bottom + 4 * d); // sabit ölçeğin dışına taşmasın
        c.drawPath(p, line);
        c.restore();
        if (count > 0) { // son değerin noktası
            fill.setColor(color);
            c.drawCircle(lastX, lastY, 3.6f * d, fill);
        }
    }

    private void drawMarker(Canvas c, int i) {
        float x = xOf(data.ts[i]);
        grid.setColor(subColor);
        c.drawLine(x, top, x, bottom, grid);
        String time = hm.format(new Date(data.ts[i] * 1000));
        String r = data.room[i] == Integer.MIN_VALUE ? "—" : String.format(TR, "%.1f °C", data.room[i] / 10f);
        String a = data.amb[i] == Integer.MIN_VALUE ? "—" : String.format(TR, "%.1f °C", data.amb[i] / 10f);
        for (int k = 0; k < 2; k++) {
            int v = k == 0 ? data.room[i] : data.amb[i];
            if (v == Integer.MIN_VALUE) continue;
            fill.setColor(cardColor);
            c.drawCircle(x, yOf(v), 6 * d, fill);
            fill.setColor(k == 0 ? roomColor : ambColor);
            c.drawCircle(x, yOf(v), 4.2f * d, fill);
        }
        // bilgi kutusu: saat · iç · dış
        label.setTextSize(12.5f * d);
        label.setTextAlign(Paint.Align.LEFT);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        float gap = 10 * d, sw = 8 * d;
        float tw = label.measureText(time) + gap + sw + 5 * d + label.measureText(r) + gap + sw + 5 * d + label.measureText(a);
        float bw = tw + 20 * d, bh = 24 * d;
        float bx = Math.max(left, Math.min(x - bw / 2, right - bw)), by = 0;
        fill.setColor(textColor);
        c.drawRoundRect(new RectF(bx, by, bx + bw, by + bh), 12 * d, 12 * d, fill);
        float tx = bx + 10 * d, ty = by + bh / 2 + 4.5f * d;
        label.setColor(cardColor);
        c.drawText(time, tx, ty, label);
        tx += label.measureText(time) + gap;
        for (int k = 0; k < 2; k++) {
            fill.setColor(k == 0 ? roomColor : ambColor);
            c.drawCircle(tx + sw / 2, by + bh / 2, sw / 2, fill);
            tx += sw + 5 * d;
            String s = k == 0 ? r : a;
            c.drawText(s, tx, ty, label);
            tx += label.measureText(s) + gap;
        }
        label.setTypeface(Typeface.DEFAULT);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                getParent().requestDisallowInterceptTouchEvent(true); // kaydırırken sayfa kaymasın
                touchX = e.getX();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchX = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
