package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Start animation (v1.11, timing/masking refined in v1.12), ported
 * from the approved preview: only the official MTG wordmark
 * (drawable-nodpi/magic_logo.png, no coin/circle), large
 * (85% of the screen width, capped at 340dp), starting tiny
 * (scale 0.05, transparent), growing VERY fast to practically full
 * size (scale 1.04 at 55% of the duration, minimal overshoot, no
 * bounce), then settling softly to scale 1. A single bright
 * diagonal shine sweeps once across the wordmark. Dark background
 * with a discreet gold glow (splash_background + soft radial glow
 * behind the logo) matches the Liquid-Glass design. No sound.
 *
 * v1.12 changes (Jens, 20.12.2026):
 * - The shine is masked to the letterforms themselves, NOT just
 *   clipped to the logo rectangle: logo and shine are drawn into
 *   an offscreen layer and the shine gradient is composited with
 *   PorterDuff.Mode.SRC_ATOP (plain SRC_IN would erase the logo
 *   outside the band), so it only appears where the logo's alpha
 *   is non-zero, proportionally to that alpha, and the logo stays
 *   fully intact. The dark background inside/around the wordmark
 *   never brightens from the shine.
 * - Total duration extended from 1.5s to 2.0s. All keyframe
 *   proportions of the approved animation are kept (same easings,
 *   55% overshoot point, shine window scaled proportionally:
 *   0.35s/0.8s of 1.5s -> ~0.47s/~1.07s of 2.0s); the overlay
 *   still fades out over the last 220ms.
 *
 * The clock starts at the first drawn frame, so loading the
 * collection underneath (which happens in parallel) never eats
 * into the visible animation. MainActivity fades the whole
 * overlay out over the last 220ms and removes it at 2.0s, so the
 * collection is usable right after; callbacks below drive that.
 * Any drawing failure finishes immediately (overlay removed), so
 * the start animation can never block or crash the app start.
 */
public class SplashView extends View {
    public interface Listener {
        /** Last 220ms reached: start fading the overlay out. */
        void onFadeStart();
        /** 2.0s reached: remove the overlay, collection usable. */
        void onFinished();
    }

    static final long DURATION_MS = 2000;
    static final long FADE_START_MS = 1780; // 220ms fade, gone at 2.0s
    // Shine window scaled proportionally from v1.11 (350/800ms of
    // 1500ms) to the 2000ms duration: 350*4/3=467, 800*4/3=1067.
    private static final long SHINE_START_MS = 467;
    private static final long SHINE_DURATION_MS = 1067;

    // CSS cubic-bezier(.12,.9,.18,1) and (.4,0,.2,1) from the preview.
    private final PathInterpolator growEase = new PathInterpolator(0.12f, 0.9f, 0.18f, 1f);
    private final PathInterpolator shineEase = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // SRC_ATOP: blend the shine over the already-drawn logo only
    // where the logo's alpha is non-zero (alpha-mask of the
    // letterforms), preserving the logo everywhere else.
    // Allocated once, reused every frame.
    private final PorterDuffXfermode shineMask =
            new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
    private final RectF logoRect = new RectF();

    private Bitmap logo;
    private Listener listener;
    private long startMs = -1;
    private boolean fadeNotified;
    private boolean finishedNotified;

    public SplashView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    private Bitmap logo() {
        if (logo == null) {
            logo = BitmapFactory.decodeResource(getResources(), R.drawable.magic_logo);
        }
        return logo;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            drawFrame(canvas);
        } catch (Throwable ignored) {
            // Never block the app: any drawing failure removes the
            // overlay immediately (MainActivity.onFinished).
            notifyFinished();
        }
    }

    private void drawFrame(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        Bitmap bmp = logo();
        if (w <= 0 || h <= 0 || bmp == null) {
            // Never block the app: if the logo cannot be drawn, finish.
            notifyFinished();
            return;
        }
        if (startMs < 0) startMs = SystemClock.uptimeMillis();
        long elapsed = SystemClock.uptimeMillis() - startMs;
        float t = Math.min(1f, elapsed / (float) DURATION_MS);

        // Keyframes with per-segment easing, exactly like the CSS.
        float scale;
        if (t < 0.55f) {
            scale = 0.05f + (1.04f - 0.05f) * growEase.getInterpolation(t / 0.55f);
        } else {
            scale = 1.04f - 0.04f * growEase.getInterpolation((t - 0.55f) / 0.45f);
        }
        float alpha = growEase.getInterpolation(Math.min(1f, t / 0.10f));

        // Target size: ~85% of the screen width (about 300dp on a
        // 360dp phone), capped so it stays elegant on wide screens.
        float targetW = Math.min(w * 0.85f, Ui.dp(getContext(), 340));
        float targetH = targetW * bmp.getHeight() / (float) bmp.getWidth();
        float cx = w / 2f;
        float cy = h * 0.44f;
        float drawW = targetW * scale;
        float drawH = targetH * scale;
        logoRect.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f);

        // Discreet gold glow behind the wordmark (preview radial
        // rgba(240,195,92,.16)); grows/fades with the logo. This is
        // the intended background glow, separate from the shine.
        float glowR = drawW * 0.62f;
        if (glowR > 1f) {
            int glowAlpha = Math.round(46f * alpha); // ~0.18 max
            glowPaint.setShader(new RadialGradient(cx, cy, glowR,
                    (glowAlpha << 24) | 0xF0C35C, 0x00F0C35C,
                    Shader.TileMode.CLAMP));
            int save = canvas.save();
            try {
                canvas.translate(cx, cy);
                canvas.scale(1f, 0.42f);
                canvas.translate(-cx, -cy);
                canvas.drawCircle(cx, cy, glowR, glowPaint);
            } finally {
                canvas.restoreToCount(save);
            }
        }

        // Logo + shine in one offscreen layer so the shine can be
        // masked by the logo's own alpha (SRC_ATOP): the bright band
        // runs ONLY over the letterforms, never over the dark
        // background between/around them. (v1.11 merely clipped to
        // the logo rectangle, which let the band brighten the
        // transparent parts of the PNG as well.)
        int layer = canvas.saveLayer(logoRect, null);
        try {
            bitmapPaint.setAlpha(Math.round(255f * alpha));
            canvas.drawBitmap(bmp, null, logoRect, bitmapPaint);

            // One shine sweep: bright diagonal stripe (CSS 115deg,
            // rgba(255,250,230,.45) core), ~1.07s from ~0.47s.
            // Band centre travels from -46% to 146% of the logo
            // width, as in the preview (element inset -10%
            // horizontally, translateX -80% -> 80%).
            if (elapsed >= SHINE_START_MS && elapsed <= SHINE_START_MS + SHINE_DURATION_MS) {
                float p = shineEase.getInterpolation(
                        (elapsed - SHINE_START_MS) / (float) SHINE_DURATION_MS);
                float bandCx = logoRect.left + drawW * (-0.46f + 1.92f * p);
                // Gradient axis at 115deg: direction (sin115, -cos115).
                float dx = 0.9063f, dy = 0.4226f;
                float half = drawW * 0.08f; // ~15% band width, like the preview
                shinePaint.setShader(new LinearGradient(
                        bandCx - dx * half, cy - dy * half,
                        bandCx + dx * half, cy + dy * half,
                        new int[]{0x00FFFAE6, 0x73FFFAE6, 0x00FFFAE6},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
                shinePaint.setXfermode(shineMask);
                try {
                    canvas.drawRect(logoRect, shinePaint);
                } finally {
                    shinePaint.setXfermode(null);
                }
            }
        } finally {
            canvas.restoreToCount(layer);
        }

        if (elapsed >= FADE_START_MS && !fadeNotified) {
            fadeNotified = true;
            if (listener != null) listener.onFadeStart();
        }
        if (elapsed >= DURATION_MS) {
            notifyFinished();
            return;
        }
        if (isShown()) postInvalidateOnAnimation();
    }

    private void notifyFinished() {
        if (finishedNotified) return;
        finishedNotified = true;
        if (listener != null) listener.onFinished();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // No invalidation loop survives detachment; the overlay is
        // removed by MainActivity at 2.0s or on destroy.
        startMs = -1;
    }
}
