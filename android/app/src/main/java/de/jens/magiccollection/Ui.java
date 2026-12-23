package de.jens.magiccollection;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ImageSpan;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Ui {
    // NOTE: Android's ICU regex engine requires the closing brace to be
    // escaped too ("\\{[^}]+\\}"). The unescaped form "\\{[^}]+}" compiles
    // on desktop Java but throws PatternSyntaxException on Android
    // (crash in v1.2 when opening the card detail view).
    private static final Pattern MANA_SYMBOL = Pattern.compile("\\{[^}]+\\}");

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /**
     * Price in the selected currency (v1.25: Euro default, US Dollar
     * in the settings). Real Scryfall prices only, never converted;
     * a missing price honestly stays "–".
     */
    public static String money(Double p) {
        if (p == null) return "– " + L10n.currencySymbol();
        // Number format follows the app language, like the web
        // version (v1.34, eleven languages); the amount itself is
        // always the real Scryfall price, never converted.
        Locale locale;
        switch (L10n.lang()) {
            case "de": locale = Locale.GERMANY; break;
            case "es": locale = new Locale("es", "ES"); break;
            case "fr": locale = Locale.FRANCE; break;
            case "it": locale = Locale.ITALY; break;
            case "pt": locale = new Locale("pt", "PT"); break;
            case "ja": locale = Locale.JAPAN; break;
            case "ko": locale = Locale.KOREA; break;
            case "ru": locale = new Locale("ru", "RU"); break;
            case "zhs": locale = Locale.SIMPLIFIED_CHINESE; break;
            case "zht": locale = Locale.TRADITIONAL_CHINESE; break;
            default: locale = Locale.UK; break;
        }
        java.text.NumberFormat format =
                java.text.NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(java.util.Currency.getInstance(
                L10n.currency()));
        return format.format(p);
    }

    /** Resource name for a mana symbol like {R}, {G/W}, {2/U}, {T}. Matches tools/make_symbols.py */
    public static String manaResName(String symbol) {
        String s = symbol.replace("{", "").replace("}", "").toLowerCase(Locale.ROOT);
        s = s.replace("/", "_").replace("½", "half").replace("∞", "inf");
        s = s.replaceAll("[^a-z0-9_]", "_");
        return "mana_" + s;
    }

    public static int manaResId(Context ctx, String symbol) {
        return ctx.getResources().getIdentifier(manaResName(symbol), "drawable", ctx.getPackageName());
    }

    /**
     * Fills a horizontal layout with original mana symbol icons for a cost
     * like {2}{R}{R}. Never throws: on any failure the cost is shown as
     * plain text instead, so the detail view cannot crash here.
     */
    public static void addManaSymbols(Context ctx, LinearLayout row, String manaCost, int sizeDp) {
        row.removeAllViews();
        if (manaCost == null || manaCost.isEmpty()) return;
        try {
            Matcher m = MANA_SYMBOL.matcher(manaCost);
            boolean any = false;
            while (m.find()) {
                int res = manaResId(ctx, m.group());
                if (res == 0) continue;
                ImageView iv = new ImageView(ctx);
                int s = dp(ctx, sizeDp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
                lp.setMarginEnd(dp(ctx, 2));
                iv.setLayoutParams(lp);
                iv.setImageResource(res);
                row.addView(iv);
                any = true;
            }
            if (!any) throw new IllegalStateException("no mana symbols rendered");
        } catch (Throwable t) {
            row.removeAllViews();
            TextView tv = new TextView(ctx);
            tv.setText(manaCost);
            tv.setTextColor(Color.parseColor("#EAF0FA"));
            row.addView(tv);
        }
    }

    /**
     * Sets card text on a TextView, replacing mana symbols like {T} or {G}
     * with the original symbol icons inline. Never throws: on any failure
     * the plain text (with {T} etc.) is shown instead.
     */
    public static void setManaText(TextView tv, String text) {
        if (text == null) {
            tv.setText("");
            return;
        }
        try {
            Context ctx = tv.getContext();
            int size = Math.round(tv.getTextSize() * 1.15f);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            Matcher m = MANA_SYMBOL.matcher(text);
            int last = 0;
            while (m.find()) {
                sb.append(text, last, m.start());
                int res = manaResId(ctx, m.group());
                Drawable d = res == 0 ? null : ctx.getDrawable(res);
                if (d == null) {
                    sb.append(m.group());
                } else {
                    d.setBounds(0, 0, size, size);
                    int start = sb.length();
                    sb.append(m.group());
                    sb.setSpan(new ImageSpan(d, ImageSpan.ALIGN_CENTER),
                            start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                last = m.end();
            }
            sb.append(text, last, text.length());
            tv.setText(sb);
        } catch (Throwable t) {
            tv.setText(text);
        }
    }

    /** Set-symbol colour by rarity: web dark-scheme .rarity-* values. */
    public static int rarityColor(String rarity) {
        switch (rarity == null ? "" : rarity) {
            case "mythic": return Color.parseColor("#F0834C");
            case "rare": return Color.parseColor("#D8B45A");
            case "uncommon": return Color.parseColor("#A8BCCB");
            case "special": case "bonus": return Color.parseColor("#C9A2E8");
            default: return Color.parseColor("#EAF0FA"); // common: on-surface
        }
    }

    /**
     * Rarity gem (rotated square in the layout), web RARITY_GEM
     * gradients: black / silver / gold / mythic orange / purple.
     */
    public static GradientDrawable rarityGemDrawable(Context ctx, String rarity) {
        int[] stops;
        switch (rarity == null ? "" : rarity) {
            case "mythic": stops = new int[]{0xFFFFB37A, 0xFFD84E1B}; break;
            case "rare": stops = new int[]{0xFFF6E2A0, 0xFFB08A2E}; break;
            case "uncommon": stops = new int[]{0xFFE8EEF2, 0xFF93A7B4}; break;
            case "special": case "bonus":
                stops = new int[]{0xFFD9B8F0, 0xFF7A3FA3}; break;
            default: stops = new int[]{0xFF3A3A3A, 0xFF101010}; break;
        }
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, stops);
        g.setCornerRadius(dp(ctx, 2));
        g.setStroke(Math.max(1, dp(ctx, 1)), 0x66FFFFFF);
        return g;
    }

    /** Card-frame ring tint by colour, web frameTint(). */
    public static int frameTint(java.util.List<String> colors) {
        if (colors == null || colors.isEmpty()) return Color.parseColor("#7E90B2");
        if (colors.size() > 1) return Color.parseColor("#C9A227");
        switch (colors.get(0)) {
            case "W": return Color.parseColor("#E6DDAE");
            case "U": return Color.parseColor("#2F6FB4");
            case "B": return Color.parseColor("#4A3F5C");
            case "R": return Color.parseColor("#C33D1E");
            case "G": return Color.parseColor("#2E7D3B");
            default: return Color.parseColor("#7E90B2");
        }
    }

    /**
     * Web .card-frame background: black edge (#05060A) with a 2dp
     * colour-tinted ring and ~5% corners.
     */
    public static GradientDrawable cardFrameDrawable(Context ctx, CardEntry c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(Color.parseColor("#05060A"));
        g.setCornerRadius(dp(ctx, 6));
        g.setStroke(dp(ctx, 2), frameTint(c.colors));
        return g;
    }

    public static String rarityDe(String rarity) {
        switch (rarity == null ? "" : rarity) {
            case "mythic": return "Mythic Rare";
            case "rare": return "Rare";
            case "uncommon": return "Uncommon";
            case "common": return "Common";
            case "special": return "Special";
            case "bonus": return "Bonus";
            default: return rarity == null ? "" : rarity;
        }
    }
}
