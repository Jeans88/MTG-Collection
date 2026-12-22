package de.jens.magiccollection;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure scan decision logic (no Android dependencies, desktop-testable):
 * OCR candidate extraction, name/edition verification thresholds and the
 * continuous-scan state machine.
 *
 * Rules (Jens, 20.12.2026): camera starts once, hold a card in -> it is
 * added automatically with tone/animation, hold the next card straight in
 * (direct swap, no empty frame in between) -> added immediately.
 * Accuracy before speed, hard since 1.16: exactly one add per card
 * episode (one-time token), auto-add only on consistent repeated
 * evidence (decide()), otherwise keep trying or offer a tap-to-confirm
 * selection — never guess a card, never stall silently.
 * Hard rule since 1.17 (Jens' 1.16 test: right card recognised but not
 * logged, and the same card still added twice in a row): the same card
 * (name + set + collector number; foil does not distinguish, the scanner
 * cannot see foil) can never be scanned twice in a row. The last scanned
 * card stays blocked across removal, scanner restarts and app restarts
 * (persisted by the activity) until a different card is added by scan
 * or the user adds a card manually outside the scanner (search/detail),
 * which clears the block. A blocked repeat shows "Gleiche Karte wie
 * zuletzt – gesperrt", plays no add tone and changes no count.
 *
 * v1.18 (Jens' Monkey Cage test, 21.12.2026: English card J22 787,
 * name read surely, number read as "J22 2", 70 attempts, selection in
 * German): a sure name with a wrong set+number combination no longer
 * retries the identical reading endlessly. All printings of the sure
 * name are judged with the read set (or collector number) as a hint
 * plus artwork/number similarity: a unique edition in the read set is
 * auto-added, otherwise the selection is shown once and the scanner
 * stays quiet for that reading until the reading/card changes or
 * Jens taps manually. The read name determines the language
 * (Monkey Cage = en, Affenkäfig = de; the printed DE/EN code breaks
 * ties when both names are identical): selection and stored card use
 * that language. The same-card block ignores language.
 */
public final class ScanLogic {
    private ScanLogic() {}

    // ---------- OCR lines ----------
    public static class Line {
        public final String text;
        public final int left, top, width, height;
        public final float confidence; // ML Kit line confidence, 0 = unknown
        public Line(String text, int left, int top, int width, int height) {
            this(text, left, top, width, height, 0f);
        }
        public Line(String text, int left, int top, int width, int height,
                    float confidence) {
            this.text = text; this.left = left; this.top = top;
            this.width = width; this.height = height;
            this.confidence = confidence;
        }
    }

    public static class Candidate {
        public String name;       // cleaned OCR name, may be null
        public String set;        // upper-case set code, may be null
        public String collector;  // normalised collector number, may be null
        public float nameConfidence;    // ML Kit confidence of the name line
        public float editionConfidence; // ML Kit confidence of the bottom line
        public double sharpness;        // Laplacian variance of the frame
        public long artHash;            // dHash of the artwork region
        public boolean hasArtHash;
        public String langCode;         // printed DE/EN code, may be null

        public boolean hasEdition() { return set != null && collector != null; }
        public String key() {
            return hasEdition() ? "set:" + set + "/" + collector
                    : "name:" + normalize(name == null ? "" : name);
        }
        public String describe() {
            if (name != null && hasEdition()) return name + " (" + set + " " + collector + ")";
            return name != null ? name : set + " " + collector;
        }
        Candidate copy() {
            Candidate c = new Candidate();
            c.name = name; c.set = set; c.collector = collector;
            c.nameConfidence = nameConfidence;
            c.editionConfidence = editionConfidence;
            c.sharpness = sharpness; c.artHash = artHash; c.hasArtHash = hasArtHash;
            c.langCode = langCode;
            return c;
        }
    }

    /** A printing verified against Scryfall; payload carries the CardEntry. */
    public static class Verified {
        public final String id, name, englishName, set, collector;
        /** Language of this printing / desired language ("de"/"en"/""). */
        public final String lang;
        public final Object payload;
        public Verified(String id, String name, String englishName,
                        String set, String collector, Object payload) {
            this(id, name, englishName, set, collector, payload, "");
        }
        public Verified(String id, String name, String englishName,
                        String set, String collector, Object payload,
                        String lang) {
            this.id = id; this.name = name; this.englishName = englishName;
            this.set = set; this.collector = collector; this.payload = payload;
            this.lang = lang == null ? "" : lang;
        }
    }

    // ---------- extraction ----------
    private static final Set<String> NOT_A_SET = new HashSet<>();
    static {
        String[] words = {"DE", "EN", "FR", "IT", "ES", "PT", "JA", "KO", "RU",
                "ZHS", "ZHT", "TM", "WOTC", "LLC", "INC", "THE", "AND", "FOR",
                "ART", "ILLUS", "MAGIC", "GATHERING", "HASBRO", "WIZARDS",
                "COAST", "RESERVED", "RIGHTS", "COPYRIGHT"};
        for (String w : words) NOT_A_SET.add(w);
    }

    /**
     * Extract name (largest line in the upper quarter) and set + collector
     * (bottom strip) from OCR lines of the upright card crop.
     */
    public static Candidate extract(List<Line> lines, int w, int h) {
        if (lines == null || lines.isEmpty() || h <= 0) return null;
        Candidate cand = new Candidate();

        Line bestName = null;
        for (Line line : lines) {
            String t = line.text == null ? "" : line.text.trim();
            if (line.top > h * 0.26f) continue;
            if (line.height < h * 0.016f) continue;
            if (t.replaceAll("[^\\p{L}]", "").length() < 3) continue;
            // The card name is the largest type on the card; prefer height,
            // break near-ties towards the topmost line.
            if (bestName == null
                    || line.height > bestName.height * 1.15f
                    || (line.height >= bestName.height * 0.87f && line.top < bestName.top))
                bestName = line;
        }
        if (bestName != null) {
            String cleaned = cleanName(bestName.text);
            if (cleaned.length() >= 3) {
                cand.name = cleaned;
                cand.nameConfidence = bestName.confidence;
            }
        }

        Pattern slashCollector = Pattern.compile("([0-9]{1,4}[A-Z]?)\\s*/\\s*[0-9]{1,4}");
        Pattern starCollector = Pattern.compile("[\\u2605*]\\s*([0-9]{1,4}[A-Z]?)\\b");
        Pattern leadCollector = Pattern.compile("^\\s*([0-9]{1,4}[A-Z]?)\\s+(R|U|C|M|S|T)\\b");
        String bestSet = null;
        int bestSetScore = -1;
        for (Line line : lines) {
            if (line.top < h * 0.66f || line.text == null) continue;
            String raw = line.text;
            // Collector search on a digit-confusion-normalised copy:
            // OCR often reads 0 as O/Q and 1 as I/L in the tiny bottom text.
            String digits = raw.toUpperCase(Locale.ROOT)
                    .replace('O', '0').replace('Q', '0')
                    .replace('I', '1').replace('L', '1');
            if (cand.collector == null) {
                Matcher m = slashCollector.matcher(digits);
                if (m.find()) cand.collector = normaliseCollector(m.group(1));
                else {
                    m = starCollector.matcher(digits);
                    if (m.find()) cand.collector = normaliseCollector(m.group(1));
                    else {
                        m = leadCollector.matcher(digits);
                        if (m.find()) cand.collector = normaliseCollector(m.group(1));
                    }
                }
            }
            // Set code: token that was printed in capitals (artist names are
            // mixed case and must not become a set code), or a token next to
            // the language code / bullet even if OCR lower-cased it.
            String[] tokens = raw.split("[^\\p{L}\\p{N}]+");
            boolean hasLang = false, hasBullet = raw.contains("\u2022") || raw.contains("\u00B7");
            for (String tok : tokens) {
                String up = tok.toUpperCase(Locale.ROOT);
                if (up.equals("DE") || up.equals("EN")) {
                    hasLang = true;
                    // Printed language code next to the set code: only a
                    // tie-breaker for identical de/en names (v1.18).
                    if (cand.langCode == null)
                        cand.langCode = up.toLowerCase(Locale.ROOT);
                }
            }
            for (int i = 0; i < tokens.length; i++) {
                String tok = tokens[i];
                String up = tok.toUpperCase(Locale.ROOT);
                if (up.length() < 3 || up.length() > 5) continue;
                if (!up.matches("[A-Z][A-Z0-9]{2,4}")) continue;
                if (NOT_A_SET.contains(up)) continue;
                boolean printedCaps = tok.equals(up);
                boolean nearLang = hasLang && (i == 0 || tokens.length <= 3);
                if (!printedCaps && !nearLang && !hasBullet) continue;
                int score = (hasLang ? 3 : 0) + (hasBullet ? 2 : 0)
                        + (printedCaps ? 1 : 0) + (line.top > h * 0.85f ? 1 : 0);
                if (score > bestSetScore) {
                    bestSetScore = score; bestSet = up;
                    cand.editionConfidence = line.confidence;
                }
            }
        }
        cand.set = bestSet;
        if (cand.name == null && !cand.hasEdition()) return null;
        return cand;
    }

    public static String normaliseCollector(String raw) {
        if (raw == null) return null;
        String c = raw.trim().toLowerCase(Locale.ROOT).replaceFirst("^0+(?!$)", "");
        return c.isEmpty() ? null : c;
    }

    public static String cleanName(String raw) {
        if (raw == null) return "";
        String t = raw.replaceAll("[^\\p{L}\\p{N} '\\-,:]", " ").trim();
        t = t.replaceAll("\\s+", " ");
        // Drop trailing mana-cost garbage OCR picked up next to the name:
        // single letters, pure numbers and cost tokens like "1R" or "2U".
        String[] parts = t.split(" ");
        int end = parts.length;
        while (end > 1) {
            String last = parts[end - 1];
            if (last.length() == 1 || last.matches("[0-9]+")
                    || last.matches("[0-9]*[WUBRGCXYZwubrgcxyz]")) end--;
            else break;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) sb.append(' ');
            sb.append(parts[i]);
        }
        return sb.toString().replaceAll("^[\\-,:']+|[\\-,:']+$", "").trim();
    }

    // ---------- name matching ----------
    public static String normalize(String s) {
        if (s == null) return "";
        String n = s.toLowerCase(Locale.ROOT).replace("\u00DF", "ss");
        n = Normalizer.normalize(n, Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]", "");
    }

    public static double similarity(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1;
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++)
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1),
                        d[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
        int max = Math.max(a.length(), b.length());
        return 1.0 - (double) d[a.length()][b.length()] / max;
    }

    /** Best similarity of the OCR name against printed + English name. */
    public static double nameSimilarity(String ocrName, String printed, String english) {
        if (ocrName == null) return 0;
        String a = normalize(ocrName);
        double best = 0;
        for (String candidate : new String[]{printed, english}) {
            if (candidate == null) continue;
            String b = normalize(candidate);
            if (b.isEmpty()) continue;
            best = Math.max(best, similarity(a, b));
            // Double-faced cards: OCR reads one face, Scryfall joins both.
            for (String face : candidate.split("//"))
                best = Math.max(best, similarity(a, normalize(face)));
        }
        return best;
    }

    // ---------- strict verification decision (v1.16) ----------
    /**
     * Auto-add gate after Jens' 1.15 device test (first card added three
     * times instantly, then two wrong cards). The old paths each guessed
     * in a different way: an edition reading was accepted with name
     * similarity 0.75 (a misread bottom line pointing at a real other
     * printing won), the best-of vote combined name/set/collector from
     * different frames into a card that was never read that way, the
     * correction accepted any collector number read in any single frame
     * with name similarity 0.90 and picked the best score without a
     * uniqueness margin, and the forced exact-name/artwork fallbacks
     * added a printing even against a consistently read edition.
     *
     * Now a printing is auto-added only with consistent, repeated
     * evidence from the episode readings themselves, and only when it is
     * the single qualifier:
     *  T1 edition+name read together in >=2 frames (name exact in >=1,
     *     or near-exact >=0.95 in >=2);
     *  T1b one clear frame (exact name + exact edition together) plus
     *     exact name in >=3 frames and the set in >=2, when no other
     *     printing matches any read edition exactly and no dominant
     *     reading contradicts it — clear and unique needs fewer frames;
     *  T3 correction of exactly one field: name exact in >=2 frames, the
     *     other field read consistently (>=3, >=60 %) and the misread
     *     field's dominant reading within edit distance 1 of the
     *     printing. The correct field may also have been read sometimes
     *     (v1.16 required collectorFrames==0 / setFrames==0, so a table
     *     reading that mixed the correct number once with a dominant
     *     misread fell between all tiers and was never logged; if a
     *     neighbouring printing fits the correction too, both qualify
     *     and the user gets a selection instead of a guess);
     *  T4 artwork: name exact in >=2 frames, hash distance <=12 with
     *     >=10 margin over the next exact-name printing, plus a matching
     *     or near-matching set/collector fact;
     *  T5 proven single printing of an exact name (search total == 1),
     *     name exact in >=2 frames, no consistent contradicting edition;
     *  T6 sure name (>=3 exact) + wrong set/number combination
     *     (v1.18, Monkey Cage read as J22 2 instead of J22 787): the
     *     consistently read set is a hint — if exactly one exact-name
     *     printing exists in that set and no other exact-name printing
     *     matches the read collector number, that edition is unique
     *     and added (symmetrically for a unique collector number with
     *     a misread set). If the read edition is a real printing of a
     *     different card (name/edition contradiction), artwork must
     *     confirm the held card first — otherwise a sure name must
     *     not override a consistently read real edition. Anything
     *     not unique/confirmed goes to the one-time selection.
     * Language (v1.18): de/en variants of one edition collapse into
     * one gate candidate; the read name picks the language (exact
     * printed name = de, exact English name = en, printed DE/EN code
     * breaks identical-name ties, German is the legacy default).
     * Anything else is AMBIGUOUS (exact- or near-name printings offered
     * for the user to tap) or REJECT (keep trying). Speed never buys a
     * guess: lieber nicht erkennen als falsch hinzufügen — but a clear
     * reading is logged, and an unclear one always surfaces a selection
     * or a concrete reason, never silent nothing (v1.17).
     */
    public static class Decision {
        public enum Kind { ADD, AMBIGUOUS, REJECT }
        public final Kind kind;
        public final Verified verified;          // ADD only
        public final List<Verified> candidates;  // AMBIGUOUS: tap-to-confirm
        public final String reason;              // concrete, for status/diagnose
        public final String addReason;           // ADD: which evidence won
        public final String lang;                // resolved language de/en
        public Decision(Kind k, Verified v, List<Verified> c, String r, String a) {
            this(k, v, c, r, a, v == null ? "" : v.lang);
        }
        public Decision(Kind k, Verified v, List<Verified> c, String r,
                        String a, String lang) {
            kind = k; verified = v; candidates = c; reason = r; addReason = a;
            this.lang = lang == null ? "" : lang;
        }
    }

    private static class Evidence {
        Verified card;                 // variant in the resolved language
        List<Verified> variants;       // de/en variants of this edition
        String printedName, englishName, lang, displayName;
        int nameExact, nameNear, nameGood;
        double nameBest;
        int editionFrames, editionNameFrames, editionExactNameFrames;
        int setFrames, collectorFrames;
        String tier; // qualifying tier label, null = not qualified
    }

    public static boolean nameExact(String ocr, Verified v) {
        return ocr != null && v != null
                && nameSimilarity(ocr, v.name, v.englishName) >= 0.999;
    }

    static int editDistance(String a, String b) {
        if (a == null || b == null) return 99;
        a = a.toUpperCase(Locale.ROOT); b = b.toUpperCase(Locale.ROOT);
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++)
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1),
                        d[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
        return d[a.length()][b.length()];
    }

    private static String dominantField(List<Candidate> readings, boolean setField,
                                        int[] countOut) {
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        int total = 0;
        for (Candidate r : readings) {
            String v = setField ? r.set : r.collector;
            if (v == null) continue;
            v = setField ? v.toUpperCase(Locale.ROOT) : normaliseCollector(v);
            Integer n = counts.get(v);
            counts.put(v, n == null ? 1 : n + 1);
            total++;
        }
        String best = null; int bestN = 0;
        for (java.util.Map.Entry<String, Integer> e : counts.entrySet())
            if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        countOut[0] = bestN; countOut[1] = total;
        return best;
    }

    /**
     * Language of the physical card from the readings (v1.18): an exact
     * printed (German) name votes de, an exact English name votes en
     * (Monkey Cage vs Affenkäfig); near readings vote for the closer
     * side; the printed DE/EN code is a weaker vote and decides when
     * both names are identical. No vote = German (legacy default).
     */
    static String resolveLang(List<Candidate> readings, String printed,
                              String english) {
        int de = 0, en = 0;
        boolean sameName = normalize(printed == null ? "" : printed)
                .equals(normalize(english == null ? "" : english));
        for (Candidate r : readings) {
            if (r.langCode != null) {
                if (r.langCode.equals("de")) de++;
                else if (r.langCode.equals("en")) en++;
            }
            if (r.name == null || sameName) continue;
            double simDe = nameSimilarity(r.name, printed, null);
            double simEn = nameSimilarity(r.name, english, null);
            if (simDe >= 0.999 && simEn < 0.999) de += 3;
            else if (simEn >= 0.999 && simDe < 0.999) en += 3;
            else if (simDe - simEn >= 0.08) de++;
            else if (simEn - simDe >= 0.08) en++;
        }
        return en > de ? "en" : "de";
    }

    private static Integer artDistance(Evidence ev,
                                       java.util.Map<String, Integer> map) {
        if (map == null) return null;
        Integer best = null;
        for (Verified v : ev.variants) {
            Integer d = map.get(v.id);
            if (d != null && (best == null || d < best)) best = d;
        }
        return best;
    }

    /**
     * Decide from the episode readings and the fetched printings.
     * editionCards: printings for the distinct edition readings;
     * nameCards: printings from the name search; byName: fuzzy/exact name
     * hit (may be null); artDistances: printing id -> dHash distance for
     * exact-name printings (forced/manual attempt only, may be null);
     * exactNameTotal: proven number of printings of the exact English
     * name, -1 = unknown.
     */
    public static Decision decide(List<Candidate> readings,
                                  List<Verified> editionCards,
                                  List<Verified> nameCards,
                                  Verified byName,
                                  java.util.Map<String, Integer> artDistances,
                                  boolean forced, boolean manual,
                                  int exactNameTotal) {
        if (readings == null || readings.isEmpty())
            return new Decision(Decision.Kind.REJECT, null, null,
                    "no reading", null);
        // Universe grouped by edition (set+collector): the German and
        // English printing of one edition are one gate candidate, with
        // the language resolved from the readings (v1.18) — the old
        // German-first dedupe logged an English Monkey Cage as the
        // German Affenkäfig.
        java.util.Map<String, List<Verified>> groups =
                new java.util.LinkedHashMap<>();
        List<List<Verified>> sources = new ArrayList<>();
        if (editionCards != null) sources.add(editionCards);
        if (nameCards != null) sources.add(nameCards);
        if (byName != null) {
            List<Verified> one = new ArrayList<>(); one.add(byName);
            sources.add(one);
        }
        for (List<Verified> src : sources)
            for (Verified v : src) {
                if (v == null || v.set == null || v.collector == null) continue;
                String k = v.set.toUpperCase(Locale.ROOT) + "/"
                        + normaliseCollector(v.collector);
                List<Verified> g = groups.get(k);
                if (g == null) { g = new ArrayList<>(); groups.put(k, g); }
                boolean dup = false;
                for (Verified e : g)
                    if (e.id != null && e.id.equals(v.id)) dup = true;
                if (!dup) g.add(v);
            }

        int[] domSetCount = new int[2], domColCount = new int[2];
        String domSet = dominantField(readings, true, domSetCount);
        String domCol = dominantField(readings, false, domColCount);
        boolean domSetStrong = domSet != null && domSetCount[0] >= 3
                && domSetCount[0] >= domSetCount[1] * 0.6;
        boolean domColStrong = domCol != null && domColCount[0] >= 3
                && domColCount[0] >= domColCount[1] * 0.6;
        // Dominant edition (set+collector together) and its printing.
        java.util.Map<String, Integer> edCounts = new java.util.HashMap<>();
        int edTotal = 0;
        for (Candidate r : readings) {
            if (!r.hasEdition()) continue;
            String k = r.set.toUpperCase(Locale.ROOT) + "/"
                    + normaliseCollector(r.collector);
            Integer n = edCounts.get(k);
            edCounts.put(k, n == null ? 1 : n + 1);
            edTotal++;
        }
        String domEdition = null; int domEditionN = 0;
        for (java.util.Map.Entry<String, Integer> e : edCounts.entrySet())
            if (e.getValue() > domEditionN) { domEditionN = e.getValue(); domEdition = e.getKey(); }
        boolean domEditionStrong = domEdition != null && domEditionN >= 3
                && domEditionN >= edTotal * 0.6;

        List<Evidence> evidences = new ArrayList<>();
        for (List<Verified> variants : groups.values()) {
            Evidence ev = new Evidence();
            ev.variants = variants;
            Verified deVar = null, enVar = null;
            for (Verified v : variants) {
                if ("de".equals(v.lang) && deVar == null) deVar = v;
                if ("en".equals(v.lang) && enVar == null) enVar = v;
            }
            ev.englishName = enVar != null ? enVar.name
                    : variants.get(0).englishName;
            if (ev.englishName == null || ev.englishName.isEmpty())
                ev.englishName = variants.get(0).name;
            ev.printedName = deVar != null ? deVar.name : ev.englishName;
            ev.lang = resolveLang(readings, ev.printedName, ev.englishName);
            Verified picked = "en".equals(ev.lang) ? enVar : deVar;
            if (picked == null) picked = variants.get(0);
            ev.displayName = "en".equals(ev.lang)
                    ? ev.englishName : ev.printedName;
            // Wrapper carries the desired language + display name even
            // when only the other variant was fetched; the activity
            // materialises that language printing before storing.
            ev.card = new Verified(picked.id, ev.displayName,
                    ev.englishName, picked.set, picked.collector,
                    picked.payload, ev.lang);
            Verified v = ev.card;
            for (Candidate r : readings) {
                double sim = r.name == null ? 0
                        : nameSimilarity(r.name, ev.printedName,
                                ev.englishName);
                if (sim > ev.nameBest) ev.nameBest = sim;
                boolean exact = sim >= 0.999;
                if (exact) ev.nameExact++;
                if (sim >= 0.95) ev.nameNear++;
                if (sim >= 0.90) ev.nameGood++;
                boolean setEq = r.set != null && r.set.equalsIgnoreCase(v.set);
                boolean colEq = r.collector != null
                        && normaliseCollector(r.collector)
                                .equals(normaliseCollector(v.collector));
                if (setEq) ev.setFrames++;
                if (colEq) ev.collectorFrames++;
                if (setEq && colEq) {
                    ev.editionFrames++;
                    if (sim >= 0.90) ev.editionNameFrames++;
                    if (exact) ev.editionExactNameFrames++;
                }
            }
            evidences.add(ev);
        }
        // The printing the dominant edition reading points at, if fetched:
        // if its name also matches exactly, correction/artwork/name
        // fallbacks for a different printing are vetoed — name and a
        // consistently read edition then genuinely identify that card.
        Evidence domEditionEv = null;
        if (domEditionStrong) {
            for (Evidence ev : evidences) {
                String k = ev.card.set.toUpperCase(Locale.ROOT) + "/"
                        + normaliseCollector(ev.card.collector);
                if (k.equals(domEdition)) { domEditionEv = ev; break; }
            }
        }
        boolean domEditionNameMatches = domEditionEv != null
                && domEditionEv.nameExact >= 2;

        // Artwork margin among exact-name printings with a distance.
        Integer bestArt = null, secondArt = null;
        String bestArtId = null;
        if (artDistances != null) {
            for (Evidence ev : evidences) {
                if (ev.nameExact < 1) continue;
                Integer d = artDistance(ev, artDistances);
                if (d == null) continue;
                if (bestArt == null || d < bestArt) {
                    secondArt = bestArt; bestArt = d; bestArtId = ev.card.id;
                } else if (secondArt == null || d < secondArt) secondArt = d;
            }
        }

        int editionExactCandidates = 0;
        for (Evidence ev : evidences)
            if (ev.editionExactNameFrames >= 1) editionExactCandidates++;
        boolean domEditionOther = domEditionStrong && domEditionEv != null
                && domEditionEv.nameExact < 2;
        List<Evidence> qualifiers = new ArrayList<>();
        for (Evidence ev : evidences) {
            Verified v = ev.card;
            Integer evArt = artDistance(ev, artDistances);
            // Same artwork shifted/relit measured 7-14, de/en of one
            // edition 6, a different card 30-40 (Monkey Cage vs
            // Angelic Cub 38): 18 confirms without guessing.
            boolean artConfirms = evArt != null && evArt <= 18;
            boolean isDomEdition = domEditionEv != null
                    && v.id.equals(domEditionEv.card.id);
            boolean fallbackVetoed = domEditionNameMatches && !isDomEdition;
            if (ev.editionNameFrames >= 2
                    && (ev.nameExact >= 1 || ev.nameNear >= 2)) {
                ev.tier = "Edition+Name " + ev.editionNameFrames + "× read";
            } else if (ev.editionExactNameFrames >= 1 && ev.nameExact >= 3
                    && ev.setFrames >= 2 && editionExactCandidates == 1
                    && !(domColStrong && editDistance(domCol, v.collector) > 1)
                    && !(domSetStrong && !domSet.equalsIgnoreCase(v.set)
                            && editDistance(domSet, v.set) > 1)) {
                ev.tier = "Edition+Name read exactly, name "
                        + ev.nameExact + "× confirmed";
            } else if (!fallbackVetoed && ev.nameExact >= 2 && domSetStrong
                    && domSet.equalsIgnoreCase(v.set)
                    && domColStrong && editDistance(domCol, v.collector) <= 1) {
                ev.tier = normaliseCollector(domCol)
                        .equals(normaliseCollector(v.collector))
                        ? "Name exact + edition " + v.set + " " + v.collector
                                + ", dominant reading"
                        : "Name exact + set " + v.set
                                + ", number corrected (" + domCol + "→"
                                + v.collector + ")";
            } else if (!fallbackVetoed && ev.nameExact >= 2 && domColStrong
                    && normaliseCollector(domCol)
                            .equals(normaliseCollector(v.collector))
                    && domSetStrong
                    && editDistance(domSet, v.set) <= 1) {
                ev.tier = domSet.equalsIgnoreCase(v.set)
                        ? "Name exact + edition " + v.set + " " + v.collector
                                + ", dominant reading"
                        : "Name exact + number " + v.collector
                                + ", set corrected (" + domSet + "→" + v.set + ")";
            } else if (!fallbackVetoed && ev.nameExact >= 2
                    && bestArtId != null && bestArtId.equals(v.id)
                    && bestArt != null && bestArt <= 12
                    && (secondArt == null || secondArt - bestArt >= 10)
                    && (ev.setFrames >= 2 || ev.collectorFrames >= 2
                        || (domSetStrong && editDistance(domSet, v.set) <= 1)
                        || (domColStrong && editDistance(domCol, v.collector) <= 1))) {
                ev.tier = "Name exact + artwork distance " + bestArt;
            } else if (!fallbackVetoed && ev.nameExact >= 3 && domSetStrong
                    && domSet.equalsIgnoreCase(v.set)
                    && exactNameInSet(evidences, domSet) == 1
                    && (!domEditionOther || artConfirms)
                    && !(domColStrong
                        && exactNameWithCollector(evidences, domCol, ev) > 0)) {
                // T6 set hint (v1.18): sure name, set read consistently,
                // exactly one printing of this name in that set — the
                // number may be read completely wrong (787 as "2").
                ev.tier = "Name certain (" + ev.lang + ") + set " + v.set
                        + " unique"
                        + (domEditionOther ? " + artwork distance " + evArt : "")
                        + (domCol != null && !normaliseCollector(domCol)
                                .equals(normaliseCollector(v.collector))
                            ? ", number misread (" + domCol + "→"
                                    + v.collector + ")" : "");
            } else if (!fallbackVetoed && ev.nameExact >= 3 && domColStrong
                    && normaliseCollector(domCol)
                            .equals(normaliseCollector(v.collector))
                    && exactNameWithCollector(evidences, domCol, null) == 1
                    && (!domEditionOther || artConfirms)
                    && !(domSetStrong
                        && exactNameInSetExcept(evidences, domSet, ev) > 0)) {
                // T6 collector hint: unique number, set misread far.
                ev.tier = "Name certain (" + ev.lang + ") + number "
                        + v.collector + " unique"
                        + (domSet != null && !domSet.equalsIgnoreCase(v.set)
                            ? ", set misread (" + domSet + "→" + v.set + ")"
                            : "");
            } else if (!fallbackVetoed && exactNameTotal == 1
                    && ev.nameExact >= 2
                    && !(domEditionStrong && !isDomEdition)) {
                ev.tier = "Name exact, only edition";
            }
            if (ev.tier != null) qualifiers.add(ev);
        }
        if (qualifiers.size() == 1) {
            Evidence ev = qualifiers.get(0);
            return new Decision(Decision.Kind.ADD, ev.card, null,
                    ev.tier, ev.tier, ev.lang);
        }

        // No (unique) qualifier: offer exact- or near-name printings for
        // a tap, never guess. v1.16 offered only exact-name printings,
        // so a consistently near-read name (one letter off) with a
        // misread, nonexistent edition produced no selection at all and
        // the scan stalled silently. Edition-only episodes offer the
        // dominant edition's printing the same way.
        List<Evidence> offer = new ArrayList<>();
        boolean exactOffer = false;
        for (Evidence ev : evidences) {
            if (ev.nameExact >= 1) exactOffer = true;
            if (ev.nameExact >= 1 || ev.nameNear >= 2
                    || (ev.nameGood >= 3 && ev.nameBest >= 0.90))
                offer.add(ev);
        }
        if (!exactOffer && domEditionEv != null && domEditionStrong
                && !offer.contains(domEditionEv))
            offer.add(domEditionEv);
        offer.sort((a, b) -> {
            int sa = a.editionFrames * 4 + a.setFrames + a.collectorFrames
                    + a.nameExact * 3 + a.nameNear
                    + (domSetStrong && domSet.equalsIgnoreCase(a.card.set) ? 5 : 0)
                    + (domColStrong && normaliseCollector(domCol)
                            .equals(normaliseCollector(a.card.collector)) ? 5 : 0);
            int sb = b.editionFrames * 4 + b.setFrames + b.collectorFrames
                    + b.nameExact * 3 + b.nameNear
                    + (domSetStrong && domSet.equalsIgnoreCase(b.card.set) ? 5 : 0)
                    + (domColStrong && normaliseCollector(domCol)
                            .equals(normaliseCollector(b.card.collector)) ? 5 : 0);
            if (sa != sb) return sb - sa;
            Integer da = artDistance(a, artDistances);
            Integer db = artDistance(b, artDistances);
            if (da != null && db != null) return da - db;
            return 0;
        });
        List<Verified> candidates = new ArrayList<>();
        for (Evidence ev : offer) {
            if (candidates.size() >= 6) break;
            candidates.add(ev.card);
        }
        String read = describeReadings(readings, domSet, domCol);
        String reason;
        if (qualifiers.size() > 1)
            reason = "several editions match " + read + " – selection needed";
        else if (!candidates.isEmpty())
            reason = (exactOffer ? "Name certain" : "Name similar")
                    + (offer.isEmpty() ? "" : " (" + offer.get(0).lang + ")")
                    + ", edition not unique (" + read + ")";
        else if (domEditionStrong && domEditionEv != null)
            reason = "Edition " + domEdition.replace("/", " ") + " is “"
                    + domEditionEv.displayName + "”, name does not match it";
        else
            reason = "not read with certainty yet (" + read + ")";
        String offerLang = offer.isEmpty() ? "" : offer.get(0).lang;
        if (!candidates.isEmpty() && (forced || manual || qualifiers.size() > 1))
            return new Decision(Decision.Kind.AMBIGUOUS, null, candidates,
                    reason, null, offerLang);
        return new Decision(Decision.Kind.REJECT, null,
                candidates.isEmpty() ? null : candidates, reason, null,
                offerLang);
    }

    /** Exact-name printings in a set (T6 uniqueness). */
    private static int exactNameInSet(List<Evidence> evidences, String set) {
        int n = 0;
        for (Evidence ev : evidences)
            if (ev.nameExact >= 2 && set.equalsIgnoreCase(ev.card.set)) n++;
        return n;
    }

    private static int exactNameInSetExcept(List<Evidence> evidences,
                                            String set, Evidence except) {
        int n = 0;
        for (Evidence ev : evidences)
            if (ev != except && ev.nameExact >= 2
                    && set.equalsIgnoreCase(ev.card.set)) n++;
        return n;
    }

    /** Exact-name printings with a collector number (T6 uniqueness). */
    private static int exactNameWithCollector(List<Evidence> evidences,
                                              String collector,
                                              Evidence except) {
        int n = 0;
        for (Evidence ev : evidences)
            if (ev != except && ev.nameExact >= 2
                    && normaliseCollector(collector)
                            .equals(normaliseCollector(ev.card.collector)))
                n++;
        return n;
    }

    private static String describeReadings(List<Candidate> readings,
                                           String domSet, String domCol) {
        String name = majorityName(readings);
        StringBuilder sb = new StringBuilder();
        sb.append(name == null ? "Name?" : "“" + name + "”");
        if (domSet != null || domCol != null)
            sb.append(", read ")
              .append(domSet == null ? "?" : domSet).append(" ")
              .append(domCol == null ? "?" : domCol);
        return sb.toString();
    }

    /** Most-read name of an episode (search query only, never a claim). */
    public static String majorityName(List<Candidate> readings) {
        if (readings == null) return null;
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        java.util.Map<String, String> variant = new java.util.HashMap<>();
        for (Candidate r : readings) {
            if (r.name == null) continue;
            String k = normalize(r.name);
            Integer n = counts.get(k);
            counts.put(k, n == null ? 1 : n + 1);
            String v = variant.get(k);
            if (v == null || r.name.length() > v.length()) variant.put(k, r.name);
        }
        String best = null; int bestN = -1;
        for (java.util.Map.Entry<String, Integer> e : counts.entrySet())
            if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        return best == null ? null : variant.get(best);
    }

    /**
     * Most frequent complete reading (name+set+collector as read in one
     * frame, ties towards the latest). Replaces the old per-field vote,
     * which could combine fields from different frames into a card that
     * was never read that way (v1.16).
     */
    public static Candidate modalCandidate(List<Candidate> readings) {
        if (readings == null || readings.isEmpty()) return null;
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        Candidate best = null; int bestN = -1;
        for (Candidate r : readings) {
            String k = normalize(r.name == null ? "" : r.name) + "|"
                    + (r.set == null ? "" : r.set.toUpperCase(Locale.ROOT)) + "|"
                    + (r.collector == null ? "" : normaliseCollector(r.collector));
            Integer n = counts.get(k);
            n = n == null ? 1 : n + 1;
            counts.put(k, n);
            if (n >= bestN) { bestN = n; best = r; }
        }
        Candidate out = best.copy();
        // Sharpest artwork hash of the episode for the artwork check.
        for (Candidate r : readings)
            if (r.hasArtHash && r.sharpness >= out.sharpness) {
                out.artHash = r.artHash; out.hasArtHash = true;
                out.sharpness = r.sharpness;
            }
        return out;
    }

    /** Distinct edition readings of an episode, most-read first (max 4). */
    public static List<Candidate> distinctEditions(List<Candidate> readings) {
        List<Candidate> out = new ArrayList<>();
        if (readings == null) return out;
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        java.util.Map<String, Candidate> first = new java.util.HashMap<>();
        for (Candidate r : readings) {
            if (!r.hasEdition()) continue;
            String k = r.set.toUpperCase(Locale.ROOT) + "/"
                    + normaliseCollector(r.collector);
            Integer n = counts.get(k);
            counts.put(k, n == null ? 1 : n + 1);
            if (!first.containsKey(k)) first.put(k, r);
        }
        List<String> keys = new ArrayList<>(counts.keySet());
        keys.sort((a, b) -> counts.get(b) - counts.get(a));
        for (String k : keys) {
            if (out.size() >= 4) break;
            out.add(first.get(k).copy());
        }
        return out;
    }

    // ---------- own scoring / image fingerprint ----------
    /**
     * Ranking score (0-100) for a verified printing against the OCR
     * reading: name agreement dominates, edition agreement confirms,
     * ML Kit confidence and multi-frame consensus add smaller weights.
     * This is hand-built scoring on top of the ML Kit OCR model — not a
     * separately trained model (see README v1.13 for why).
     */
    public static double score(Candidate cand, Verified card, int consensusFrames) {
        if (cand == null || card == null) return 0;
        double nameSim = cand.name == null ? 0.5
                : nameSimilarity(cand.name, card.name, card.englishName);
        double score = nameSim * 55;
        boolean sameSet = cand.set != null && card.set != null
                && cand.set.equalsIgnoreCase(card.set);
        boolean sameCollector = cand.collector != null && card.collector != null
                && normaliseCollector(cand.collector)
                        .equals(normaliseCollector(card.collector));
        if (sameSet && sameCollector) score += 30;
        else if (sameCollector) score += 18;
        else if (sameSet) score += 14;
        float conf = Math.max(cand.nameConfidence, cand.editionConfidence);
        score += (conf > 0 ? conf : 0.5f) * 8;
        score += Math.min(consensusFrames, 3) * 2.33;
        return Math.min(100, score);
    }

    /** 64-bit difference hash from an 8x9 brightness grid (artwork region). */
    public static long dHash(double[][] grid) {
        long hash = 0;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                hash <<= 1;
                if (grid[y][x] > grid[y][x + 1]) hash |= 1;
            }
        return hash;
    }

    public static int hashDistance(long a, long b) {
        return Long.bitCount(a ^ b);
    }

    /**
     * Frame sharpness: variance of the Laplacian sampled on the Y plane.
     * Motion-blurred frames score far below sharp ones of the same card,
     * so the scanner can refuse to count a blurred frame as confirmation.
     */
    public static double sharpness(byte[] yPlane, int w, int h) {
        if (yPlane == null || w < 8 || h < 8 || yPlane.length < w * h) return 0;
        int step = Math.max(2, w / 160);
        double sum = 0, sumSq = 0;
        int n = 0;
        for (int y = step; y < h - step; y += step) {
            int row = y * w;
            for (int x = step; x < w - step; x += step) {
                int c = yPlane[row + x] & 0xFF;
                int lap = 4 * c - (yPlane[row + x - step] & 0xFF)
                        - (yPlane[row + x + step] & 0xFF)
                        - (yPlane[(y - step) * w + x] & 0xFF)
                        - (yPlane[(y + step) * w + x] & 0xFF);
                sum += lap; sumSq += (double) lap * lap; n++;
            }
        }
        if (n == 0) return 0;
        double mean = sum / n;
        return sumSq / n - mean * mean;
    }

    /**
     * Motion estimate between two sampled brightness grids, in percent of
     * cells that changed clearly. The median change is subtracted first,
     * so a global exposure step (auto-exposure) or a uniform brightness
     * shift from autofocus pumping does not count as movement, and the
     * per-cell threshold (14/255) sits well above camera noise. Display
     * only (diagnose line) — motion never gates OCR or adding (v1.15).
     */
    public static double motionPercent(byte[] prev, byte[] cur) {
        if (prev == null || cur == null || prev.length != cur.length
                || prev.length == 0) return 0;
        int n = prev.length;
        int[] diffs = new int[n];
        for (int i = 0; i < n; i++)
            diffs[i] = (cur[i] & 0xFF) - (prev[i] & 0xFF);
        int[] sorted = diffs.clone();
        java.util.Arrays.sort(sorted);
        int median = sorted[n / 2];
        int changed = 0;
        for (int d : diffs) if (Math.abs(d - median) > 14) changed++;
        return 100.0 * changed / n;
    }

    // ---------- continuous-scan state machine ----------
    public enum Action { NONE, START_LOOKUP, ADD, SELECT }

    public static class Result {
        public final Action action;
        public final int generation;      // for START_LOOKUP / ADD
        public final Candidate candidate; // candidate for START_LOOKUP
        public final Verified verified;   // for ADD
        /** All readings of the episode (verification input). */
        public final List<Candidate> readings;
        /** Forced best-of attempt: episode is ~1 s old without an add. */
        public final boolean forced;
        /** User tapped "Jetzt erkennen". */
        public final boolean manualForce;
        /** Episode this result belongs to; also the one-time add token. */
        public final int episodeId;
        /** Majority name of the episode (name-search query only). */
        public final String searchName;
        /** ADD: evidence that won. SELECT: why a tap is needed. */
        public final String addReason;
        /** SELECT: printings the user may tap to confirm. */
        public final List<Verified> candidates;
        Result(Action a, int g, Candidate c, Verified v) {
            this(a, g, c, v, null, false, false, 0, null, null, null);
        }
        Result(Action a, int g, Candidate c, Verified v,
               List<Candidate> readings, boolean forced, boolean manualForce,
               int episodeId, String searchName, String addReason,
               List<Verified> candidates) {
            action = a; generation = g; candidate = c; verified = v;
            this.readings = readings;
            this.forced = forced; this.manualForce = manualForce;
            this.episodeId = episodeId; this.searchName = searchName;
            this.addReason = addReason; this.candidates = candidates;
        }
        static Result none() { return new Result(Action.NONE, -1, null, null); }
    }

    /**
     * One scanner session, hard duplicate lock (v1.16) plus Jens' hard
     * no-two-same-in-a-row rule (v1.17).
     *
     * Jens' 1.15 test added the first card three times instantly; his
     * 1.16 test still added the same card twice in a row and recognised
     * another card without logging it. The 1.16 lock still re-armed on
     * proven absence (empty frame + no reading >=700 ms) — taking the
     * card out and putting the same one back in added it again, and on
     * the table a presence flicker plus a 700 ms OCR hole re-armed it
     * while the card never moved. That absence re-arm was the path that
     * let the second identical add through.
     *
     * Now the lock is the last scanned card itself (name + set +
     * collector; foil does not distinguish — the scanner cannot see
     * foil, so a foil copy is added manually outside the scanner):
     * it never opens on absence, removal or restart. The activity
     * persists it (SharedPreferences) and seeds it here on start, so it
     * survives scanner and app restarts until a different card is added
     * by scan or a card is added manually outside the scanner
     * (search/detail clears the persisted block). Every scanner add
     * path — normal, best-of/forced, retry, correction, artwork hash,
     * manual force and selection tap — funnels through add(), which
     * refuses the locked printing with "Gleiche Karte wie zuletzt –
     * gesperrt" before consuming the episode token; readings matching
     * it never even start an episode, and it is filtered out of every
     * selection. A different card (including same name, other edition)
     * still swaps in directly.
     *
     * Every episode has an id that is also a one-time add token
     * (consumed by the single ADD, checked again in the activity before
     * Store.add; if storing fails, addFailed() restores the previous
     * lock so the token is not burned without an add). Ambiguous
     * readings against the lock (similar name, edition within edit
     * distance 1) must repeat identically >=4 frames over >=450 ms or
     * persist >=1.2 s before they may be verified as a possible swap —
     * alternating misreads of a similar different card stalled forever
     * in 1.16 because the identical streak never completed. A verified
     * close printing of the same name needs >=3 edition+exact-name
     * frames; below that the episode is kept and retried with more
     * readings instead of discarded (1.16 discarded it, and with a fast
     * cached lookup plus slow OCR frames every fresh episode was
     * suppressed at exactly 2 frames — recognised, never logged).
     * Manual force never bypasses the lock or the gate; it only speeds
     * up the lookup and surfaces the tap-to-confirm selection.
     *
     * v1.18 quiet rule (Monkey Cage, 70 attempts): once a selection is
     * shown for a reading, or the identical reading has failed a few
     * lookups, the scanner settles — no further lookups and no repeated
     * selection for the same reading keys until the reading/card
     * changes or Jens taps "Jetzt erkennen" (manual always retries
     * once). A per-episode attempt cap bounds every other retry loop.
     * The selection stays tappable while settled.
     */
    public static class Scanner {
        static final long RETRY_LOOKUP_AFTER_MS = 300;
        static final long PENDING_EXPIRES_MS = 1500;
        // Table setup: forced verification attempt after ~1 s without an
        // add (kept from 1.15), repeated while the episode lives. The
        // attempt itself no longer guesses (see decide()).
        static final long FORCED_AFTER_MS = 1000;
        static final long FORCED_REPEAT_MS = 1500;
        // Ambiguous-vs-locked reading must repeat this long before it is
        // treated as a possible swap (alternating misreads never do).
        static final int SWAP_STREAK_FRAMES = 4;
        static final long SWAP_STREAK_MS = 450;
        // Selection is offered automatically only after this episode age
        // (or immediately on manual tap), so it does not flash during a
        // normal fast scan. 1.8 s (was 2.5 s in 1.16): after the forced
        // best-of attempt at ~1 s an unclear card surfaces its selection
        // instead of looking stalled, but a misread held card (whose
        // episode is suppressed as same-as-last within ~1 s) does not
        // present a wrong edition for tapping.
        static final long SELECT_AFTER_MS = 1800;
        // Ambiguous-vs-locked readings may be verified as a swap after
        // this much persistence even if they never repeat identically.
        static final long AMBIGUOUS_PERSIST_MS = 1200;
        // A lookup that never returns must not wedge the scanner:
        // after this, the in-flight slot is freed and retried.
        static final long LOOKUP_WATCHDOG_MS = 12000;
        static final int MAX_READINGS = 16;
        // v1.18: hard cap per episode (manual tap bypasses once), and
        // identical failed readings settle after this many lookups.
        static final int MAX_EPISODE_ATTEMPTS = 10;
        static final int SETTLE_AFTER_FAILED = 4;

        // Lock state: the last card added by scan. Never cleared by
        // absence/removal/restart (v1.17); replaced only by a different
        // scanned card, seeded from persistence on start, cleared only
        // by a manual add outside the scanner (activity-side).
        private Verified locked;
        private Verified lockedBeforeAdd;
        private long lockedAt;
        private long lastLockedSeenAt;
        private final Set<String> lockedAliasKeys = new HashSet<>();
        private long absentSince;      // 0 = presence true / unknown
        private boolean presencePresent = true;
        private long lastCandidateAt;  // last non-null OCR candidate

        // Pending episode state.
        private Candidate pending;
        private final List<Candidate> readings = new ArrayList<>();
        private final List<Long> readingTimes = new ArrayList<>();
        private long episodeStartAt;
        private int episodeId;
        private int nextEpisodeId = 1;
        private int consumedToken;     // episodeId whose ADD already fired
        private int pendingCount;
        private int generation;
        private int inFlightGen;       // 0 = no lookup running (single-flight)
        private long lookupStartedAt;
        private int lastLookupReadings;
        private boolean dirtyWhileLookup;
        private boolean forceQueued;
        private Verified pendingVerified;
        private String pendingAddReason;
        private long pendingLastSeenAt;
        private long pendingFailedAt;
        private long lastForcedAt;
        private boolean pendingForce;
        private int attempts;
        private String reason = "waiting for card";
        private String lastAddReason = "–";
        private List<Verified> ambiguousCandidates;
        private String ambiguousReason;
        private boolean selectionSuppressed;
        // Selection currently offered to the user. Survives the pending
        // episode expiring (OCR hole while Jens reads the editions —
        // 1.16 rejected the tap as stale then); invalidated when a new
        // episode starts, a card is added, or Jens dismisses it.
        private int selectionEpisode;
        private List<Verified> selectionCandidates;
        private long ambiguousSince;
        // v1.18 settled/quiet state for an unchanged reading.
        private final Set<String> settledKeys = new HashSet<>();
        private String settledReason;
        private String selectionIssuedKey;
        private int episodeAttempts;
        private String failedKey;
        private int failedCount;
        // Identical-reading streak (swap gate while locked).
        private String streakKey;
        private int streakCount;
        private long streakStartAt;

        public synchronized boolean hasLastAdded() { return locked != null; }
        public synchronized Candidate pendingCandidate() {
            return pending == null ? null : pending.copy();
        }
        public synchronized int pendingCount() { return pendingCount; }
        public synchronized int attempts() { return attempts; }
        public synchronized int episodeAttempts() { return episodeAttempts; }
        public synchronized boolean settled() { return !settledKeys.isEmpty(); }
        public synchronized int readingsCount() { return readings.size(); }
        public synchronized String reason() { return reason; }
        public synchronized String lastAddReason() { return lastAddReason; }
        public synchronized int episodeId() { return pending == null ? 0 : episodeId; }
        public synchronized long episodeAgeMs(long now) {
            return pending == null ? 0 : now - episodeStartAt;
        }
        public synchronized String lockStatus() {
            if (locked == null) return "Lock: free";
            return "Same card as last – locked: “" + locked.name
                    + "” (" + locked.set + " " + locked.collector + ")"
                    + (pending != null ? " · checking for a change" : "");
        }
        public synchronized Verified lastScanned() { return locked; }
        public synchronized boolean isSameAsLast(Verified v) {
            return locked != null && samePrinting(v, locked);
        }
        /** Seed the persisted last-scanned card (app/scanner restart). */
        public synchronized void seedLastScanned(Verified v) {
            if (v == null || locked != null) return;
            locked = v;
            lockedAt = 0;
            lastLockedSeenAt = 0;
            reason = blockedReason();
        }
        /** Manual add outside the scanner releases the block. */
        public synchronized void clearLastScanned() {
            locked = null;
            lockedAliasKeys.clear();
            ambiguousSince = 0;
            settledKeys.clear();
            settledReason = null;
        }
        /**
         * Storing an ADD failed in the activity: restore the previous
         * lock and un-burn the token, so the card can be scanned again
         * instead of being locked without ever being logged.
         */
        public synchronized void addFailed(int forEpisode) {
            if (consumedToken != forEpisode) return;
            consumedToken = 0;
            locked = lockedBeforeAdd;
            lockedAliasKeys.clear();
            unsettle();
            selectionIssuedKey = null;
            reason = "Adding failed – hold the card in again";
        }
        private String blockedReason() {
            return "Same card as last – locked: “" + locked.name
                    + "” (" + locked.set + " " + locked.collector
                    + "). Hold in a different card.";
        }
        /** Fresh readings for a lookup of this episode, or null if gone. */
        public synchronized List<Candidate> readingsSnapshot(int forEpisode) {
            if (pending == null || forEpisode != episodeId) return null;
            List<Candidate> out = new ArrayList<>();
            for (Candidate r : readings) out.add(r.copy());
            return out;
        }

        private static String readingKey(Candidate c) {
            if (c == null) return "";
            return normalize(c.name == null ? "" : c.name) + "|"
                    + (c.set == null ? "" : c.set.toUpperCase(Locale.ROOT))
                    + "|" + (c.collector == null ? ""
                            : normaliseCollector(c.collector));
        }

        private String modalKey() {
            Candidate m = modalCandidate(readings);
            return m == null ? readingKey(pending) : readingKey(m);
        }

        /** Settle: quiet for the readings seen so far (v1.18). */
        private void settle(String why) {
            settledKeys.clear();
            for (Candidate r : readings) settledKeys.add(readingKey(r));
            String mk = modalKey();
            if (!mk.isEmpty()) settledKeys.add(mk);
            settledReason = why;
            reason = why;
        }

        private void unsettle() {
            settledKeys.clear();
            settledReason = null;
        }

        /** Presence hint from the frame border check (every camera frame). */
        public synchronized Result onPresence(boolean present, long now) {
            presencePresent = present;
            if (present) absentSince = 0;
            else if (absentSince == 0) absentSince = now;
            return tick(now, true);
        }

        /** Periodic housekeeping: re-arm + expiry + forced attempt. */
        public synchronized Result onTick(long now) { return tick(now, true); }

        private Result tick(long now, boolean allowForced) {
            // v1.17: absence NEVER re-arms the same-card block (the
            // 1.16 absence re-arm let the same card in twice). Taking
            // the card out changes nothing; the same card coming back
            // is blocked, a different card swaps in as before.
            if (allowForced && inFlightGen != 0 && lookupStartedAt > 0
                    && now - lookupStartedAt > LOOKUP_WATCHDOG_MS) {
                inFlightGen = 0;
                generation++; // invalidate the hung lookup's result
                reason = "Check is stuck – retrying";
                if (pending != null) return startLookup(now, true);
            }
            if (pending != null && now - pendingLastSeenAt > PENDING_EXPIRES_MS
                    && inFlightGen == 0) {
                clearPending();
                if (selectionEpisode == 0 && settledKeys.isEmpty())
                    reason = locked != null ? blockedReason()
                            : "waiting for card";
                else if (!settledKeys.isEmpty() && settledReason != null)
                    reason = settledReason;
                return Result.none();
            }
            if (allowForced && forcedDue(now) && inFlightGen == 0)
                return startLookup(now, true);
            return Result.none();
        }

        private boolean forcedDue(long now) {
            return pending != null && pendingVerified == null
                    && now - episodeStartAt >= FORCED_AFTER_MS
                    && now - pendingLastSeenAt <= PENDING_EXPIRES_MS
                    && (lastForcedAt == 0 || now - lastForcedAt >= FORCED_REPEAT_MS);
        }

        private enum VsLocked { HELD, AMBIGUOUS, DIFFERENT }

        private VsLocked classifyVsLocked(Candidate cand) {
            boolean editionEq = cand.hasEdition() && locked.set != null
                    && cand.set.equalsIgnoreCase(locked.set)
                    && normaliseCollector(cand.collector)
                            .equals(normaliseCollector(locked.collector));
            if (editionEq) return VsLocked.HELD;
            if (lockedAliasKeys.contains(cand.key())
                    && (cand.name == null || nameSimilarity(cand.name,
                            locked.name, locked.englishName) >= 0.72))
                // A remembered misread edition of the locked card: could
                // also be that real printing swapped in, so it goes
                // through the ambiguous/swap check instead of being
                // held forever (v1.17). Name-only aliases stay HELD.
                return cand.hasEdition() ? VsLocked.AMBIGUOUS : VsLocked.HELD;
            if (cand.name == null) {
                if (cand.hasEdition()
                        && !cand.set.equalsIgnoreCase(locked.set)
                        && !normaliseCollector(cand.collector)
                                .equals(normaliseCollector(locked.collector))
                        && editDistance(cand.set, locked.set) > 1
                        && editDistance(cand.collector, locked.collector) > 1)
                    return VsLocked.DIFFERENT;
                return VsLocked.AMBIGUOUS;
            }
            double sim = nameSimilarity(cand.name, locked.name, locked.englishName);
            if (sim >= 0.999) {
                if (!cand.hasEdition()) return VsLocked.HELD;
                boolean setEq = cand.set.equalsIgnoreCase(locked.set);
                boolean colEq = normaliseCollector(cand.collector)
                        .equals(normaliseCollector(locked.collector));
                if (setEq && !colEq)
                    return editDistance(cand.collector, locked.collector) <= 1
                            ? VsLocked.AMBIGUOUS : VsLocked.DIFFERENT;
                if (colEq && !setEq)
                    return editDistance(cand.set, locked.set) <= 1
                            ? VsLocked.AMBIGUOUS : VsLocked.DIFFERENT;
                return editDistance(cand.set, locked.set) <= 1
                        && editDistance(cand.collector, locked.collector) <= 1
                        ? VsLocked.AMBIGUOUS : VsLocked.DIFFERENT;
            }
            if (sim >= 0.72) {
                // Similar name but an edition far from the locked one
                // on both fields is a different card, not a misread of
                // the held one (alternating name variants of such a
                // card stalled in the ambiguous gate in 1.16).
                if (cand.hasEdition()
                        && !cand.set.equalsIgnoreCase(locked.set)
                        && !normaliseCollector(cand.collector)
                                .equals(normaliseCollector(locked.collector))
                        && editDistance(cand.set, locked.set) > 1
                        && editDistance(cand.collector, locked.collector) > 1)
                    return VsLocked.DIFFERENT;
                return VsLocked.AMBIGUOUS;
            }
            return VsLocked.DIFFERENT;
        }

        private boolean streakEnough(long now) {
            return streakCount >= SWAP_STREAK_FRAMES
                    && now - streakStartAt >= SWAP_STREAK_MS;
        }

        /** One OCR candidate (null = unclear/empty frame). */
        public synchronized Result onCandidate(Candidate cand, long now, boolean force) {
            tick(now, false);
            if (cand == null) {
                Result ticked = tick(now, true);
                if (force) {
                    // Manual tap must always be able to bring the
                    // selection back, even on an OCR-null frame (1.16
                    // kept it suppressed then and nothing happened).
                    // It also breaks the v1.18 quiet state for one retry.
                    selectionSuppressed = false;
                    selectionIssuedKey = null;
                    unsettle();
                    failedCount = 0;
                    if (pending != null && inFlightGen == 0) {
                        pendingForce = true;
                        return startLookup(now, true);
                    }
                    forceQueued = true;
                }
                return ticked;
            }
            lastCandidateAt = now;
            String key = normalize(cand.name == null ? "" : cand.name) + "|"
                    + (cand.set == null ? "" : cand.set.toUpperCase(Locale.ROOT))
                    + "|" + (cand.collector == null ? ""
                            : normaliseCollector(cand.collector));
            if (key.equals(streakKey)) streakCount++;
            else { streakKey = key; streakCount = 1; streakStartAt = now; }

            if (locked != null) {
                VsLocked cls = classifyVsLocked(cand);
                if (cls == VsLocked.HELD) {
                    ambiguousSince = 0;
                    lastLockedSeenAt = now;
                    if (cand.name != null && nameSimilarity(cand.name,
                            locked.name, locked.englishName) >= 0.85)
                        lockedAliasKeys.add(cand.key());
                    if (pending != null) clearPending();
                    reason = blockedReason();
                    return Result.none();
                }
                if (cls == VsLocked.AMBIGUOUS) {
                    if (ambiguousSince == 0) ambiguousSince = now;
                    boolean persisted = now - ambiguousSince
                            >= AMBIGUOUS_PERSIST_MS;
                    if (!streakEnough(now) && !persisted && !force) {
                        // Could be a misread held card or a similar
                        // swap: wait for a consistent streak or plain
                        // persistence, never guess. A pending episode
                        // for this same reading continues.
                        lastLockedSeenAt = now;
                        if (pending == null || !sameEpisode(cand, pending)) {
                            reason = "Lock: reading ambiguous – checking for a change"
                                    + " (same as last: “" + locked.name
                                    + "”)";
                            return Result.none();
                        }
                    }
                } else {
                    ambiguousSince = 0;
                }
            }

            if (force) {
                selectionSuppressed = false;
                selectionIssuedKey = null;
                unsettle();
                failedCount = 0;
            } else if (settledKeys.contains(key)) {
                // v1.18 quiet: identical reading already resolved to a
                // one-time selection / settled failure — no new lookup,
                // no repeated selection, attempts do not climb. The
                // selection stays tappable; a changed reading or a
                // manual tap ends the quiet state.
                if (pending != null && sameEpisode(cand, pending))
                    pendingLastSeenAt = now;
                if (settledReason != null) reason = settledReason;
                return Result.none();
            }

            if (pending == null || !sameEpisode(cand, pending)) {
                // New card (including direct swap without an empty frame).
                clearPending();
                selectionEpisode = 0; // any offered selection is stale
                selectionCandidates = null;
                episodeId = nextEpisodeId++;
                pending = cand.copy();
                readings.add(cand.copy());
                readingTimes.add(now);
                episodeStartAt = now;
                pendingCount = 1;
                pendingForce = force;
                pendingLastSeenAt = now;
                reason = "Reading " + cand.describe() + " – checking";
                if (inFlightGen != 0) { dirtyWhileLookup = true; return Result.none(); }
                return startLookup(now, force);
            }

            // Same episode: alternating edition readings (autofocus
            // pumping) are readings of the same card; decide() weighs
            // the evidence, the episode does not reset per flicker.
            readings.add(cand.copy());
            readingTimes.add(now);
            while (readings.size() > MAX_READINGS) {
                readings.remove(0);
                readingTimes.remove(0);
            }
            mergeInto(pending, cand);
            if (cand.set != null) pending.set = cand.set;
            if (cand.collector != null) pending.collector = cand.collector;
            if (cand.name != null && (pending.name == null
                    || similarity(normalize(cand.name), normalize(pending.name)) >= 0.72))
                pending.name = cand.name;
            pendingCount++;
            pendingLastSeenAt = now;
            if (force) { pendingForce = true; selectionSuppressed = false; }
            if (pendingVerified != null && conflictsWith(cand, pendingVerified)) {
                pendingVerified = null;
                pendingFailedAt = 0;
            }
            if (pendingVerified != null) return add(now);
            if (inFlightGen != 0) {
                dirtyWhileLookup = true;
                if (force) forceQueued = true;
                return Result.none();
            }
            if (force || forcedDue(now)) return startLookup(now, true);
            if (readings.size() > lastLookupReadings
                    && now - pendingFailedAt >= RETRY_LOOKUP_AFTER_MS)
                return startLookup(now, false);
            if (now - pendingFailedAt >= FORCED_REPEAT_MS
                    && now - episodeStartAt >= FORCED_AFTER_MS)
                return startLookup(now, true);
            return Result.none();
        }

        /** Lookup finished with a strict decide() outcome. */
        public synchronized Result onLookupResult(int gen, Decision decision, long now) {
            if (gen == inFlightGen) inFlightGen = 0;
            if (pending == null) return Result.none();
            if (gen != generation) {
                // Stale result for a swapped-away card: verify the
                // current episode right away (single-flight).
                if (inFlightGen == 0)
                    return startLookup(now, pendingForce || forcedDue(now));
                dirtyWhileLookup = true;
                return Result.none();
            }
            if (decision == null || decision.kind != Decision.Kind.ADD) {
                pendingFailedAt = now;
                ambiguousCandidates = decision == null ? null : decision.candidates;
                ambiguousReason = decision == null ? "no answer" : decision.reason;
                reason = ambiguousReason;
                // The locked (last scanned) card is never offered for
                // tapping: choosing it would be a same-card repeat.
                List<Verified> offer = new ArrayList<>();
                if (ambiguousCandidates != null)
                    for (Verified v : ambiguousCandidates)
                        if (!isSameAsLast(v)) offer.add(v);
                if (!offer.isEmpty() || ambiguousCandidates == null
                        || ambiguousCandidates.isEmpty()) {
                    // keep ambiguousCandidates as the offer list below
                } else {
                    // Only the same card as last time fits: blocked.
                    settle(blockedReason());
                    clearPending();
                    ambiguousSince = 0;
                    reason = blockedReason();
                    return Result.none();
                }
                // Edition-only offers (no exact/near-name candidate) are
                // not auto-shown while a card is locked: a garbled held
                // card must not present a different card for tapping.
                // Manual force still shows it.
                // While a card is locked, auto-selection needs an exact
                // name reading for an offered printing: a garbled held
                // card must not present a wrong edition for tapping.
                // Near-name/edition-only offers still appear on manual
                // force, and always when nothing is locked.
                boolean nameOffer = false;
                for (Verified v : offer) {
                    int exact = 0;
                    for (Candidate r : readings)
                        if (r.name != null && nameExact(r.name, v)) exact++;
                    if (exact >= 2) nameOffer = true;
                }
                boolean offerSelection = !offer.isEmpty()
                        && !selectionSuppressed
                        && (pendingForce || nameOffer || locked == null)
                        && (pendingForce
                            || now - episodeStartAt >= SELECT_AFTER_MS);
                if (offerSelection) {
                    // v1.18: show the selection ONCE per candidate set,
                    // then stay quiet for this reading (the old re-issue
                    // on every lookup drove attempts towards 70). It
                    // stays tappable; dismiss + manual tap brings it
                    // back, a changed reading starts fresh.
                    String issuedKey = selectionKey(offer);
                    selectionEpisode = episodeId;
                    selectionCandidates = new ArrayList<>(offer);
                    boolean manual = pendingForce;
                    pendingForce = false;
                    settle(ambiguousReason
                            + " – selection shown once, no further"
                            + " attempts for the same reading. Tap an"
                            + " edition or hold in a different card.");
                    if (issuedKey.equals(selectionIssuedKey) && !manual)
                        return Result.none();
                    selectionIssuedKey = issuedKey;
                    return new Result(Action.SELECT, gen, null, null, null,
                            false, manual, episodeId, null, ambiguousReason,
                            offer);
                }
                // Identical failed reading: count and settle (v1.18).
                String mk = modalKey();
                if (mk.equals(failedKey)) failedCount++;
                else { failedKey = mk; failedCount = 1; }
                boolean manualConsumed = pendingForce;
                if (offer.isEmpty() && !manualConsumed
                        && failedCount >= SETTLE_AFTER_FAILED
                        && readings.size() >= 5) {
                    settle(ambiguousReason
                            + " – no further attempts for the same"
                            + " reading. Hold the card differently, use a"
                            + " different card, or tap “Recognize now”.");
                    pendingForce = false;
                    return Result.none();
                }
                if (manualConsumed && offer.isEmpty()) pendingForce = false;
                boolean forcedNow = forcedDue(now)
                        || (lastForcedAt == 0 && now - episodeStartAt >= 600);
                if (dirtyWhileLookup || forceQueued || forcedNow) {
                    boolean f = forceQueued || forcedNow;
                    dirtyWhileLookup = false;
                    forceQueued = false;
                    // Do not immediately re-lookup identical evidence:
                    // wait for new readings unless forced/manual.
                    if (f || readings.size() > lastLookupReadings)
                        return startLookup(now, f);
                }
                return Result.none();
            }

            Verified verified = decision.verified;
            if (consumedToken == episodeId) return Result.none();
            if (locked != null && samePrinting(verified, locked)) {
                // Resolved to the same card as last time: remember every
                // misread key of this episode, no duplicate, no selection.
                lastLockedSeenAt = now;
                ambiguousSince = 0;
                streakKey = null; streakCount = 0;
                for (Candidate r : readings) lockedAliasKeys.add(r.key());
                settle(blockedReason());
                clearPending();
                reason = blockedReason();
                return Result.none();
            }
            if (locked != null && explainableAsLockedMisread(verified)) {
                // Close same-name printing without enough support yet:
                // keep the episode and retry with more readings instead
                // of discarding it (discarding looped forever when the
                // cached lookup always delivered at 2 support frames).
                lastLockedSeenAt = now;
                pendingFailedAt = now;
                reason = "Lock: checking for a change – reading could be the same"
                        + " card as last";
                return Result.none();
            }
            if (latestReadingConflicts(verified) || swappedDuringLookup(verified)) {
                // Keep the evidence; the next reading either confirms
                // this card (retry) or starts the swapped card's episode.
                pendingFailedAt = now;
                reason = "Card changed – checking new reading";
                return Result.none();
            }
            pendingVerified = verified;
            pendingAddReason = decision.addReason;
            // Add even if the last reading is a while ago: the card was
            // held and verified, swap evidence was checked above, and
            // discarding it here lost recognised cards (v1.17).
            return add(now);
        }

        /**
         * User tapped a printing in the selection. Explicit confirmation
         * may add an ambiguous printing, but never the same card as last
         * time and never for a stale selection (a new episode or an add
         * invalidates it). The pending episode may already have expired
         * while Jens read the editions — the tap still counts (v1.17;
         * 1.16 rejected it as stale and logged nothing).
         */
        public synchronized Result confirmSelection(int forEpisode,
                                                    Verified chosen, long now) {
            boolean selectionValid = forEpisode != 0
                    && forEpisode == selectionEpisode
                    && selectionCandidates != null && chosen != null
                    && selectionCandidates.stream()
                            .anyMatch(v -> samePrinting(v, chosen));
            boolean pendingValid = pending != null && forEpisode == episodeId;
            if (chosen == null || consumedToken == forEpisode
                    || (!selectionValid && !pendingValid)
                    || (pending != null && forEpisode != episodeId)) {
                reason = "Selection outdated – hold the card in again";
                return Result.none();
            }
            if (locked != null && samePrinting(chosen, locked)) {
                reason = blockedReason();
                return Result.none();
            }
            episodeId = forEpisode;
            pendingVerified = chosen;
            pendingAddReason = "Selection confirmed by Jens";
            return add(now);
        }

        public synchronized void dismissSelection(int forEpisode) {
            if (forEpisode == episodeId) selectionSuppressed = true;
            selectionIssuedKey = null;
            if (forEpisode == selectionEpisode) {
                selectionEpisode = 0;
                selectionCandidates = null;
            }
        }

        private static String selectionKey(List<Verified> offer) {
            StringBuilder sb = new StringBuilder();
            for (Verified v : offer)
                sb.append(v.set).append('/').append(v.collector)
                  .append('/').append(v.lang).append(';');
            return sb.toString();
        }

        static boolean samePrinting(Verified a, Verified b) {
            if (a == null || b == null) return false;
            if (a.id != null && a.id.equals(b.id)) return true;
            return a.set != null && b.set != null
                    && a.set.equalsIgnoreCase(b.set)
                    && a.collector != null && b.collector != null
                    && normaliseCollector(a.collector)
                            .equals(normaliseCollector(b.collector));
        }

        /**
         * A same-name printing within edit distance 1 of the locked
         * edition, backed by fewer than 3 edition+exact-name frames, is
         * more plausibly a misread held card than a swap.
         */
        private boolean explainableAsLockedMisread(Verified v) {
            if (nameSimilarity(v.name, locked.name, locked.englishName) < 0.999
                    && nameSimilarity(v.englishName, locked.name,
                            locked.englishName) < 0.999)
                return false;
            if (editDistance(v.set, locked.set) > 1
                    || editDistance(v.collector, locked.collector) > 1)
                return false;
            int support = 0;
            for (Candidate r : readings)
                if (r.hasEdition() && r.set.equalsIgnoreCase(v.set)
                        && normaliseCollector(r.collector)
                                .equals(normaliseCollector(v.collector))
                        && r.name != null && nameExact(r.name, v))
                    support++;
            return support < 3;
        }

        private boolean latestReadingConflicts(Verified v) {
            if (readings.isEmpty()) return false;
            Candidate last = readings.get(readings.size() - 1);
            boolean editionEq = last.hasEdition() && v.set != null
                    && last.set.equalsIgnoreCase(v.set)
                    && normaliseCollector(last.collector)
                            .equals(normaliseCollector(v.collector));
            if (editionEq) return false;
            return last.name != null
                    && nameSimilarity(last.name, v.name, v.englishName) < 0.72;
        }

        /**
         * The card was swapped during the lookup: the last two readings
         * consistently show an edition never read before the lookup and
         * different from the verified one.
         */
        private boolean swappedDuringLookup(Verified verified) {
            if (verified.set == null || verified.collector == null) return false;
            int n = readings.size();
            if (n < 2) return false;
            Candidate a = readings.get(n - 2), b = readings.get(n - 1);
            if (readingTimes.get(n - 2) <= lookupStartedAt) return false;
            if (!a.hasEdition() || !b.hasEdition()) return false;
            // Exact/near name of the verified card in the new readings
            // is the same card with a misread edition, not a swap
            // (this false positive delayed/blocked table adds whose
            // collector number was consistently misread, v1.17).
            if (b.name != null && nameSimilarity(b.name, verified.name,
                    verified.englishName) >= 0.90) return false;
            boolean sameNew = a.set.equalsIgnoreCase(b.set)
                    && normaliseCollector(a.collector)
                            .equals(normaliseCollector(b.collector));
            boolean differsFromVerified = !(b.set.equalsIgnoreCase(verified.set)
                    && normaliseCollector(b.collector)
                            .equals(normaliseCollector(verified.collector)));
            if (!sameNew || !differsFromVerified) return false;
            for (int i = 0; i < readings.size(); i++) {
                if (readingTimes.get(i) > lookupStartedAt) continue;
                Candidate r = readings.get(i);
                if (r.hasEdition() && r.set.equalsIgnoreCase(b.set)
                        && normaliseCollector(r.collector)
                                .equals(normaliseCollector(b.collector)))
                    return false;
            }
            return true;
        }

        private boolean sameEpisode(Candidate cand, Candidate pending) {
            if (cand.name != null && pending.name != null)
                return similarity(normalize(cand.name), normalize(pending.name)) >= 0.72;
            if (cand.hasEdition() && pending.hasEdition())
                return cand.set.equalsIgnoreCase(pending.set)
                        && normaliseCollector(cand.collector)
                                .equals(normaliseCollector(pending.collector));
            return true;
        }

        private Result startLookup(long now, boolean forced) {
            if (pending == null || inFlightGen != 0) return Result.none();
            if (!pendingForce && settledKeys.contains(modalKey())) {
                if (settledReason != null) reason = settledReason;
                return Result.none();
            }
            if (!pendingForce && episodeAttempts >= MAX_EPISODE_ATTEMPTS) {
                // Hard bound: never dozens of attempts for one episode.
                settle((ambiguousReason == null
                        ? "Reading not unique" : ambiguousReason)
                        + " – attempt limit reached, no further"
                        + " attempts for the same reading. Tap an"
                        + " edition, use a different card, or “Recognize now”.");
                return Result.none();
            }
            generation++;
            inFlightGen = generation;
            lookupStartedAt = now;
            attempts++;
            episodeAttempts++;
            dirtyWhileLookup = false;
            forceQueued = false;
            lastLookupReadings = readings.size();
            List<Candidate> snapshot = new ArrayList<>();
            for (Candidate r : readings) snapshot.add(r.copy());
            Candidate cand = modalCandidate(snapshot);
            if (forced) lastForcedAt = now;
            reason = (forced ? "Best-of attempt: " : "checking ")
                    + (cand == null ? "?" : cand.describe());
            return new Result(Action.START_LOOKUP, generation, cand, null,
                    snapshot, forced, pendingForce, episodeId,
                    majorityName(snapshot), null, null);
        }

        private Result add(long now) {
            if (pendingVerified == null || consumedToken == episodeId)
                return Result.none();
            if (locked != null && samePrinting(pendingVerified, locked)) {
                // Central same-card block: every scanner add path
                // (normal/best-of/retry/correction/hash/manual/selection)
                // funnels through here, so none can log the same card
                // twice in a row. Token is not consumed for a block.
                clearPending();
                ambiguousSince = 0;
                reason = blockedReason();
                return Result.none();
            }
            consumedToken = episodeId; // one ADD per episode, all paths
            Verified v = pendingVerified;
            lockedBeforeAdd = locked;
            selectionEpisode = 0;
            selectionCandidates = null;
            selectionIssuedKey = null;
            unsettle();
            failedCount = 0; failedKey = null;
            ambiguousSince = 0;
            streakKey = null; streakCount = 0;
            String addReason = pendingAddReason;
            lastAddReason = addReason == null ? "–" : addReason;
            locked = v;
            lockedAt = now;
            lastLockedSeenAt = now;
            lockedAliasKeys.clear();
            for (Candidate r : readings) lockedAliasKeys.add(r.key());
            if (v.set != null && v.collector != null)
                lockedAliasKeys.add("set:" + v.set.toUpperCase(Locale.ROOT)
                        + "/" + normaliseCollector(v.collector));
            int gen = generation;
            int ep = episodeId;
            clearPending();
            reason = "added – hold in the next, different card";
            return new Result(Action.ADD, gen, null, v, null, false, false,
                    ep, null, addReason, null);
        }

        private void clearPending() {
            pending = null;
            readings.clear();
            readingTimes.clear();
            pendingCount = 0;
            episodeAttempts = 0;
            // inFlightGen is NOT cleared: a running lookup stays
            // single-flight; its stale result is discarded by generation.
            pendingVerified = null;
            pendingAddReason = null;
            pendingFailedAt = 0;
            lastForcedAt = 0;
            lastLookupReadings = 0;
            dirtyWhileLookup = false;
            pendingForce = false;
            ambiguousCandidates = null;
            ambiguousReason = null;
            selectionSuppressed = false;
            generation++; // invalidate any in-flight lookup result
        }

        private boolean mergeInto(Candidate into, Candidate from) {
            boolean changed = false;
            if (into.name == null && from.name != null) { into.name = from.name; changed = true; }
            else if (from.name != null && into.name != null
                    && from.name.length() > into.name.length()
                    && similarity(normalize(from.name), normalize(into.name)) >= 0.85) {
                into.name = from.name; changed = true;
            }
            if (into.set == null && from.set != null) { into.set = from.set; changed = true; }
            if (into.collector == null && from.collector != null) {
                into.collector = from.collector; changed = true;
            }
            into.nameConfidence = Math.max(into.nameConfidence, from.nameConfidence);
            into.editionConfidence =
                    Math.max(into.editionConfidence, from.editionConfidence);
            if (from.sharpness > into.sharpness) {
                into.sharpness = from.sharpness;
                if (from.hasArtHash) {
                    into.artHash = from.artHash;
                    into.hasArtHash = true;
                }
            } else if (!into.hasArtHash && from.hasArtHash) {
                into.artHash = from.artHash;
                into.hasArtHash = true;
            }
            return changed;
        }

        private boolean conflictsWith(Candidate cand, Verified v) {
            if (cand.hasEdition() && v.set != null && v.collector != null) {
                boolean editionEq = cand.set.equalsIgnoreCase(v.set)
                        && normaliseCollector(cand.collector)
                                .equals(normaliseCollector(v.collector));
                if (editionEq) return false;
                // A misread edition of the verified card does not revoke
                // it; a clearly different name does.
                return cand.name != null
                        && nameSimilarity(cand.name, v.name, v.englishName) < 0.72;
            }
            return cand.name != null
                    && nameSimilarity(cand.name, v.name, v.englishName) < 0.72;
        }
    }

    /** Do two OCR readings plausibly show the same physical card? */
    public static boolean matchesCandidate(Candidate a, Candidate b) {
        if (a == null || b == null) return false;
        if (a.hasEdition() && b.hasEdition())
            return a.set.equalsIgnoreCase(b.set)
                    && normaliseCollector(a.collector)
                            .equals(normaliseCollector(b.collector));
        if (a.name != null && b.name != null) {
            double sim = similarity(normalize(a.name), normalize(b.name));
            if (sim < 0.72) return false; // OCR name jitter must not reset the card
            // Same name but different collector numbers = different printing.
            if (a.collector != null && b.collector != null
                    && !normaliseCollector(a.collector)
                            .equals(normaliseCollector(b.collector))) return false;
            if (a.set != null && b.set != null && !a.set.equalsIgnoreCase(b.set)
                    && a.collector != null && b.collector != null) return false;
            return true;
        }
        // One reading has only the edition, the other only the name: they
        // cannot be confirmed as the same card, treat as new reading.
        return a.key().equals(b.key());
    }

    /** Does this reading show the verified card that was just added? */
    public static boolean matchesVerified(Candidate cand, Verified v) {
        if (cand == null || v == null) return false;
        if (cand.hasEdition() && v.set != null && v.collector != null)
            return cand.set.equalsIgnoreCase(v.set)
                    && normaliseCollector(cand.collector)
                            .equals(normaliseCollector(v.collector));
        if (cand.name != null && nameExact(cand.name, v)) {
            // Exact name plus a matching set or collector (the other
            // field may be misread) or no edition read at all is the
            // held card. The old version returned false for exact name +
            // matching set + misread collector, which started a fresh
            // episode for the held card (flip-flop duplicates, v1.16).
            if (cand.collector == null && cand.set == null) return true;
            if (cand.collector != null && v.collector != null
                    && normaliseCollector(cand.collector)
                            .equals(normaliseCollector(v.collector))) return true;
            return cand.set != null && v.set != null
                    && cand.set.equalsIgnoreCase(v.set);
        }
        return false;
    }

    /** Distinct printings from a candidate list (for correction uniqueness). */
    public static List<Verified> distinctById(List<Verified> cards) {
        List<Verified> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Verified c : cards) if (c != null && seen.add(c.id)) out.add(c);
        return out;
    }
}
