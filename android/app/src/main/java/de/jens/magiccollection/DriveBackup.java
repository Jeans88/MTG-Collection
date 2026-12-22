package de.jens.magiccollection;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Cloud backup into the user's own Google Drive WITHOUT any app account or
 * OAuth: Jens picks a folder once via the system folder picker
 * (ACTION_OPEN_DOCUMENT_TREE; the Google Drive app appears there), the app
 * keeps the persistent URI permission and writes magic-sammlung.json into
 * that folder after every change. All errors are reported, never fatal.
 */
public class DriveBackup {
    static final String PREFS = "drive_backup";
    private static final String KEY_TREE = "tree_uri";
    private static final String KEY_LAST = "last_backup_ms";
    // While true, NO backup write may happen. Set the moment a folder is
    // picked, until MainActivity has checked that folder for an existing
    // backup and the user (or the empty-local rule) has decided what wins.
    // Persisted, so a cancelled/failed check also survives an app restart
    // and the next local change cannot silently overwrite the Drive file.
    private static final String KEY_BLOCKED = "backup_blocked";
    static final String FILE_NAME = "magic-sammlung.json";

    public static class Loaded {
        public long savedAt;
        public List<CardEntry> cards = new ArrayList<>();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static Uri treeUri(Context ctx) {
        String s = prefs(ctx).getString(KEY_TREE, null);
        return s == null ? null : Uri.parse(s);
    }

    public static boolean isConnected(Context ctx) {
        Uri tree = treeUri(ctx);
        if (tree == null) return false;
        for (UriPermission p : ctx.getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(tree) && p.isWritePermission()) return true;
        }
        return false;
    }

    public static long lastBackupMs(Context ctx) {
        return prefs(ctx).getLong(KEY_LAST, 0);
    }

    public static boolean isBackupBlocked(Context ctx) {
        return prefs(ctx).getBoolean(KEY_BLOCKED, false);
    }

    /** Synchronized with backup()/load() so a backup already in flight
     *  either finishes against the old folder or sees the block. */
    public static synchronized void setBackupBlocked(Context ctx, boolean blocked) {
        // commit(), not apply(): the block must survive an immediate
        // process death, otherwise a restart could write unblocked.
        prefs(ctx).edit().putBoolean(KEY_BLOCKED, blocked).commit();
    }

    /** Record the Drive version that was just loaded and applied locally,
     *  so the next backup knows that exact savedAt is its base and does
     *  not mistake it for a newer foreign backup. Call BEFORE unblocking. */
    public static synchronized void noteLoaded(Context ctx, long savedAt) {
        if (savedAt > 0) prefs(ctx).edit().putLong(KEY_LAST, savedAt).commit();
    }

    public static Intent pickFolderIntent() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        return i;
    }

    /** Store the picked folder and keep the permission across restarts.
     *  Blocks all backup writes first: the folder may already contain a
     *  backup (e.g. from another phone) that must be checked/loaded before
     *  anything is written over it. MainActivity lifts the block only after
     *  that check (and, if both sides have cards, the user's decision). */
    public static synchronized void onFolderPicked(Context ctx, Uri tree) throws Exception {
        ctx.getContentResolver().takePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        prefs(ctx).edit()
                .putBoolean(KEY_BLOCKED, true)
                .putString(KEY_TREE, tree.toString())
                .commit();
    }

    private static Uri findFile(Context ctx, Uri tree) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor c = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    if (FILE_NAME.equals(c.getString(1))) {
                        return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
                    }
                }
            }
        }
        return null;
    }

    /**
     * Write the whole collection into the chosen Drive folder, guarded:
     * an existing backup is read first and never overwritten when
     *  - the local collection is empty but the backup is not, or
     *  - the backup's savedAt is newer than the last version this phone
     *    wrote or loaded (i.e. another device/another state wrote it), or
     *  - the existing file cannot be parsed (unknown content).
     * In those cases writes are (re-)blocked and an exception explains
     * the way out; the Drive file stays byte-identical. This covers the
     * automatic backup after every change as well as the manual button.
     */
    public static synchronized void backup(Context ctx) throws Exception {
        backupInternal(ctx, false, 0);
    }

    /**
     * Explicit "Keep phone" decision from the connect dialog:
     * overwrite only the exact Drive version (expectedSavedAt) the dialog
     * showed the user. If the file changed since, refuse and re-block.
     * The empty-over-non-empty guard still applies.
     */
    public static synchronized void backupOverwriting(Context ctx, long expectedSavedAt)
            throws Exception {
        backupInternal(ctx, true, expectedSavedAt);
    }

    private static synchronized void backupInternal(Context ctx, boolean explicitOverwrite,
                                                    long expectedSavedAt) throws Exception {
        if (isBackupBlocked(ctx)) {
            throw new Exception("Backup paused: the Drive folder may already "
                    + "contain a backup that needs to be checked first.");
        }
        Uri tree = treeUri(ctx);
        if (tree == null || !isConnected(ctx)) {
            throw new Exception("Google Drive is not connected.");
        }
        Store store = Store.get(ctx);
        java.util.List<CardEntry> local;
        synchronized (store) {
            local = new ArrayList<>(store.cards);
        }

        ContentResolver cr = ctx.getContentResolver();
        Uri doc = findFile(ctx, tree);
        if (doc != null) {
            Loaded existing;
            try {
                existing = readBackup(ctx, doc);
            } catch (Exception e) {
                setBackupBlocked(ctx, true);
                throw new Exception("The existing backup in Drive could not be "
                        + "read (" + e.getMessage() + "). Nothing was overwritten; "
                        + "automatic backup is paused. Please tap "
                        + "“Connect Drive” again and decide.");
            }
            if (local.isEmpty() && !existing.cards.isEmpty()) {
                setBackupBlocked(ctx, true);
                throw new Exception("The collection on this phone is empty, but "
                        + "Drive contains " + existing.cards.size() + " cards. The "
                        + "backup was not overwritten. You can restore it with "
                        + "“Load from Drive”.");
            }
            if (explicitOverwrite) {
                if (existing.savedAt != expectedSavedAt) {
                    setBackupBlocked(ctx, true);
                    throw new Exception("The backup in Drive has changed since "
                            + "it was shown. Nothing was overwritten; please tap "
                            + "“Connect Drive” again and decide again.");
                }
            } else if (existing.savedAt > lastBackupMs(ctx)) {
                setBackupBlocked(ctx, true);
                throw new Exception("Drive contains a newer backup than the "
                        + "last one from this phone (possibly from another "
                        + "device). It was not overwritten; automatic backup "
                        + "is paused. Please tap “Load from Drive” or "
                        + "“Connect Drive” and decide.");
            }
        }

        JSONObject root = new JSONObject();
        root.put("app", "Magic-Kartensammlung");
        root.put("version", 1);
        long now = System.currentTimeMillis();
        root.put("savedAt", now);
        JSONArray arr = new JSONArray();
        for (CardEntry c : local) arr.put(c.toJson());
        root.put("cards", arr);
        byte[] data = root.toString().getBytes(StandardCharsets.UTF_8);

        if (doc == null) {
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            doc = DocumentsContract.createDocument(cr, parent, "application/json", FILE_NAME);
            if (doc == null) throw new Exception("The file could not be created in Drive.");
        }
        OutputStream out;
        try {
            out = cr.openOutputStream(doc, "wt");
        } catch (Exception e) {
            out = cr.openOutputStream(doc, "w");
        }
        if (out == null) throw new Exception("The file in Drive could not be opened.");
        try (OutputStream o = out) {
            o.write(data);
            o.flush();
        }
        prefs(ctx).edit().putLong(KEY_LAST, now).commit();
    }

    /** Read the backup file; returns null when no backup exists yet. */
    public static synchronized Loaded load(Context ctx) throws Exception {
        Uri tree = treeUri(ctx);
        if (tree == null || !isConnected(ctx)) {
            throw new Exception("Google Drive is not connected.");
        }
        Uri doc = findFile(ctx, tree);
        if (doc == null) return null;
        return readBackup(ctx, doc);
    }

    private static Loaded readBackup(Context ctx, Uri doc) throws Exception {
        byte[] data;
        try (InputStream in = ctx.getContentResolver().openInputStream(doc)) {
            if (in == null) throw new Exception("The backup file could not be read.");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            data = bos.toByteArray();
        }
        JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
        Loaded loaded = new Loaded();
        loaded.savedAt = root.optLong("savedAt", 0);
        JSONArray arr = root.optJSONArray("cards");
        if (arr == null) {
            // A file with our name but no cards array is not a readable
            // backup: treat as error so callers keep the write block
            // instead of overwriting whatever this file is.
            throw new Exception("The backup file is damaged (no card list).");
        }
        for (int i = 0; i < arr.length(); i++) {
            loaded.cards.add(CardEntry.fromJson(arr.getJSONObject(i)));
        }
        return loaded;
    }

    /** Fire-and-forget backup after a local change; errors stay silent here
     *  (the manual button and status line surface problems). */
    public static void autoBackup(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!isConnected(app) || isBackupBlocked(app)) return;
        new Thread(() -> {
            try {
                backup(app);
            } catch (Throwable ignored) {
            }
        }, "drive-autobackup").start();
    }
}
