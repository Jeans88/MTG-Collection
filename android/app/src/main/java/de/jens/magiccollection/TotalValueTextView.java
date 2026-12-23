package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.Layout;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatTextView;

/**
 * Total-value amount with a subtle drop shadow and a slight 3D
 * effect (v1.35, Jens: "die Schrift von der Währung noch einen
 * kleinen Schlagschatten ... und ein bisschen 3D Effekt ... ganz
 * dezent. Also der Betrag.").
 *
 * The amount is drawn in a few stacked passes of the same layout:
 * a pale highlight copy shifted a hair up (top light edge), two
 * dark-bronze copies shifted down/right (the extruded edge), then
 * the gold amount itself with a soft shadow layer underneath.
 * Everything is offset by well under 2dp so the effect stays
 * discreet. Only the drawing changes: text, size, bold weight,
 * tabular figures and the count-up/sparkle from v1.34 are
 * untouched, and the end value stays exactly the real total.
 */
public class TotalValueTextView extends AppCompatTextView {
    // Highlight (top light edge), extrusion (dark bronze edge).
    private static final int HIGHLIGHT = Color.argb(110, 255, 243, 196);
    private static final int EDGE_NEAR = Color.parseColor("#8A6214");
    private static final int EDGE_FAR = Color.parseColor("#5E420C");
    private static final int SHADOW = Color.argb(102, 0, 0, 0);

    // All three constructors: this view sits in activity_main.xml,
    // and the LayoutInflater needs (Context, AttributeSet) — the
    // v1.27 SparkleView lesson.
    public TotalValueTextView(Context context) {
        super(context);
    }

    public TotalValueTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TotalValueTextView(Context context, AttributeSet attrs,
                              int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null) {
            super.onDraw(canvas);
            return;
        }
        try {
            drawAmount(canvas, layout);
        } catch (Throwable ignored) {
            // Pure decoration: if anything goes wrong, draw the
            // amount plainly instead of losing it.
            Paint paint = getPaint();
            paint.clearShadowLayer();
            paint.setColor(getCurrentTextColor());
            super.onDraw(canvas);
        }
    }

    private void drawAmount(Canvas canvas, Layout layout) {
        float density = getResources().getDisplayMetrics().density;
        Paint paint = getPaint();
        int mainColor = getCurrentTextColor();

        // Same origin TextView itself uses: compound padding on the
        // left (the centred alignment inside the layout handles the
        // horizontal centring), compound padding on top plus the
        // vertical gravity offset.
        float x = getCompoundPaddingLeft();
        int available = getHeight() - getCompoundPaddingTop()
                - getCompoundPaddingBottom();
        float y = getCompoundPaddingTop()
                + Math.max(0, (available - layout.getHeight()) / 2f);

        // 1) Pale highlight, a hair above the letters.
        drawPass(canvas, layout, paint, HIGHLIGHT,
                x, y - 0.8f * density, 0, 0, 0, 0);
        // 2) Extruded edge: two dark-bronze copies down/right.
        drawPass(canvas, layout, paint, EDGE_FAR,
                x + 1.1f * density, y + 1.8f * density, 0, 0, 0, 0);
        drawPass(canvas, layout, paint, EDGE_NEAR,
                x + 0.6f * density, y + 0.9f * density, 0, 0, 0, 0);
        // 3) The gold amount itself, with a small soft drop shadow.
        drawPass(canvas, layout, paint, mainColor, x, y,
                3.0f * density, 0.8f * density, 2.2f * density, SHADOW);

        // Leave the shared paint as TextView expects it.
        paint.clearShadowLayer();
        paint.setColor(mainColor);
    }

    private void drawPass(Canvas canvas, Layout layout, Paint paint,
                          int color, float x, float y,
                          float shadowRadius, float shadowDx,
                          float shadowDy, int shadowColor) {
        paint.setColor(color);
        if (shadowRadius > 0)
            paint.setShadowLayer(shadowRadius, shadowDx, shadowDy,
                    shadowColor);
        else
            paint.clearShadowLayer();
        canvas.save();
        canvas.translate(x, y);
        layout.draw(canvas);
        canvas.restore();
    }
}
