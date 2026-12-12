package com.memento.local.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/**
 * Private per-install photo storage under filesDir/photos/.
 *
 * Enforces Memento's photo context bounds:
 * - Only image/jpeg or image/webp
 * - Long edge <= 640 px
 * - Decoded file size <= 96 KiB (98,304 bytes)
 * - Deleted whenever its cover, placement, object, place, or all data is removed
 */
public final class PhotoStore {
    public static final class DecodedPhoto {
        public final byte[] bytes;
        public final String mimeType;
        public final int width;
        public final int height;

        public DecodedPhoto(byte[] bytes, String mimeType, int width, int height) {
            this.bytes = bytes;
            this.mimeType = mimeType;
            this.width = width;
            this.height = height;
        }
    }

    private final File photosDir;

    public PhotoStore(Context context) {
        this(new File(context.getApplicationContext().getFilesDir(), "photos"));
    }

    public PhotoStore(File photosDir) {
        this.photosDir = photosDir;
    }

    public File getPhotoFile(String fileName) {
        if (fileName == null || fileName.isEmpty() || fileName.contains("/") || fileName.contains("..")) {
            return null;
        }
        return new File(photosDir, fileName);
    }

    public boolean existsWithBytes(String fileName, int expectedBytes) {
        File file = getPhotoFile(fileName);
        return file != null && file.isFile() && file.length() == expectedBytes && expectedBytes > 0;
    }

    public MemoryModels.PhotoContext writeValidatedBytes(
            byte[] imageBytes,
            String mimeType,
            int width,
            int height,
            String capturedAt) throws IOException {
        validatePhotoMetadata(imageBytes, mimeType, width, height);
        if (!photosDir.isDirectory() && !photosDir.mkdirs()) {
            throw new IOException("Could not create private photos directory");
        }
        String ext = "image/webp".equals(mimeType) ? ".webp" : ".jpg";
        String fileName = UUID.randomUUID() + ext;
        File out = new File(photosDir, fileName);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(imageBytes);
            fos.flush();
        }
        return new MemoryModels.PhotoContext(fileName, mimeType, width, height, imageBytes.length, capturedAt);
    }

    public void deleteQuietly(String fileName) {
        File file = getPhotoFile(fileName);
        if (file != null && file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    public void clearAll() {
        if (!photosDir.isDirectory()) return;
        File[] files = photosDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    public byte[] readBytes(String fileName) throws IOException {
        File file = getPhotoFile(fileName);
        if (file == null || !file.isFile()) throw new IOException("Photo file missing");
        return Files.readAllBytes(file.toPath());
    }

    /**
     * Compresses an Android Bitmap from Camera2 capture to <= 640 px long edge
     * and <= 96 KiB JPEG bytes.
     */
    public MemoryModels.PhotoContext saveCapturedBitmap(
            Bitmap source,
            int rotationDegrees,
            String capturedAt) throws IOException {
        if (source == null) throw new IOException("Empty bitmap");
        Bitmap rotated = source;
        if (rotationDegrees != 0) {
            Matrix matrix = new Matrix();
            matrix.postRotate(rotationDegrees);
            rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
        }

        int srcW = rotated.getWidth();
        int srcH = rotated.getHeight();
        int longEdge = Math.max(srcW, srcH);
        Bitmap scaled = rotated;
        if (longEdge > MemoryModels.MAX_PHOTO_EDGE) {
            float scale = (float) MemoryModels.MAX_PHOTO_EDGE / (float) longEdge;
            int dstW = Math.max(1, Math.round(srcW * scale));
            int dstH = Math.max(1, Math.round(srcH * scale));
            scaled = Bitmap.createScaledBitmap(rotated, dstW, dstH, true);
        }

        byte[] jpeg = compressBoundedJpeg(scaled);
        int finalW = scaled.getWidth();
        int finalH = scaled.getHeight();
        if (scaled != rotated) scaled.recycle();
        if (rotated != source) rotated.recycle();
        return writeValidatedBytes(jpeg, "image/jpeg", finalW, finalH, capturedAt);
    }

    private static byte[] compressBoundedJpeg(Bitmap bitmap) throws IOException {
        int[] qualities = new int[]{82, 72, 62, 52, 42, 34};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int q : qualities) {
            out.reset();
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, out);
            if (out.size() <= MemoryModels.MAX_PHOTO_BYTES) {
                return out.toByteArray();
            }
        }
        throw new IOException("Could not compress photo within 96 KiB limit");
    }

    public Bitmap decodeBitmap(String fileName) {
        File file = getPhotoFile(fileName);
        if (file == null || !file.isFile()) return null;
        return BitmapFactory.decodeFile(file.getAbsolutePath());
    }

    /**
     * Pure-Java validator and base64 decoder for legacy IndexedDB dataUrl photos.
     * Enforces exact mime type, JPEG/WebP magic bytes, <= 640 px, and <= 96 KiB.
     */
    public static DecodedPhoto decodeAndValidateDataUrl(
            String dataUrl,
            String declaredMime,
            int declaredWidth,
            int declaredHeight) throws IOException {
        if (dataUrl == null || !dataUrl.startsWith("data:")) {
            throw new IOException("Invalid photo data URL");
        }
        int comma = dataUrl.indexOf(',');
        if (comma < 0) throw new IOException("Malformed photo data URL");
        String header = dataUrl.substring(5, comma).toLowerCase(Locale.ROOT);
        if (!header.endsWith(";base64")) {
            throw new IOException("Only base64 photo data URLs are supported");
        }
        String mime = header.substring(0, header.length() - ";base64".length());
        if (!"image/jpeg".equals(mime) && !"image/webp".equals(mime)) {
            throw new IOException("Unsupported photo MIME type: " + mime);
        }
        if (declaredMime != null && !declaredMime.isEmpty() && !mime.equalsIgnoreCase(declaredMime)) {
            throw new IOException("Mismatched photo MIME type");
        }

        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(dataUrl.substring(comma + 1).replaceAll("\\s+", ""));
        } catch (IllegalArgumentException badBase64) {
            throw new IOException("Corrupt base64 photo payload");
        }

        validatePhotoMetadata(raw, mime, declaredWidth, declaredHeight);
        return new DecodedPhoto(raw, mime, declaredWidth, declaredHeight);
    }

    public static void validatePhotoMetadata(byte[] raw, String mime, int width, int height) throws IOException {
        if (raw == null || raw.length == 0 || raw.length > MemoryModels.MAX_PHOTO_BYTES) {
            throw new IOException("Photo exceeds 96 KiB limit (" + (raw == null ? 0 : raw.length) + " bytes)");
        }
        if (width <= 0 || height <= 0
                || width > MemoryModels.MAX_PHOTO_EDGE
                || height > MemoryModels.MAX_PHOTO_EDGE) {
            throw new IOException("Photo dimensions out of bounds (" + width + "x" + height + ")");
        }
        if ("image/jpeg".equals(mime)) {
            if (raw.length < 3 || (raw[0] & 0xFF) != 0xFF || (raw[1] & 0xFF) != 0xD8 || (raw[2] & 0xFF) != 0xFF) {
                throw new IOException("Invalid JPEG signature");
            }
        } else if ("image/webp".equals(mime)) {
            if (raw.length < 12
                    || raw[0] != 'R' || raw[1] != 'I' || raw[2] != 'F' || raw[3] != 'F'
                    || raw[8] != 'W' || raw[9] != 'E' || raw[10] != 'B' || raw[11] != 'P') {
                throw new IOException("Invalid WebP signature");
            }
        } else {
            throw new IOException("Unsupported MIME type: " + mime);
        }
    }
}
