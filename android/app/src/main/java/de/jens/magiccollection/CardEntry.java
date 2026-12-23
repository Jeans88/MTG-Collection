package de.jens.magiccollection;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class CardEntry {
    public String id = "";
    public String name = "";          // printed (German) name if available
    public String englishName = "";
    public String set = "";
    public String setName = "";
    public String collector = "";
    public String rarity = "";
    public String manaCost = "";
    public String typeLine = "";
    public String oracleText = "";
    public List<String> colors = new ArrayList<>();
    public List<String> colorIdentity = new ArrayList<>(); // lands: colors=[] but identity has the colour
    public String imageUrl = "";
    public String imageSmall = "";
    // Scryfall image_status of this printing. Transient, never
    // serialised (shared file format unchanged).
    // v1.23 (Jens, correcting v1.22): the real cover is always shown
    // when it can be loaded, whatever image_status says; the real
    // Magic card back is only the replacement when the cover cannot
    // be loaded — never another printing's image, never invented.
    public String imageStatus = "";
    public Double priceEur = null;
    public Double priceFoil = null;    // EUR foil price
    public Double priceUsd = null;     // v1.25: real Scryfall USD price
    public Double priceUsdFoil = null; // v1.25: real Scryfall USD foil price
    public String releasedAt = "";    // Scryfall released_at (yyyy-MM-dd), "" = not loaded yet
    public String lang = "";          // printing language "de"/"en", "" = legacy entry (v1.18)
    public int count = 1;
    public boolean foil = false;
    public long addedAt = System.currentTimeMillis();

    public String key() { return id + (foil ? "|foil" : "|normal"); }

    /**
     * Price shown for this copy, in the selected currency (v1.25:
     * Euro or US Dollar, real Scryfall prices, never converted).
     * Foil copies show the foil price, normal copies the normal
     * price; when that exact price is missing the result is null
     * ("–"), never the other variant's or currency's price.
     */
    public Double effectivePrice() {
        // v1.34: eleven selectable currencies, but real Scryfall
        // prices only in EUR/USD. Every other currency honestly
        // has no price (null -> "-"), never a converted amount.
        if (L10n.isUsd()) return foil ? priceUsdFoil : priceUsd;
        if ("EUR".equals(L10n.currency()))
            return foil ? priceFoil : priceEur;
        return null;
    }

    /** True when the price shown for this copy (selected currency,
     *  foil/normal) is missing; the background completion then
     *  fetches EUR and USD (normal + foil) together from the
     *  English printing. */
    public boolean needsPrice() {
        // Only EUR/USD prices can be completed; in a currency
        // without real prices there is nothing to fetch.
        return L10n.hasRealPrices() && effectivePrice() == null;
    }

    public String displayName() { return name.isEmpty() ? englishName : name; }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id); o.put("name", name); o.put("englishName", englishName);
            o.put("set", set); o.put("setName", setName); o.put("collector", collector);
            o.put("rarity", rarity); o.put("manaCost", manaCost); o.put("typeLine", typeLine);
            o.put("oracleText", oracleText);
            o.put("colors", new JSONArray(colors));
            o.put("colorIdentity", new JSONArray(colorIdentity));
            o.put("imageUrl", imageUrl); o.put("imageSmall", imageSmall);
            if (priceEur != null) o.put("priceEur", priceEur);
            if (priceFoil != null) o.put("priceFoil", priceFoil);
            if (priceUsd != null) o.put("priceUsd", priceUsd);
            if (priceUsdFoil != null) o.put("priceUsdFoil", priceUsdFoil);
            o.put("releasedAt", releasedAt);
            o.put("lang", lang);
            o.put("count", count); o.put("foil", foil); o.put("addedAt", addedAt);
        } catch (Exception ignored) {}
        return o;
    }

    public static CardEntry fromJson(JSONObject o) {
        CardEntry c = new CardEntry();
        c.id = o.optString("id"); c.name = o.optString("name");
        c.englishName = o.optString("englishName");
        c.set = o.optString("set"); c.setName = o.optString("setName");
        c.collector = o.optString("collector"); c.rarity = o.optString("rarity");
        c.manaCost = o.optString("manaCost"); c.typeLine = o.optString("typeLine");
        c.oracleText = o.optString("oracleText");
        JSONArray arr = o.optJSONArray("colors");
        if (arr != null) for (int i = 0; i < arr.length(); i++) c.colors.add(arr.optString(i));
        JSONArray idArr = o.optJSONArray("colorIdentity");
        if (idArr != null) for (int i = 0; i < idArr.length(); i++) c.colorIdentity.add(idArr.optString(i));
        if (c.colorIdentity.isEmpty()) c.colorIdentity.addAll(c.colors);
        c.imageUrl = o.optString("imageUrl"); c.imageSmall = o.optString("imageSmall");
        if (o.has("priceEur") && !o.isNull("priceEur")) c.priceEur = o.optDouble("priceEur");
        if (o.has("priceFoil") && !o.isNull("priceFoil")) c.priceFoil = o.optDouble("priceFoil");
        if (o.has("priceUsd") && !o.isNull("priceUsd")) c.priceUsd = o.optDouble("priceUsd");
        if (o.has("priceUsdFoil") && !o.isNull("priceUsdFoil")) c.priceUsdFoil = o.optDouble("priceUsdFoil");
        c.releasedAt = o.optString("releasedAt");
        c.lang = o.optString("lang");
        c.count = Math.max(1, o.optInt("count", 1));
        c.foil = o.optBoolean("foil", false);
        c.addedAt = o.optLong("addedAt", System.currentTimeMillis());
        return c;
    }
}
