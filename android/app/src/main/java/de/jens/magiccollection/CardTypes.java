package de.jens.magiccollection;

import java.util.Locale;

/**
 * Primary card type (v1.27, Jens: sort by type + type emblem top
 * left on each card), derived only from the real Scryfall type line
 * stored on the entry (printed_type_line / type_line, German or
 * English). Nothing is guessed: an empty type line is UNKNOWN (no
 * emblem, sorts last in the type order) until the background
 * completion fills it from the English printing of the same edition.
 *
 * Priority for multi-type cards: Planeswalker, then Creature (an
 * Artifact Creature / Enchantment Creature is a creature first),
 * Instant, Sorcery, Battle, Land (an Artifact Land is a land
 * first), Artifact, Enchantment, anything else real (Kindred,
 * Dungeon, Plane …) as OTHER.
 */
public final class CardTypes {
    private CardTypes() {}

    public static final int CREATURE = 0;
    public static final int INSTANT = 1;
    public static final int SORCERY = 2;
    public static final int ARTIFACT = 3;
    public static final int ENCHANTMENT = 4;
    public static final int PLANESWALKER = 5;
    public static final int LAND = 6;
    public static final int BATTLE = 7;
    public static final int OTHER = 8;
    public static final int UNKNOWN = 9;

    /** English type names, indexed by type constant (L10n translates). */
    public static final String[] LABELS = {
            "Creature", "Instant", "Sorcery", "Artifact", "Enchantment",
            "Planeswalker", "Land", "Battle", "Other type", "Unknown type",
    };

    /** Sort rank = the constant order above (Creature first, unknown last). */
    public static int rank(int type) { return type; }

    public static int primaryType(String typeLine) {
        try {
            return primaryTypeChecked(typeLine);
        } catch (Throwable ignored) {
            // A type emblem/sort must never crash the collection.
            return UNKNOWN;
        }
    }

    private static int primaryTypeChecked(String typeLine) {
        if (typeLine == null) return UNKNOWN;
        // First face only for double-faced cards ("Creature — … // Land"),
        // and only the part before the subtype dash.
        String s = typeLine;
        int face = s.indexOf("//");
        if (face >= 0) s = s.substring(0, face);
        int dash = s.indexOf('—');
        if (dash < 0) dash = s.indexOf('–');
        if (dash >= 0) s = s.substring(0, dash);
        s = s.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return UNKNOWN;
        if (s.contains("planeswalker")) return PLANESWALKER;
        if (s.contains("creature") || s.contains("kreatur")) return CREATURE;
        if (s.contains("instant") || s.contains("spontanzauber")) return INSTANT;
        if (s.contains("sorcery") || s.contains("hexerei")) return SORCERY;
        if (s.contains("battle") || s.contains("schlacht")) return BATTLE;
        if (hasWord(s, "land") || s.contains("standardland")) return LAND;
        if (s.contains("artifact") || s.contains("artefakt")) return ARTIFACT;
        if (s.contains("enchantment") || s.contains("verzauberung")) return ENCHANTMENT;
        return OTHER;
    }

    private static boolean hasWord(String s, String word) {
        // Manual word scan instead of a regex split: no pattern that
        // Android's ICU engine could reject at runtime (v1.28).
        int from = 0;
        while (from < s.length()) {
            int at = s.indexOf(word, from);
            if (at < 0) return false;
            boolean leftOk = at == 0
                    || !Character.isLetter(s.charAt(at - 1));
            int end = at + word.length();
            boolean rightOk = end >= s.length()
                    || !Character.isLetter(s.charAt(end));
            if (leftOk && rightOk) return true;
            from = at + 1;
        }
        return false;
    }
}
