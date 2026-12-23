package de.jens.magiccollection;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.snackbar.Snackbar;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    // Tri-state colour filter: 0 neutral, 1 included, 2 excluded.
    // Button order (Jens, v1.10): White, Blue, Red, Black, Green, Colorless
    // (Red/Black swapped vs. 1.9; filter logic unchanged).
    private static final String[] FILTER_COLORS = {"W", "U", "R", "B", "G", "C"};
    private static final String[] FILTER_NAMES = {"White", "Blue", "Red", "Black", "Green", "Colorless"};
    private final Map<String, Integer> filterState = new HashMap<>();
    // v1.30 (Jens): type emblems under the colours are a filter too.
    // Selected primary types (CardTypes constants); empty = all
    // types. Several types combine like the included colours.
    private final java.util.Set<Integer> typeFilter = new java.util.HashSet<>();
    private final List<CardEntry> shown = new ArrayList<>();
    private Store store;
    private Adapter adapter;
    private TextView totalText, countText, emptyText;
    // v1.27 (Jens' note): total value counts up in ~2.5s at app
    // start (after the splash) with a sparkle effect; bolder type.
    private SparkleView totalSparkle;
    private android.animation.ValueAnimator totalAnimator;
    private boolean totalCountUpPending;
    private double totalCountUpTarget;
    private int sortMode = Sorts.NEWEST; // see Sorts.LABELS, persisted
    private View splashOverlay; // start animation (v1.11, 2.0s since v1.12), cold start only
    // v1.20 joint scrolling: header overlay + accumulated grid scroll.
    private RecyclerView grid;
    private View headerBar;
    private View titleBlock;
    private int gridScrollY;
    // v1.22 shrinking filter bar (Jens, like the web app): scrolling
    // down shrinks the pinned filter panel to about half height with
    // only the six colour symbols; scrolling up grows it back with
    // sort/export. Direction threshold + lock after toggling
    // (web: 28px / 450ms) so the height change cannot flip it back.
    private View filterPanel;
    private View settingsBtn; // gear top right, scrolls away with header (v1.24)
    // v1.33 (Jens): Drive sync lives in Settings (Sync tab), not as
    // a panel on the main screen; its status view exists only while
    // the settings dialog is open.
    private TextView settingsDriveStatus;
    private View topBtn; // scroll-to-top arrow, right side (v1.24)
    private View filterButtonRow;
    // v1.31 (Jens correction): the type name sits directly under
    // each type emblem (no separate legend); in the shrunk bar the
    // names fold away, colours + emblems stay tappable.
    private final List<TextView> typeFilterLabels = new ArrayList<>();
    private int typeFilterCellPx; // emblem cell size, for shrink math
    private int lastFilterPanelWidthPx; // rebuild filters on resize (v1.33)
    private float typeLabelFold = 1f; // 1 = names shown, 0 = folded (v1.31)
    private boolean filterShrunk;
    private int filterScrollAccum;
    private long filterToggleLockUntil;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService priceIo = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        L10n.applyTo(findViewById(android.R.id.content));
        // Start animation only on a cold start of MainActivity.
        // Returning from scanner/detail reuses this activity (no
        // onCreate), and a recreation (rotation/process restore) has
        // savedInstanceState != null, so it never replays. The overlay
        // goes on before the collection loads below, so the collection
        // loads in parallel underneath and is usable after 2.0s.
        if (savedInstanceState == null) showSplash();
        applyGlassBlur();
        store = Store.get(this);
        totalText = findViewById(R.id.totalText);
        totalSparkle = findViewById(R.id.totalSparkle);
        // Count-up only on a cold start, once the splash is gone.
        totalCountUpPending = savedInstanceState == null;
        countText = findViewById(R.id.countText);
        emptyText = findViewById(R.id.emptyText);
        grid = findViewById(R.id.grid);
        grid.setLayoutManager(new GridLayoutManager(this, 3));
        // v1.19: the grid runs full-screen behind the header so cards
        // shine through the translucent sticky filter panel while
        // scrolling (like the web app). Top padding = full header
        // height (title + filter) + 6dp, so at rest the first cards sit
        // below the header; the padding scrolls away (clipToPadding is
        // false in the layout) and cards slide under the glass panel.
        // v1.20: the header is a plain overlay, NOT an AppBarLayout.
        // AppBarLayout consumed the nested-scroll movement to collapse
        // the title first and only then let the grid scroll, so the
        // filter moved up while the cards stood still (Jens' report).
        // Now the header translation follows the grid's own scroll
        // distance 1:1: title, filter and cards move together from the
        // first pixel until the title block is gone; then the header
        // stops, the filter panel stays pinned at the top and the
        // cards glide underneath it — the web app's sticky behaviour.
        headerBar = findViewById(R.id.headerBar);
        titleBlock = findViewById(R.id.titleBlock);
        filterPanel = findViewById(R.id.filterPanel);
        filterButtonRow = findViewById(R.id.filterButtonRow);
        headerBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            // Grid top padding = FULL header height + 6dp. While the
            // filter bar is shrunk (v1.22) the header is shorter, but
            // the padding must not follow or the cards would jump.
            if (!filterShrunk) {
                // v1.29 safety cap: the grid top padding must never
                // push the cards off screen, whatever the header
                // measures (the v1.28 sparkle layer made the header
                // full-screen tall; Jens saw no cards at all).
                int screenH = getResources().getDisplayMetrics().heightPixels;
                int top = Math.min(v.getHeight() + Ui.dp(this, 6),
                        Math.round(screenH * 0.72f));
                if (grid.getPaddingTop() != top) {
                    grid.setPadding(grid.getPaddingLeft(), top,
                            grid.getPaddingRight(), grid.getPaddingBottom());
                }
            }
            applyHeaderOffset();
            updateGridClip();
        });
        grid.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, orr, ob) -> updateGridClip());
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                gridScrollY += dy;
                // Back at the very top the header must be fully back,
                // whatever the accumulated distance says.
                if (!rv.canScrollVertically(-1) || gridScrollY < 0) gridScrollY = 0;
                applyHeaderOffset();
                updateFilterShrink(dy);
                updateTopButton();
            }
        });
        // Recreation (rotation/process restore) can restore a scrolled
        // grid while gridScrollY starts at 0; sync the header once the
        // restored position is laid out.
        grid.post(() -> {
            if (gridScrollY == 0 && grid.canScrollVertically(-1)) {
                int offset = grid.computeVerticalScrollOffset();
                if (offset > 0) {
                    gridScrollY = offset;
                    applyHeaderOffset();
                    updateTopButton();
                }
            }
        });
        adapter = new Adapter();
        grid.setAdapter(adapter);
        buildFilterRow();
        buildTypeFilterRow();
        // v1.33: if the window gets narrower/wider without a
        // recreation (split screen, foldable), rebuild both filter
        // rows for the new width so the type emblems stay exactly
        // under the gaps between the colours and nothing sticks
        // out of the frame. Filter state is kept.
        filterPanel.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, orr, ob) -> {
                    int width = r - l;
                    if (lastFilterPanelWidthPx != 0
                            && Math.abs(width - lastFilterPanelWidthPx)
                                    > Ui.dp(this, 2)) {
                        buildFilterRow();
                        buildTypeFilterRow();
                        if (filterShrunk)
                            filterPanel.setClipBounds(null);
                    updateGridClip();
                    }
                    lastFilterPanelWidthPx = width;
                });
        ((com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton) findViewById(R.id.scanFab)).setTextColor(Color.parseColor("#402D00"));
        findViewById(R.id.scanFab).setOnClickListener(v -> {
            v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(160)
                            .setInterpolator(new OvershootInterpolator(2f)).start()).start();
            startActivity(new Intent(this, ScanActivity.class));
        });
        findViewById(R.id.plusBtn).setOnClickListener(v -> showSearch());
        settingsBtn = findViewById(R.id.settingsBtn);
        settingsBtn.setOnClickListener(v -> showSettings());
        topBtn = findViewById(R.id.topBtn);
        topBtn.setOnClickListener(v -> grid.smoothScrollToPosition(0));
        updateTopButton();
        findViewById(R.id.exportBtn).setOnClickListener(v -> showExport());
        sortMode = getSharedPreferences(App.PREFS, MODE_PRIVATE)
                .getInt("sortMode", Sorts.NEWEST);
        if (!Sorts.isValid(sortMode)) sortMode = Sorts.NEWEST;
        Button sortBtn = findViewById(R.id.sortBtn);
        updateSortButton(sortBtn);
        // v1.9: tapping opens a picker sheet with all sort orders and
        // the current one marked — no more cycling through on each tap.
        sortBtn.setOnClickListener(v -> showSortPicker());
        // v1.33: no Drive panel on the main screen any more;
        // connect/save/load/status are in Settings > Sync.
        showPreviousCrashIfAny();
        // Fresh install / empty collection: restore from Drive automatically.
        if (store.cards.isEmpty() && DriveBackup.isConnected(this)) {
            driveLoad(true);
        }
    }

    /**
     * v1.20: move the header overlay up by exactly the grid's scroll
     * distance, clamped to the title block's height. Below the clamp,
     * title + filter + cards move together 1:1 with the finger; at the
     * clamp the title is gone, the filter panel is pinned at the top
     * (its 8dp top margin remains, as in the old collapsed AppBar) and
     * the cards keep scrolling underneath its translucent glass.
     */
    /**
     * v1.34 (Jens, screenshot 23.12.2026: "Ueber den Karten ist der
     * Rahmen von dem Filter"): the filter frame must end cleanly
     * above the cards, never overlap the card grid. The grid is
     * therefore clipped exactly at the filter panel's bottom edge
     * (in grid coordinates): cards slide up to that edge and stop
     * being visible there instead of shining through / lying under
     * the frame. Updated on every header movement and every frame
     * of the shrink/grow animation, so it stays exact and fluid
     * while scrolling and shrinking.
     */
    private void updateGridClip() {
        if (grid == null || headerBar == null || filterPanel == null)
            return;
        try {
            int panelBottom = Math.round(headerBar.getTop()
                    + headerBar.getTranslationY())
                    + filterPanel.getTop() + filterPanel.getHeight();
            int top = Math.max(0, Math.min(panelBottom, grid.getHeight()));
            android.graphics.Rect clip = grid.getClipBounds();
            if (clip == null || clip.top != top
                    || clip.right != grid.getWidth()
                    || clip.bottom != grid.getHeight()) {
                grid.setClipBounds(new android.graphics.Rect(
                        0, top, grid.getWidth(), grid.getHeight()));
            }
        } catch (Throwable ignored) {
        }
    }

    private void applyHeaderOffset() {
        if (headerBar == null || titleBlock == null) return;
        int max = titleBlock.getHeight();
        headerBar.setTranslationY(-Math.min(gridScrollY, max));
        updateGridClip();
        // Settings gear scrolls away with the header (Jens, v1.24).
        if (settingsBtn != null)
            settingsBtn.setTranslationY(-Math.min(gridScrollY, max));
    }

    /** Scroll-to-top arrow (v1.24, Jens): only when not at the top. */
    private void updateTopButton() {
        if (topBtn == null) return;
        boolean show = gridScrollY > Ui.dp(this, 400);
        if (show && topBtn.getVisibility() != View.VISIBLE) {
            topBtn.setVisibility(View.VISIBLE);
            topBtn.setAlpha(0f);
            topBtn.animate().alpha(1f).setDuration(180).start();
        } else if (!show && topBtn.getVisibility() == View.VISIBLE) {
            topBtn.animate().alpha(0f).setDuration(180)
                    .withEndAction(() -> topBtn.setVisibility(View.GONE)).start();
        }
    }

    /**
     * Settings (v1.24, Jens): pick the app language, English default.
     * v1.25: a real flag mini-image before each language name (flag
     * emojis showed as two letters on Jens' POCO), plus the price
     * currency choice Euro / US Dollar (Euro default, real Scryfall
     * prices, never converted).
     * v1.33 (Jens): Drive synchronisation belongs in the settings,
     * not as its own panel on the main screen. The settings now
     * have three tabs: Language, Currency and Sync (with Drive:
     * status, connect, save, load — same functions as before,
     * only the place changed).
     */
    private void showSettings() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        final android.app.Dialog[] dialogHolder = new android.app.Dialog[1];

        // Tab bar: Language | Currency | Sync
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] tabLabels = {L10n.tr("Language"), L10n.tr("Currency"),
                L10n.tr("Sync")};
        MaterialButton[] tabs = new MaterialButton[tabLabels.length];
        for (int i = 0; i < tabLabels.length; i++) {
            MaterialButton tab = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            tab.setText(tabLabels[i]);
            tab.setAllCaps(false);
            tab.setTextSize(14);
            tab.setMaxLines(1);
            tab.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sizeDetailButton(tab, 0);
            tab.setMinHeight(Ui.dp(this, 44));
            tab.setMinimumHeight(Ui.dp(this, 44));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, Ui.dp(this, 44), 1f);
            if (i > 0) tlp.setMarginStart(Ui.dp(this, 6));
            tab.setLayoutParams(tlp);
            tabs[i] = tab;
            tabRow.addView(tab);
        }
        root.addView(tabRow);

        // Pages under the tabs; the list height is capped so title,
        // tabs and Close stay on screen on shorter phones and the
        // choices scroll inside (v1.26).
        // v1.34 (Jens): the settings window always stays the same
        // size, also when switching tabs. The page area therefore
        // fills the fixed window and scrolls internally when a tab
        // (eleven languages / eleven currencies) needs more room.
        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = Ui.dp(this, 8);
        scroll.setLayoutParams(slp);
        LinearLayout pages = new LinearLayout(this);
        pages.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(pages);
        root.addView(scroll);

        LinearLayout[] pageViews = new LinearLayout[3];
        for (int i = 0; i < pageViews.length; i++) {
            pageViews[i] = new LinearLayout(this);
            pageViews[i].setOrientation(LinearLayout.VERTICAL);
            pages.addView(pageViews[i]);
        }

        // --- Language tab ---
        // v1.34 (Jens): tapping a language must not move the settings
        // window. The language now applies in place (no dismiss, no
        // recreate) and the dialog keeps one fixed size (below), so
        // nothing shifts; only the check mark and the texts change.
        final TextView[] langChecks = new TextView[L10n.CODES.length];
        final MaterialButton[] syncButtons = new MaterialButton[3];
        final TextView[] dialogTitle = new TextView[1];
        final MaterialButton[] dialogClose = new MaterialButton[1];
        final TextView[] currencyLabels = new TextView[L10n.CURRENCIES.length];
        final TextView[] currencyNote = new TextView[1];
        for (int i = 0; i < L10n.CODES.length; i++) {
            final int which = i;
            ImageView flag = new ImageView(this);
            flag.setImageResource(L10n.FLAG_RES[i]);
            // v1.26 (Jens): straight rectangular flag, real ratio,
            // thin light edge so white parts stay visible on blue.
            flag.setScaleType(ImageView.ScaleType.FIT_CENTER);
            flag.setAdjustViewBounds(true);
            flag.setMaxHeight(Ui.dp(this, 29));
            flag.setBackgroundResource(R.drawable.flag_border_bg);
            flag.setPadding(Ui.dp(this, 1), Ui.dp(this, 1),
                    Ui.dp(this, 1), Ui.dp(this, 1));
            flag.setContentDescription(L10n.NAMES[i]);
            flag.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(this, 38), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout langRow = settingsRow(flag, L10n.NAMES[i],
                    L10n.CODES[i].equals(L10n.lang()), v -> {
                        if (L10n.CODES[which].equals(L10n.lang())) return;
                        L10n.setLang(this, L10n.CODES[which]);
                        for (int j = 0; j < langChecks.length; j++)
                            langChecks[j].setVisibility(j == which
                                    ? View.VISIBLE : View.INVISIBLE);
                        // Retranslate the open settings window and the
                        // main screen in place; the window itself does
                        // not move, resize or close.
                        if (dialogTitle[0] != null)
                            dialogTitle[0].setText(L10n.tr("Settings"));
                        if (dialogClose[0] != null)
                            dialogClose[0].setText(L10n.tr("Close"));
                        for (int j = 0; j < currencyLabels.length; j++)
                            if (currencyLabels[j] != null)
                                currencyLabels[j].setText(
                                        L10n.tr(L10n.CURRENCY_NAMES[j])
                                                + " (" + L10n.CURRENCIES[j]
                                                + ")");
                        if (currencyNote[0] != null) currencyNote[0].setText(
                                L10n.tr("Real prices from Scryfall exist only in Euro and US Dollar. In the other currencies every price honestly shows – ; nothing is converted."));
                        tabs[0].setText(L10n.tr("Language"));
                        tabs[1].setText(L10n.tr("Currency"));
                        tabs[2].setText(L10n.tr("Sync"));
                        syncButtons[0].setText(L10n.tr("Connect\nDrive")
                                .replace("\n", " "));
                        syncButtons[1].setText(L10n.tr("Save to\nDrive")
                                .replace("\n", " "));
                        syncButtons[2].setText(L10n.tr("Load from\nDrive")
                                .replace("\n", " "));
                        updateDriveStatus();
                        L10n.applyTo(findViewById(android.R.id.content));
                        buildFilterRow();
                        buildTypeFilterRow();
                        updateSortButton(findViewById(R.id.sortBtn));
                        refresh();
                    });
            langChecks[i] = (TextView) langRow.getChildAt(2);
            pageViews[0].addView(langRow);
        }

        // --- Currency tab ---
        // v1.34 (Jens): the eleven biggest standard currencies, as
        // many as the languages. Real Scryfall prices exist only in
        // Euro and US Dollar; the note says so honestly and prices
        // in the other nine show "-" (never converted).
        TextView note = new TextView(this);
        note.setText(L10n.tr("Real prices from Scryfall exist only in Euro and US Dollar. In the other currencies every price honestly shows – ; nothing is converted."));
        note.setTextSize(13);
        note.setTextColor(Color.parseColor("#B9C6DE"));
        note.setPadding(Ui.dp(this, 8), Ui.dp(this, 6),
                Ui.dp(this, 8), Ui.dp(this, 8));
        currencyNote[0] = note;
        pageViews[1].addView(note);
        TextView[] checks = new TextView[L10n.CURRENCIES.length];
        for (int i = 0; i < L10n.CURRENCIES.length; i++) {
            final int which = i;
            TextView symbol = new TextView(this);
            symbol.setText(L10n.CURRENCY_SYMBOLS[i]);
            symbol.setTextSize(L10n.CURRENCY_SYMBOLS[i].length() > 1
                    ? 15 : 20);
            symbol.setTypeface(null, Typeface.BOLD);
            symbol.setTextColor(Color.parseColor("#F0C35C"));
            symbol.setGravity(Gravity.CENTER);
            symbol.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(this, 38), Ui.dp(this, 29)));
            LinearLayout row = settingsRow(symbol,
                    L10n.tr(L10n.CURRENCY_NAMES[i])
                            + " (" + L10n.CURRENCIES[i] + ")", 
                    L10n.CURRENCIES[i].equals(L10n.currency()), v -> {
                        if (L10n.CURRENCIES[which].equals(L10n.currency()))
                            return;
                        L10n.setCurrency(this, L10n.CURRENCIES[which]);
                        for (int j = 0; j < checks.length; j++)
                            checks[j].setVisibility(j == which
                                    ? View.VISIBLE : View.INVISIBLE);
                        // Missing prices in the new currency complete
                        // in the background from the English printing.
                        store.resetPriceChecks();
                        refresh();
                    });
            checks[i] = (TextView) row.getChildAt(2);
            currencyLabels[i] = (TextView) row.getChildAt(1);
            pageViews[1].addView(row);
        }

        // --- Sync tab: Google Drive (moved from the main screen) ---
        pageViews[2].addView(settingsSection("Google Drive"));
        TextView status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(Color.parseColor("#B9C6DE"));
        status.setGravity(Gravity.CENTER);
        status.setPadding(Ui.dp(this, 8), Ui.dp(this, 4),
                Ui.dp(this, 8), Ui.dp(this, 10));
        pageViews[2].addView(status);
        settingsDriveStatus = status;
        updateDriveStatus();
        syncButtons[0] = settingsDriveButton(
                L10n.tr("Connect\nDrive").replace("\n", " "), () -> {
                    try {
                        startActivityForResult(
                                DriveBackup.pickFolderIntent(),
                                REQ_DRIVE_FOLDER);
                    } catch (Throwable e) {
                        toast("Could not open the folder picker: "
                                + e.getMessage());
                    }
                });
        pageViews[2].addView(syncButtons[0]);
        syncButtons[1] = settingsDriveButton(
                L10n.tr("Save to\nDrive").replace("\n", " "),
                this::driveBackupNow);
        pageViews[2].addView(syncButtons[1]);
        syncButtons[2] = settingsDriveButton(
                L10n.tr("Load from\nDrive").replace("\n", " "),
                () -> driveLoad(false));
        pageViews[2].addView(syncButtons[2]);

        // Tab switching: selected tab gold, the others glass.
        Runnable[] select = new Runnable[1];
        final int[] current = {0};
        select[0] = () -> {
            for (int i = 0; i < tabs.length; i++) {
                boolean selected = i == current[0];
                pageViews[i].setVisibility(selected
                        ? View.VISIBLE : View.GONE);
                if (selected) {
                    tabs[i].setBackgroundTintList(
                            android.content.res.ColorStateList.valueOf(
                                    Color.parseColor("#F0C35C")));
                    tabs[i].setStrokeColor(
                            android.content.res.ColorStateList.valueOf(
                                    Color.parseColor("#F0C35C")));
                    tabs[i].setStrokeWidth(Ui.dp(this, 1));
                    tabs[i].setCornerRadius(Ui.dp(this, 999));
                    tabs[i].setTextColor(Color.parseColor("#402D00"));
                    tabs[i].setTypeface(null, Typeface.BOLD);
                } else {
                    styleGlassButton(tabs[i], false);
                    tabs[i].setTypeface(null, Typeface.NORMAL);
                }
            }
            scroll.scrollTo(0, 0);
        };
        for (int i = 0; i < tabs.length; i++) {
            final int which = i;
            tabs[i].setOnClickListener(v -> {
                current[0] = which;
                select[0].run();
            });
        }
        select[0].run();

        // v1.34 (Jens): one fixed window size for all tabs and
        // languages (eleven language rows scroll inside), so the
        // settings window stands still when a language is tapped.
        int fixedHeight = Math.min(Ui.dp(this, 640),
                getResources().getDisplayMetrics().heightPixels
                        - Ui.dp(this, 48));
        dialogHolder[0] = showBlueDialog(L10n.tr("Settings"), root, null,
                fixedHeight, blueBtn(L10n.tr("Close"), BTN_GLASS, null));
        collectDialogTexts(dialogHolder[0], dialogTitle, dialogClose);
        dialogHolder[0].setOnDismissListener(d -> {
            if (settingsDriveStatus == status) settingsDriveStatus = null;
        });
    }

    /** One Drive action button in Settings > Sync (v1.33). */
    private MaterialButton settingsDriveButton(String label, Runnable action) {
        MaterialButton b = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        sizeDetailButton(b, 0);
        styleGlassButton(b, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        lp.topMargin = Ui.dp(this, 8);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    // ---------- blue dialogs (v1.26, Jens) ----------
    // No Android grey standard dialog anywhere: every selection
    // window / confirmation / error is built in the app's blue
    // style like the web app (deep blue with shimmer, glass
    // surface, gold accents). Function is unchanged, only the look.
    private static final int BTN_PRIMARY = 0; // gold filled
    private static final int BTN_GLASS = 1;   // glass, gold text
    private static final int BTN_ERROR = 2;   // glass, red text

    private static class BlueButton {
        final String label; final int style; final Runnable action;
        final boolean keepOpen;
        BlueButton(String label, int style, Runnable action, boolean keepOpen) {
            this.label = label; this.style = style;
            this.action = action; this.keepOpen = keepOpen;
        }
    }

    private static BlueButton blueBtn(String label, int style, Runnable action) {
        return new BlueButton(label, style, action, false);
    }

    private static BlueButton blueBtnKeep(String label, int style, Runnable action) {
        return new BlueButton(label, style, action, true);
    }

    /** Title + first button of a blue dialog, for live retranslation. */
    private void collectDialogTexts(android.app.Dialog dialog,
                                    TextView[] titleOut,
                                    MaterialButton[] buttonOut) {
        try {
            if (dialog.getWindow() == null) return;
            java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
            queue.add(dialog.getWindow().getDecorView());
            while (!queue.isEmpty()) {
                View v = queue.poll();
                if (v instanceof MaterialButton && buttonOut[0] == null)
                    buttonOut[0] = (MaterialButton) v;
                else if (v instanceof TextView && titleOut[0] == null
                        && !(v instanceof MaterialButton))
                    titleOut[0] = (TextView) v;
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++)
                        queue.add(g.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private android.app.Dialog showBlueDialog(String title, View content,
                                              Runnable onCancel,
                                              BlueButton... buttons) {
        return showBlueDialog(title, content, onCancel, 0, buttons);
    }

    private android.app.Dialog showBlueDialog(String title, View content,
                                              Runnable onCancel,
                                              int fixedHeightPx,
                                              BlueButton... buttons) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.glass_dialog_bg);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 18),
                Ui.dp(this, 20), Ui.dp(this, 16));
        if (title != null && !title.isEmpty()) {
            TextView titleView = new TextView(this);
            titleView.setText(title);
            titleView.setTextSize(20);
            titleView.setTypeface(null, Typeface.BOLD);
            titleView.setTextColor(Color.parseColor("#EAF0FA"));
            root.addView(titleView);
            View goldLine = new View(this);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    Ui.dp(this, 48), Ui.dp(this, 2));
            glp.topMargin = Ui.dp(this, 8);
            goldLine.setLayoutParams(glp);
            goldLine.setBackgroundColor(Color.parseColor("#F0C35C"));
            root.addView(goldLine);
        }
        if (content != null) {
            LinearLayout.LayoutParams clp = fixedHeightPx > 0
                    ? new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                    : new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Ui.dp(this, 10);
            content.setLayoutParams(clp);
            root.addView(content);
        }
        if (buttons.length > 0) {
            boolean stack = buttons.length > 2;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(stack ? LinearLayout.VERTICAL
                    : LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 16), 0, 0);
            for (BlueButton spec : buttons) {
                MaterialButton b = new MaterialButton(this, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
                b.setText(spec.label);
                b.setAllCaps(false);
                b.setTextSize(15);
                sizeDetailButton(b, 0);
                if (spec.style == BTN_PRIMARY) {
                    b.setBackgroundTintList(android.content.res.ColorStateList
                            .valueOf(Color.parseColor("#F0C35C")));
                    b.setStrokeColor(android.content.res.ColorStateList
                            .valueOf(Color.parseColor("#F0C35C")));
                    b.setStrokeWidth(Ui.dp(this, 1));
                    b.setCornerRadius(Ui.dp(this, 999));
                    b.setTextColor(Color.parseColor("#402D00"));
                    b.setTypeface(null, Typeface.BOLD);
                } else {
                    styleGlassButton(b, spec.style == BTN_ERROR);
                }
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        stack ? ViewGroup.LayoutParams.MATCH_PARENT
                                : ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                if (stack) blp.topMargin = Ui.dp(this, 8);
                else blp.setMarginStart(Ui.dp(this, 8));
                b.setLayoutParams(blp);
                b.setOnClickListener(v -> {
                    if (!spec.keepOpen) dialog.dismiss();
                    if (spec.action != null) spec.action.run();
                });
                row.addView(b);
            }
            root.addView(row);
        }
        dialog.setContentView(root);
        if (onCancel != null)
            dialog.setOnCancelListener(d -> onCancel.run());
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setDimAmount(0.55f);
            int width = Math.min(
                    getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32),
                    Ui.dp(this, 560));
            dialog.getWindow().setLayout(width, fixedHeightPx > 0
                    ? fixedHeightPx
                    : ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        return dialog;
    }

    /** Blue message dialog (confirmations, errors, Drive, crash). */
    private android.app.Dialog showBlueMessage(String title, String message,
                                               Runnable onCancel,
                                               BlueButton... buttons) {
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextSize(15);
        text.setTextColor(Color.parseColor("#EAF0FA"));
        text.setLineSpacing(0, 1.3f);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(
                        Ui.dp(MainActivity.this, 420),
                        View.MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(text);
        return showBlueDialog(title, scroll, onCancel, buttons);
    }

    /** Blue note bar instead of Android's grey toast (v1.26). */
    private void blueToast(String msg, boolean isLong) {
        try {
            Snackbar bar = Snackbar.make(findViewById(android.R.id.content),
                    L10n.tr(msg),
                    isLong ? Snackbar.LENGTH_LONG : Snackbar.LENGTH_SHORT);
            bar.getView().setBackgroundResource(R.drawable.glass_panel);
            TextView text = bar.getView().findViewById(
                    com.google.android.material.R.id.snackbar_text);
            if (text != null) {
                text.setTextColor(Color.parseColor("#EAF0FA"));
                text.setMaxLines(4);
            }
            View fab = findViewById(R.id.scanFab);
            if (fab != null) bar.setAnchorView(fab);
            bar.show();
        } catch (Throwable ignored) {
        }
    }

    private TextView settingsSection(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.parseColor("#F0C35C"));
        tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 10),
                Ui.dp(this, 8), Ui.dp(this, 2));
        return tv;
    }

    /** One settings choice row: icon, name, gold check when selected. */
    private LinearLayout settingsRow(View icon, String name, boolean selected,
                                     View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 52));
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 6),
                Ui.dp(this, 8), Ui.dp(this, 6));
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(name);
        row.addView(icon);
        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(17);
        label.setTextColor(Color.parseColor("#EAF0FA"));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.setMarginStart(Ui.dp(this, 14));
        label.setLayoutParams(llp);
        row.addView(label);
        TextView check = new TextView(this);
        check.setText("✓");
        check.setTextSize(20);
        check.setTypeface(null, Typeface.BOLD);
        check.setTextColor(Color.parseColor("#F0C35C"));
        check.setGravity(Gravity.CENTER);
        check.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, 28), ViewGroup.LayoutParams.WRAP_CONTENT));
        check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        row.addView(check);
        row.setOnClickListener(onClick);
        return row;
    }

    /**
     * v1.22 (Jens): while scrolling down through the cards the pinned
     * filter bar shrinks to about half height and shows only the six
     * colour symbols in their frame, so more of the cards is visible;
     * scrolling up once grows it back with hint, sort and export.
     * Filter state is untouched. Same rules as the web app: 28dp of
     * accumulated scroll in one direction toggles, then a 450ms lock
     * so the height change itself cannot flip it straight back. At
     * the top (title visible) the bar is always full size.
     */
    private void updateFilterShrink(int dy) {
        if (filterPanel == null || titleBlock == null || dy == 0) return;
        if (gridScrollY < titleBlock.getHeight()) {
            filterScrollAccum = 0;
            setFilterShrunk(false);
            return;
        }
        if (System.currentTimeMillis() < filterToggleLockUntil) {
            filterScrollAccum = 0;
            return;
        }
        if ((filterScrollAccum > 0) != (dy > 0)) filterScrollAccum = dy;
        else filterScrollAccum += dy;
        int threshold = Ui.dp(this, 28);
        if (!filterShrunk && filterScrollAccum > threshold) {
            setFilterShrunk(true);
        } else if (filterShrunk && filterScrollAccum < -threshold) {
            setFilterShrunk(false);
        }
    }

    private android.animation.ValueAnimator filterAnimator;

    private int filterAnimGeneration;

    /**
     * Fluid shrink/grow in BOTH directions (Jens: the web version
     * juddered, and in the APK growing back on scroll-up jumped
     * without any fluid movement). No layout work per frame: a
     * ValueAnimator on the display refresh only moves clip bounds,
     * alpha and translation (all hardware-accelerated); the single
     * real layout change (rows GONE/VISIBLE) happens once at the
     * start/end. Nothing heavy runs in the scroll listener itself.
     *
     * v1.23 fix for the jumping grow: the full height used to be read
     * from getHeight() while the hint/button rows were still GONE,
     * so "full" equalled the shrunk height, the guard below fired
     * and growing was applied instantly with no animation. Now the
     * rows go VISIBLE first, the full height is measured explicitly,
     * and the clip is pinned to the current shrunk height in the
     * same frame, so the panel then grows fluidly frame by frame —
     * exactly like shrinking.
     */
    /**
     * Fold/unfold the type names under the emblems (v1.31): their
     * height animates with the bar so the second emblem row glides
     * up/down instead of jumping when the names appear/vanish.
     * Only these nine small labels relayout per frame.
     */
    private void setTypeLabelFold(float fold) {
        typeLabelFold = Math.max(0f, Math.min(1f, fold));
        int height = Math.round(Ui.dp(this, 28) * typeLabelFold);
        int margin = Math.round(Ui.dp(this, 2) * typeLabelFold);
        for (TextView label : typeFilterLabels) {
            ViewGroup.LayoutParams lp = label.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lp;
                if (llp.height != height || llp.topMargin != margin) {
                    llp.height = height;
                    llp.topMargin = margin;
                    label.setLayoutParams(llp);
                }
            }
            label.setAlpha(typeLabelFold);
            label.setTranslationY(0f);
        }
    }

    /** Type-name alpha = selection dimming (v1.31). */
    private void applyTypeLabelAlpha() {
        for (TextView label : typeFilterLabels) {
            Object tag = label.getTag();
            boolean selected = tag instanceof Integer
                    && typeFilter.contains((Integer) tag);
            label.setAlpha(selected ? 1f : 0.55f);
            label.setTranslationY(0f);
        }
    }

    /**
     * Set the filter panel's real layout height during the
     * shrink/grow animation (0 = wrap_content again). Animating
     * the real height moves the frame border itself; the old
     * clipBounds approach left the frame outline standing over
     * the cards (Jens' screenshot, v1.34).
     */
    private void setFilterPanelHeight(int heightPx) {
        if (filterPanel == null) return;
        ViewGroup.LayoutParams lp = filterPanel.getLayoutParams();
        int target = heightPx > 0 ? heightPx
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        if (lp.height != target) {
            lp.height = target;
            filterPanel.setLayoutParams(lp);
        }
        filterPanel.post(this::updateGridClip);
    }

    private void setFilterShrunk(boolean shrunk) {
        if (filterPanel == null || filterShrunk == shrunk) return;
        filterShrunk = shrunk;
        filterScrollAccum = 0;
        filterToggleLockUntil = System.currentTimeMillis() + 450;
        final int generation = ++filterAnimGeneration;
        if (filterAnimator != null) filterAnimator.cancel();
        View filterRow = findViewById(R.id.filterRow);
        View typeRow = findViewById(R.id.typeFilterRow);
        // v1.31: shrunk bar = colours + type emblems (both filters
        // stay usable); the type names under the emblems, hint and
        // buttons only in the full bar. Shrunk type height is the
        // two emblem rows alone (names folded), computed directly
        // so it is right whatever state the labels are in.
        int shrunkH = filterPanel.getPaddingTop()
                + (filterRow != null ? filterRow.getHeight() : 0)
                + Ui.dp(this, 6)
                + typeFilterCellPx * 2 + Ui.dp(this, 4)
                + Ui.dp(this, 6);
        // Current visible height: mid-animation the clip bounds are
        // the truth, otherwise the laid-out panel height.
        android.graphics.Rect clip = filterPanel.getClipBounds();
        int currentH = clip != null ? clip.height()
                : filterPanel.getHeight();
        int fullH;
        if (!shrunk) {
            // Grow: rows back in layout first, measure the true full
            // height, pin the clip to the shrunk height right away
            // (same frame, before any draw) so nothing jumps, then
            // reveal by animating the clip from shrunk to full.
            if (filterButtonRow != null) {
                filterButtonRow.setVisibility(View.VISIBLE);
                filterButtonRow.setAlpha(0f);
            }
            float startFold = typeLabelFold;
            for (TextView label : typeFilterLabels)
                label.setVisibility(View.VISIBLE);
            // Measure the true full height with names unfolded,
            // then restore the current fold in the same frame.
            setTypeLabelFold(1f);
            int widthSpec = View.MeasureSpec.makeMeasureSpec(
                    filterPanel.getWidth(), View.MeasureSpec.EXACTLY);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(
                    0, View.MeasureSpec.UNSPECIFIED);
            filterPanel.measure(widthSpec, heightSpec);
            fullH = filterPanel.getMeasuredHeight();
            setTypeLabelFold(startFold);
            if (currentH <= 0) currentH = shrunkH;
            setFilterPanelHeight(currentH);
        } else {
            fullH = currentH;
        }
        if (fullH <= 0 || shrunkH <= 0 || shrunkH >= fullH) {
            // Not laid out yet: apply instantly, no animation.
            int vis = shrunk ? View.GONE : View.VISIBLE;
            if (filterButtonRow != null) {
                filterButtonRow.setVisibility(vis);
                filterButtonRow.setAlpha(1f);
            }
            for (TextView label : typeFilterLabels)
                label.setVisibility(vis);
            setTypeLabelFold(shrunk ? 0f : 1f);
            applyTypeLabelAlpha();
            setFilterPanelHeight(0);
            return;
        }
        int from = currentH;
        int to = shrunk ? shrunkH : fullH;
        final float foldFrom = typeLabelFold;
        final float foldTo = shrunk ? 0f : 1f;
        filterPanel.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        filterAnimator = android.animation.ValueAnimator.ofInt(from, to);
        filterAnimator.setDuration(320);
        filterAnimator.setInterpolator(
                new android.view.animation.DecelerateInterpolator(1.6f));
        filterAnimator.addUpdateListener(a -> {
            int h = (Integer) a.getAnimatedValue();
            // Alpha from the actual height, so reversing direction
            // mid-animation continues seamlessly instead of jumping.
            float shown = (float) (h - shrunkH) / (fullH - shrunkH);
            shown = Math.max(0f, Math.min(1f, shown));
            setFilterPanelHeight(h);
            float dy = -(1f - shown) * Ui.dp(this, 8);
            if (filterButtonRow != null) {
                filterButtonRow.setAlpha(shown);
                filterButtonRow.setTranslationY(dy);
            }
            float progress = to == from ? 1f
                    : (float) (h - from) / (to - from);
            setTypeLabelFold(foldFrom + (foldTo - foldFrom)
                    * Math.max(0f, Math.min(1f, progress)));
        });
        filterAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                // A cancelled predecessor (direction reversed
                // mid-animation) must not reset clip/alpha under the
                // running animation — that would jump.
                if (generation != filterAnimGeneration) return;
                filterPanel.setLayerType(View.LAYER_TYPE_NONE, null);
                if (shrunk) {
                    // One layout pass at the end so the invisible area
                    // no longer blocks touches on the cards below.
                    if (filterButtonRow != null)
                        filterButtonRow.setVisibility(View.GONE);
                    for (TextView label : typeFilterLabels)
                        label.setVisibility(View.GONE);
                }
                if (filterButtonRow != null) {
                    filterButtonRow.setAlpha(1f);
                    filterButtonRow.setTranslationY(0f);
                }
                setTypeLabelFold(shrunk ? 0f : 1f);
                // Names back to their selection dimming (the
                // animation drove their alpha for the fold).
                applyTypeLabelAlpha();
                // Back to wrap_content: the frame now ends exactly
                // at its real content height, above the cards.
                setFilterPanelHeight(0);
            }
            @Override public void onAnimationCancel(android.animation.Animator a) {
                if (generation != filterAnimGeneration) return;
                filterPanel.setLayerType(View.LAYER_TYPE_NONE, null);
                updateGridClip();
            }
        });
        filterAnimator.start();
    }

    /**
     * Liquid Glass (v1.8/v1.9): real blur where Android allows it. RenderEffect
     * (API 31+) blurs a view's own rendering, NOT the content behind it,
     * so it must never go on the filter panel/buttons (that would blur
     * the text). Instead the decorative colour glows behind the
     * translucent glass panel are blurred, which is what shows through
     * the glass. Below API 31 the glows' radial gradients are already
     * soft, so the look degrades gracefully. minSdk stays 26.
     */
    private void applyGlassBlur() {
        if (Build.VERSION.SDK_INT < 31) return;
        try {
            RenderEffect blur = RenderEffect.createBlurEffect(
                    60f, 60f, Shader.TileMode.CLAMP);
            int[] glows = {R.id.glowGold, R.id.glowBlue, R.id.glowGreen, R.id.glowRed};
            for (int id : glows) {
                View glow = findViewById(id);
                if (glow != null) glow.setRenderEffect(blur);
            }
        } catch (Throwable ignored) {
            // Glass look still works via translucent surfaces + gradients.
        }
    }

    /**
     * Start animation (v1.11, 2.0s + letterform-masked shine since
     * v1.12): full-screen splash overlay (dark ground, gold glow,
     * official MTG wordmark growing in with one shine sweep, see
     * SplashView) over the loading collection. It blocks touches
     * for its 2.0s, fades out over the last 220ms and is
     * then removed; no sound. Any failure removes it immediately so
     * the start animation can never block or crash the app start.
     */
    private void showSplash() {
        try {
            FrameLayout overlay = new FrameLayout(this);
            overlay.setBackgroundResource(R.drawable.splash_background);
            overlay.setClickable(true);
            overlay.setFocusable(true);
            // Above the elevated scan FAB (6dp) and card tiles.
            overlay.setElevation(Ui.dp(this, 32));
            SplashView splash = new SplashView(this);
            overlay.addView(splash, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            splash.setListener(new SplashView.Listener() {
                @Override public void onFadeStart() {
                    if (splashOverlay != null) {
                        splashOverlay.animate().alpha(0f)
                                .setDuration(SplashView.DURATION_MS - SplashView.FADE_START_MS)
                                .start();
                    }
                }
                @Override public void onFinished() {
                    removeSplash();
                }
            });
            ViewGroup root = findViewById(R.id.rootLayout);
            root.addView(overlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            splashOverlay = overlay;
        } catch (Throwable ignored) {
            removeSplash();
        }
    }

    private void removeSplash() {
        if (splashOverlay == null) return;
        try {
            splashOverlay.animate().cancel();
        } catch (Throwable ignored) {
        }
        ViewGroup parent = (ViewGroup) splashOverlay.getParent();
        if (parent != null) parent.removeView(splashOverlay);
        splashOverlay = null;
        // v1.28: never start the count-up while the activity is
        // going away (onDestroy also lands here). v1.34: start it
        // only once the splash is really gone (posted to the next
        // frame), so the whole ~2.5s count-up with sparkle is
        // visible instead of running under the fading splash.
        if (!isFinishing() && !isDestroyed()) {
            if (totalText != null) totalText.post(this::startTotalCountUp);
            else startTotalCountUp();
        } else totalCountUpPending = false;
    }

    @Override
    protected void onDestroy() {
        try {
            if (totalAnimator != null) totalAnimator.cancel();
        } catch (Throwable ignored) {
        }
        totalAnimator = null;
        if (totalSparkle != null) totalSparkle.stop();
        removeSplash();
        super.onDestroy();
    }

    private static final int REQ_DRIVE_FOLDER = 4711;

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DRIVE_FOLDER && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            try {
                // onFolderPicked blocks all backup writes. Check the folder
                // for an existing backup BEFORE writing anything: on a new
                // phone the local collection is empty and an unconditional
                // backup here would destroy the very backup to restore.
                DriveBackup.onFolderPicked(this, data.getData());
                toast("Google Drive connected. Checking for an existing backup …");
                updateDriveStatus();
                driveConnectCheck();
            } catch (Throwable e) {
                toast("Connection failed: " + e.getMessage());
            }
        }
    }

    /**
     * After connecting a Drive folder: look for an existing backup first.
     * Backup writes stay blocked (DriveBackup.onFolderPicked) until this
     * check has decided what may be written:
     *  - no backup in folder      -> initial backup as before
     *  - backup + empty local     -> load it, never overwrite with empty
     *  - backup + non-empty local -> ask; cancel changes nothing at all
     *  - check/load error         -> write nothing, stay blocked
     */
    private void driveConnectCheck() {
        io.execute(() -> {
            final DriveBackup.Loaded loaded;
            try {
                loaded = DriveBackup.load(this);
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    updateDriveStatus();
                    toast("The existing backup could not be checked ("
                            + e.getMessage() + "). Nothing was overwritten; "
                            + "automatic backup is paused. Please tap "
                            + "“Connect Drive” again.");
                });
                return;
            }
            if (loaded == null) {
                // No backup yet: safe to write the initial one.
                try {
                    DriveBackup.setBackupBlocked(this, false);
                    DriveBackup.backup(this);
                    runOnUiThread(() -> {
                        updateDriveStatus();
                        toast("Google Drive connected and collection backed up.");
                    });
                } catch (Throwable e) {
                    runOnUiThread(() -> {
                        updateDriveStatus();
                        toast("Backup failed: " + e.getMessage());
                    });
                }
                return;
            }
            runOnUiThread(() -> {
                if (store.cards.isEmpty()) {
                    // Restore: replaceAll -> save -> autoBackup, but writes
                    // are still blocked here, so the Drive file is untouched.
                    DriveBackup.noteLoaded(this, loaded.savedAt);
                    store.replaceAll(loaded.cards);
                    DriveBackup.setBackupBlocked(this, false);
                    refresh();
                    updateDriveStatus();
                    toast("Collection loaded from Google Drive ("
                            + countText(loaded.cards) + ").");
                } else {
                    showDriveConflictDialog(loaded);
                }
            });
        });
    }

    private void showDriveConflictDialog(DriveBackup.Loaded loaded) {
        long localNewest = 0;
        for (CardEntry c : store.cards) localNewest = Math.max(localNewest, c.addedAt);
        String message = "This Drive folder already contains a backup:\n\n"
                + "• Google Drive: " + countText(loaded.cards)
                + ", as of " + dateText(loaded.savedAt) + "\n"
                + "• On this phone: " + countText(store.cards)
                + ", last added " + dateText(localNewest) + "\n\n"
                + "“Load from Drive” replaces the collection on this phone.\n"
                + "“Keep phone” overwrites the backup in Drive.\n"
                + "“Cancel” changes nothing; automatic backup "
                + "stays paused until you decide "
                + "(connect again or load/save manually).";
        Runnable cancelled = () -> {
            updateDriveStatus();
            toast("Nothing changed. Automatic backup stays paused.");
        };
        showBlueMessage(L10n.tr("Backup found in Drive"),
                L10n.tr(message), cancelled,
                blueBtn(L10n.tr("Cancel"), BTN_GLASS, cancelled),
                blueBtn(L10n.tr("Keep phone"), BTN_GLASS, () -> {
                    // Explicit decision: local wins, overwrite Drive backup.
                    io.execute(() -> {
                        try {
                            DriveBackup.setBackupBlocked(this, false);
                            // Overwrite only the exact Drive version the
                            // dialog showed; a newer one stays untouched.
                            DriveBackup.backupOverwriting(this, loaded.savedAt);
                            runOnUiThread(() -> {
                                updateDriveStatus();
                                toast("Collection backed up to Google Drive.");
                            });
                        } catch (Throwable e) {
                            runOnUiThread(() -> {
                                updateDriveStatus();
                                toast("Backup failed: " + e.getMessage());
                            });
                        }
                    });
                }),
                blueBtn(L10n.tr("Load from Drive"), BTN_PRIMARY, () -> {
                    DriveBackup.noteLoaded(this, loaded.savedAt);
                    store.replaceAll(loaded.cards); // writes still blocked
                    DriveBackup.setBackupBlocked(this, false);
                    refresh();
                    updateDriveStatus();
                    toast("Collection loaded from Google Drive ("
                            + countText(loaded.cards) + ").");
                }));
    }

    private String countText(List<CardEntry> cards) {
        int copies = 0;
        for (CardEntry c : cards) copies += c.count;
        return cards.size() + " cards"
                + (copies != cards.size() ? " (" + copies + " copies)" : "");
    }

    private String dateText(long ms) {
        if (ms <= 0) return "unknown";
        return new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
                .format(new java.util.Date(ms));
    }

    private void toast(String msg) {
        blueToast(msg, true);
    }

    private void updateDriveStatus() {
        TextView status = settingsDriveStatus; // Settings > Sync (v1.33)
        if (status == null) return;
        try {
            if (!DriveBackup.isConnected(this)) {
                status.setText("Google Drive: not connected – tap “Connect Drive” "
                        + "and choose a folder in your Drive (no extra account needed).");
            } else if (DriveBackup.isBackupBlocked(this)) {
                status.setText("Google Drive: connected, but automatic backup "
                        + "is paused – the folder may already contain a backup. "
                        + "Tap “Connect Drive” and decide, or load/save "
                        + "manually. Nothing will be overwritten.");
            } else {
                long last = DriveBackup.lastBackupMs(this);
                String when = last == 0 ? "no backup yet"
                        : "last backup " + new java.text.SimpleDateFormat(
                                "dd.MM. HH:mm", Locale.GERMANY).format(new java.util.Date(last));
                status.setText("Google Drive: connected · " + when
                        + " · backs up automatically after every change");
            }
            status.setText(L10n.tr(status.getText().toString()));
        } catch (Throwable ignored) {
        }
    }

    private void driveBackupNow() {
        if (!DriveBackup.isConnected(this)) {
            toast("Please tap “Connect Drive” first and choose a folder "
                    + "in your Google Drive.");
            return;
        }
        io.execute(() -> {
            try {
                // Manual button lifts a pause from a cancelled connect
                // check, but DriveBackup.backup still refuses to overwrite
                // a newer Drive backup or a non-empty one with an empty
                // local collection (error toast explains the way out).
                DriveBackup.setBackupBlocked(this, false);
                DriveBackup.backup(this);
                runOnUiThread(() -> {
                    updateDriveStatus();
                    toast("Collection backed up to Google Drive.");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> toast("Backup failed: " + e.getMessage()));
            }
        });
    }

    private void driveLoad(boolean automatic) {
        if (!DriveBackup.isConnected(this)) {
            if (!automatic) toast("Please tap “Connect Drive” first and choose "
                    + "a folder in your Google Drive.");
            return;
        }
        io.execute(() -> {
            try {
                DriveBackup.Loaded loaded = DriveBackup.load(this);
                runOnUiThread(() -> {
                    if (loaded == null) {
                        // Nothing in Drive to protect: writes may resume.
                        DriveBackup.setBackupBlocked(this, false);
                        updateDriveStatus();
                        if (!automatic) toast("No backup file found in Drive.");
                        return;
                    }
                    if (store.cards.isEmpty()) {
                        DriveBackup.noteLoaded(this, loaded.savedAt);
                        store.replaceAll(loaded.cards);
                        DriveBackup.setBackupBlocked(this, false);
                        refresh();
                        updateDriveStatus();
                        toast("Collection loaded from Google Drive (" + loaded.cards.size()
                                + " cards).");
                    } else if (!automatic) {
                        String when = loaded.savedAt == 0 ? "unknown"
                                : new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",
                                        Locale.GERMANY).format(new java.util.Date(loaded.savedAt));
                        showBlueMessage(L10n.tr("Load from Google Drive?"),
                                L10n.tr("Backup from " + when + " with "
                                        + loaded.cards.size() + " cards.\n\n"
                                        + "Your current collection (" + store.cards.size()
                                        + " cards) will be replaced by it."),
                                null,
                                blueBtn(L10n.tr("Cancel"), BTN_GLASS, null),
                                blueBtn(L10n.tr("Replace"), BTN_PRIMARY, () -> {
                                    DriveBackup.noteLoaded(this, loaded.savedAt);
                                    store.replaceAll(loaded.cards);
                                    DriveBackup.setBackupBlocked(this, false);
                                    refresh();
                                    updateDriveStatus();
                                    toast("Collection loaded from Google Drive.");
                                }));
                    }
                });
            } catch (Throwable e) {
                if (!automatic) runOnUiThread(() ->
                        toast("Loading failed: " + e.getMessage()));
            }
        });
    }

    private void showPreviousCrashIfAny() {
        try {
            android.content.SharedPreferences prefs =
                    getSharedPreferences(App.PREFS, MODE_PRIVATE);
            String crash = prefs.getString(App.KEY_LAST_CRASH, null);
            if (crash != null && !crash.isEmpty()) {
                prefs.edit().remove(App.KEY_LAST_CRASH).apply();
                String shown = crash.length() > 3000 ? crash.substring(0, 3000) : crash;
                showBlueMessage(L10n.tr("The app crashed last time"),
                        L10n.tr("Please take a screenshot of this message "
                                + "and send it to Eule:\n\n") + shown,
                        null, blueBtn("OK", BTN_PRIMARY, null));
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        updateDriveStatus();
    }

    // ---------- filter geometry (v1.33) ----------
    /**
     * Inner width of the filter panel in px: window width minus
     * 10dp panel margin + 10dp panel padding on each side. Uses
     * the window width (configuration), not the physical screen,
     * so a narrow split-screen window also fits.
     */
    private int filterInnerWidthPx() {
        int widthDp = getResources().getConfiguration().screenWidthDp;
        int widthPx = widthDp > 0 ? Ui.dp(this, widthDp)
                : getResources().getDisplayMetrics().widthPixels;
        return Math.max(1, widthPx - Ui.dp(this, 40));
    }

    /** Colour cell size: capped at 52dp, 6dp nominal gaps, and on
     *  narrow windows as small as needed to stay in the frame. */
    private int colorCellPx(int innerPx) {
        return Math.max(1, Math.min(Ui.dp(this, 52),
                (innerPx - 5 * Ui.dp(this, 6)) / 6));
    }

    /**
     * Column widths for the five type columns (v1.33, Jens): the
     * type emblems sit under the colours, but exactly in the gaps
     * between them — straight down from the gap between two
     * colours is the centre of the type emblem. There are five
     * gaps between six colours and five type columns. Each column
     * is one colour-cell-plus-gap wide (the distance from one gap
     * centre to the next) and the row starts half a colour cell
     * in from the left edge, so every column centre lands exactly
     * on its gap centre. The row is therefore one colour cell
     * narrower than the colour row and nothing sticks out of the
     * frame on narrow windows either.
     */
    private int[] typeColumnWidthsPx(int innerPx) {
        int cellPx = colorCellPx(innerPx);
        float spacerPx = (innerPx - 6f * cellPx) / 5f;
        int columnPx = Math.max(1, Math.round(cellPx + spacerPx));
        int[] widths = new int[5];
        java.util.Arrays.fill(widths, columnPx);
        return widths;
    }

    /** Left inset of the type rows: half a colour cell (v1.33). */
    private int typeRowInsetPx(int innerPx, int[] columnWidths) {
        int used = 0;
        for (int w : columnWidths) used += w;
        return Math.max(0, (innerPx - used) / 2);
    }

    // ---------- tri-state colour filter ----------
    private void buildFilterRow() {
        LinearLayout row = findViewById(R.id.filterRow);
        row.removeAllViews();
        // v1.10: flush alignment. The filter row lives inside the glass
        // panel (10dp margin + 10dp padding per side = 20dp inner edge,
        // the same edge the button rows below start/end on). The six
        // cells carry no outer margins; weighted spacers between them
        // absorb the leftover width, so the first cell's left edge and
        // the last cell's right edge sit exactly on the button rows'
        // edges on every screen width (no offset rims). Cells stay
        // square/equal, shrink on narrow phones, capped at 52dp; the
        // nominal gap between cells is the buttons' 6dp.
        // v1.33: no 32dp floor any more — on a narrow window the
        // cells shrink below that instead of sticking out of the
        // frame (same geometry the type row aligns to, see
        // filterInnerWidthPx/colorCellPx).
        int cellPx = colorCellPx(filterInnerWidthPx());
        int iconPx = Math.round(cellPx * 42f / 52f);
        int badgePx = Math.min(cellPx / 2,
                Math.max(Ui.dp(this, 14), Math.round(cellPx * 22f / 52f)));
        int strikePx = Math.round(cellPx * 46f / 52f);
        for (int i = 0; i < FILTER_COLORS.length; i++) {
            String color = FILTER_COLORS[i];
            filterState.putIfAbsent(color, 0);
            if (i > 0) {
                View spacer = new View(this);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                spacer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(spacer);
            }
            FrameLayout cell = new FrameLayout(this);
            cell.setLayoutParams(new LinearLayout.LayoutParams(cellPx, cellPx));
            ImageView icon = new ImageView(this);
            icon.setLayoutParams(new FrameLayout.LayoutParams(
                    iconPx, iconPx, Gravity.CENTER));
            icon.setImageResource(Ui.manaResId(this, "{" + color + "}"));
            cell.addView(icon);
            TextView badge = new TextView(this);
            badge.setLayoutParams(new FrameLayout.LayoutParams(
                    badgePx, badgePx, Gravity.BOTTOM | Gravity.END));
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(13);
            badge.setTypeface(null, Typeface.BOLD);
            cell.addView(badge);
            // strike-through line for excluded state
            View strike = new View(this);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    strikePx, Ui.dp(this, 4), Gravity.CENTER);
            strike.setLayoutParams(slp);
            strike.setBackgroundColor(Color.parseColor("#FFB4AB"));
            strike.setRotation(-45f);
            cell.addView(strike);
            cell.setContentDescription(L10n.tr("Filter by color: " + FILTER_NAMES[i]));
            cell.setOnClickListener(v -> {
                int next = (filterState.get(color) + 1) % 3;
                filterState.put(color, next);
                v.animate().scaleX(1.25f).scaleY(1.25f).setDuration(110)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(180).setInterpolator(new OvershootInterpolator(3f)).start())
                        .start();
                updateFilterCell(cell, icon, badge, strike, next);
                refresh();
            });
            updateFilterCell(cell, icon, badge, strike, filterState.get(color));
            row.addView(cell);
        }
    }

    private void updateFilterCell(FrameLayout cell, ImageView icon, TextView badge,
                                  View strike, int state) {
        switch (state) {
            case 1: // included: gold ring + check
                cell.setBackgroundResource(R.drawable.filter_included_bg);
                icon.setAlpha(1f);
                badge.setText("✓");
                badge.setTextColor(Color.parseColor("#402D00"));
                badge.setBackgroundResource(R.drawable.badge_bg);
                badge.setVisibility(View.VISIBLE);
                strike.setVisibility(View.GONE);
                break;
            case 2: // excluded: dimmed + red X + strike-through
                cell.setBackgroundResource(R.drawable.filter_excluded_bg);
                icon.setAlpha(0.35f);
                badge.setText("✕");
                badge.setTextColor(Color.WHITE);
                badge.setBackgroundResource(R.drawable.badge_red_bg);
                badge.setVisibility(View.VISIBLE);
                strike.setVisibility(View.VISIBLE);
                break;
            default: // neutral
                cell.setBackgroundResource(R.drawable.filter_neutral_bg);
                icon.setAlpha(0.75f);
                badge.setVisibility(View.GONE);
                strike.setVisibility(View.GONE);
        }
    }

    /**
     * v1.30/v1.31 (Jens): the type emblems are a filter under the
     * colours. Tap an emblem to show only that type, tap again to
     * clear it; several types combine, also with the colour filter.
     * Selected = gold ring + check, unselected dimmed.
     *
     * v1.31 correction (Jens, verbatim intent): not a separate
     * legend under the row — the emblem itself a bit bigger and
     * the type name written directly under it, so it is clear what
     * each emblem means. Two rows of five columns give every name
     * room to stay readable (Spontanzauber, Verzauberung,
     * Planeswalker …) in the app language; the second row keeps
     * the same column grid with one empty column. In the shrunk
     * filter bar the names fold away and the emblems stay visible
     * and tappable (see setFilterShrunk).
     * v1.33 (Jens): the five columns are centred exactly on the
     * five gaps between the six colours — straight down from a
     * colour gap is the centre of the type emblem — and emblems
     * shrink on narrow windows so they stay inside the frame.
     */
    private void buildTypeFilterRow() {
        LinearLayout container = findViewById(R.id.typeFilterRow);
        if (container == null) return;
        container.removeAllViews();
        typeFilterLabels.clear();
        int types = CardTypes.OTHER + 1; // Creature .. Other type
        int columns = 5;
        // v1.33 (Jens): the five type columns are centred exactly
        // on the five gaps between the six colours (see
        // typeColumnWidthsPx), so straight down from a colour gap
        // is the centre of the type emblem below it. The emblem
        // cell (v1.32: up to 38dp) also shrinks on narrow windows
        // so it always fits inside its column/frame.
        int innerPx = filterInnerWidthPx();
        int[] columnWidths = typeColumnWidthsPx(innerPx);
        int middleColumnPx = columnWidths[1];
        int cellPx = Math.max(1, Math.min(Ui.dp(this, 38),
                middleColumnPx - Ui.dp(this, 8)));
        typeFilterCellPx = cellPx;
        int iconPx = Math.round(cellPx * 0.72f);
        int badgePx = Math.min(cellPx / 2,
                Math.max(Ui.dp(this, 13), Math.round(cellPx * 0.40f)));
        float density = getResources().getDisplayMetrics().density;
        float labelTextSize = middleColumnPx / density < 48 ? 9f
                : middleColumnPx / density < 60 ? 10f : 10.5f;
        for (int start = 0; start < types; start += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            if (start > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Ui.dp(this, 4);
                row.setLayoutParams(rlp);
            }
            // Half a colour cell in from the left, so the first
            // column centre is the first colour-gap centre.
            View inset = new View(this);
            inset.setLayoutParams(new LinearLayout.LayoutParams(
                    typeRowInsetPx(innerPx, columnWidths),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            inset.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(inset);
            for (int col = 0; col < columns; col++) {
                int type = start + col;
                LinearLayout column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                column.setGravity(Gravity.CENTER_HORIZONTAL);
                // Exact column width: centre = colour-gap centre.
                column.setLayoutParams(new LinearLayout.LayoutParams(
                        columnWidths[col],
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                if (type >= types) { // empty grid column, no emblem
                    column.setImportantForAccessibility(
                            View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    row.addView(column);
                    continue;
                }
                final int t = type;
                FrameLayout cell = new FrameLayout(this);
                cell.setLayoutParams(new LinearLayout.LayoutParams(
                        cellPx, cellPx));
                ImageView icon = new ImageView(this);
                icon.setLayoutParams(new FrameLayout.LayoutParams(
                        iconPx, iconPx, Gravity.CENTER));
                icon.setImageResource(typeIconRes(t));
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(icon);
                TextView badge = new TextView(this);
                badge.setLayoutParams(new FrameLayout.LayoutParams(
                        badgePx, badgePx, Gravity.BOTTOM | Gravity.END));
                badge.setGravity(Gravity.CENTER);
                badge.setTextSize(11);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setText("✓");
                badge.setTextColor(Color.parseColor("#402D00"));
                badge.setBackgroundResource(R.drawable.badge_bg);
                cell.addView(badge);
                column.addView(cell);
                // The meaning, directly under the emblem (v1.31).
                // Fixed two-line height keeps both rows aligned;
                // long names wrap/hyphenate instead of truncating.
                TextView name = new TextView(this);
                name.setText(typeFilterLabel(t));
                name.setTextSize(labelTextSize);
                name.setTextColor(Color.parseColor("#F5EFE0"));
                name.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                name.setMaxLines(2);
                name.setEllipsize(null);
                name.setBreakStrategy(
                        android.text.Layout.BREAK_STRATEGY_BALANCED);
                name.setHyphenationFrequency(
                        android.text.Layout.HYPHENATION_FREQUENCY_FULL);
                name.setShadowLayer(3f, 0f, 1f, Color.parseColor("#CC000000"));
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 28));
                nlp.topMargin = Ui.dp(this, 2);
                nlp.leftMargin = Ui.dp(this, 1);
                nlp.rightMargin = Ui.dp(this, 1);
                name.setLayoutParams(nlp);
                name.setTag(t);
                column.addView(name);
                typeFilterLabels.add(name);
                column.setContentDescription(L10n.tr("Filter by type: "
                        + CardTypes.LABELS[t]));
                column.setOnClickListener(v -> {
                    if (!typeFilter.remove(t)) typeFilter.add(t);
                    cell.animate().scaleX(1.12f).scaleY(1.12f).setDuration(110)
                            .withEndAction(() -> cell.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(180)
                                    .setInterpolator(new OvershootInterpolator(3f))
                                    .start())
                            .start();
                    updateTypeFilterCell(cell, icon, badge, name,
                            typeFilter.contains(t));
                    refresh();
                });
                updateTypeFilterCell(cell, icon, badge, name,
                        typeFilter.contains(t));
                row.addView(column);
            }
            container.addView(row);
        }
        // Rebuilt while shrunk (e.g. language change): names stay
        // folded away until the bar grows again.
        if (filterShrunk) {
            for (TextView label : typeFilterLabels)
                label.setVisibility(View.GONE);
            setTypeLabelFold(0f);
        } else {
            typeLabelFold = 1f;
        }
    }

    private void updateTypeFilterCell(FrameLayout cell, ImageView icon,
                                      TextView badge, TextView name,
                                      boolean selected) {
        if (selected) { // gold ring + check, like an included colour
            cell.setBackgroundResource(R.drawable.filter_included_bg);
            icon.setAlpha(1f);
            badge.setVisibility(View.VISIBLE);
            if (name != null) {
                name.setAlpha(1f);
                name.setTextColor(Color.parseColor("#F0C35C"));
                name.setTypeface(null, Typeface.BOLD);
            }
        } else { // dimmed, no check
            cell.setBackgroundResource(R.drawable.filter_neutral_bg);
            icon.setAlpha(0.55f);
            badge.setVisibility(View.GONE);
            if (name != null) {
                name.setAlpha(0.55f);
                name.setTextColor(Color.parseColor("#F5EFE0"));
                name.setTypeface(null, Typeface.NORMAL);
            }
        }
    }

    /** Type name alone in the app language, under the emblem (v1.31). */
    private String typeFilterLabel(int type) {
        String full = L10n.tr("Card type: " + CardTypes.LABELS[type]);
        int colon = Math.max(full.lastIndexOf(':'), full.lastIndexOf('：'));
        return colon >= 0 ? full.substring(colon + 1).trim() : full;
    }

    private boolean passesFilter(CardEntry c) {
        List<String> colors = c.colorIdentity.isEmpty() ? java.util.Collections.singletonList("C") : c.colorIdentity;
        boolean anyIncluded = false, matchesIncluded = false;
        for (String f : FILTER_COLORS) {
            int state = filterState.getOrDefault(f, 0);
            if (state == 1) {
                anyIncluded = true;
                if (colors.contains(f)) matchesIncluded = true; // incl. multicolour cards
            } else if (state == 2) {
                if (colors.contains(f)) return false; // excluded colour anywhere -> out
            }
        }
        if (anyIncluded && !matchesIncluded) return false;
        // v1.30 type filter: only the selected primary types pass;
        // unknown type (no emblem) passes only with no type selected.
        return typeFilter.isEmpty()
                || typeFilter.contains(CardTypes.primaryType(c.typeLine));
    }

    /**
     * v1.27 (Jens' note): the total value under MTG COLLECTION is
     * bolder and counts up from 0 to the real total in ~2.5 seconds
     * at app start, with a sparkle effect over it. Runs once per
     * cold start, after the splash; the end value is always the
     * exact store total (retargeted if prices load meanwhile).
     */
    private void startTotalCountUp() {
        if (!totalCountUpPending || totalText == null) return;
        totalCountUpPending = false;
        try {
            totalCountUpTarget = store != null ? store.totalValue() : 0;
            if (!L10n.hasRealPrices() && store != null
                    && !store.cards.isEmpty()) {
                totalText.setText(Ui.money(null));
                return;
            }
            if (!(totalCountUpTarget > 0)) {
                // Zero (or no price at all): exact value, no fake run.
                totalCountUpTarget = 0;
                totalText.setText(Ui.money(0.0));
                return;
            }
            totalText.setText(Ui.money(0.0));
            if (totalSparkle != null) {
                totalSparkle.bringToFront();
                totalSparkle.start(2500);
            }
            totalAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            totalAnimator.setDuration(2500);
            // Gentle ease-out (v1.34): the old strong deceleration
            // jumped most of the way at once, so the counting was
            // barely visible. This keeps it counting visibly for
            // the full ~2.5 seconds and settles on the exact total.
            totalAnimator.setInterpolator(
                    new android.view.animation.DecelerateInterpolator(1.0f));
            totalAnimator.addUpdateListener(a -> {
                try {
                    float f = a.getAnimatedFraction();
                    if (f < 0f) f = 0f;
                    if (f > 1f) f = 1f;
                    double value = totalCountUpTarget * f;
                    if (value < 0) value = 0;
                    if (value > totalCountUpTarget)
                        value = totalCountUpTarget;
                    totalText.setText(Ui.money(value));
                } catch (Throwable ignored) {
                }
            });
            totalAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    try {
                        totalText.setText(Ui.money(totalCountUpTarget));
                    } catch (Throwable ignored) {
                    }
                    if (totalSparkle != null) totalSparkle.stop();
                }
            });
            totalAnimator.start();
        } catch (Throwable ignored) {
            // v1.28: the count-up/sparkle is decoration. Any failure
            // shows the exact total at once; the collection must
            // always appear and the app must never end here.
            try {
                if (totalAnimator != null) totalAnimator.cancel();
            } catch (Throwable ignored2) {
            }
            totalAnimator = null;
            if (totalSparkle != null) totalSparkle.stop();
            try {
                totalText.setText(Ui.money(
                        store != null ? store.totalValue() : 0));
            } catch (Throwable ignored2) {
            }
        }
    }

    /** Type emblem drawable for a primary card type (v1.27); 0 = none. */
    private static int typeIconRes(int type) {
        switch (type) {
            case CardTypes.CREATURE: return R.drawable.type_creature;
            case CardTypes.INSTANT: return R.drawable.type_instant;
            case CardTypes.SORCERY: return R.drawable.type_sorcery;
            case CardTypes.ARTIFACT: return R.drawable.type_artifact;
            case CardTypes.ENCHANTMENT: return R.drawable.type_enchantment;
            case CardTypes.PLANESWALKER: return R.drawable.type_planeswalker;
            case CardTypes.LAND: return R.drawable.type_land;
            case CardTypes.BATTLE: return R.drawable.type_battle;
            case CardTypes.OTHER: return R.drawable.type_other;
            default: return 0; // unknown type: no emblem, never guessed
        }
    }

    /** Small type emblem badge for the detail art (v1.27), or null. */
    private View typeBadgeView(CardEntry c) {
        try {
            return typeBadgeViewChecked(c);
        } catch (Throwable ignored) {
            // v1.28: emblem is decoration, detail view must open.
            return null;
        }
    }

    private View typeBadgeViewChecked(CardEntry c) {
        int type = CardTypes.primaryType(c.typeLine);
        int res = typeIconRes(type);
        if (res == 0) return null;
        FrameLayout badge = new FrameLayout(this);
        badge.setBackgroundResource(R.drawable.type_badge_bg);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Ui.dp(this, 26), Ui.dp(this, 26), Gravity.TOP | Gravity.START);
        blp.setMargins(Ui.dp(this, 6), Ui.dp(this, 6), 0, 0);
        badge.setLayoutParams(blp);
        badge.setContentDescription(
                L10n.tr("Card type: " + CardTypes.LABELS[type]));
        ImageView icon = new ImageView(this);
        icon.setImageResource(res);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                Ui.dp(this, 16), Ui.dp(this, 16), Gravity.CENTER);
        icon.setLayoutParams(ilp);
        badge.addView(icon);
        return badge;
    }

    /**
     * v1.29: refresh must never leave a blank screen. Any failure
     * shows an honest blue message (emptyText panel) instead of
     * silently showing nothing below the header.
     */
    private void refresh() {
        try {
            refreshChecked();
        } catch (Throwable e) {
            try {
                if (headerBar != null) headerBar.setVisibility(View.VISIBLE);
                if (filterPanel != null) {
                    filterPanel.setVisibility(View.VISIBLE);
                    filterPanel.setClipBounds(null);
                    updateGridClip();
                    filterPanel.setAlpha(1f);
                }
                if (emptyText != null) {
                    emptyText.setVisibility(View.VISIBLE);
                    emptyText.setText(L10n.tr(
                            "The collection could not be displayed.\n"
                            + "Please take a screenshot and send it to Eule:\n")
                            + e);
                }
                if (totalText != null && store != null)
                    totalText.setText(Ui.money(store.totalValue()));
                if (countText != null && store != null)
                    countText.setText(L10n.tr(store.totalCount() + " cards · "
                            + store.cards.size() + " different"));
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshChecked() {
        // Header and filter are always present; a stuck clip/alpha
        // from the shrink animation must not hide them at the top.
        if (headerBar != null) headerBar.setVisibility(View.VISIBLE);
        if (filterPanel != null) filterPanel.setVisibility(View.VISIBLE);
        shown.clear();
        for (CardEntry c : store.cards) if (passesFilter(c)) shown.add(c);
        shown.sort(Sorts.comparator(sortMode));
        adapter.notifyDataSetChanged();
        // v1.20: if a filter/sort change shrank the list back to the
        // top, bring the header fully back with it.
        if (grid != null) grid.post(() -> {
            if (!grid.canScrollVertically(-1)) {
                gridScrollY = 0;
                applyHeaderOffset();
                setFilterShrunk(false);
            }
        });
        emptyText.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        emptyText.setText(L10n.tr(store.cards.isEmpty()
                ? "No cards yet.\nTap “Scan” and hold a card\nin front of the camera – it is recognized automatically."
                : "No cards for this filter."));
        // Web hero: big gold total value, dim count line underneath.
        // v1.27: while the start count-up runs, refresh only retargets
        // it (price backfill / Drive load), never jumps to the end.
        totalCountUpTarget = store.totalValue();
        if (!L10n.hasRealPrices() && !store.cards.isEmpty()) {
            // No real prices in this currency: honest "-", never a
            // converted or zero total (v1.34).
            if (totalAnimator != null) totalAnimator.cancel();
            totalAnimator = null;
            if (totalSparkle != null) totalSparkle.stop();
            totalText.setText(Ui.money(null));
        } else if (totalAnimator != null && totalAnimator.isRunning()) {
            // animator keeps counting towards the fresh target
        } else if (totalCountUpPending && splashOverlay == null) {
            startTotalCountUp();
        } else if (totalCountUpPending) {
            totalText.setText(Ui.money(0.0));
        } else {
            totalText.setText(Ui.money(totalCountUpTarget));
        }
        countText.setText(L10n.tr(store.totalCount() + " cards · "
                + store.cards.size() + " different"));
        // Existing cards without a price (German printings) or release
        // date (pre-1.9 entries) get both from the English printing in
        // the background; refresh once filled. No-op when nothing is
        // missing, so this cannot loop.
        store.fillMissingMetaAsync(() -> runOnUiThread(this::refresh));
    }

    // ---------- sort picker ----------
    private void updateSortButton(Button sortBtn) {
        sortBtn.setText(L10n.tr(Sorts.BUTTON_LABELS[sortMode]));
        sortBtn.setContentDescription(L10n.tr("Sort order: " + Sorts.LABELS[sortMode]
                + ". Tap to change the sort order."));
    }

    /**
     * Sort order picker (v1.9): bottom sheet in the web glass-sheet
     * style listing every sort order; the current one is highlighted
     * (secondary-container glass, radio dot + check). Tapping an option
     * applies it immediately, persists it and closes the sheet.
     */
    private void showSortPicker() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = sheetRoot();
        root.addView(dragHandle());
        TextView title = new TextView(this);
        title.setText(L10n.tr("Sort order"));
        title.setTextSize(20); title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.parseColor("#EAF0FA"));
        title.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText(L10n.tr("Current: " + Sorts.LABELS[sortMode]));
        sub.setTextSize(13);
        sub.setTextColor(Color.parseColor("#B9C6DE"));
        sub.setPadding(0, 0, 0, Ui.dp(this, 12));
        root.addView(sub);

        for (int i = 0; i < Sorts.LABELS.length; i++) {
            final int mode = i;
            boolean selected = mode == sortMode;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Ui.dp(this, 52));
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 10),
                    Ui.dp(this, 16), Ui.dp(this, 10));
            if (selected) row.setBackgroundResource(R.drawable.sort_row_selected_bg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(this, 4);
            row.setLayoutParams(rlp);
            TextView radio = new TextView(this);
            radio.setText(selected ? "●" : "○");
            radio.setTextSize(16);
            radio.setTextColor(Color.parseColor(selected ? "#F0C35C" : "#8FA3C4"));
            radio.setPadding(0, 0, Ui.dp(this, 12), 0);
            row.addView(radio);
            TextView label = new TextView(this);
            label.setText(L10n.tr(Sorts.LABELS[mode]));
            label.setTextSize(16);
            label.setTextColor(Color.parseColor(selected ? "#F5E0C0" : "#EAF0FA"));
            if (selected) label.setTypeface(null, Typeface.BOLD);
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(label);
            if (selected) {
                TextView check = new TextView(this);
                check.setText("✓");
                check.setTextSize(18);
                check.setTypeface(null, Typeface.BOLD);
                check.setTextColor(Color.parseColor("#F0C35C"));
                row.addView(check);
            }
            row.setContentDescription(L10n.tr(Sorts.LABELS[mode]
                    + (selected ? " (currently selected)" : "")));
            row.setOnClickListener(v -> {
                sortMode = mode;
                getSharedPreferences(App.PREFS, MODE_PRIVATE).edit()
                        .putInt("sortMode", sortMode).apply();
                updateSortButton(findViewById(R.id.sortBtn));
                dialog.dismiss();
                refresh();
            });
            root.addView(row);
        }
        scroll.addView(root);
        dialog.setContentView(scroll);
        showGlassSheet(dialog);
    }

    /** Glass bottom-sheet root (web .m3-sheet) shared by sort + detail. */
    private LinearLayout sheetRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 12),
                Ui.dp(this, 20), Ui.dp(this, 28));
        root.setBackgroundResource(R.drawable.glass_sheet_bg);
        return root;
    }

    private View dragHandle() {
        View handle = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Ui.dp(this, 32), Ui.dp(this, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        handle.setLayoutParams(lp);
        handle.setBackgroundResource(R.drawable.drag_handle_bg);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return handle;
    }

    /** Transparent window so the sheet's own glass corners show. */
    private void showGlassSheet(BottomSheetDialog dialog) {
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null)
                dialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        });
        dialog.show();
    }

    // ---------- collection grid ----------
    private class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            ImageView image, typeIcon; TextView name, meta, price, badge, foilBadge;
            View typeBadge;
            SetIconView setIcon; View frame, gem, shimmer; LinearLayout manaRow;
            Holder(View v) {
                super(v);
                image = v.findViewById(R.id.cardImage);
                name = v.findViewById(R.id.cardName);
                meta = v.findViewById(R.id.cardMeta);
                price = v.findViewById(R.id.cardPrice);
                badge = v.findViewById(R.id.countBadge);
                foilBadge = v.findViewById(R.id.foilBadge);
                typeBadge = v.findViewById(R.id.typeBadge);
                typeIcon = v.findViewById(R.id.typeIcon);
                setIcon = v.findViewById(R.id.setIcon);
                frame = v.findViewById(R.id.cardFrame);
                gem = v.findViewById(R.id.rarityGem);
                shimmer = v.findViewById(R.id.foilShimmer);
                manaRow = v.findViewById(R.id.manaRow);
            }
        }
        @Override public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_card, parent, false));
        }
        @Override public void onBindViewHolder(Holder h, int pos) {
            CardEntry c = shown.get(pos);
            ImageLoader.get(MainActivity.this).load(
                    c.imageSmall, c.imageUrl, R.drawable.card_back, h.image);
            // Web tile: colour-tinted black frame, foil shimmer + Foil
            // badge only on foil cards, glass title bar with mana cost,
            // rarity gem + set symbol in rarity colour.
            h.frame.setBackground(Ui.cardFrameDrawable(MainActivity.this, c));
            h.shimmer.setVisibility(c.foil ? View.VISIBLE : View.GONE);
            h.foilBadge.setVisibility(c.foil ? View.VISIBLE : View.GONE);
            // v1.27 (Jens): type emblem top left, from the real
            // Scryfall type line; unknown type shows no emblem.
            int cardType = CardTypes.primaryType(c.typeLine);
            int typeRes = typeIconRes(cardType);
            try {
                if (typeRes != 0) {
                    h.typeIcon.setImageResource(typeRes);
                    h.typeBadge.setContentDescription(L10n.tr(
                            "Card type: " + CardTypes.LABELS[cardType]));
                    h.typeBadge.setVisibility(View.VISIBLE);
                } else {
                    h.typeBadge.setVisibility(View.GONE);
                }
            } catch (Throwable ignored) {
                // v1.28: a broken emblem hides itself, the card tile
                // (and the whole collection) must still show.
                h.typeBadge.setVisibility(View.GONE);
            }
            h.name.setText(c.displayName());
            Ui.addManaSymbols(MainActivity.this, h.manaRow, c.manaCost, 12);
            h.gem.setBackground(Ui.rarityGemDrawable(MainActivity.this, c.rarity));
            h.meta.setText(c.set + " · " + c.collector);
            h.price.setText(Ui.money(c.effectivePrice()));
            h.badge.setText("×" + c.count);
            h.badge.setVisibility(c.count > 1 ? View.VISIBLE : View.GONE);
            h.setIcon.setIcon(c.set, Ui.rarityColor(c.rarity));
            h.itemView.setOnClickListener(v -> showDetail(c));
            h.itemView.setAlpha(0f);
            h.itemView.setTranslationY(Ui.dp(MainActivity.this, 18));
            h.itemView.animate().alpha(1f).translationY(0).setDuration(260)
                    .setStartDelay(Math.min(pos, 12) * 25L).start();
        }
        @Override public int getItemCount() { return shown.size(); }
    }

    // ---------- detail ----------
    /**
     * Detail sheet in the web design: glass sheet with drag handle,
     * colour-tinted card frame (foil shimmer on foil cards) beside the
     * info column (mana cost + colour dots, type line in a glass title
     * bar with the set symbol in rarity colour, edition/rarity/release/
     * price list), parchment oracle text box underneath. Controls
     * (count, foil, delete) behave exactly as before.
     */
    /**
     * Zoom (v1.23, Jens' note): full-screen card in the highest
     * Scryfall resolution (the png image of this exact printing,
     * derived from its normal image URL; the normal image is the
     * fallback if the png cannot be loaded). Pinch zooms further,
     * dragging pans, a tap or the back button closes. If the cover
     * cannot be loaded at all, the real Magic card back is the
     * replacement — never another printing (v1.23 cover rule).
     */
    private void showZoom(CardEntry c) {
        android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundResource(R.drawable.magic_background);
        ZoomImageView zoom = new ZoomImageView(this);
        zoom.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        zoom.setContentDescription(c.displayName());
        String png = highestResUrl(c.imageUrl);
        ImageLoader.get(this).load(png, c.imageUrl,
                R.drawable.card_back, zoom);
        zoom.setOnTapClose(dialog::dismiss);
        root.addView(zoom);
        if (c.foil) {
            FoilShimmerView shimmer = new FoilShimmerView(this);
            shimmer.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            shimmer.setClickable(false);
            root.addView(shimmer);
        }
        dialog.setContentView(root);
        dialog.show();
    }

    /** Highest Scryfall resolution (png) of the same printing. */
    private static String highestResUrl(String normalUrl) {
        if (normalUrl == null || normalUrl.isEmpty()) return "";
        if (normalUrl.contains("/normal/") && normalUrl.contains(".jpg"))
            return normalUrl.replace("/normal/", "/png/")
                    .replace(".jpg", ".png");
        return normalUrl;
    }

    private void showDetail(CardEntry c) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = sheetRoot();
        root.addView(dragHandle());
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText(c.displayName());
        title.setTextSize(21); title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.parseColor("#EAF0FA"));
        title.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
        root.addView(title);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(topRow);

        // Card frame with artwork (+ foil shimmer), web w-36 column
        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(Ui.cardFrameDrawable(this, c));
        frame.setPadding(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                Ui.dp(this, 140), Ui.dp(this, 196));
        frame.setLayoutParams(flp);
        FrameLayout art = new FrameLayout(this);
        art.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView img = new ImageView(this);
        img.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundResource(R.drawable.card_image_bg);
        img.setClipToOutline(true);
        ImageLoader.get(this).load(c.imageUrl, c.imageSmall,
                R.drawable.card_back, img);
        art.addView(img);
        View detailTypeBadge = typeBadgeView(c);
        if (detailTypeBadge != null) art.addView(detailTypeBadge);
        if (c.foil) {
            FoilShimmerView shimmer = new FoilShimmerView(this);
            shimmer.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            art.addView(shimmer);
            TextView foilBadge = new TextView(this);
            foilBadge.setText("✨ Foil");
            foilBadge.setTextSize(10);
            foilBadge.setTextColor(Color.parseColor("#FDE68A"));
            foilBadge.setBackgroundResource(R.drawable.count_badge_bg);
            foilBadge.setPadding(Ui.dp(this, 6), Ui.dp(this, 2),
                    Ui.dp(this, 6), Ui.dp(this, 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            blp.setMargins(Ui.dp(this, 6), 0, 0, Ui.dp(this, 6));
            foilBadge.setLayoutParams(blp);
            art.addView(foilBadge);
        }
        frame.addView(art);
        // v1.23 (Jens' note, built with this version): tap the card
        // in the detail view again -> zoom in the highest Scryfall
        // resolution to look at it closely.
        frame.setOnClickListener(v -> showZoom(c));
        topRow.addView(frame);

        // Info column
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        ilp.setMarginStart(Ui.dp(this, 16));
        info.setLayoutParams(ilp);
        topRow.addView(info);

        if (!c.englishName.isEmpty() && !c.englishName.equals(c.displayName())) {
            TextView en = new TextView(this);
            en.setText(c.englishName);
            en.setTextSize(13);
            en.setTextColor(Color.parseColor("#B9C6DE"));
            info.addView(en);
        }
        LinearLayout manaDots = new LinearLayout(this);
        manaDots.setOrientation(LinearLayout.HORIZONTAL);
        manaDots.setGravity(Gravity.CENTER_VERTICAL);
        manaDots.setPadding(0, Ui.dp(this, 4), 0, 0);
        LinearLayout manaRow = new LinearLayout(this);
        manaRow.setOrientation(LinearLayout.HORIZONTAL);
        Ui.addManaSymbols(this, manaRow, c.manaCost, 18);
        manaDots.addView(manaRow);
        LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setPadding(Ui.dp(this, 8), 0, 0, 0);
        StringBuilder dotCost = new StringBuilder();
        java.util.List<String> dotColors = c.colors.isEmpty()
                ? java.util.Collections.singletonList("C") : c.colors;
        for (String col : dotColors) dotCost.append('{').append(col).append('}');
        Ui.addManaSymbols(this, dots, dotCost.toString(), 15);
        manaDots.addView(dots);
        info.addView(manaDots);

        // Type line in glass title bar + set symbol in rarity colour
        LinearLayout typeBar = new LinearLayout(this);
        typeBar.setOrientation(LinearLayout.HORIZONTAL);
        typeBar.setGravity(Gravity.CENTER_VERTICAL);
        typeBar.setBackgroundResource(R.drawable.title_bar_bg);
        typeBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8),
                Ui.dp(this, 12), Ui.dp(this, 8));
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.topMargin = Ui.dp(this, 8);
        typeBar.setLayoutParams(tblp);
        TextView type = new TextView(this);
        type.setText(c.typeLine);
        type.setTextSize(14);
        type.setTypeface(null, Typeface.BOLD);
        type.setTextColor(Color.parseColor("#EAF0FA"));
        type.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        typeBar.addView(type);
        SetIconView setIcon = new SetIconView(this);
        setIcon.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 18)));
        setIcon.setIcon(c.set, Ui.rarityColor(c.rarity));
        typeBar.addView(setIcon);
        info.addView(typeBar);

        info.addView(infoLine("Set: ",
                c.setName + " (" + c.set + ") · No. " + c.collector
                        + ("en".equals(c.lang) ? " · English"
                           : "de".equals(c.lang) ? " · German" : "")));
        LinearLayout rarityRow = new LinearLayout(this);
        rarityRow.setOrientation(LinearLayout.HORIZONTAL);
        rarityRow.setGravity(Gravity.CENTER_VERTICAL);
        rarityRow.setPadding(0, Ui.dp(this, 3), 0, 0);
        TextView rarityLabel = new TextView(this);
        rarityLabel.setText(L10n.tr("Rarity: "));
        rarityLabel.setTextSize(14);
        rarityLabel.setTypeface(null, Typeface.BOLD);
        rarityLabel.setTextColor(Color.parseColor("#EAF0FA"));
        rarityRow.addView(rarityLabel);
        View gem = new View(this);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                Ui.dp(this, 9), Ui.dp(this, 9));
        glp.setMarginEnd(Ui.dp(this, 6));
        gem.setLayoutParams(glp);
        gem.setRotation(45f);
        gem.setBackground(Ui.rarityGemDrawable(this, c.rarity));
        rarityRow.addView(gem);
        TextView rarityValue = new TextView(this);
        rarityValue.setText(L10n.tr(Ui.rarityDe(c.rarity)));
        rarityValue.setTextSize(14);
        rarityValue.setTextColor(Color.parseColor("#B9C6DE"));
        rarityRow.addView(rarityValue);
        info.addView(rarityRow);
        if (!c.releasedAt.isEmpty())
            info.addView(infoLine("Released: ", releaseDateText(c.releasedAt)));

        TextView price = new TextView(this);
        price.setTextSize(14);
        price.setPadding(0, Ui.dp(this, 3), 0, 0);
        Runnable updatePrice = () -> {
            android.text.SpannableStringBuilder sb =
                    new android.text.SpannableStringBuilder(L10n.tr("Price: "));
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),
                    0, sb.length(), 0);
            int start = sb.length();
            sb.append(Ui.money(c.effectivePrice()));
            if (c.foil) sb.append(" (Foil)");
            if (c.count > 1 && c.effectivePrice() != null)
                sb.append(L10n.tr("  ·  total ")).append(Ui.money(c.effectivePrice() * c.count));
            sb.setSpan(new android.text.style.ForegroundColorSpan(
                    Color.parseColor("#F0C35C")), start, sb.length(), 0);
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),
                    start, sb.length(), 0);
            price.setText(sb);
            price.setTextColor(Color.parseColor("#EAF0FA"));
        };
        updatePrice.run();
        info.addView(price);
        // Price/release date may still be completed in the background
        // (English printing).
        store.fillMissingMetaAsync(c, () -> runOnUiThread(() -> {
            updatePrice.run();
            refresh();
        }));

        if (!c.oracleText.isEmpty()) {
            TextView oracle = new TextView(this);
            Ui.setManaText(oracle, c.oracleText);
            oracle.setTextSize(15);
            oracle.setTypeface(Typeface.SERIF);
            oracle.setTextColor(Color.parseColor("#2A2013"));
            oracle.setLineSpacing(0, 1.35f);
            oracle.setBackgroundResource(R.drawable.textbox_bg);
            oracle.setPadding(Ui.dp(this, 16), Ui.dp(this, 16),
                    Ui.dp(this, 16), Ui.dp(this, 16));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.topMargin = Ui.dp(this, 16);
            oracle.setLayoutParams(olp);
            root.addView(oracle);
        }

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(0, Ui.dp(this, 18), 0, 0);
        MaterialButton minus = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        minus.setText("−");
        sizeDetailButton(minus, 56);
        styleGlassButton(minus, false);
        TextView countText = new TextView(this);
        countText.setText("  " + c.count + "×  ");
        countText.setTextSize(18);
        countText.setTextColor(Color.parseColor("#EAF0FA"));
        MaterialButton plus = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        plus.setText("+");
        sizeDetailButton(plus, 56);
        styleGlassButton(plus, false);
        minus.setOnClickListener(v -> {
            if (c.count > 1) { c.count--; store.save(); countText.setText("  " + c.count + "×  "); updatePrice.run(); refresh(); }
        });
        plus.setOnClickListener(v -> {
            c.count++; store.save();
            // Manual add outside the scanner releases the same-card
            // scan block (v1.17).
            ScanBlock.clear(this);
            countText.setText("  " + c.count + "×  "); updatePrice.run(); refresh();
        });
        controls.addView(minus); controls.addView(countText); controls.addView(plus);
        MaterialSwitch foilSwitch = new MaterialSwitch(this);
        foilSwitch.setText("Foil ✨");
        foilSwitch.setChecked(c.foil);
        foilSwitch.setTextColor(Color.parseColor("#EAF0FA"));
        foilSwitch.setPadding(Ui.dp(this, 18), 0, 0, 0);
        foilSwitch.setOnCheckedChangeListener((b, checked) -> {
            // move entry to foil/non-foil bucket, merging if needed
            store.remove(c);
            c.foil = checked;
            CardEntry merged = null;
            for (CardEntry e : store.cards) if (e.key().equals(c.key())) merged = e;
            if (merged != null) { merged.count += c.count; store.save(); dialog.dismiss(); }
            else { store.cards.add(0, c); store.save(); }
            updatePrice.run(); refresh();
            // Foil copies need the foil price (and vice versa): complete
            // it in the background if this side has none yet.
            CardEntry target = merged != null ? merged : c;
            store.fillMissingMetaAsync(target, () -> runOnUiThread(() -> {
                updatePrice.run();
                refresh();
            }));
        });
        controls.addView(foilSwitch);
        root.addView(controls);

        MaterialButton delete = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        delete.setText(L10n.tr("Delete card"));
        sizeDetailButton(delete, 0);
        styleGlassButton(delete, true);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(this, 16);
        delete.setLayoutParams(dlp);
        delete.setOnClickListener(v -> showBlueMessage(
                L10n.tr("Delete card?"),
                L10n.tr(c.displayName() + " (" + c.count + "×) will be removed from the collection."),
                null,
                blueBtn(L10n.tr("Cancel"), BTN_GLASS, null),
                blueBtn(L10n.tr("Delete"), BTN_ERROR,
                        () -> { store.remove(c); dialog.dismiss(); refresh(); })));
        root.addView(delete);

        dialog.setContentView(scroll);
        // v1.34 (Jens): the detail window lies over everything,
        // also over the pinned filter bar, like the web version.
        // A bottom sheet normally only peeks up part-way and left
        // the filter visible above it; now it expands over the
        // whole screen with a dimmed backdrop.
        try {
            com.google.android.material.bottomsheet.BottomSheetBehavior<View>
                    behavior = com.google.android.material.bottomsheet
                            .BottomSheetBehavior.from(
                                    (View) scroll.getParent());
            behavior.setFitToContents(false);
            behavior.setSkipCollapsed(true);
            behavior.setHalfExpandedRatio(1f);
            behavior.setExpandedOffset(0);
            behavior.setState(com.google.android.material.bottomsheet
                    .BottomSheetBehavior.STATE_EXPANDED);
        } catch (Throwable ignored) {
        }
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(
                                Color.TRANSPARENT));
                dialog.getWindow().setDimAmount(0.65f);
                dialog.getWindow().setLayout(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
            }
            try {
                View sheet = dialog.findViewById(
                        com.google.android.material.R.id.design_bottom_sheet);
                if (sheet != null) {
                    ViewGroup.LayoutParams lp = sheet.getLayoutParams();
                    lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                    sheet.setLayoutParams(lp);
                    com.google.android.material.bottomsheet
                            .BottomSheetBehavior<View> behavior =
                            com.google.android.material.bottomsheet
                                    .BottomSheetBehavior.from(sheet);
                    behavior.setFitToContents(false);
                    behavior.setSkipCollapsed(true);
                    behavior.setExpandedOffset(0);
                    behavior.setState(com.google.android.material
                            .bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
                }
            } catch (Throwable ignored) {
            }
        });
        dialog.show();
    }

    /** Bold label + muted value, web detail definition list. */
    private TextView infoLine(String label, String value) {
        TextView tv = new TextView(this);
        android.text.SpannableStringBuilder sb =
                new android.text.SpannableStringBuilder(L10n.tr(label));
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, sb.length(), 0);
        sb.setSpan(new android.text.style.ForegroundColorSpan(
                Color.parseColor("#EAF0FA")), 0, sb.length(), 0);
        int start = sb.length();
        sb.append(value);
        sb.setSpan(new android.text.style.ForegroundColorSpan(
                Color.parseColor("#B9C6DE")), start, sb.length(), 0);
        tv.setText(sb);
        tv.setTextSize(14);
        tv.setPadding(0, Ui.dp(this, 3), 0, 0);
        return tv;
    }

    /** ISO yyyy-MM-dd -> dd.MM.yyyy for display; raw value if unexpected. */
    private String releaseDateText(String iso) {
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                    .parse(iso);
            return new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(d);
        } catch (Exception e) {
            return iso;
        }
    }

    /** Web .m3-btn-outlined / .m3-btn-error-outlined glass look. */
    private void styleGlassButton(MaterialButton b, boolean error) {
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                Color.parseColor("#BD10203A")));
        b.setStrokeColor(android.content.res.ColorStateList.valueOf(
                Color.parseColor(error ? "#33486E" : "#4DFFFFFF")));
        b.setStrokeWidth(Ui.dp(this, 1));
        b.setCornerRadius(Ui.dp(this, 999));
        b.setTextColor(Color.parseColor(error ? "#FFB4AB" : "#F0C35C"));
        b.setRippleColor(android.content.res.ColorStateList.valueOf(
                Color.parseColor("#40F0C35C")));
    }

    /** Detail-sheet buttons: small padding + fixed min size so the label
     *  is never clipped by MaterialButton's large default padding. */
    private void sizeDetailButton(MaterialButton b, int minWidthDp) {
        b.setMinWidth(Ui.dp(this, minWidthDp));
        b.setMinHeight(Ui.dp(this, 48));
        b.setMinimumWidth(Ui.dp(this, minWidthDp));
        b.setMinimumHeight(Ui.dp(this, 48));
        b.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        b.setMaxLines(2);
        b.setEllipsize(null);
        b.setInsetTop(0);
        b.setInsetBottom(0);
    }

    // ---------- manual add ----------
    /**
     * Manual add (v1.21, Jens; v1.22: gold plus symbol directly next
     * to "Scan", no longer in the filters): type the card name,
     * tap a preview of the hits to add
     * it. Results are a preview grid (card image first, name/set/number/
     * price small underneath), not a name list. Tap adds exactly that
     * printing, the dialog stays open for the next card. A manual add
     * outside the scanner releases the same-card scan block (v1.17).
     */
    private void showSearch() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(this);
        input.setHint(L10n.tr("Card name, e.g. Blitzschlag or Lightning Bolt"));
        input.setBackgroundResource(R.drawable.searchbar_bg);
        input.setTextColor(Color.parseColor("#EAF0FA"));
        input.setHintTextColor(Color.parseColor("#B9C6DE"));
        input.setPadding(Ui.dp(this, 18), Ui.dp(this, 12),
                Ui.dp(this, 18), Ui.dp(this, 12));
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        root.addView(input);
        TextView status = new TextView(this);
        status.setText(L10n.tr("Enter a card name, search, then tap a preview."));
        status.setTextColor(Color.parseColor("#B9C6DE"));
        status.setPadding(0, Ui.dp(this, 8), 0, 0);
        root.addView(status);
        RecyclerView results = new RecyclerView(this);
        results.setLayoutManager(
                new androidx.recyclerview.widget.GridLayoutManager(this, 3));
        results.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 400)));
        root.addView(results);
        List<CardEntry> found = new ArrayList<>();
        RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
                LinearLayout tile = new LinearLayout(MainActivity.this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setPadding(Ui.dp(MainActivity.this, 4), Ui.dp(MainActivity.this, 6),
                        Ui.dp(MainActivity.this, 4), Ui.dp(MainActivity.this, 6));
                tile.setLayoutParams(new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                FrameLayout frame = new FrameLayout(MainActivity.this);
                frame.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(MainActivity.this, 140)));
                frame.setPadding(Ui.dp(MainActivity.this, 3), Ui.dp(MainActivity.this, 3),
                        Ui.dp(MainActivity.this, 3), Ui.dp(MainActivity.this, 3));
                frame.setId(View.generateViewId());
                ImageView iv = new ImageView(MainActivity.this);
                iv.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setBackgroundResource(R.drawable.card_image_bg);
                iv.setClipToOutline(true);
                iv.setId(View.generateViewId());
                frame.addView(iv);
                FoilShimmerView shimmer = new FoilShimmerView(MainActivity.this);
                shimmer.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                shimmer.setId(View.generateViewId());
                frame.addView(shimmer);
                tile.addView(frame);
                TextView tv = new TextView(MainActivity.this);
                tv.setId(View.generateViewId());
                tv.setPadding(0, Ui.dp(MainActivity.this, 4), 0, 0);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(11);
                tv.setMaxLines(3);
                tv.setTextColor(Color.parseColor("#EAF0FA"));
                tile.addView(tv);
                tile.setTag(new int[]{iv.getId(), tv.getId(), frame.getId(), shimmer.getId()});
                return new RecyclerView.ViewHolder(tile) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int pos) {
                CardEntry c = found.get(pos);
                int[] ids = (int[]) h.itemView.getTag();
                h.itemView.findViewById(ids[2]).setBackground(
                        Ui.cardFrameDrawable(MainActivity.this, c));
                h.itemView.findViewById(ids[3]).setVisibility(
                        c.foil ? View.VISIBLE : View.GONE);
                // Small preview first (fast), same printing's normal
                // image as fallback; no usable image -> Magic card
                // back, never another printing (v1.22, Jens).
                ImageLoader.get(MainActivity.this).load(
                        c.imageSmall, c.imageUrl, R.drawable.card_back,
                        h.itemView.findViewById(ids[0]));
                TextView tv = h.itemView.findViewById(ids[1]);
                tv.setText(c.displayName() + "\n" + c.set + " " + c.collector
                        + " · " + Ui.money(c.effectivePrice()));
                h.itemView.setContentDescription(L10n.tr("Add ") + c.displayName() + " · " + c.set
                        + " " + c.collector);
                h.itemView.setOnClickListener(v -> {
                    CardEntry added = store.add(c);
                    // Manual add outside the scanner releases the
                    // same-card scan block (v1.17).
                    ScanBlock.clear(MainActivity.this);
                    status.setText(L10n.tr("✓ " + added.displayName()
                            + " added (×" + added.count + ")"));
                    refresh();
                });
            }
            @Override public int getItemCount() { return found.size(); }
        };
        results.setAdapter(adapter);

        Runnable doSearch = () -> {
            String q = input.getText().toString().trim();
            if (q.isEmpty()) return;
            status.setText(L10n.tr("Searching …"));
            io.execute(() -> {
                List<CardEntry> r = Scryfall.search(q);
                runOnUiThread(() -> {
                    found.clear(); found.addAll(r);
                    adapter.notifyDataSetChanged();
                    if (!r.isEmpty()) results.scrollToPosition(0);
                    status.setText(L10n.tr(r.isEmpty()
                            ? "No results. Tip: try the English name."
                            : r.size() + " results – tap a preview to add it:"));
                });
                // German printings in the results usually have no
                // price: complete the first ones from the English
                // printing in the background (capped, rate-friendly;
                // adding a card always completes its price anyway).
                priceIo.execute(() -> {
                    int attempts = 0;
                    boolean changedInCollection = false;
                    for (CardEntry c : r) {
                        if (attempts >= 12) break;
                        if (!c.needsPrice()) continue;
                        attempts++;
                        if (Scryfall.fillMissingMeta(c)
                                == Scryfall.FILL_FILLED) {
                            synchronized (store) {
                                if (store.cards.contains(c))
                                    changedInCollection = true;
                            }
                        }
                    }
                    if (changedInCollection) store.save();
                    runOnUiThread(() -> {
                        adapter.notifyDataSetChanged();
                        refresh();
                    });
                });
            });
        };
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                doSearch.run();
                return true;
            }
            return false;
        });

        showBlueDialog(L10n.tr("Add manually"), root, null,
                blueBtn(L10n.tr("Close"), BTN_GLASS, null),
                blueBtnKeep(L10n.tr("Search"), BTN_PRIMARY, doSearch));
    }

    // ---------- export ----------
    private void showExport() {
        if (store.cards.isEmpty()) {
            blueToast("The collection is still empty.", false);
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dialogHolder = new android.app.Dialog[1];
        String[][] options = {
                {"CSV", "CSV (Moxfield / Cardmarket)"},
                {"TXT", L10n.tr("Text list")}};
        for (int i = 0; i < options.length; i++) {
            final int which = i;
            TextView icon = new TextView(this);
            icon.setText(options[i][0]);
            icon.setTextSize(13);
            icon.setTypeface(null, Typeface.BOLD);
            icon.setTextColor(Color.parseColor("#F0C35C"));
            icon.setGravity(Gravity.CENTER);
            icon.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(this, 38), Ui.dp(this, 29)));
            root.addView(settingsRow(icon, options[i][1], false, v -> {
                if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                if (which == 0) exportCsv(); else exportText();
            }));
        }
        dialogHolder[0] = showBlueDialog(L10n.tr("Export collection"),
                root, null, blueBtn(L10n.tr("Close"), BTN_GLASS, null));
    }

    private String csvEscape(String s) {
        if (s.contains(",") || s.contains("\"") || s.contains("\n"))
            return "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }

    private void exportCsv() {
        StringBuilder sb = new StringBuilder();
        sb.append("Count,Name,Edition,Condition,Language,Foil,Collector Number\n");
        for (CardEntry c : store.cards) {
            sb.append(c.count).append(',')
              .append(csvEscape(c.englishName.isEmpty() ? c.name : c.englishName)).append(',')
              .append(c.set.toLowerCase(Locale.ROOT)).append(',')
              .append("Near Mint,")
              .append("en".equals(c.lang) ? "English"
                      : "de".equals(c.lang) ? "German"
                      : c.name.equals(c.englishName) ? "English" : "German")
              .append(',')
              .append(c.foil ? "foil" : "").append(',')
              .append(csvEscape(c.collector)).append('\n');
        }
        shareFile("mtg-collection.csv", sb.toString(), "text/csv");
    }

    private void exportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("MTG Collection by Jens\n");
        sb.append(store.totalCount()).append(" cards · Total value ")
          .append(Ui.money(store.totalValue())).append("\n\n");
        for (CardEntry c : store.cards) {
            sb.append(c.count).append("x ").append(c.displayName())
              .append(" (").append(c.set).append(' ').append(c.collector).append(')');
            if (c.foil) sb.append(" [Foil]");
            sb.append(" – ").append(Ui.money(c.effectivePrice())).append('\n');
        }
        shareFile("mtg-collection.txt", L10n.tr(sb.toString()), "text/plain");
    }

    private void shareFile(String filename, String content, String mime) {
        try {
            File dir = new File(getCacheDir(), "exports");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File f = new File(dir, filename);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
            Uri uri = FileProvider.getUriForFile(this,
                    "de.jens.magiccollection.fileprovider", f);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(mime);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.putExtra(Intent.EXTRA_SUBJECT, filename);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, L10n.tr("Export collection")));
        } catch (Exception e) {
            blueToast("Export failed: " + e.getMessage(), true);
        }
    }
}
