package com.memento.local;

import android.content.Context;
import android.os.SystemClock;

import org.vosk.Model;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * Thread-safe local cache and ref-counted shared RAM holder for the bundled
 * Apache-2.0 vosk-model-small-en-us-0.15 acoustic model.
 *
 * Guarantees:
 * - Never makes any network request.
 * - While opted-in MementoWakeService or an active foreground assistant holds a
 *   lease, the single bundled Vosk Model stays warm in RAM and is reused cleanly
 *   across wake -> statement -> follow-up without reloading.
 * - Releases and closes the native Model as soon as the last holder releases its
 *   lease (activeHolders becomes empty).
 */
public final class VoskModelCache {
    public static final String ASSET_DIR = "vosk-model-small-en-us-0.15";
    private static final String CACHE_DIR = "vosk-model-small-en-us-0.15";
    private static final Object DISK_LOCK = new Object();
    private static final Object MODEL_LOCK = new Object();

    private static Model sharedModel;
    private static final Set<String> activeHolders = new HashSet<>();

    public static final class ModelLease {
        public final Model model;
        public final boolean warmReuse;
        public final long acquireMs;

        public ModelLease(Model model, boolean warmReuse, long acquireMs) {
            this.model = model;
            this.warmReuse = warmReuse;
            this.acquireMs = acquireMs;
        }
    }

    private VoskModelCache() {
    }

    public static boolean hasAsset(Context context) {
        try {
            String[] children = context.getAssets().list(ASSET_DIR);
            return children != null && children.length > 0;
        } catch (IOException missing) {
            return false;
        }
    }

    public static boolean isModelWarm() {
        synchronized (MODEL_LOCK) {
            return sharedModel != null;
        }
    }

    /**
     * Acquires a shared ref-counted handle to the bundled Vosk Model. Reuses the
     * warm in-RAM model immediately when another component (e.g. MementoWakeService
     * or an ongoing statement -> follow-up session) already holds it.
     */
    public static ModelLease acquireSharedModel(Context context, String holderId) throws IOException {
        if (holderId == null || holderId.trim().isEmpty()) {
            throw new IllegalArgumentException("holderId required");
        }
        long startMs = SystemClock.elapsedRealtime();
        synchronized (MODEL_LOCK) {
            if (sharedModel != null) {
                activeHolders.add(holderId);
                return new ModelLease(sharedModel, true, Math.max(0L, SystemClock.elapsedRealtime() - startMs));
            }
            File dir = ensureModelDir(context);
            sharedModel = new Model(dir.getAbsolutePath());
            activeHolders.add(holderId);
            return new ModelLease(sharedModel, false, Math.max(0L, SystemClock.elapsedRealtime() - startMs));
        }
    }

    /**
     * Releases a holder's lease. Closes the native Vosk Model as soon as no
     * active wake service or foreground assistant holds a lease.
     */
    public static void releaseSharedModel(String holderId) {
        if (holderId == null) return;
        synchronized (MODEL_LOCK) {
            activeHolders.remove(holderId);
            if (activeHolders.isEmpty() && sharedModel != null) {
                try {
                    sharedModel.close();
                } catch (RuntimeException ignored) {
                    // Already closed.
                }
                sharedModel = null;
            }
        }
    }

    public static File ensureModelDir(Context context) throws IOException {
        synchronized (DISK_LOCK) {
            Context app = context.getApplicationContext();
            File filesDir = app.getFilesDir();
            File ready = new File(filesDir, CACHE_DIR + ".ready");
            File target = new File(filesDir, CACHE_DIR);
            if (ready.isFile() && new File(target, "am/final.mdl").isFile()) {
                return target;
            }

            File temp = new File(filesDir, CACHE_DIR + ".tmp");
            deleteRecursive(temp);
            copyAssetDirectory(app, ASSET_DIR, temp);
            if (!new File(temp, "am/final.mdl").isFile()) {
                throw new IOException("Bundled Vosk model is incomplete");
            }

            deleteRecursive(target);
            if (!temp.renameTo(target)) {
                throw new IOException("Could not cache bundled Vosk model");
            }
            if (!ready.createNewFile() && !ready.isFile()) {
                throw new IOException("Could not mark bundled Vosk model cache");
            }
            return target;
        }
    }

    private static void copyAssetDirectory(Context context, String assetPath, File destination) throws IOException {
        String[] children = context.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            File parent = destination.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Could not create model cache directory");
            }
            try (InputStream input = context.getAssets().open(assetPath);
                 FileOutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }
            return;
        }

        if (!destination.isDirectory() && !destination.mkdirs()) {
            throw new IOException("Could not create model cache directory");
        }
        for (String child : children) {
            copyAssetDirectory(context, assetPath + "/" + child, new File(destination, child));
        }
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
