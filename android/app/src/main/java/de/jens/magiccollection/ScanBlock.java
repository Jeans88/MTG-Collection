package de.jens.magiccollection;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persisted same-card scan block (v1.17, Jens' hard rule): the last card
 * added by scanning (name + set + collector number) can never be scanned
 * twice in a row — not after taking it out, not after closing the
 * scanner, not after restarting the app. The block is replaced when a
 * different card is scanned, and cleared when Jens adds a card manually
 * outside the scanner (search or detail "+"), because that explicit
 * manual add breaks the scan sequence.
 *
 * Foil does not distinguish: the scanner cannot see whether a copy is
 * foil, so the same printing is blocked regardless of foil status. A
 * foil copy is added manually (search/detail + foil switch), which also
 * clears the block. The foil flag of the scanned copy is stored for
 * completeness but never used to let a repeat scan through.
 */
public final class ScanBlock {
    private static final String PREFS = "scan_block";

    private ScanBlock() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Remember the just-scanned card. commit(): survives process death. */
    public static void save(Context ctx, CardEntry c) {
        if (c == null) return;
        prefs(ctx).edit()
                .putString("id", c.id)
                .putString("name", c.displayName())
                .putString("englishName", c.englishName)
                .putString("set", c.set)
                .putString("collector", c.collector)
                .putString("lang", c.lang == null ? "" : c.lang)
                .putBoolean("foil", c.foil)
                .commit();
    }

    /** The blocked last-scanned card, or null when no block is stored. */
    public static ScanLogic.Verified load(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String set = p.getString("set", "");
        String collector = p.getString("collector", "");
        if (set == null || set.isEmpty()
                || collector == null || collector.isEmpty()) return null;
        return new ScanLogic.Verified(
                p.getString("id", ""), p.getString("name", ""),
                p.getString("englishName", ""), set, collector, null,
                p.getString("lang", ""));
    }

    /** Manual add outside the scanner releases the block. */
    public static void clear(Context ctx) {
        prefs(ctx).edit().clear().commit();
    }
}
