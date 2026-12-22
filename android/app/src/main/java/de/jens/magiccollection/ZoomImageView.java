package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/**
 * Full-screen card zoom (v1.23, Jens' note): the card in the highest
 * Scryfall resolution, pinch to zoom in further, drag to pan while
 * zoomed, a plain tap closes (back button closes too, via the
 * dialog). The image is fitted centred first; zooming is clamped
 * between fit and 6x fit, panning is clamped so the card cannot be
 * dragged away.
 */
public class ZoomImageView extends ImageView {
    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector scaler;
    private float baseScale = 1f;
    private float scale = 1f; // relative to fit
    private float transX, transY;
    private float lastX, lastY;
    private float downX, downY;
    private long downAt;
    private boolean moved;
    private Runnable onTapClose;

    public ZoomImageView(Context ctx) {
        super(ctx);
        setScaleType(ScaleType.MATRIX);
        scaler = new ScaleGestureDetector(ctx,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(
                            ScaleGestureDetector d) {
                        float next = Math.max(1f, Math.min(6f,
                                scale * d.getScaleFactor()));
                        float ratio = next / scale;
                        // Zoom around the pinch focus.
                        transX = d.getFocusX()
                                - (d.getFocusX() - transX) * ratio;
                        transY = d.getFocusY()
                                - (d.getFocusY() - transY) * ratio;
                        scale = next;
                        applyMatrix();
                        return true;
                    }
                });
    }

    public void setOnTapClose(Runnable r) { onTapClose = r; }

    @Override protected void onLayout(boolean changed, int l, int t,
                                      int r, int b) {
        super.onLayout(changed, l, t, r, b);
        applyMatrix();
    }

    @Override public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        applyMatrix();
    }

    private void applyMatrix() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0 || getHeight() == 0) return;
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) return;
        baseScale = Math.min((float) getWidth() / iw,
                (float) getHeight() / ih);
        float s = baseScale * scale;
        float w = iw * s, h = ih * s;
        if (scale <= 1f) {
            transX = (getWidth() - w) / 2f;
            transY = (getHeight() - h) / 2f;
        } else {
            transX = clamp(transX, getWidth() - w, 0f);
            transY = clamp(transY, getHeight() - h, 0f);
            if (w < getWidth()) transX = (getWidth() - w) / 2f;
            if (h < getHeight()) transY = (getHeight() - h) / 2f;
        }
        matrix.reset();
        matrix.postScale(s, s);
        matrix.postTranslate(transX, transY);
        setImageMatrix(matrix);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = downX = e.getX();
                lastY = downY = e.getY();
                downAt = System.currentTimeMillis();
                moved = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() == 1 && scale > 1f) {
                    transX += e.getX() - lastX;
                    transY += e.getY() - lastY;
                    applyMatrix();
                }
                if (Math.abs(e.getX() - downX) > 24
                        || Math.abs(e.getY() - downY) > 24) moved = true;
                lastX = e.getX();
                lastY = e.getY();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                moved = true; // pinch is not a tap
                break;
            case MotionEvent.ACTION_UP:
                if (!moved && System.currentTimeMillis() - downAt < 400
                        && onTapClose != null) onTapClose.run();
                break;
            default:
                break;
        }
        return true;
    }
}
