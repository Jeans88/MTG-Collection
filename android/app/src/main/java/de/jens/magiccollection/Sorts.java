package de.jens.magiccollection;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Collection sort orders (v1.9), chosen in a bottom-sheet picker instead
 * of cycling on every tap. Pure java.util logic (no Android classes) so
 * the comparators can be unit-tested on the desktop against fixtures.
 *
 * Honest ordering rules: cards without a price always sort last in both
 * price directions (never faked as 0 €), cards whose release date is
 * not loaded yet sort last in both date directions, and every order
 * falls back to name A–Z so equal keys stay stable and predictable.
 */
public final class Sorts {
    private Sorts() {}

    public static final int NEWEST = 0;
    public static final int OLDEST = 1;
    public static final int NAME_ASC = 2;
    public static final int NAME_DESC = 3;
    public static final int PRICE_ASC = 4;
    public static final int PRICE_DESC = 5;
    public static final int RARITY = 6;
    public static final int RELEASE_DESC = 7;
    public static final int RELEASE_ASC = 8;
    public static final int SET = 9;
    public static final int COLOR = 10;
    public static final int MANA_VALUE = 11;
    public static final int COUNT = 12;
    public static final int TYPE = 13; // v1.27: by primary card type

    /** Full labels for the picker sheet, indexed by sort mode. */
    public static final String[] LABELS = {
            "Newest first",
            "Oldest first",
            "Name A–Z",
            "Name Z–A",
            "Price ascending (cheapest first)",
            "Price descending (most expensive first)",
            "Rarity (rarest first)",
            "Release date (newest set first)",
            "Release date (oldest set first)",
            "Set (A–Z)",
            "Color (White, Blue, Black, Red, Green …)",
            "Mana value (lowest first)",
            "Count (most first)",
            "Type (Creature, Instant, Sorcery …)",
    };

    /** Short labels for the sort button (56dp, two lines, autosize). */
    public static final String[] BUTTON_LABELS = {
            "Newest", "Oldest", "Name A–Z", "Name Z–A",
            "Price ↑", "Price ↓", "Rarity",
            "Released ↓", "Released ↑", "Set A–Z",
            "Color", "Mana value", "Count ↓", "Type",
    };

    public static boolean isValid(int mode) {
        return mode >= 0 && mode < LABELS.length;
    }

    private static final Collator DE = Collator.getInstance(Locale.GERMANY);

    private static int byName(CardEntry a, CardEntry b) {
        int r = DE.compare(a.displayName(), b.displayName());
        if (r != 0) return r;
        r = a.set.compareToIgnoreCase(b.set);
        if (r != 0) return r;
        return compareCollector(a.collector, b.collector);
    }

    /** Collector numbers: numeric part first ("9" before "10a" before "★"). */
    static int compareCollector(String a, String b) {
        long na = leadingNumber(a), nb = leadingNumber(b);
        if (na != nb) {
            if (na < 0) return 1;   // no number sorts after numbered
            if (nb < 0) return -1;
            return Long.compare(na, nb);
        }
        return a.compareToIgnoreCase(b);
    }

    private static long leadingNumber(String s) {
        if (s == null) return -1;
        long n = -1;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') break;
            n = (n < 0 ? 0 : n) * 10 + (ch - '0');
        }
        return n;
    }

    /** Rarity rank: mythic > special/bonus > rare > uncommon > common. */
    static int rarityRank(String rarity) {
        switch (rarity == null ? "" : rarity) {
            case "mythic": return 5;
            case "special": case "bonus": return 4;
            case "rare": return 3;
            case "uncommon": return 2;
            case "common": return 1;
            default: return 0;
        }
    }

    /**
     * Mana value from a cost like {2}{R}{R} (=4), {X}{G} (=1, X counts 0),
     * {G/W} (=1), {2/U} (=2), {½} (=0.5). No cost (lands) = 0.
     */
    static double manaValue(String manaCost) {
        if (manaCost == null || manaCost.isEmpty()) return 0;
        double total = 0;
        int i = 0;
        while (i < manaCost.length()) {
            int open = manaCost.indexOf('{', i);
            if (open < 0) break;
            int close = manaCost.indexOf('}', open);
            if (close < 0) break;
            total += symbolValue(manaCost.substring(open + 1, close));
            i = close + 1;
        }
        return total;
    }

    private static double symbolValue(String sym) {
        String s = sym.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || s.equals("X") || s.equals("Y") || s.equals("Z")) return 0;
        if (s.equals("½")) return 0.5;
        int slash = s.indexOf('/');
        if (slash >= 0) {
            // Hybrid: {G/W}=1, {2/U}=2, phyrexian {G/P}=1
            String left = s.substring(0, slash), right = s.substring(slash + 1);
            if (isNumber(left)) return Double.parseDouble(left);
            if (isNumber(right)) return Double.parseDouble(right);
            return 1;
        }
        if (isNumber(s)) return Double.parseDouble(s);
        return 1; // single coloured / snow / etc. pip
    }

    private static boolean isNumber(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++)
            if (!Character.isDigit(s.charAt(i))) return false;
        return true;
    }

    /**
     * Colour order W-U-B-R-G, then multicolour, then colourless
     * (colour identity, so lands sort with their colour).
     */
    static int colorRank(CardEntry c) {
        List<String> colors = c.colorIdentity.isEmpty() ? c.colors : c.colorIdentity;
        if (colors.size() > 1) return 5;
        if (colors.isEmpty()) return 6;
        switch (colors.get(0)) {
            case "W": return 0;
            case "U": return 1;
            case "B": return 2;
            case "R": return 3;
            case "G": return 4;
            default: return 6; // "C" and anything unknown
        }
    }

    private static int byPrice(CardEntry a, CardEntry b, boolean ascending) {
        Double pa = a.effectivePrice(), pb = b.effectivePrice();
        if (pa == null && pb == null) return byName(a, b);
        if (pa == null) return 1;   // no price: last in BOTH directions,
        if (pb == null) return -1;  // never treated as 0 €
        int r = ascending ? Double.compare(pa, pb) : Double.compare(pb, pa);
        return r != 0 ? r : byName(a, b);
    }

    private static int byRelease(CardEntry a, CardEntry b, boolean newestFirst) {
        String da = a.releasedAt == null ? "" : a.releasedAt;
        String db = b.releasedAt == null ? "" : b.releasedAt;
        if (da.isEmpty() && db.isEmpty()) return byName(a, b);
        if (da.isEmpty()) return 1;  // date not loaded yet: last either way
        if (db.isEmpty()) return -1;
        // ISO yyyy-MM-dd compares correctly as text.
        int r = newestFirst ? db.compareTo(da) : da.compareTo(db);
        return r != 0 ? r : byName(a, b);
    }

    public static Comparator<CardEntry> comparator(int mode) {
        switch (mode) {
            case OLDEST:
                return (a, b) -> {
                    int r = Long.compare(a.addedAt, b.addedAt);
                    return r != 0 ? r : byName(a, b);
                };
            case NAME_ASC:
                return Sorts::byName;
            case NAME_DESC:
                return (a, b) -> byName(b, a);
            case PRICE_ASC:
                return (a, b) -> byPrice(a, b, true);
            case PRICE_DESC:
                return (a, b) -> byPrice(a, b, false);
            case RARITY:
                return (a, b) -> {
                    int r = Integer.compare(rarityRank(b.rarity), rarityRank(a.rarity));
                    return r != 0 ? r : byName(a, b);
                };
            case RELEASE_DESC:
                return (a, b) -> byRelease(a, b, true);
            case RELEASE_ASC:
                return (a, b) -> byRelease(a, b, false);
            case SET:
                return (a, b) -> {
                    String sa = a.setName.isEmpty() ? a.set : a.setName;
                    String sb = b.setName.isEmpty() ? b.set : b.setName;
                    int r = DE.compare(sa, sb);
                    if (r != 0) return r;
                    r = compareCollector(a.collector, b.collector);
                    return r != 0 ? r : byName(a, b);
                };
            case COLOR:
                return (a, b) -> {
                    int r = Integer.compare(colorRank(a), colorRank(b));
                    if (r != 0) return r;
                    r = Double.compare(manaValue(a.manaCost), manaValue(b.manaCost));
                    return r != 0 ? r : byName(a, b);
                };
            case MANA_VALUE:
                return (a, b) -> {
                    int r = Double.compare(manaValue(a.manaCost), manaValue(b.manaCost));
                    return r != 0 ? r : byName(a, b);
                };
            case TYPE:
                return (a, b) -> {
                    int ta = CardTypes.primaryType(a.typeLine);
                    int tb = CardTypes.primaryType(b.typeLine);
                    int r = Integer.compare(CardTypes.rank(ta),
                            CardTypes.rank(tb));
                    if (r != 0) return r;
                    // Within one type: full type line groups e.g.
                    // Artifact Creatures together, then name A–Z.
                    // Unknown type (empty type line) stays last.
                    r = DE.compare(a.typeLine == null ? "" : a.typeLine,
                            b.typeLine == null ? "" : b.typeLine);
                    return r != 0 ? r : byName(a, b);
                };
            case COUNT:
                return (a, b) -> {
                    int r = Integer.compare(b.count, a.count);
                    return r != 0 ? r : byName(a, b);
                };
            case NEWEST:
            default:
                return (a, b) -> {
                    int r = Long.compare(b.addedAt, a.addedAt);
                    return r != 0 ? r : byName(a, b);
                };
        }
    }
}
