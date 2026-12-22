package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Animated foil shimmer over a card image, ported from the web app's
 * .foil-shimmer: a soft skewed light band (white/blue core with faint
 * rainbow edges) sweeps across the artwork every 2.6s, ease-in-out,
 * exactly like the CSS keyframes (translateX -130% -> 240%, skew -18°,
 * band width 45%). Only shown on foil cards; non-foil cards never get
 * this overlay. The band is translucent, so card text stays readable.
 *
 * Self-animating from the clock while attached and visible — no
 * animator objects to leak in the RecyclerView; recycled/detached
 * tiles simply stop drawing.
 */
public class FoilShimmerView extends View {
    private static final long PERIOD_MS = 2600;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF bounds = new RectF();

    public FoilShimmerView(Context c) { super(c); init(); }
    public FoilShimmerView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        setClickable(false);
        setFocusable(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float fraction = (SystemClock.uptimeMillis() % PERIOD_MS) / (float) PERIOD_MS;
        // CSS ease-in-out
        float eased = fraction < 0.5f
                ? 2f * fraction * fraction
                : 1f - (float) Math.pow(-2f * fraction + 2f, 2) / 2f;
        float bandWidth = w * 0.45f;
        // Band left edge travels from -130% to +240% of the card width.
        float x = -1.3f * w + eased * 3.7f * w;

        // Clip to the card image's rounded corners (web overflow-hidden).
        float radius = Ui.dp(getContext(), 5);
        bounds.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        // Skew like CSS skewX(-18deg), anchored at the band position.
        canvas.translate(x, 0);
        canvas.skew((float) -Math.tan(Math.toRadians(18)), 0);
        paint.setShader(new LinearGradient(0, 0, bandWidth, 0,
                new int[]{
                        0x00FFFFFF,   // transparent
                        0x2EFFB4DC,   // faint pink rainbow edge
                        0x6BFFFFFF,   // white core (web rgba(255,255,255,.42))
                        0x4DA0C8FF,   // blue (web rgba(160,200,255,.30))
                        0x2EB4FFD2,   // faint green rainbow edge
                        0x00FFFFFF},  // transparent
                new float[]{0f, 0.22f, 0.45f, 0.68f, 0.86f, 1f},
                Shader.TileMode.CLAMP));
        // Overshoot vertically so the skew never leaves bare corners.
        canvas.drawRect(0, -h * 0.4f, bandWidth, h * 1.4f, paint);
        canvas.restore();

        if (isShown()) postInvalidateOnAnimation();
    }
}
