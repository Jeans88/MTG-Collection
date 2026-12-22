package de.jens.magiccollection;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.AudioManager;
import android.media.Image;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.util.Size;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Continuous auto-scan: camera starts once, every card held into the frame
 * is recognised automatically, with a tone and animation, then the next
 * card can be held straight in — direct swap without an empty frame, same
 * card again after briefly taking it out. No extra taps.
 *
 * Recognition is multi-stage and runs on the device: ML Kit OCR (a trained
 * ML model) reads name + set/collector, and ScanLogic.decide() verifies
 * the episode readings against Scryfall printings — auto-add only on
 * consistent repeated evidence with a single qualifier, otherwise keep
 * trying or offer a tap-to-confirm selection, never guess (v1.16, after
 * 1.15 added one card three times and then two wrong cards). Exactly one
 * add per episode: one-time token in the scanner, re-checked here before
 * Store.add, then a lock until proven absence or a confirmed swap. The
 * artwork fingerprint (dHash) is compared with Scryfall reference images
 * under tight distance/margin rules; only reference images are
 * downloaded, no camera image leaves the phone.
 *
 * v1.17 (Jens' 1.16 test: right card recognised but not logged, same
 * card still twice in a row): the last scanned card is persisted
 * (ScanBlock) and seeded into the scanner, so the same card can never
 * be scanned twice in a row — removal, scanner restart and app restart
 * do not release it; a different scanned card replaces it and a manual
 * add outside the scanner (search/detail) clears it. Blocked repeats
 * show "Gleiche Karte wie zuletzt – gesperrt" with no tone and no count
 * change. Clear stable readings are logged with fewer frames when
 * unique, unclear ones surface a tap-to-confirm selection that stays
 * tappable (survives OCR holes, comes back after dismiss + manual tap,
 * tap counts even after the episode expired) — never silent nothing.
 *
 * v1.18 (Monkey Cage J22 787 read as "J22 2", 70 attempts, German
 * selection for an English card): sure name + wrong number resolves
 * via the read set as hint (unique edition in that set auto-adds),
 * otherwise the selection shows once in the language of the read
 * name and the scanner stays quiet for that reading. The stored
 * card keeps its language (lang=de/en); German prices still complete
 * from the English printing in the background.
 */
public class ScanActivity extends AppCompatActivity {
    private PreviewView preview;
    private FrameOverlay overlay;
    private TextView statusText, addedText, diagnoseText, selectionTitle;
    private LinearLayout selectionBox, selectionButtons;
    private android.widget.ScrollView selectionScroll;
    private android.widget.Button selectionNoneBtn;
    private LinearLayout addedBox;
    private ImageView addedImage;
    private Camera camera;
    private boolean torchOn = false;
    private TextRecognizer recognizer;
    private ToneGenerator tone;
    private final ExecutorService cameraExec = Executors.newSingleThreadExecutor();
    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final ExecutorService artIo = Executors.newFixedThreadPool(4);
    private final ScanLogic.Scanner scanner = new ScanLogic.Scanner();
    private final Map<String, Long> artHashCache = new ConcurrentHashMap<>();
    private android.content.SharedPreferences artHashPrefs;

    private volatile boolean busy = false;
    private volatile long busySince = 0;
    private volatile boolean forceNext = false;
    private volatile long nextOcrAt = 0;
    private volatile long lastStatusAt = 0;
    private String lastStatus = "";
    private volatile String lastAddedCardId = null;
    // One-time add token of the last stored card (v1.16): even if an ADD
    // result were delivered twice, Store.add runs once per episode.
    private volatile int lastAddToken = 0;
    private volatile int selectionEpisodeId = 0;
    // Diagnose line (v1.15, lock/add-reason since v1.16): shows which gate is actually holding the
    // scan, so a static table setup can be debugged from a screenshot.
    private volatile boolean lastPresent = false;
    private volatile double lastMotion = 0;
    private volatile double lastSharpness = 0;
    private volatile String lastReading = "no reading";
    private volatile String lastReason = "waiting for card";
    private volatile long lastDiagnoseAt = 0;
    private byte[] prevGrid; // camera thread only

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_scan);
        L10n.applyTo(findViewById(android.R.id.content));
        preview = findViewById(R.id.preview);
        overlay = findViewById(R.id.overlay);
        statusText = findViewById(R.id.statusText);
        diagnoseText = findViewById(R.id.diagnoseText);
        selectionBox = findViewById(R.id.selectionBox);
        selectionButtons = findViewById(R.id.selectionButtons);
        selectionScroll = findViewById(R.id.selectionScroll);
        selectionNoneBtn = findViewById(R.id.selectionNoneBtn);
        // Same-card block survives scanner/app restarts (v1.17).
        scanner.seedLastScanned(ScanBlock.load(this));
        selectionTitle = findViewById(R.id.selectionTitle);
        addedBox = findViewById(R.id.addedBox);
        addedText = findViewById(R.id.addedText);
        addedImage = findViewById(R.id.addedImage);
        try {
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        } catch (Throwable e) {
            recognizer = null;
            setStatus("Text recognition could not start: " + e.getMessage());
        }
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90); } catch (Exception ignored) {}
        io.execute(Scryfall::warmUp); // TLS handshake now, not on first card
        artHashPrefs = getSharedPreferences("art_hashes", MODE_PRIVATE);
        for (Map.Entry<String, ?> e : artHashPrefs.getAll().entrySet())
            if (e.getValue() instanceof Long)
                artHashCache.put(e.getKey(), (Long) e.getValue());
        findViewById(R.id.closeBtn).setOnClickListener(v -> finish());
        findViewById(R.id.manualBtn).setOnClickListener(v -> {
            forceNext = true;
            setStatus("Recognizing now …");
        });
        findViewById(R.id.torchBtn).setOnClickListener(v -> {
            if (camera != null && camera.getCameraInfo().hasFlashUnit()) {
                torchOn = !torchOn;
                camera.getCameraControl().enableTorch(torchOn);
            }
        });
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA}, 42);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] perms,
                                           @NonNull int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 42 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            setStatus("Scanning needs camera permission. "
                    + "Please allow the camera in the app settings.");
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview prev = new Preview.Builder().build();
                prev.setSurfaceProvider(preview.getSurfaceProvider());
                // 1080p analysis: the set/collector line at the card bottom
                // is only ~2 % of the card height — at 720p it was ~14 px
                // and OCR regularly misread it (wrong/no edition).
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setTargetResolution(new Size(1280, 720)) // 1.14: back to proven 1.5 resolution, 1080p OCR was too slow
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analysis.setAnalyzer(cameraExec, this::analyze);
                provider.unbindAll();
                camera = provider.bindToLifecycle(this,
                        CameraSelector.DEFAULT_BACK_CAMERA, prev, analysis);
                ScanLogic.Verified last = scanner.lastScanned();
                setStatus(last != null
                        ? "Same card as last – locked: “" + last.name
                                + "” (" + last.set + " " + last.collector
                                + "). Hold a different card in the frame."
                        : "Hold a card in the frame – recognition runs automatically.");
            } catch (Throwable e) {
                setStatus("Camera could not start: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // ---------- frame analysis ----------
    private void analyze(ImageProxy proxy) {
        long now = System.currentTimeMillis();
        try {
            Image image = proxy.getImage();
            if (image == null) return;
            int rotation = proxy.getImageInfo().getRotationDegrees();
            Rect frame = frameInUpright(proxy.getWidth(), proxy.getHeight(), rotation);
            // Presence is only a re-arm hint now (same card again after
            // taking it out). It no longer gates OCR: white-border, light
            // or full-art cards failed the old dark-border check and were
            // never scanned at all, and a direct swap never produced the
            // empty frame the old re-arm waited for.
            boolean present = cardPresent(image, proxy.getWidth(), proxy.getHeight(),
                    rotation, frame);
            lastPresent = present;
            byte[] grid = sampleGrid(image, proxy.getWidth(), proxy.getHeight(),
                    rotation, frame);
            if (prevGrid != null) lastMotion = ScanLogic.motionPercent(prevGrid, grid);
            prevGrid = grid;
            ScanLogic.Result presenceResult = scanner.onPresence(present, now);
            if (presenceResult.action == ScanLogic.Action.START_LOOKUP)
                handleResult(presenceResult, scanner.pendingCandidate());
            updateDiagnose();

            boolean force = forceNext;
            // OCR watchdog: a recogniser call that never calls back must
            // not freeze scanning for the rest of the session.
            if (busy && now - busySince > 4000) busy = false;
            if (busy || recognizer == null) return;
            if (!force && now < nextOcrAt) return;
            forceNext = false;
            // Crop the card region plus a small margin (name/bottom line
            // stay readable when the card slightly overfills the frame)
            // as NV21 and hand it straight to ML Kit: no JPEG, no bitmap.
            Rect expanded = expand(frame, proxy.getWidth(), proxy.getHeight(), rotation);
            Rect sensor = uprightToSensor(expanded, proxy.getWidth(), proxy.getHeight(), rotation);
            byte[] nv21 = cropNv21(image, sensor);
            if (nv21 == null) return;
            int uprightW = (rotation == 90 || rotation == 270) ? sensor.height() : sensor.width();
            int uprightH = (rotation == 90 || rotation == 270) ? sensor.width() : sensor.height();
            double sharpness = ScanLogic.sharpness(nv21, sensor.width(), sensor.height());
            lastSharpness = sharpness;
            long artHash = artHashOfFrame(image, proxy.getWidth(), proxy.getHeight(),
                    rotation, frame);
            busy = true;
            busySince = System.currentTimeMillis();
            recognizer.process(InputImage.fromByteBuffer(ByteBuffer.wrap(nv21),
                            sensor.width(), sensor.height(), rotation,
                            InputImage.IMAGE_FORMAT_NV21))
                    .addOnSuccessListener(text -> {
                        busy = false;
                        handleOcr(text, uprightW, uprightH, sharpness, artHash, force);
                    })
                    .addOnFailureListener(e -> {
                        busy = false;
                        nextOcrAt = System.currentTimeMillis() + 200;
                    });
        } catch (Exception ignored) {
            busy = false;
        } finally {
            proxy.close();
        }
    }

    private void handleOcr(Text text, int w, int h, double sharpness,
                           long artHash, boolean force) {
        long now = System.currentTimeMillis();
        List<ScanLogic.Line> lines = new ArrayList<>();
        for (Text.TextBlock b : text.getTextBlocks())
            for (Text.Line line : b.getLines()) {
                Rect box = line.getBoundingBox();
                if (box == null) continue;
                lines.add(new ScanLogic.Line(line.getText(), box.left, box.top,
                        box.width(), box.height(), line.getConfidence()));
            }
        ScanLogic.Candidate cand = ScanLogic.extract(lines, w, h);
        // Adaptive pacing: candidate in view -> next frame immediately,
        // empty desk -> slow down (battery/heat), still always automatic.
        nextOcrAt = now + (cand != null ? 0 : 120);
        if (cand != null) {
            cand.sharpness = sharpness;
            cand.artHash = artHash;
            cand.hasArtHash = true;
        }
        lastReading = cand != null ? cand.describe() : "no reading";
        ScanLogic.Result result = scanner.onCandidate(cand, now, force);
        if (cand == null) {
            if (result.action == ScanLogic.Action.START_LOOKUP) {
                handleResult(result, scanner.pendingCandidate());
            } else if (force) {
                // Blue note bar, no Android grey toast (v1.26, Jens).
                runOnUiThread(() -> {
                    Snackbar bar = Snackbar.make(
                            findViewById(android.R.id.content),
                            L10n.tr("No card recognized – hold the card straight and well lit in the frame."),
                            Snackbar.LENGTH_LONG);
                    bar.getView().setBackgroundResource(R.drawable.glass_panel);
                    TextView barText = bar.getView().findViewById(
                            com.google.android.material.R.id.snackbar_text);
                    if (barText != null) {
                        barText.setTextColor(android.graphics.Color.parseColor("#EAF0FA"));
                        barText.setMaxLines(4);
                    }
                    bar.show();
                });
            } else if (lastPresent && scanner.pendingCandidate() == null
                    && !scanner.reason().contains("– locked")) {
                setStatusThrottled("Card seen, but text not readable yet – "
                        + "Fill the frame as much as possible and check the light. "
                        + "Retrying automatically …");
                lastReason = "Text not readable (OCR found nothing)";
            }
            updateDiagnose();
            return;
        }
        handleResult(result, cand);
        updateDiagnose();
    }

    private void handleResult(ScanLogic.Result result, ScanLogic.Candidate seen) {
        if (result.action == ScanLogic.Action.START_LOOKUP) {
            setStatusThrottled((result.forced ? "Best-of attempt: " : "Recognized: ")
                    + result.candidate.describe() + " …");
            int gen = result.generation;
            int episode = result.episodeId;
            ScanLogic.Candidate cand = result.candidate;
            List<ScanLogic.Candidate> readings = result.readings;
            String searchName = result.searchName;
            boolean forced = result.forced;
            boolean manual = result.manualForce;
            io.execute(() -> {
                ScanLogic.Decision decision;
                try {
                    decision = lookup(cand, readings, searchName,
                            episode, forced, manual);
                } catch (Throwable e) {
                    // A failed lookup must still answer the scanner,
                    // otherwise its single-flight slot stays occupied
                    // and no card is ever logged again this session.
                    decision = new ScanLogic.Decision(
                            ScanLogic.Decision.Kind.REJECT, null, null,
                            "Check failed (" + e.getMessage() + ")",
                            null);
                }
                ScanLogic.Result r = scanner.onLookupResult(gen, decision,
                        System.currentTimeMillis());
                if (r.action == ScanLogic.Action.ADD) {
                    runOnUiThread(() -> onCardAdded(
                            (CardEntry) r.verified.payload, r.episodeId));
                } else if (r.action == ScanLogic.Action.SELECT) {
                    showSelection(r);
                } else if (r.action == ScanLogic.Action.START_LOOKUP) {
                    // Single-flight queue: stale/dirty/forced follow-up
                    // lookup starts immediately, nothing piles up.
                    handleResult(r, scanner.pendingCandidate());
                } else if (scanner.reason().contains("– locked")) {
                    lastReason = scanner.reason();
                    setStatus(scanner.reason());
                } else if (decision.kind != ScanLogic.Decision.Kind.ADD
                        && scanner.pendingCandidate() != null) {
                    // Concrete reason instead of guessing (v1.16): what
                    // was read and why it is not safe enough yet. The
                    // manual button always surfaces the selection.
                    lastReason = decision.reason;
                    setStatusThrottled("Not sure yet – " + decision.reason
                            + ". Retrying automatically, or"
                            + " “Recognize now” shows the selection …");
                } else {
                    lastReason = scanner.reason();
                    setStatusThrottled(scanner.reason());
                }
                updateDiagnose();
            });
        } else if (result.action == ScanLogic.Action.ADD) {
            runOnUiThread(() -> onCardAdded(
                    (CardEntry) result.verified.payload, result.episodeId));
        } else if (result.action == ScanLogic.Action.SELECT) {
            showSelection(result);
        } else if (seen != null) {
            // Locked/held/ambiguous: show the scanner's concrete state.
            // A same-card block is shown immediately and verbatim, never
            // hidden behind a generic "next card" line (v1.17).
            lastReason = scanner.reason();
            if (scanner.reason().contains("– locked"))
                setStatus(scanner.reason());
            else
                setStatusThrottled(scanner.reason());
        }
    }

    /**
     * Tap-to-confirm selection for an ambiguous episode (v1.16): instead
     * of guessing a printing, the exact-name candidates are shown and
     * Jens taps the right edition. Tied to the episode id — a swap or
     * removal dismisses it, and the locked card can never be re-added
     * through it (Scanner.confirmSelection enforces both).
     *
     * v1.21 (Jens, parity with the web app): candidates are small card
     * PREVIEWS to tap, not name buttons — he wants to see whether it is
     * the right card. Only set, collector number and language sit small
     * underneath each preview so identical artworks stay distinguishable.
     * The panel itself is fixed (constant height in the layout,
     * internally scrolling preview grid, fixed "none" button, fixed
     * status/diagnose/manual zone below), so changing texts underneath
     * no longer move the field up and down while scanning. Scanner
     * logic (recognition, same-card lock, language, no endless retry)
     * is untouched; only the presentation changed.
     */
    private void showSelection(ScanLogic.Result result) {
        lastReason = result.addReason;
        setStatusThrottled("Not sure – please tap the card. "
                + "Selection shown once, no further attempts for "
                + "the same reading.");
        runOnUiThread(() -> {
            if (selectionBox == null || result.candidates == null) return;
            // The scanner re-issues the selection so a missed one comes
            // back; do not rebuild the previews under Jens' finger when
            // the same selection is already visible.
            if (selectionEpisodeId == result.episodeId
                    && selectionBox.getVisibility() == View.VISIBLE)
                return;
            selectionEpisodeId = result.episodeId;
            selectionTitle.setText(L10n.tr("Not sure – which card is it?\n"
                    + result.addReason));
            selectionButtons.removeAllViews();
            // Preview grid, 3 per row, inside the fixed-height panel;
            // more candidates scroll inside the panel, never move it.
            LinearLayout row = null;
            for (int i = 0; i < result.candidates.size(); i++) {
                ScanLogic.Verified v = result.candidates.get(i);
                CardEntry card = (CardEntry) v.payload;
                if (i % 3 == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    if (i > 0) rowLp.topMargin = Ui.dp(this, 8);
                    row.setLayoutParams(rowLp);
                    selectionButtons.addView(row);
                }
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                tile.setBackgroundResource(R.drawable.glass_panel);
                tile.setPadding(Ui.dp(this, 6), Ui.dp(this, 6),
                        Ui.dp(this, 6), Ui.dp(this, 6));
                tile.setClickable(true);
                tile.setFocusable(true);
                tile.setContentDescription(card.displayName() + " · " + v.set
                        + " " + v.collector
                        + ("en".equals(v.lang) ? " · EN" : " · DE"));
                LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i % 3 > 0) tileLp.leftMargin = Ui.dp(this, 8);
                tile.setLayoutParams(tileLp);
                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                img.setAdjustViewBounds(true);
                LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 148));
                img.setLayoutParams(imgLp);
                // Small preview first, same printing's normal image
                // as fallback; no usable image -> Magic card back,
                // never another printing (v1.22, Jens).
                img.setBackgroundResource(R.drawable.card_image_bg);
                img.setClipToOutline(true);
                ImageLoader.get(this).load(card.imageSmall, card.imageUrl,
                        R.drawable.card_back, img);
                tile.addView(img);
                TextView label = new TextView(this);
                label.setText(v.set + " " + v.collector
                        + ("en".equals(v.lang) ? " · EN" : " · DE"));
                label.setTextColor(0xFFB9C6DE);
                label.setTextSize(11);
                label.setGravity(android.view.Gravity.CENTER);
                label.setMaxLines(1);
                LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                labelLp.topMargin = Ui.dp(this, 4);
                label.setLayoutParams(labelLp);
                tile.addView(label);
                tile.setOnClickListener(view -> {
                    hideSelection();
                    // Printing in the language of the read name (v1.18),
                    // then the scanner token/lock check decides.
                    io.execute(() -> {
                        ScanLogic.Verified chosen = languageVersion(v);
                        ScanLogic.Result r = scanner.confirmSelection(
                                result.episodeId, chosen,
                                System.currentTimeMillis());
                        if (r.action == ScanLogic.Action.ADD) {
                            runOnUiThread(() -> onCardAdded(
                                    (CardEntry) r.verified.payload, r.episodeId));
                        } else {
                            setStatusThrottled(scanner.reason());
                        }
                        updateDiagnose();
                    });
                });
                row.addView(tile);
            }
            // Fill the last row so tiles keep one size.
            int rest = result.candidates.size() % 3;
            if (row != null && rest != 0) {
                for (int k = rest; k < 3; k++) {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                            0, 1, 1f);
                    spLp.leftMargin = Ui.dp(this, 8);
                    spacer.setLayoutParams(spLp);
                    row.addView(spacer);
                }
            }
            if (selectionNoneBtn != null) {
                selectionNoneBtn.setOnClickListener(view -> {
                    scanner.dismissSelection(result.episodeId);
                    hideSelection();
                    setStatusThrottled("OK – no further attempts for the same "
                            + "reading. Hold in a different card or "
                            + "tap “Recognize now”.");
                });
            }
            if (selectionScroll != null) selectionScroll.scrollTo(0, 0);
            selectionBox.setVisibility(View.VISIBLE);
        });
    }

    private void hideSelection() {
        selectionEpisodeId = 0;
        runOnUiThread(() -> {
            if (selectionBox != null) selectionBox.setVisibility(View.GONE);
        });
    }


    /**
     * Verification, accuracy before speed (v1.16): fetch the printings
     * for every distinct edition reading, the name-search printings, the
     * name hit and the proven exact-name printing count in parallel,
     * then let ScanLogic.decide() judge the episode readings (fresh
     * snapshot at decision time, so frames read during the fetch count
     * as evidence). Only a unique, consistently supported printing is
     * auto-added; the forced/manual attempt additionally compares the
     * artwork fingerprint under tight distance/margin rules. Anything
     * ambiguous comes back as a tap-to-confirm selection, never a guess.
     */
    private ScanLogic.Decision lookup(ScanLogic.Candidate cand,
                                      List<ScanLogic.Candidate> readings,
                                      String searchName, int episode,
                                      boolean forced, boolean manual) {
        if (readings == null || readings.isEmpty()) {
            readings = new ArrayList<>();
            readings.add(cand);
        }
        String name = searchName != null ? searchName : cand.name;
        List<ScanLogic.Candidate> editions = ScanLogic.distinctEditions(readings);
        if (editions.isEmpty() && cand.hasEdition()) editions.add(cand);

        List<Future<CardEntry>> editionFutures = new ArrayList<>();
        for (ScanLogic.Candidate e : editions) {
            String set = e.set, collector = e.collector;
            editionFutures.add(artIo.submit(() -> Scryfall.bySetCollector(set, collector)));
        }
        Future<List<CardEntry>> candidatesFuture = name == null ? null
                : artIo.submit(() -> Scryfall.nameCandidates(name));
        Future<CardEntry> byNameFuture = name == null ? null
                : artIo.submit(() -> Scryfall.byName(name));
        Future<Integer> totalFuture = name == null ? null
                : artIo.submit(() -> Scryfall.exactNameTotal(name));

        List<ScanLogic.Verified> editionCards = new ArrayList<>();
        for (Future<CardEntry> f : editionFutures) {
            CardEntry card = awaitCard(f);
            if (card != null) editionCards.add(verified(card));
        }
        List<ScanLogic.Verified> nameCards = new ArrayList<>();
        for (CardEntry c : awaitCards(candidatesFuture)) nameCards.add(verified(c));
        CardEntry byNameCard = awaitCard(byNameFuture);
        ScanLogic.Verified byName = byNameCard == null ? null : verified(byNameCard);
        int exactTotal = -1;
        if (totalFuture != null) {
            try {
                Integer t = totalFuture.get();
                if (t != null) exactTotal = t;
            } catch (Exception ignored) {}
        }
        if (exactTotal < 0 && byNameCard != null
                && byNameCard.englishName != null
                && !byNameCard.englishName.equalsIgnoreCase(name)) {
            // German printed name: the proven printing count lives under
            // the English name of the matched card (cached after once).
            exactTotal = Scryfall.exactNameTotal(byNameCard.englishName);
        }

        // Evidence as of now: frames read while fetching count too.
        List<ScanLogic.Candidate> fresh = scanner.readingsSnapshot(episode);
        List<ScanLogic.Candidate> evidence = fresh != null ? fresh : readings;

        ScanLogic.Decision decision = ScanLogic.decide(evidence, editionCards,
                nameCards, byName, null, forced, manual, exactTotal);
        if (decision.kind == ScanLogic.Decision.Kind.ADD)
            return languageDecision(decision);

        if ((forced || manual) && decision.candidates != null
                && decision.candidates.size() >= 1) {
            // Artwork fingerprint under tight rules (decide T4): only
            // reference images are downloaded, cached per printing.
            ScanLogic.Candidate modal = ScanLogic.modalCandidate(evidence);
            if (modal != null && modal.hasArtHash) {
                Map<String, Integer> distances =
                        artDistances(modal, decision.candidates);
                if (!distances.isEmpty()) {
                    ScanLogic.Decision byArt = ScanLogic.decide(evidence,
                            editionCards, nameCards, byName, distances,
                            forced, manual, exactTotal);
                    if (byArt.kind == ScanLogic.Decision.Kind.ADD)
                        return languageDecision(byArt);
                    decision = byArt;
                }
            }
        }
        if (!Scryfall.lastFailure.isEmpty()
                && decision.kind != ScanLogic.Decision.Kind.ADD) {
            // Keep the concrete reason, note the network problem.
            decision = new ScanLogic.Decision(decision.kind, decision.verified,
                    decision.candidates,
                    decision.reason + " (Scryfall: " + Scryfall.lastFailure + ")",
                    decision.addReason, decision.lang);
        }
        return languageDecision(decision);
    }

    /**
     * Materialise a decision in the resolved language (v1.18): the
     * added card and every selection candidate become the printing in
     * the language of the read name, so an English Monkey Cage is
     * shown and stored as English (lang=en), a German Affenkäfig as
     * German (lang=de).
     */
    private ScanLogic.Decision languageDecision(ScanLogic.Decision d) {
        ScanLogic.Verified v = d.verified == null ? null
                : languageVersion(d.verified);
        List<ScanLogic.Verified> cands = d.candidates;
        if (cands != null && !cands.isEmpty()) {
            List<ScanLogic.Verified> mapped = new ArrayList<>();
            for (ScanLogic.Verified c : cands) mapped.add(languageVersion(c));
            cands = mapped;
        }
        if (v == d.verified && cands == d.candidates) return d;
        return new ScanLogic.Decision(d.kind, v, cands, d.reason,
                d.addReason, d.lang);
    }

    /** Printing in the desired language; falls back to the other one
     *  only when that language printing does not exist. */
    private ScanLogic.Verified languageVersion(ScanLogic.Verified v) {
        if (v == null) return null;
        if (v.payload instanceof CardEntry
                && v.lang.equals(((CardEntry) v.payload).lang))
            return v;
        CardEntry card = Scryfall.bySetCollectorLang(v.set, v.collector, v.lang);
        if (card == null)
            card = Scryfall.bySetCollectorLang(v.set, v.collector,
                    "en".equals(v.lang) ? "de" : "en");
        return card != null ? verified(card) : v;
    }

    /** Artwork dHash distances for candidate printings (parallel, cached). */
    private Map<String, Integer> artDistances(ScanLogic.Candidate cand,
                                              List<ScanLogic.Verified> printings) {
        Map<String, Integer> out = new ConcurrentHashMap<>();
        List<Future<?>> futures = new ArrayList<>();
        int n = Math.min(printings.size(), 12);
        for (int i = 0; i < n; i++) {
            ScanLogic.Verified v = printings.get(i);
            CardEntry card = (CardEntry) v.payload;
            futures.add(artIo.submit(() -> {
                Long ref = referenceArtHash(card);
                if (ref != null)
                    out.put(v.id, ScanLogic.hashDistance(cand.artHash, ref));
                return null;
            }));
        }
        for (Future<?> f : futures) {
            try { f.get(); } catch (Exception ignored) {}
        }
        return out;
    }

    private CardEntry awaitCard(Future<CardEntry> f) {
        if (f == null) return null;
        try { return f.get(); } catch (Exception e) { return null; }
    }

    private List<CardEntry> awaitCards(Future<List<CardEntry>> f) {
        if (f == null) return new ArrayList<>();
        try {
            List<CardEntry> r = f.get();
            return r == null ? new ArrayList<>() : r;
        } catch (Exception e) { return new ArrayList<>(); }
    }

    /** Small diagnose line under the status (throttled, discreet). */
    private void updateDiagnose() {
        long now = System.currentTimeMillis();
        if (now - lastDiagnoseAt < 400 || diagnoseText == null) return;
        lastDiagnoseAt = now;
        String reason = scanner.pendingCandidate() != null
                || scanner.reason().contains("– locked")
                ? scanner.reason() : lastReason;
        if (selectionEpisodeId != 0
                && scanner.pendingCandidate() != null
                && scanner.episodeId() != selectionEpisodeId)
            hideSelection(); // swapped to a different card: stale.
            // An OCR hole (pending expired) keeps the selection
            // tappable while Jens reads the editions (v1.17).
        String text = "Diagnostics: Frame " + (lastPresent ? "yes" : "no")
                + " · Motion " + Math.round(lastMotion) + " %"
                + " · Sharpness " + Math.round(lastSharpness)
                + " · Reading " + lastReading
                + " · Attempts " + scanner.episodeAttempts()
                + " (total " + scanner.attempts() + ")"
                + (scanner.settled() ? " · Settled (same reading)" : "")
                + " · " + scanner.lockStatus()
                + " · Add reason: " + scanner.lastAddReason()
                + " · " + reason;
        runOnUiThread(() -> diagnoseText.setText(L10n.tr(text)));
    }

    /** Sampled brightness grid inside the card frame (motion estimate). */
    private byte[] sampleGrid(Image image, int w, int h, int rotation, Rect frame) {
        ByteBuffer yBuf = image.getPlanes()[0].getBuffer();
        int yRow = image.getPlanes()[0].getRowStride();
        int cols = 24, rows = 14;
        byte[] grid = new byte[cols * rows];
        for (int gy = 0; gy < rows; gy++)
            for (int gx = 0; gx < cols; gx++) {
                int x = frame.left + (int) (frame.width() * (gx + 0.5) / cols);
                int y = frame.top + (int) (frame.height() * (gy + 0.5) / rows);
                int sx = sensorX(x, y, w, h, rotation);
                int sy = sensorY(x, y, w, h, rotation);
                grid[gy * cols + gx] = (byte) ((sx >= 0 && sx < w && sy >= 0 && sy < h)
                        ? (yBuf.get(sy * yRow + sx) & 0xFF) : 128);
            }
        return grid;
    }

    private ScanLogic.Verified verified(CardEntry c) {
        return new ScanLogic.Verified(c.id, c.name, c.englishName,
                c.set, c.collector, c, c.lang);
    }

    /** dHash of the artwork region of a Scryfall reference image (download only). */
    private Long referenceArtHash(CardEntry card) {
        if (card == null || card.imageSmall == null || card.imageSmall.isEmpty())
            return null;
        Long hit = artHashCache.get(card.id);
        if (hit != null) return hit;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(card.imageSmall).openConnection();
            c.setRequestProperty("User-Agent", "MTGCollection/1.25 (Android; Jens)");
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            Bitmap bmp;
            try (InputStream in = c.getInputStream()) {
                bmp = BitmapFactory.decodeStream(in);
            }
            if (bmp == null) return null;
            // Area-averaged cells (5x5 samples): single-pixel sampling was
            // far too shift-sensitive in tests (distance 19-28 for a 3-4 px
            // shift, area-averaged 7-14; different artwork ~34).
            double[][] grid = new double[8][9];
            for (int gy = 0; gy < 8; gy++)
                for (int gx = 0; gx < 9; gx++) {
                    double sum = 0;
                    for (int sy = 0; sy < 5; sy++)
                        for (int sx = 0; sx < 5; sx++) {
                            int x = (int) (bmp.getWidth()
                                    * (0.09 + 0.82 * (gx + (sx + 0.5) / 5) / 9));
                            int y = (int) (bmp.getHeight()
                                    * (0.13 + 0.42 * (gy + (sy + 0.5) / 5) / 8));
                            int px = bmp.getPixel(clamp(x, 0, bmp.getWidth() - 1),
                                    clamp(y, 0, bmp.getHeight() - 1));
                            sum += 0.299 * ((px >> 16) & 0xFF)
                                    + 0.587 * ((px >> 8) & 0xFF) + 0.114 * (px & 0xFF);
                        }
                    grid[gy][gx] = sum / 25;
                }
            bmp.recycle();
            long hash = ScanLogic.dHash(grid);
            artHashCache.put(card.id, hash);
            if (artHashPrefs != null)
                artHashPrefs.edit().putLong(card.id, hash).apply();
            return hash;
        } catch (Exception e) {
            return null;
        }
    }

    /** dHash of the artwork region of the held card, from the Y plane. */
    private long artHashOfFrame(Image image, int w, int h, int rotation, Rect frame) {
        ByteBuffer yBuf = image.getPlanes()[0].getBuffer();
        int yRow = image.getPlanes()[0].getRowStride();
        double[][] grid = new double[8][9];
        for (int gy = 0; gy < 8; gy++)
            for (int gx = 0; gx < 9; gx++) {
                double sum = 0;
                for (int sy = 0; sy < 5; sy++)
                    for (int sx = 0; sx < 5; sx++) {
                        int x = frame.left + (int) (frame.width()
                                * (0.09 + 0.82 * (gx + (sx + 0.5) / 5) / 9));
                        int y = frame.top + (int) (frame.height()
                                * (0.13 + 0.42 * (gy + (sy + 0.5) / 5) / 8));
                        int px = sensorX(x, y, w, h, rotation);
                        int py = sensorY(x, y, w, h, rotation);
                        sum += (px >= 0 && px < w && py >= 0 && py < h)
                                ? (yBuf.get(py * yRow + px) & 0xFF) : 0;
                    }
                grid[gy][gx] = sum / 25;
            }
        return ScanLogic.dHash(grid);
    }

    private void onCardAdded(CardEntry addedCard, int addToken) {
        if (addToken != 0 && addToken == lastAddToken) return; // one add/episode
        CardEntry added;
        try {
            added = Store.get(this).add(addedCard);
        } catch (Throwable e) {
            // Not logged: un-burn the token and restore the previous
            // same-card block instead of locking a card that never
            // entered the collection.
            scanner.addFailed(addToken);
            setStatus("Adding failed (" + e.getMessage()
                    + ") – hold the card in again.");
            return;
        }
        lastAddToken = addToken;
        hideSelection();
        // Persist the same-card block before anything else can fail:
        // this card can never be scanned twice in a row (v1.17).
        ScanBlock.save(this, added);
        lastAddedCardId = added.id;
        if (tone != null) {
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 180);
            addedBox.postDelayed(() -> {
                try { if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 140); }
                catch (Exception ignored) {}
            }, 190);
        }
        overlay.flashSuccess();
        ImageLoader.get(this).load(added.imageSmall, added.imageUrl,
                R.drawable.card_back, addedImage);
        addedText.setText("✓ " + added.displayName() + "\n×" + added.count + " · "
                + Ui.money(added.effectivePrice()));
        addedBox.setVisibility(View.VISIBLE);
        addedBox.setAlpha(0f);
        addedBox.setScaleX(0.7f); addedBox.setScaleY(0.7f);
        addedBox.setTranslationY(Ui.dp(this, 30));
        addedBox.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0)
                .setDuration(320).setInterpolator(new OvershootInterpolator(2.2f)).start();
        setStatus("✓ " + added.displayName()
                + " added – hold in the next, different card right away.");
        // The price of a German printing is completed from the English
        // printing in the background (Store.add already queued it) and
        // shown here as soon as it arrives — scanning never waits for it.
        Store.get(this).fillMissingMetaAsync(added, () -> runOnUiThread(() -> {
            if (added.id.equals(lastAddedCardId))
                addedText.setText("✓ " + added.displayName() + "\n×" + added.count
                        + " · " + Ui.money(added.effectivePrice()));
        }));
    }

    private void setStatus(String s) {
        lastStatus = s;
        lastStatusAt = System.currentTimeMillis();
        runOnUiThread(() -> statusText.setText(L10n.tr(s)));
    }

    private void setStatusThrottled(String s) {
        long now = System.currentTimeMillis();
        if (s.equals(lastStatus) || now - lastStatusAt < 400) return;
        setStatus(s);
    }

    // ---------- geometry / image helpers ----------
    /** Card frame rectangle in upright (rotated) image coordinates. */
    private Rect frameInUpright(int w, int h, int rotation) {
        int rw = (rotation == 90 || rotation == 270) ? h : w;
        int rh = (rotation == 90 || rotation == 270) ? w : h;
        int vw = preview.getWidth(), vh = preview.getHeight();
        if (vw == 0 || vh == 0) return new Rect(0, 0, rw, rh);
        RectF f = overlay.frameRect();
        float scale = Math.max((float) vw / rw, (float) vh / rh);
        float dx = (vw - rw * scale) / 2f;
        float dy = (vh - rh * scale) / 2f;
        int left = clamp((int) ((f.left - dx) / scale), 0, rw - 2);
        int top = clamp((int) ((f.top - dy) / scale), 0, rh - 2);
        int right = clamp((int) ((f.right - dx) / scale), left + 1, rw);
        int bottom = clamp((int) ((f.bottom - dy) / scale), top + 1, rh);
        return new Rect(left, top, right, bottom);
    }

    /** Frame plus 5 % margin, clamped to the upright image. */
    private Rect expand(Rect frame, int w, int h, int rotation) {
        int rw = (rotation == 90 || rotation == 270) ? h : w;
        int rh = (rotation == 90 || rotation == 270) ? w : h;
        int mx = (int) (frame.width() * 0.05f);
        int my = (int) (frame.height() * 0.05f);
        return new Rect(Math.max(0, frame.left - mx), Math.max(0, frame.top - my),
                Math.min(rw, frame.right + mx), Math.min(rh, frame.bottom + my));
    }

    private Rect uprightToSensor(Rect u, int w, int h, int rotation) {
        int[] xs = {u.left, u.right - 1}, ys = {u.top, u.bottom - 1};
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
        for (int x : xs) for (int y : ys) {
            int sx = sensorX(x, y, w, h, rotation);
            int sy = sensorY(x, y, w, h, rotation);
            minX = Math.min(minX, sx); maxX = Math.max(maxX, sx);
            minY = Math.min(minY, sy); maxY = Math.max(maxY, sy);
        }
        // even-aligned for chroma subsampling
        minX = Math.max(0, minX & ~1); minY = Math.max(0, minY & ~1);
        maxX = Math.min(w - 1, maxX | 1); maxY = Math.min(h - 1, maxY | 1);
        return new Rect(minX, minY, maxX + 1, maxY + 1);
    }

    private int sensorX(int x, int y, int w, int h, int rotation) {
        switch (rotation) {
            case 90: return y;
            case 180: return w - 1 - x;
            case 270: return w - 1 - y;
            default: return x;
        }
    }

    private int sensorY(int x, int y, int w, int h, int rotation) {
        switch (rotation) {
            case 90: return h - 1 - x;
            case 180: return h - 1 - y;
            case 270: return x;
            default: return y;
        }
    }

    /** Copy only the crop region of the YUV_420_888 frame into an NV21 buffer. */
    private byte[] cropNv21(Image image, Rect r) {
        Image.Plane[] planes = image.getPlanes();
        int cw = r.width(), ch = r.height();
        if (cw < 16 || ch < 16) return null;
        byte[] nv21 = new byte[cw * ch * 3 / 2];
        ByteBuffer yBuf = planes[0].getBuffer();
        int yRow = planes[0].getRowStride();
        for (int row = 0; row < ch; row++) {
            yBuf.position((r.top + row) * yRow + r.left);
            yBuf.get(nv21, row * cw, cw);
        }
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();
        int uvRow = planes[1].getRowStride();
        int uvPix = planes[1].getPixelStride();
        int pos = cw * ch;
        for (int row = 0; row < ch / 2; row++) {
            int base = (r.top / 2 + row) * uvRow + (r.left / 2) * uvPix;
            for (int col = 0; col < cw / 2; col++) {
                int idx = base + col * uvPix;
                nv21[pos++] = vBuf.get(idx);
                nv21[pos++] = uBuf.get(idx);
            }
        }
        return nv21;
    }

    /**
     * Border presence hint sampled from the Y plane (no bitmap): dark
     * border (modern cards) or light border (old white-border cards).
     * Only used for re-arm timing, never to block OCR.
     */
    private boolean cardPresent(Image image, int w, int h, int rotation, Rect frame) {
        ByteBuffer yBuf = image.getPlanes()[0].getBuffer();
        int yRow = image.getPlanes()[0].getRowStride();
        for (float inset : new float[]{0.015f, 0.06f, 0.12f, 0.18f}) {
            double[] fractions = borderFractions(yBuf, yRow, w, h, rotation, frame, inset);
            if (fractions[0] > 0.5 || fractions[1] > 0.65) return true;
        }
        return false;
    }

    /** Returns {darkFraction, lightFraction} along the inset border ring. */
    private double[] borderFractions(ByteBuffer yBuf, int yRow, int w, int h,
                                     int rotation, Rect f, float insetFrac) {
        int fw = f.width(), fh = f.height();
        int insetX = Math.max(2, (int) (fw * insetFrac));
        int insetY = Math.max(2, (int) (fh * insetFrac * 0.72f));
        if (insetX * 2 >= fw || insetY * 2 >= fh) return new double[]{0, 0};
        int dark = 0, light = 0, total = 0;
        int step = Math.max(4, fw / 60);
        for (int x = f.left + insetX; x < f.right - insetX; x += step) {
            total += 2;
            int a = yAt(yBuf, yRow, w, h, rotation, x, f.top + insetY);
            int b = yAt(yBuf, yRow, w, h, rotation, x, f.bottom - 1 - insetY);
            if (a < 70) dark++; if (a > 185) light++;
            if (b < 70) dark++; if (b > 185) light++;
        }
        for (int y = f.top + insetY; y < f.bottom - insetY; y += step) {
            total += 2;
            int a = yAt(yBuf, yRow, w, h, rotation, f.left + insetX, y);
            int b = yAt(yBuf, yRow, w, h, rotation, f.right - 1 - insetX, y);
            if (a < 70) dark++; if (a > 185) light++;
            if (b < 70) dark++; if (b > 185) light++;
        }
        if (total == 0) return new double[]{0, 0};
        return new double[]{(double) dark / total, (double) light / total};
    }

    private int yAt(ByteBuffer yBuf, int yRow, int w, int h, int rotation, int x, int y) {
        int sx = sensorX(x, y, w, h, rotation);
        int sy = sensorY(x, y, w, h, rotation);
        if (sx < 0 || sx >= w || sy < 0 || sy >= h) return 128;
        return yBuf.get(sy * yRow + sx) & 0xFF;
    }

    private int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (recognizer != null) recognizer.close();
        if (tone != null) tone.release();
        cameraExec.shutdown();
        io.shutdown();
        artIo.shutdown();
    }
}
