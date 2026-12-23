package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * Sparkle effect over the total value (v1.27, Jens' note): small
 * gold/white four-point stars twinkle around the big total while it
 * counts up at app start (~2.5s), then the view goes quiet and
 * invisible. Pure decoration, never touches input.
 */
public class SparkleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path star = new Path();
    private long startAt;
    private long durationMs;
    // Deterministic star field: x/y fractions, size dp, phase.
    // v1.34 (Jens: sparkle at the money at the start): clearly
    // visible — bigger stars, concentrated around the centred
    // total instead of spread thin over the whole width, where
    // the old 4-8dp gold stars on gold text were easy to miss.
    private static final float[][] STARS = {
            {0.14f, 0.28f, 11f, 0.0f}, {0.20f, 0.78f, 8f, 0.4f},
            {0.26f, 0.16f, 10f, 0.8f}, {0.32f, 0.88f, 12f, 0.2f},
            {0.38f, 0.22f, 8f, 0.6f}, {0.44f, 0.72f, 11f, 0.1f},
            {0.50f, 0.14f, 9f, 0.9f}, {0.56f, 0.85f, 8f, 0.3f},
            {0.62f, 0.26f, 12f, 0.7f}, {0.68f, 0.68f, 9f, 0.5f},
            {0.74f, 0.18f, 11f, 0.15f}, {0.80f, 0.80f, 8f, 0.85f},
            {0.86f, 0.34f, 10f, 0.55f}, {0.30f, 0.52f, 7f, 0.35f},
            {0.70f, 0.48f, 7f, 0.65f}, {0.50f, 0.92f, 7f, 0.45f},
    };

    public SparkleView(Context context) {
        super(context);
        init();
    }

    // v1.28 crash fix: this view sits in activity_main.xml, and the
    // LayoutInflater can only create a custom view from XML through
    // the (Context, AttributeSet) constructor. v1.27 only had the
    // one-argument constructor, so setContentView threw an
    // InflateException on every launch and the app was terminated
    // repeatedly on Jens' phone. All three constructors must exist.
    public SparkleView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public SparkleView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    /**
     * v1.29: never let this decoration stretch its parent. A plain
     * View measured with AT_MOST (match_parent inside a wrap_content
     * parent) takes the whole available height; in v1.28 that made
     * the invisible sparkle layer full-screen tall and pushed the
     * count, Drive panel, filter panel and cards below the screen
     * (Jens: "Mehr kommt nicht"). Cap the measured height unless the
     * parent demands an exact taller size.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
            int cap = Math.round(64f
                    * getResources().getDisplayMetrics().density);
            if (getMeasuredHeight() > cap)
                setMeasuredDimension(getMeasuredWidth(), cap);
        }
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    public void start(long durationMs) {
        try {
            this.durationMs = durationMs;
            this.startAt = System.currentTimeMillis();
            setVisibility(VISIBLE);
            invalidate();
        } catch (Throwable ignored) {
            // Pure decoration: it must never end the app.
            setVisibility(INVISIBLE);
        }
    }

    public void stop() {
        try {
            setVisibility(INVISIBLE);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        try {
            drawSparkles(canvas);
        } catch (Throwable ignored) {
            // Pure decoration: a drawing failure hides the effect
            // instead of crashing the collection screen.
            setVisibility(INVISIBLE);
        }
    }

    private void drawSparkles(Canvas canvas) {
        super.onDraw(canvas);
        if (startAt == 0) return;
        long elapsed = System.currentTimeMillis() - startAt;
        if (elapsed >= durationMs) {
            setVisibility(INVISIBLE);
            return;
        }
        float progress = elapsed / (float) durationMs;
        // Fade the whole field in quickly and out at the end.
        float envelope = Math.min(1f, Math.min(progress / 0.08f,
                (1f - progress) / 0.18f));
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < STARS.length; i++) {
            float[] s = STARS[i];
            double wave = Math.sin((progress * 3.0 + s[3]) * Math.PI * 2);
            float twinkle = (float) (0.55 + 0.45 * Math.abs(wave));
            float cx = s[0] * getWidth();
            float cy = s[1] * getHeight();
            float r = s[2] * density * (0.7f + 0.5f * twinkle);
            paint.setColor(i % 3 == 0
                    ? Color.parseColor("#FFF7D6")
                    : Color.parseColor("#F0C35C"));
            paint.setAlpha(Math.round(255 * envelope * twinkle));
            star.reset();
            star.moveTo(cx, cy - r);
            star.quadTo(cx, cy, cx + r, cy);
            star.quadTo(cx, cy, cx, cy + r);
            star.quadTo(cx, cy, cx - r, cy);
            star.quadTo(cx, cy, cx, cy - r);
            star.close();
            canvas.drawPath(star, paint);
        }
        postInvalidateOnAnimation();
    }
}
