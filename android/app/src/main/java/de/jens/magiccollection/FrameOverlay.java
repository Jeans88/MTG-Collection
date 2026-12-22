package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Card frame overlay with animated scan line and success flash. */
public class FrameOverlay extends View {
    public static final int STATE_SEARCHING = 0;
    public static final int STATE_FOUND = 1;
    private int state = STATE_SEARCHING;
    private long flashUntil = 0;
    private final Paint dim = new Paint();
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public FrameOverlay(Context c) { super(c); init(); }
    public FrameOverlay(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        dim.setColor(Color.parseColor("#99000000"));
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(Ui.dp(getContext(), 3));
        framePaint.setColor(Color.parseColor("#F0C35C"));
        linePaint.setColor(Color.parseColor("#AAFFD966"));
        linePaint.setStrokeWidth(Ui.dp(getContext(), 3));
    }

    public RectF frameRect() {
        float w = getWidth() * 0.82f;
        float h = w * 88f / 63f;
        if (h > getHeight() * 0.72f) {
            h = getHeight() * 0.72f;
            w = h * 63f / 88f;
        }
        float left = (getWidth() - w) / 2f;
        float top = (getHeight() - h) / 2f - getHeight() * 0.04f;
        return new RectF(left, top, left + w, top + h);
    }

    public void flashSuccess() {
        state = STATE_FOUND;
        flashUntil = System.currentTimeMillis() + 900;
        invalidate();
        postDelayed(() -> { state = STATE_SEARCHING; invalidate(); }, 950);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        RectF f = frameRect();
        Path dimPath = new Path();
        dimPath.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        dimPath.addRoundRect(f, Ui.dp(getContext(), 18), Ui.dp(getContext(), 18), Path.Direction.CCW);
        dimPath.setFillType(Path.FillType.EVEN_ODD);
        canvas.drawPath(dimPath, dim);
        boolean success = state == STATE_FOUND && System.currentTimeMillis() < flashUntil;
        framePaint.setColor(success ? Color.parseColor("#66BB6A") : Color.parseColor("#F0C35C"));
        framePaint.setStrokeWidth(Ui.dp(getContext(), success ? 5 : 3));
        canvas.drawRoundRect(f, Ui.dp(getContext(), 18), Ui.dp(getContext(), 18), framePaint);
        if (!success) {
            float t = (System.currentTimeMillis() % 1600) / 1600f;
            float y = f.top + f.height() * (t < 0.5f ? t * 2 : 2 - t * 2);
            canvas.drawLine(f.left + Ui.dp(getContext(), 14), y,
                    f.right - Ui.dp(getContext(), 14), y, linePaint);
            postInvalidateDelayed(40);
        }
    }
}
