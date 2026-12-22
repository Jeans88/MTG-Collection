package de.jens.magiccollection;

import android.content.Context;
import org.json.JSONArray;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local collection storage in a JSON file in internal storage. */
public class Store {
    private static Store instance;
    private final File file;
    private final Context appContext;
    public final List<CardEntry> cards = new ArrayList<>();

    // Background price completion (English printing, see Scryfall): one
    // sequential thread, so requests stay rate-friendly and scanning /
    // the UI never wait for a price. Entries already checked this
    // session (price filled, or definitively none exists) are not
    // checked again; failures retry after a cooldown.
    private final ExecutorService priceExec = Executors.newSingleThreadExecutor();
    private final Set<CardEntry> priceChecked =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, Long> priceFailedAt = new HashMap<>();
    private boolean priceBackfillQueued = false;
    private boolean priceBackfillPending = false;
    private Runnable priceBackfillCallback = null;

    private Store(Context ctx) {
        appContext = ctx.getApplicationContext();
        file = new File(ctx.getFilesDir(), "collection.json");
        load();
    }

    public static synchronized Store get(Context ctx) {
        if (instance == null) instance = new Store(ctx.getApplicationContext());
        return instance;
    }

    private void load() {
        try {
            if (!file.exists()) return;
            byte[] buf = new byte[(int) file.length()];
            try (FileInputStream in = new FileInputStream(file)) {
                int off = 0, n;
                while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
            }
            JSONArray arr = new JSONArray(new String(buf, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++)
                cards.add(CardEntry.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
    }

    public synchronized void save() {
        try {
            JSONArray arr = new JSONArray();
            for (CardEntry c : cards) arr.put(c.toJson());
            File tmp = new File(file.getParent(), "collection.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file);
        } catch (Exception ignored) {}
        // Mirror every change into the chosen Google Drive folder (if connected).
        DriveBackup.autoBackup(appContext);
    }

    /** Replace the whole collection (e.g. loaded from Google Drive). */
    public synchronized void replaceAll(java.util.List<CardEntry> newCards) {
        cards.clear();
        cards.addAll(newCards);
        priceChecked.clear();
        priceFailedAt.clear();
        save();
    }

    /** Adds one copy; returns the entry (existing count incremented). */
    public synchronized CardEntry add(CardEntry c) {
        for (CardEntry e : cards) {
            if (e.key().equals(c.key())) {
                e.count++;
                save();
                fillMissingMetaAsync(e, null);
                return e;
            }
        }
        cards.add(0, c);
        save();
        fillMissingMetaAsync(c, null);
        return c;
    }

    public synchronized void remove(CardEntry c) {
        cards.remove(c);
        priceChecked.remove(c);
        save();
    }

    /** Forget this session's price checks (v1.25: after switching
     *  Euro/US Dollar, missing prices in the new currency must be
     *  completed even for entries already checked in the old one). */
    public synchronized void resetPriceChecks() {
        priceChecked.clear();
        priceFailedAt.clear();
    }

    // ---------- missing-price completion (background) ----------

    /**
     * Complete price and release date of one entry in the background
     * (after scanning / adding / opening its detail). onDone (may be
     * null) runs on the background thread once the attempt finished,
     * filled or not, so the caller can refresh its display. Saving goes
     * through the normal save() path, so Drive sync keeps all its 1.6
     * guards; scanning itself never waits for this.
     */
    public void fillMissingMetaAsync(CardEntry c, Runnable onDone) {
        priceExec.execute(() -> {
            if (fillOne(c)) {
                synchronized (Store.this) {
                    if (cards.contains(c)) save();
                }
            }
            if (onDone != null) onDone.run();
        });
    }

    /**
     * Complete price/release date of all collection entries that lack
     * either (existing collection on load / after a Drive load — this
     * backfills released_at for pre-1.9 entries). Sequential, one save
     * at the end. onChanged runs (background thread) only when something
     * was actually filled, so refresh -> backfill cannot loop.
     */
    public void fillMissingMetaAsync(Runnable onChanged) {
        synchronized (this) {
            if (onChanged != null) priceBackfillCallback = onChanged;
            if (priceBackfillQueued) {
                priceBackfillPending = true;
                return;
            }
            priceBackfillQueued = true;
        }
        priceExec.execute(this::runPriceBackfill);
    }

    private void runPriceBackfill() {
        while (true) {
            List<CardEntry> targets;
            synchronized (this) {
                targets = new ArrayList<>();
                for (CardEntry c : cards)
                    if (needsMeta(c) && !priceChecked.contains(c)
                            && priceCooldownPassed(c))
                        targets.add(c);
            }
            boolean changed = false;
            for (CardEntry c : targets) if (fillOne(c)) changed = true;
            if (changed) {
                synchronized (this) {
                    for (CardEntry c : targets) {
                        if (cards.contains(c)) { save(); break; }
                    }
                }
            }
            Runnable callback;
            boolean again;
            synchronized (this) {
                callback = priceBackfillCallback;
                again = priceBackfillPending;
                priceBackfillPending = false;
                if (!again) priceBackfillQueued = false;
            }
            if (changed && callback != null) callback.run();
            if (!again) return;
        }
    }

    /** Price, release date and/or type line still missing
     *  (v1.9 date backfill, v1.27 type backfill for the type
     *  sort/emblem — filled from the real English printing). */
    private static boolean needsMeta(CardEntry c) {
        return c.needsPrice() || c.releasedAt.isEmpty()
                || c.typeLine == null || c.typeLine.isEmpty();
    }

    /** One completion attempt; true when price/date was filled. */
    private boolean fillOne(CardEntry c) {
        synchronized (this) {
            if (!needsMeta(c) || priceChecked.contains(c)
                    || !priceCooldownPassed(c))
                return false;
        }
        int result = Scryfall.fillMissingMeta(c);
        synchronized (this) {
            if (result == Scryfall.FILL_FAILED) {
                priceFailedAt.put(priceKey(c), System.currentTimeMillis());
            } else {
                // Filled, or definitively no price: do not ask again
                // this session (the English prices are cached anyway).
                priceChecked.add(c);
                priceFailedAt.remove(priceKey(c));
            }
        }
        return result == Scryfall.FILL_FILLED;
    }

    private String priceKey(CardEntry c) {
        return (c.set + "/" + c.collector).toLowerCase(java.util.Locale.ROOT);
    }

    /** After a failed attempt, wait a minute before retrying that printing. */
    private boolean priceCooldownPassed(CardEntry c) {
        Long failedAt = priceFailedAt.get(priceKey(c));
        return failedAt == null
                || System.currentTimeMillis() - failedAt >= 60_000;
    }

    public double totalValue() {
        double t = 0;
        for (CardEntry c : cards) {
            Double p = c.effectivePrice();
            if (p != null) t += p * c.count;
        }
        return t;
    }

    public int totalCount() {
        int t = 0;
        for (CardEntry c : cards) t += c.count;
        return t;
    }
}
