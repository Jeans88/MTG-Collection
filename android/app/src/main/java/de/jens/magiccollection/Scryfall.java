package de.jens.magiccollection;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPInputStream;

/** Minimal Scryfall API client (public API, no key). Call off the UI thread. */
public class Scryfall {
    private static final String BASE = "https://api.scryfall.com";
    private static final String UA = "MTGCollection/1.25 (Android; Jens)";
    private static final Map<String, CardEntry> CACHE = new ConcurrentHashMap<>();
    /** Last network/HTTP failure, for the scanner diagnose line. */
    public static volatile String lastFailure = "";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    // English-printing prices + release date by "set/collector",
    // including known-empty results (both prices null), so a card like
    // Yuna FIN 549 — no EUR price in any language — is not re-requested
    // all session long. Network failures are NOT cached, so they can be
    // retried later.
    private static class Prices {
        final Double eur, eurFoil, usd, usdFoil;
        final String releasedAt;
        final String typeLine; // v1.27: real type_line of the printing
        Prices(Double eur, Double eurFoil, Double usd, Double usdFoil,
               String releasedAt, String typeLine) {
            this.eur = eur; this.eurFoil = eurFoil;
            this.usd = usd; this.usdFoil = usdFoil;
            this.releasedAt = releasedAt == null ? "" : releasedAt;
            this.typeLine = typeLine == null ? "" : typeLine;
        }
    }
    private static final Map<String, Prices> EN_PRICE_CACHE = new ConcurrentHashMap<>();
    // Serialises English-price requests and spaces them out (Scryfall asks
    // for 50–100 ms between requests); also de-duplicates parallel fills
    // of the same printing — the second caller gets the cached result.
    private static final Object PRICE_LOCK = new Object();
    private static long lastPriceRequestAt = 0;

    public static final int FILL_FILLED = 1;  // a missing price was filled in
    public static final int FILL_NONE = 0;    // checked: no (further) price exists
    public static final int FILL_FAILED = -1; // network/HTTP error, retry later

    private static CardEntry copy(CardEntry c) {
        if (c == null) return null;
        CardEntry r = CardEntry.fromJson(c.toJson());
        r.count = 1; r.foil = false;
        return r;
    }

    /** Open the TLS connection ahead of the first scan. */
    public static void warmUp() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(BASE + "/sets/dft").openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setConnectTimeout(4000); c.setReadTimeout(4000);
            c.getResponseCode();
            c.getInputStream().close();
        } catch (Exception ignored) {}
    }

    private static JSONObject get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "gzip");
        c.setRequestProperty("Accept", "application/json");
        c.setConnectTimeout(4000);
        c.setReadTimeout(4000);
        int code;
        try {
            code = c.getResponseCode();
        } catch (Exception e) {
            lastFailure = "Network: " + e.getMessage();
            throw e;
        }
        if (code != 200) {
            lastFailure = "HTTP " + code;
            throw new Exception("HTTP " + code);
        }
        lastFailure = "";
        StringBuilder sb = new StringBuilder();
        java.io.InputStream in = c.getInputStream();
        if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return new JSONObject(sb.toString());
    }

    public static CardEntry parseCard(JSONObject o) {
        CardEntry c = new CardEntry();
        c.id = o.optString("id");
        c.englishName = o.optString("name");
        String printed = o.optString("printed_name");
        c.name = printed.isEmpty() ? c.englishName : printed;
        c.set = o.optString("set").toUpperCase();
        c.setName = o.optString("set_name");
        c.collector = o.optString("collector_number");
        c.rarity = o.optString("rarity");
        c.lang = o.optString("lang", "en");
        c.releasedAt = o.optString("released_at");
        c.manaCost = o.optString("mana_cost");
        c.typeLine = o.optString("printed_type_line");
        if (c.typeLine.isEmpty()) c.typeLine = o.optString("type_line");
        c.oracleText = o.optString("printed_text");
        if (c.oracleText.isEmpty()) c.oracleText = o.optString("oracle_text");
        JSONArray colors = o.optJSONArray("colors");
        if (colors != null)
            for (int i = 0; i < colors.length(); i++) c.colors.add(colors.optString(i));
        JSONArray identity = o.optJSONArray("color_identity");
        if (identity != null)
            for (int i = 0; i < identity.length(); i++) c.colorIdentity.add(identity.optString(i));
        if (c.colorIdentity.isEmpty()) c.colorIdentity.addAll(c.colors);
        JSONObject img = o.optJSONObject("image_uris");
        if (img == null) { // double-faced: first face
            JSONArray faces = o.optJSONArray("card_faces");
            if (faces != null && faces.length() > 0) {
                JSONObject f = faces.optJSONObject(0);
                if (f != null) {
                    img = f.optJSONObject("image_uris");
                    if (c.manaCost.isEmpty()) c.manaCost = f.optString("mana_cost");
                    if (c.oracleText.isEmpty()) c.oracleText = f.optString("oracle_text");
                    if (c.typeLine.isEmpty()) c.typeLine = f.optString("type_line");
                }
            }
        }
        c.imageStatus = o.optString("image_status");
        if (img != null) {
            c.imageUrl = img.optString("normal");
            c.imageSmall = img.optString("small");
            if (c.imageSmall.isEmpty()) c.imageSmall = c.imageUrl;
        }
        // v1.23 (Jens, correcting v1.22): the real cover of THIS
        // printing is always shown when it can be loaded — also when
        // Scryfall marks the printing "placeholder"/"missing" but
        // still serves a loadable image for it (e.g. Eingefroren
        // CSP 35, Jhoiras Werkzeugkäfer ULG 128, Seelenjagen DST 14).
        // The Magic card back is only the replacement when the cover
        // cannot be loaded at all (no URL, download/decode failure —
        // see ImageLoader). Never another printing's image, never
        // anything invented, and cards must not suddenly all get the
        // replacement image.
        JSONObject prices = o.optJSONObject("prices");
        if (prices != null) {
            if (!prices.isNull("eur")) c.priceEur = prices.optDouble("eur");
            if (!prices.isNull("eur_foil")) c.priceFoil = prices.optDouble("eur_foil");
            if (!prices.isNull("usd")) c.priceUsd = prices.optDouble("usd");
            if (!prices.isNull("usd_foil")) c.priceUsdFoil = prices.optDouble("usd_foil");
        }
        return c;
    }

    /**
     * Fill missing EUR/USD prices and the release date from the English
     * printing of the same edition (same set + collector number,
     * lang=en) in a single request. German printings usually carry no
     * prices at Scryfall, the English printing of the same edition does
     * (e.g. Eingefroren CSP 35 de: eur=null, en: 0,08 €); existing
     * collection entries from before v1.9 also lack released_at, which
     * the release-date sort needs. Each price field is filled only from
     * its own counterpart — a foil price is never shown for a normal
     * copy or vice versa; when the English printing has no price either
     * (Yuna FIN 549: eur=null, only eur_foil), the field honestly stays
     * empty ("–"). Blocking network call — run off the UI thread,
     * ideally async after the card is already added so scanning is
     * never slowed down. Returns FILL_FILLED / FILL_NONE / FILL_FAILED.
     */
    public static int fillMissingMeta(CardEntry c) {
        if (c == null || (!c.needsPrice() && !c.releasedAt.isEmpty()
                && c.typeLine != null && !c.typeLine.isEmpty()))
            return FILL_NONE;
        if (c.set == null || c.set.isEmpty()
                || c.collector == null || c.collector.isEmpty()) return FILL_NONE;
        Prices p = englishPrices(c.set, c.collector);
        if (p == null) return FILL_FAILED;
        boolean changed = false;
        if (c.priceEur == null && p.eur != null) { c.priceEur = p.eur; changed = true; }
        if (c.priceFoil == null && p.eurFoil != null) { c.priceFoil = p.eurFoil; changed = true; }
        if (c.priceUsd == null && p.usd != null) { c.priceUsd = p.usd; changed = true; }
        if (c.priceUsdFoil == null && p.usdFoil != null) { c.priceUsdFoil = p.usdFoil; changed = true; }
        if (c.releasedAt.isEmpty() && !p.releasedAt.isEmpty()) {
            c.releasedAt = p.releasedAt; changed = true;
        }
        // v1.27: type line for the type sort/emblem, real Scryfall
        // type_line of the same edition — never guessed.
        if ((c.typeLine == null || c.typeLine.isEmpty())
                && !p.typeLine.isEmpty()) {
            c.typeLine = p.typeLine; changed = true;
        }
        return changed ? FILL_FILLED : FILL_NONE;
    }

    /** Prices of the English printing; null on network/HTTP failure. */
    private static Prices englishPrices(String set, String collector) {
        String s = set.toLowerCase(java.util.Locale.ROOT);
        String n = collector.toLowerCase(java.util.Locale.ROOT);
        String key = s + "/" + n;
        Prices hit = EN_PRICE_CACHE.get(key);
        if (hit != null) return hit;
        synchronized (PRICE_LOCK) {
            hit = EN_PRICE_CACHE.get(key);
            if (hit != null) return hit;
            long wait = lastPriceRequestAt + 110 - System.currentTimeMillis();
            if (wait > 0) {
                try { Thread.sleep(wait); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            lastPriceRequestAt = System.currentTimeMillis();
            try {
                JSONObject o = get(BASE + "/cards/" + s + "/"
                        + URLEncoder.encode(n, "UTF-8") + "/en");
                JSONObject prices = o.optJSONObject("prices");
                Prices p = new Prices(
                        prices != null && !prices.isNull("eur")
                                ? prices.optDouble("eur") : null,
                        prices != null && !prices.isNull("eur_foil")
                                ? prices.optDouble("eur_foil") : null,
                        prices != null && !prices.isNull("usd")
                                ? prices.optDouble("usd") : null,
                        prices != null && !prices.isNull("usd_foil")
                                ? prices.optDouble("usd_foil") : null,
                        o.optString("released_at"),
                        o.optString("type_line"));
                EN_PRICE_CACHE.put(key, p);
                return p;
            } catch (Exception e) {
                if (e.getMessage() != null && e.getMessage().contains("HTTP 404")) {
                    // No English printing of this edition: definitive,
                    // cache the empty result instead of asking again.
                    Prices empty = new Prices(null, null, null, null, "", "");
                    EN_PRICE_CACHE.put(key, empty);
                    return empty;
                }
                return null; // transient failure: not cached, retry later
            }
        }
    }

    /**
     * Exact printing in one language (v1.18: the scanned card's
     * language is stored, an English Monkey Cage stays English).
     * Returns null when that language printing does not exist.
     */
    public static CardEntry bySetCollectorLang(String set, String collector,
                                               String lang) {
        String s = set.toLowerCase(java.util.Locale.ROOT);
        String n = collector.toLowerCase(java.util.Locale.ROOT);
        String l = "en".equals(lang) ? "en" : "de";
        String cacheKey = "set:" + s + "/" + n + "/" + l;
        CardEntry hit = CACHE.get(cacheKey);
        if (hit != null) return copy(hit);
        try {
            CardEntry card = parseCard(get(BASE + "/cards/" + s + "/"
                    + URLEncoder.encode(n, "UTF-8") + "/" + l));
            CACHE.put(cacheKey, card);
            return copy(card);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Exact printing by set code + collector number; German first, then English. */
    public static CardEntry bySetCollector(String set, String collector) {
        CardEntry de = bySetCollectorLang(set, collector, "de");
        return de != null ? de : bySetCollectorLang(set, collector, "en");
    }

    /**
     * By (printed German or English) name. German exact search and fuzzy
     * English lookup run in parallel instead of one after another.
     */
    public static CardEntry byName(String name) {
        String cacheKey = "name:" + name.toLowerCase();
        CardEntry hit = CACHE.get(cacheKey);
        if (hit != null) return copy(hit);
        Future<CardEntry> german = POOL.submit(() -> {
            try {
                String q = "lang:de !\"" + name.replace("\"", "") + "\"";
                JSONObject r = get(BASE + "/cards/search?unique=prints&order=released&dir=desc&q="
                        + URLEncoder.encode(q, "UTF-8"));
                JSONArray data = r.optJSONArray("data");
                if (data != null && data.length() > 0) return parseCard(data.getJSONObject(0));
            } catch (Exception ignored) {}
            return null;
        });
        Future<CardEntry> fuzzy = POOL.submit(() -> {
            try {
                JSONObject o = get(BASE + "/cards/named?fuzzy=" + URLEncoder.encode(name, "UTF-8"));
                // v1.18: keep the English printing English — the old
                // conversion to the German printing logged an English
                // card as German. decide() resolves the language.
                return parseCard(o);
            } catch (Exception ignored) {}
            return null;
        });
        CardEntry deHit = await(german);
        CardEntry enHit = await(fuzzy);
        // Exact printed (German) name wins de, exact English name wins
        // en; otherwise German preference as before.
        CardEntry result;
        if (deHit != null && name.equalsIgnoreCase(deHit.name)) result = deHit;
        else if (enHit != null && name.equalsIgnoreCase(enHit.englishName))
            result = enHit;
        else result = deHit != null ? deHit : enHit;
        if (result != null) CACHE.put(cacheKey, result);
        return copy(result);
    }

    private static CardEntry await(Future<CardEntry> f) {
        try { return f.get(); } catch (Exception e) { return null; }
    }

    private static final Map<String, List<CardEntry>> NAME_CANDIDATES_CACHE =
            new ConcurrentHashMap<>();

    /**
     * Printings that could match an OCR name, for correction/ranking when
     * name and edition disagree or no edition was read: German and
     * English printings (v1.18, language resolved in decide()), then
     * the longest name token (one garbled word must not hide the
     * card). Cached per name; copies are returned.
     */
    public static List<CardEntry> nameCandidates(String name) {
        String cacheKey = name.toLowerCase(java.util.Locale.ROOT);
        List<CardEntry> hit = NAME_CANDIDATES_CACHE.get(cacheKey);
        if (hit != null) {
            List<CardEntry> copies = new ArrayList<>();
            for (CardEntry c : hit) copies.add(copy(c));
            return copies;
        }
        String longest = "";
        for (String tok : name.split("\\s+"))
            if (tok.length() > longest.length()) longest = tok;
        // v1.18: German AND English printings in parallel — decide()
        // collapses them per edition and picks the language of the
        // read name (Monkey Cage = en, Affenkäfig = de). The old
        // German-first break only ever returned German printings for
        // an English name.
        List<CardEntry> out = searchPrints("lang:de " + name, name);
        if (out.isEmpty() && longest.length() >= 5)
            out = searchPrints("lang:de " + longest, longest);
        if (!out.isEmpty()) NAME_CANDIDATES_CACHE.put(cacheKey, out);
        List<CardEntry> copies = new ArrayList<>();
        for (CardEntry c : out) copies.add(copy(c));
        return copies;
    }

    /** Printings for a query in German and English, merged by id. */
    private static List<CardEntry> searchPrints(String deQuery, String enQuery) {
        Future<List<CardEntry>> deF = POOL.submit(() -> searchQuery(deQuery));
        Future<List<CardEntry>> enF = POOL.submit(() -> searchQuery(enQuery));
        List<CardEntry> out = new ArrayList<>();
        for (Future<List<CardEntry>> f : new Future[]{deF, enF}) {
            try {
                for (CardEntry c : f.get()) {
                    boolean dup = false;
                    for (CardEntry e : out) if (e.id.equals(c.id)) { dup = true; break; }
                    if (!dup) out.add(c);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static List<CardEntry> searchQuery(String q) {
        List<CardEntry> out = new ArrayList<>();
        try {
            JSONObject r = get(BASE + "/cards/search?unique=prints"
                    + "&order=released&dir=desc&q=" + URLEncoder.encode(q, "UTF-8"));
            JSONArray data = r.optJSONArray("data");
            if (data != null)
                for (int i = 0; i < Math.min(data.length(), 40); i++)
                    out.add(parseCard(data.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    private static final Map<String, Integer> EXACT_TOTAL_CACHE =
            new ConcurrentHashMap<>();

    /**
     * Proven number of printings of an exact English name (v1.16): the
     * scanner may auto-add a name-only reading only when this is 1 — a
     * single existing printing cannot be the wrong edition. Returns -1
     * when unknown (German printed name with no English exact hit, or a
     * network error): unknown never counts as unique. Cached per name.
     */
    public static int exactNameTotal(String name) {
        if (name == null || name.trim().isEmpty()) return -1;
        String key = name.toLowerCase(java.util.Locale.ROOT);
        Integer hit = EXACT_TOTAL_CACHE.get(key);
        if (hit != null) return hit;
        try {
            String q = "!\"" + name.replace("\"", "") + "\"";
            JSONObject r = get(BASE + "/cards/search?unique=prints&q="
                    + URLEncoder.encode(q, "UTF-8"));
            int total = r.optInt("total_cards", -1);
            int result = total > 0 ? total : -1;
            EXACT_TOTAL_CACHE.put(key, result);
            return result;
        } catch (Exception e) {
            // HTTP 404 = no exact English printing: definitively unknown
            // for a German name, cache it; transient errors retry later.
            if (e.getMessage() != null && e.getMessage().contains("HTTP 404")) {
                EXACT_TOTAL_CACHE.put(key, -1);
                return -1;
            }
            return -1;
        }
    }

    /** Manual search: printings matching the query (German + English names). */
    public static List<CardEntry> search(String query) {
        List<CardEntry> out = new ArrayList<>();
        String[] queries = {
            "lang:de " + query,
            query
        };
        for (String q : queries) {
            try {
                JSONObject r = get(BASE + "/cards/search?unique=prints&order=name&q="
                        + URLEncoder.encode(q, "UTF-8"));
                JSONArray data = r.optJSONArray("data");
                if (data != null) {
                    for (int i = 0; i < Math.min(data.length(), 40); i++) {
                        CardEntry c = parseCard(data.getJSONObject(i));
                        boolean dup = false;
                        for (CardEntry e : out) if (e.id.equals(c.id)) { dup = true; break; }
                        if (!dup) out.add(c);
                    }
                }
            } catch (Exception ignored) {}
            if (!out.isEmpty()) break;
        }
        return out;
    }
}
