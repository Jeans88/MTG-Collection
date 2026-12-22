package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny image loader with memory + disk cache (card images, set icons are SVG -> skipped). */
public class ImageLoader {
    private static ImageLoader instance;
    private final LruCache<String, Bitmap> mem =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File cacheDir;

    private ImageLoader(Context ctx) {
        cacheDir = new File(ctx.getCacheDir(), "images");
        //noinspection ResultOfMethodCallIgnored
        cacheDir.mkdirs();
    }

    public static synchronized ImageLoader get(Context ctx) {
        if (instance == null) instance = new ImageLoader(ctx.getApplicationContext());
        return instance;
    }

    private File fileFor(String url) {
        try {
            byte[] h = MessageDigest.getInstance("MD5").digest(url.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return new File(cacheDir, sb.toString());
        } catch (Exception e) {
            return new File(cacheDir, String.valueOf(url.hashCode()));
        }
    }

    public void load(String url, ImageView view) {
        load(url, null, 0, view);
    }

    /**
     * Load {@code url} (small preview first — it arrives fast), falling
     * back to {@code fallbackUrl} (the same printing's larger image)
     * when the first fails. The real cover always wins when it can be
     * loaded. {@code placeholderRes} — the real Magic card back — is
     * only the replacement when the cover cannot be loaded at all
     * (no URL, or both downloads fail); it is not shown while loading
     * and never replaces a loadable cover (v1.23, Jens, correcting
     * v1.22: cards must not suddenly all get the replacement image;
     * never another printing's image, never anything invented).
     */
    public void load(String url, String fallbackUrl, int placeholderRes,
                     ImageView view) {
        String primary = url == null ? "" : url;
        String fallback = fallbackUrl == null ? "" : fallbackUrl;
        if (primary.isEmpty()) { primary = fallback; fallback = ""; }
        if (fallback.equals(primary)) fallback = "";
        String tag = primary + "|" + fallback;
        view.setTag(tag);
        if (primary.isEmpty()) {
            if (placeholderRes != 0) view.setImageResource(placeholderRes);
            else view.setImageBitmap(null);
            return;
        }
        Bitmap hit = mem.get(primary);
        if (hit != null) { view.setImageBitmap(hit); return; }
        // A cached fallback (same printing, e.g. the normal image
        // while the zoom's highest-resolution png loads) shows as an
        // interim cover only — the primary still loads and replaces
        // it, so the zoom really ends up highest-resolution.
        Bitmap interim = fallback.isEmpty() ? null : mem.get(fallback);
        // While loading, no replacement image yet — the cover may
        // still arrive; the card back appears only on real failure.
        view.setImageBitmap(interim);
        String p = primary, f = fallback;
        pool.execute(() -> {
            Bitmap bmp = fetch(p);
            if (bmp == null && !f.isEmpty()) bmp = fetch(f);
            Bitmap result = bmp;
            main.post(() -> {
                if (!tag.equals(view.getTag())) return;
                if (result != null) view.setImageBitmap(result);
                else if (interim == null && placeholderRes != 0)
                    view.setImageResource(placeholderRes);
            });
        });
    }

    /** Bitmap for one URL from memory/disk/network, null on any failure. */
    private Bitmap fetch(String url) {
        Bitmap hit = mem.get(url);
        if (hit != null) return hit;
        File file = fileFor(url);
        try {
            if (file.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) { mem.put(url, bmp); return bmp; }
                // Poisoned cache entry (v1.22): a failed download used
                // to be cached as-is and decode to nothing forever.
                // Drop it and try the network again.
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "MagicKartensammlung/1.23 (Android; Jens)");
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return null;
            byte[] data = readAll(c);
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bmp == null) return null; // never cache non-image data
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(data);
            } catch (Exception ignored) {}
            mem.put(url, bmp);
            return bmp;
        } catch (Exception ignored) {
            return null;
        }
    }

    private byte[] readAll(HttpURLConnection c) throws Exception {
        java.io.InputStream in = c.getInputStream();
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }
}
