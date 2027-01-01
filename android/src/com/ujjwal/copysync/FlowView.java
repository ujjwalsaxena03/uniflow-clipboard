package com.ujjwal.copysync;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** A phone and a Mac with a wireless signal between them. When connected, it travels both ways. */
final class FlowView extends View {
    private static final float[] RINGS = {15, 25, 35};
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float dp;
    private boolean moving;
    // Not redrawn on every frame: that costs battery, and it slows down a file being sent.
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!moving) return;
            long loop = on && !oneWay ? 3200 : 1400;
            t = SystemClock.uptimeMillis() % loop / (float) loop;
            invalidate();
            postDelayed(this, oneWay ? 120 : 33);
        }
    };
    private boolean on, busy, oneWay;
    private float t;

    FlowView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the status text says the same
    }

    private void logo(Canvas c, int icon, float x, float y, float size) {
        android.graphics.drawable.Drawable d = getContext().getDrawable(icon).mutate();
        d.setTint(getContext().getColor(R.color.ink));
        float h = size * dp / 2;
        d.setBounds(Math.round(x - h), Math.round(y - h), Math.round(x + h), Math.round(y + h));
        d.draw(c);
    }

    void set(boolean connected, boolean looking) {
        state(connected, looking, false);
    }
    /** Connected, with the signal going only from the phone to the Mac. */
    void send() { state(true, false, true); }

    private void state(boolean connected, boolean looking, boolean away) {
        if (on == connected && busy == looking && oneWay == away && moving) return;
        on = connected;
        busy = looking;
        oneWay = away;
        move();
        invalidate();
    }

    private void move() {
        removeCallbacks(tick);
        moving = (on || busy) && isShown() && ValueAnimator.areAnimatorsEnabled();
        if (moving) post(tick);
    }

    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); move(); }

    @Override protected void onDraw(Canvas c) {
        int ink = getContext().getColor(R.color.ink), accent = getContext().getColor(R.color.accent), off = getContext().getColor(R.color.line);
        // phone 42 wide, signal 98, screen 104, and the Mac's base 14 wider on each side
        float left = getWidth() / 2f - 129 * dp, top = 6 * dp, low = top + 84 * dp, edge = left + 42 * dp, lid = edge + 98 * dp;
        line.setColor(ink);
        line.setStrokeWidth(2.2f * dp);
        r.set(left, top, edge, low);
        c.drawRoundRect(r, 9 * dp, 9 * dp, line);
        c.drawLine(left + 16 * dp, top + 7 * dp, left + 26 * dp, top + 7 * dp, line);
        r.set(lid, top + 14 * dp, lid + 104 * dp, low - 6 * dp);
        c.drawRoundRect(r, 7 * dp, 7 * dp, line);
        c.drawLine(lid - 14 * dp, low, lid + 118 * dp, low, line);

        logo(c, R.drawable.ic_android, left + 21 * dp, top + 42 * dp, 20);
        logo(c, R.drawable.ic_apple, lid + 52 * dp, top + 45 * dp, 24);

        // where the signal is now: 0 to 5 across the six arcs, with a little room at both ends
        float at = !on ? t * 4.5f - 1 : oneWay ? t * 8 - 1.5f : t < .5f ? t * 2 * 8 - 1.5f : 6.5f - (t * 2 - 1) * 8;
        line.setStrokeWidth(3.6f * dp);
        for (int i = 0; i < 6; i++) {
            boolean mac = i > 2;
            float ring = RINGS[mac ? 5 - i : i] * dp, x = mac ? lid - dp : edge + dp, y = top + 45 * dp;
            boolean lit = on || busy && !mac;
            line.setColor(lit ? accent : off);
            if (lit && moving) line.setAlpha((int) (255 * (.28f + .72f * (float) Math.exp(-(i - at) * (i - at) / 1.1f))));
            r.set(x - ring, y - ring, x + ring, y + ring);
            c.drawArc(r, mac ? 142 : -38, 76, false, line);
        }
        line.setAlpha(255);
    }
}
