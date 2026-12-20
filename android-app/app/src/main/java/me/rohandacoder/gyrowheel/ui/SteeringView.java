package me.rohandacoder.gyrowheel.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;

import java.util.Collections;

/** Steering wheel viz: rotating rim/spokes, fixed ticks + labels, glowing deflection arc. Zero-alloc onDraw. */
public class SteeringView extends View {
    float angle;
    public boolean active;
    public float centerYFrac = 1.02f, sizeFrac = 0.55f;
    final RectF rect = new RectF();
    final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG), inner = new Paint(Paint.ANTI_ALIAS_FLAG),
            spoke = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG),
            arc = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
            hub = new Paint(Paint.ANTI_ALIAS_FLAG), hubRing = new Paint(Paint.ANTI_ALIAS_FLAG),
            marker = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    static final int[] LBL_DEG = {-50, 0, 50};
    static final String[] LBL_TXT = {"−50", "0", "+50"};

    public SteeringView(Context c) { super(c); init(); }
    public SteeringView(Context c, AttributeSet a) { super(c, a); init(); }

    void init() {
        setLayerType(LAYER_TYPE_HARDWARE, null);
        rim.setStyle(Paint.Style.STROKE); rim.setStrokeWidth(14); rim.setStrokeCap(Paint.Cap.ROUND);
        inner.setStyle(Paint.Style.STROKE); inner.setStrokeWidth(2); inner.setColor(0xFF2A3442);
        spoke.setStyle(Paint.Style.STROKE); spoke.setStrokeWidth(10); spoke.setColor(0xFF8B98A8); spoke.setStrokeCap(Paint.Cap.ROUND);
        tick.setStyle(Paint.Style.STROKE); tick.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE); glow.setStrokeCap(Paint.Cap.ROUND);
        hub.setStyle(Paint.Style.FILL); hub.setColor(0xFF1B222C);
        hubRing.setStyle(Paint.Style.STROKE); hubRing.setStrokeWidth(3);
        marker.setStyle(Paint.Style.STROKE); marker.setStrokeWidth(6); marker.setColor(0xFFEF4444); marker.setStrokeCap(Paint.Cap.ROUND);
        label.setColor(0xFF5B6B7F); label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(11 * getResources().getDisplayMetrics().density);
    }

    public void setAngle(float a) { angle = a; invalidate(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (Build.VERSION.SDK_INT >= 29) // keep system back-gesture from stealing wheel drags
            setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int min = (int) (180 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(take(MeasureSpec.getMode(wSpec), MeasureSpec.getSize(wSpec), min),
                             take(MeasureSpec.getMode(hSpec), MeasureSpec.getSize(hSpec), min));
    }
    static int take(int mode, int size, int min) {
        if (mode == MeasureSpec.EXACTLY) return size;
        return mode == MeasureSpec.UNSPECIFIED ? min : Math.max(min, size);
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float cx = getWidth() / 2f, cy = getHeight() * centerYFrac, r = getWidth() * sizeFrac;
        for (int d = -50; d <= 50; d += 10) {
            boolean major = d % 30 == 0;
            double rad = Math.toRadians(-90 + d);
            float c = (float) Math.cos(rad), s = (float) Math.sin(rad);
            tick.setStrokeWidth(major ? 5 : 3); tick.setColor(major ? 0xFF4A586A : 0xFF3A4656);
            cv.drawLine(cx + c * (r + 10), cy + s * (r + 10), cx + c * (r + (major ? 26 : 17)), cy + s * (r + (major ? 26 : 17)), tick);
        }
        for (int i = 0; i < 3; i++) {
            double rad = Math.toRadians(-90 + LBL_DEG[i]);
            cv.drawText(LBL_TXT[i], cx + (float) Math.cos(rad) * (r + 40), cy + (float) Math.sin(rad) * (r + 40) + 4, label);
        }
        float clamped = Math.max(-50, Math.min(50, angle));
        int col = Math.abs(clamped) > 40 ? 0xFFEF4444 : 0xFF34D399;
        rect.set(cx - r - 11, cy - r - 11, cx + r + 11, cy + r + 11);
        glow.setColor(col); glow.setAlpha(active ? 80 : 45); glow.setStrokeWidth(active ? 18 : 13);
        cv.drawArc(rect, -90, clamped, false, glow);
        arc.setColor(col); arc.setStrokeWidth(active ? 8 : 7);
        cv.drawArc(rect, -90, clamped, false, arc);

        cv.save(); cv.translate(cx, cy); cv.rotate(angle);
        rim.setColor(active ? 0xFFFFFFFF : 0xFFE6EDF3);
        cv.drawCircle(0, 0, r, rim);
        cv.drawCircle(0, 0, r - 12, inner);
        for (int i = 0; i < 3; i++) { cv.save(); cv.rotate(i * 120); cv.drawLine(0, 0, 0, -r, spoke); cv.restore(); }
        cv.restore();

        cv.drawCircle(cx, cy, 18, hub);
        hubRing.setColor(col); cv.drawCircle(cx, cy, 18, hubRing);
        cv.drawLine(cx, cy - r - 24, cx, cy - r - 6, marker);
    }
}