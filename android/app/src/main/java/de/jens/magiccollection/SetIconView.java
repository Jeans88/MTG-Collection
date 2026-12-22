package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import androidx.core.graphics.PathParser;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draws the original Scryfall set symbol (SVG paths) tinted in rarity colour.
 * SVG text is cached on disk; only path geometry is used.
 */
public class SetIconView extends View {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private final List<Path> paths = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RectF bounds;
    private String currentKey = "";

    public SetIconView(Context c) { super(c); }
    public SetIconView(Context c, AttributeSet a) { super(c, a); }

    public void setIcon(String setCode, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        if (setCode == null || setCode.isEmpty()) { paths.clear(); invalidate(); return; }
        String code = setCode.toLowerCase();
        if (code.equals(currentKey)) { invalidate(); return; }
        currentKey = code;
        paths.clear();
        POOL.execute(() -> {
            String svg = loadSvg(code);
            if (svg == null) return;
            List<Path> parsed = parse(svg);
            post(() -> {
                if (!code.equals(currentKey)) return;
                paths.clear();
                paths.addAll(parsed);
                bounds = null;
                invalidate();
            });
        });
    }

    private String loadSvg(String code) {
        File dir = new File(getContext().getCacheDir(), "seticons");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File f = new File(dir, code + ".svg");
        try {
            if (f.exists()) {
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
                }
                return new String(buf, StandardCharsets.UTF_8);
            }
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://svgs.scryfall.io/sets/" + code + ".svg").openConnection();
            c.setRequestProperty("User-Agent", "MagicKartensammlung/1.0 (Android; Jens)");
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private List<Path> parse(String svg) {
        List<Path> out = new ArrayList<>();
        Matcher m = Pattern.compile("<path[^>]*\\bd=\"([^\"]+)\"").matcher(svg);
        while (m.find()) {
            try {
                Path p = PathParser.createPathFromPathData(m.group(1));
                if (p != null) out.add(p);
            } catch (Exception ignored) {}
        }
        Matcher m2 = Pattern.compile("<path[^>]*\\bd='([^']+)'").matcher(svg);
        while (m2.find()) {
            try {
                Path p = PathParser.createPathFromPathData(m2.group(1));
                if (p != null) out.add(p);
            } catch (Exception ignored) {}
        }
        return out;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (paths.isEmpty()) return;
        if (bounds == null) {
            bounds = new RectF();
            RectF tmp = new RectF();
            boolean first = true;
            for (Path p : paths) {
                p.computeBounds(tmp, true);
                if (first) { bounds.set(tmp); first = false; }
                else bounds.union(tmp);
            }
        }
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        float scale = Math.min(getWidth() / bounds.width(), getHeight() / bounds.height());
        Matrix matrix = new Matrix();
        matrix.postTranslate(-bounds.left, -bounds.top);
        matrix.postScale(scale, scale);
        matrix.postTranslate((getWidth() - bounds.width() * scale) / 2f,
                (getHeight() - bounds.height() * scale) / 2f);
        for (Path p : paths) {
            Path t = new Path(p);
            t.transform(matrix);
            canvas.drawPath(t, paint);
        }
    }
}
