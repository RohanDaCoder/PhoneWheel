package me.rohandacoder.gyrowheel.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Steering wheel visualization: rotating rim/spokes, fixed scale ticks, deflection arc. */
public class SteeringView extends View {
    float angle = 0;
    public float centerYFrac = 1.02f; // fraction of view height; >1 sinks center below bottom edge
    public float sizeFrac = 0.55f;    // rim radius as fraction of view width
    final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG), spoke = new Paint(Paint.ANTI_ALIAS_FLAG),
            tick = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            hub = new Paint(Paint.ANTI_ALIAS_FLAG), hubRing = new Paint(Paint.ANTI_ALIAS_FLAG),
            marker = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SteeringView(Context c) { super(c); init(); }
    public SteeringView(Context c, AttributeSet a) { super(c, a); init(); }

    void init() {
        rim.setStyle(Paint.Style.STROKE); rim.setStrokeWidth(14); rim.setColor(0xFFE6EDF3); rim.setStrokeCap(Paint.Cap.ROUND);
        spoke.setStyle(Paint.Style.STROKE); spoke.setStrokeWidth(10); spoke.setColor(0xFF8B98A8); spoke.setStrokeCap(Paint.Cap.ROUND);
        tick.setStyle(Paint.Style.STROKE); tick.setColor(0xFF3A4656); tick.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(7); arc.setStrokeCap(Paint.Cap.ROUND); arc.setColor(0xFF34D399);
        hub.setStyle(Paint.Style.FILL); hub.setColor(0xFF1B222C);
        hubRing.setStyle(Paint.Style.STROKE); hubRing.setStrokeWidth(3); hubRing.setColor(0xFF34D399);
        marker.setStyle(Paint.Style.STROKE); marker.setStrokeWidth(6); marker.setColor(0xFFEF4444); marker.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setAngle(float a) { angle = a; postInvalidate(); }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int min = (int) (180 * getResources().getDisplayMetrics().density);
        int w = take(MeasureSpec.getMode(wSpec), MeasureSpec.getSize(wSpec), min);
        int h = take(MeasureSpec.getMode(hSpec), MeasureSpec.getSize(hSpec), min);
        setMeasuredDimension(w, h);
    }
    static int take(int mode, int size, int min) {
        if (mode == MeasureSpec.EXACTLY) return size; // respect weighted allocation (avoid clipping)
        return mode == MeasureSpec.UNSPECIFIED ? min : Math.max(min, size);
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float cx = getWidth() / 2f;
        float cy = getHeight() * centerYFrac; // center sunk just below bottom edge: only upper arc visible
        float r = getWidth() * sizeFrac;
        for (int d = -50; d <= 50; d += 10) {
            double rad = Math.toRadians(-90 + d);
            float r1 = r + 10, r2 = r + (d % 30 == 0 ? 24 : 17);
            tick.setStrokeWidth(d % 30 == 0 ? 5 : 3);
            cv.drawLine(cx + (float) (Math.cos(rad) * r1), cy + (float) (Math.sin(rad) * r1),
                        cx + (float) (Math.cos(rad) * r2), cy + (float) (Math.sin(rad) * r2), tick);
        }
        float clamped = Math.max(-50, Math.min(50, angle));
        arc.setColor(Math.abs(clamped) > 40 ? 0xFFEF4444 : 0xFF34D399);
        cv.drawArc(new RectF(cx - r - 11, cy - r - 11, cx + r + 11, cy + r + 11), -90f, clamped, false, arc);
        cv.save(); cv.translate(cx, cy); cv.rotate(angle);
        cv.drawCircle(0, 0, r, rim);
        for (int i = 0; i < 3; i++) { cv.save(); cv.rotate(i * 120); cv.drawLine(0, 0, 0, -r, spoke); cv.restore(); }
        cv.restore();
        cv.drawCircle(cx, cy, 18, hub);
        cv.drawCircle(cx, cy, 18, hubRing);
        cv.drawLine(cx, cy - r - 24, cx, cy - r - 6, marker);
    }
}
