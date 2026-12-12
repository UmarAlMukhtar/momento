package com.memento.local.vision;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Map;

/** In-memory comparison of a camera frame against confirmed places. Call off the UI thread. */
public final class PlaceVision implements AutoCloseable {
    private static final String MODEL = "mobilenet_v3_small.tflite";
    private static final int IMAGE_EDGE = 224;
    private static final int IMAGE_PIXELS = IMAGE_EDGE * IMAGE_EDGE;
    private static final int FEATURE_COUNT = 1024;
    // The model's embedded metadata specifies float RGB values in [0, 1].
    private static final float CHANNEL_SCALE = 1f / 255f;
    private static final double SINGLE_PLACE_SIMILARITY = 0.82;
    private static final double MULTI_PLACE_SIMILARITY = 0.68;
    private static final double MIN_LEAD = 0.10;
    private static final int MAX_FEATURES = 4096;

    private final Context context;
    private Interpreter interpreter;
    private ByteBuffer modelBuffer;
    private boolean initializationAttempted;
    private boolean closed;

    public PlaceVision(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Returns a unit vector, or null for unavailable inference and poor frames.
     * The caller retains ownership of the supplied bitmap.
     */
    public synchronized float[] embed(Bitmap image) {
        if (!canRead(image)) return null;
        return embedCrop(image, cropBounds(image.getWidth(), image.getHeight(), 50));
    }

    /** Compares up to three distinct crops. The calling worker owns and recycles the frame. */
    public synchronized String suggestFromFrame(Bitmap image, Map<String, float[]> known) {
        if (!canRead(image) || known == null || known.isEmpty()) return null;

        float[][] crops = embedLiveCrops(image);
        try {
            return suggestFromEmbeddings(crops, known);
        } finally {
            clearEmbeddings(crops);
        }
    }

    /** Returns up to three center-first vectors after an explicit teach action. */
    public synchronized float[] embedEnrollment(Bitmap image) {
        if (!canRead(image)) return null;
        float[][] crops = embedLiveCrops(image);
        try {
            float[][] unique = new float[crops.length][];
            int count = 0;
            for (float[] crop : crops) {
                if (crop == null) continue;
                boolean duplicate = false;
                for (int i = 0; i < count; ++i) {
                    if (Arrays.equals(unique[i], crop)) duplicate = true;
                }
                if (!duplicate) unique[count++] = crop;
            }
            if (count == 0) return null;
            float[] packed = new float[count * FEATURE_COUNT];
            for (int i = 0; i < count; ++i) {
                System.arraycopy(unique[i], 0, packed, i * FEATURE_COUNT, FEATURE_COUNT);
            }
            return packed;
        } finally {
            clearEmbeddings(crops);
        }
    }

    private float[][] embedLiveCrops(Bitmap image) {
        int width = image.getWidth();
        int height = image.getHeight();
        Rect center = cropBounds(width, height, 50);
        Rect before = cropBounds(width, height, 20);
        Rect after = cropBounds(width, height, 80);
        float[][] crops = new float[3][];
        crops[0] = embedCrop(image, center);
        if (initializationAttempted && interpreter == null) return crops;
        if (!before.equals(center)) crops[1] = embedCrop(image, before);
        if (initializationAttempted && interpreter == null) return crops;
        if (!after.equals(center) && !after.equals(before)) crops[2] = embedCrop(image, after);
        return crops;
    }

    private static void clearEmbeddings(float[][] crops) {
        for (float[] crop : crops) if (crop != null) Arrays.fill(crop, 0f);
    }

    private boolean canRead(Bitmap image) {
        return !closed && image != null && !image.isRecycled()
                && Math.min(image.getWidth(), image.getHeight()) >= 48;
    }

    private static Rect cropBounds(int width, int height, int percent) {
        int edge = Math.min(width, height);
        int left = cropOffset(width - edge, percent);
        int top = cropOffset(height - edge, percent);
        return new Rect(left, top, left + edge, top + edge);
    }

    static int cropOffset(int available, int percent) {
        return (int) (available * (long) percent / 100);
    }

    private float[] embedCrop(Bitmap image, Rect crop) {
        Bitmap resized = null;
        int[] pixels = null;
        ByteBuffer input = null;
        ByteBuffer output = null;
        try {
            resized = Bitmap.createBitmap(IMAGE_EDGE, IMAGE_EDGE, Bitmap.Config.ARGB_8888);
            Rect target = new Rect(0, 0, IMAGE_EDGE, IMAGE_EDGE);
            new Canvas(resized).drawBitmap(image, crop, target, new Paint(Paint.FILTER_BITMAP_FLAG));
            pixels = new int[IMAGE_PIXELS];
            resized.getPixels(pixels, 0, IMAGE_EDGE, 0, 0, IMAGE_EDGE, IMAGE_EDGE);
            if (!hasUsableExposure(pixels) || !ensureInterpreter()) return null;

            input = ByteBuffer.allocateDirect(IMAGE_PIXELS * 3 * Float.BYTES)
                    .order(ByteOrder.nativeOrder());
            for (int color : pixels) {
                input.putFloat(((color >>> 16) & 0xff) * CHANNEL_SCALE);
                input.putFloat(((color >>> 8) & 0xff) * CHANNEL_SCALE);
                input.putFloat((color & 0xff) * CHANNEL_SCALE);
            }
            input.rewind();
            output = ByteBuffer.allocateDirect(FEATURE_COUNT * Float.BYTES)
                    .order(ByteOrder.nativeOrder());
            interpreter.run(input, output);
            float[] features = new float[FEATURE_COUNT];
            output.rewind();
            for (int i = 0; i < FEATURE_COUNT; ++i) features[i] = output.getFloat();
            return normalize(features) ? features : null;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        } finally {
            if (resized != null) resized.recycle();
            if (pixels != null) Arrays.fill(pixels, 0);
            clear(input);
            clear(output);
        }
    }

    private boolean ensureInterpreter() {
        if (initializationAttempted) return interpreter != null;
        initializationAttempted = true;
        try {
            modelBuffer = readModel();
            interpreter = new Interpreter(modelBuffer, new Interpreter.Options().setNumThreads(2));
            int[] inputShape = {1, IMAGE_EDGE, IMAGE_EDGE, 3};
            int[] outputShape = {1, FEATURE_COUNT};
            if (interpreter.getInputTensorCount() != 1 || interpreter.getOutputTensorCount() != 1
                    || interpreter.getInputTensor(0).dataType() != DataType.FLOAT32
                    || interpreter.getOutputTensor(0).dataType() != DataType.FLOAT32
                    || !Arrays.equals(inputShape, interpreter.getInputTensor(0).shape())
                    || !Arrays.equals(outputShape, interpreter.getOutputTensor(0).shape())) {
                closeInterpreter();
            }
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            closeInterpreter();
        }
        return interpreter != null;
    }

    private ByteBuffer readModel() throws IOException {
        try (InputStream input = context.getAssets().open(MODEL);
                ByteArrayOutputStream data = new ByteArrayOutputStream(4_194_304)) {
            byte[] chunk = new byte[16_384];
            int count;
            while ((count = input.read(chunk)) != -1) data.write(chunk, 0, count);
            ByteBuffer model = ByteBuffer.allocateDirect(data.size()).order(ByteOrder.nativeOrder());
            model.put(data.toByteArray());
            model.rewind();
            return model;
        }
    }

    private static boolean hasUsableExposure(int[] pixels) {
        double sum = 0.0;
        double squareSum = 0.0;
        for (int color : pixels) {
            int luma = (54 * ((color >>> 16) & 0xff) + 183 * ((color >>> 8) & 0xff)
                    + 19 * (color & 0xff)) >>> 8;
            sum += luma;
            squareSum += luma * luma;
        }
        double mean = sum / pixels.length;
        double variance = squareSum / pixels.length - mean * mean;
        return mean >= 18.0 && mean <= 242.0 && variance >= 100.0;
    }

    /** Returns one location ID to ask about, or null if the evidence is ambiguous. */
    public static String suggest(float[] current, Map<String, float[]> known) {
        return suggestFromEmbeddings(new float[][] {current}, known);
    }

    /** Scores each distinct place by its best crop so crops never compete with each other. */
    static String suggestFromEmbeddings(float[][] crops, Map<String, float[]> known) {
        if (crops == null || crops.length == 0 || crops.length > 3
                || known == null || known.isEmpty()) return null;
        double[] cropNorms = new double[crops.length];
        int expectedLength = 0;
        for (int i = 0; i < crops.length; ++i) {
            cropNorms[i] = norm(crops[i]);
            if (cropNorms[i] > 0.0 && expectedLength == 0) expectedLength = crops[i].length;
        }
        if (expectedLength == 0) return null;

        double best = -1.0;
        double runnerUp = -1.0;
        String bestId = null;
        int validPlaces = 0;
        for (Map.Entry<String, float[]> entry : known.entrySet()) {
            float[] candidate = entry.getValue();
            String id = entry.getKey();
            if (id == null || id.trim().isEmpty() || candidate == null
                    || candidate.length == 0 || candidate.length > MAX_FEATURES
                    || candidate.length % expectedLength != 0
                    || candidate.length / expectedLength > 4) continue;
            double similarity = scorePlace(candidate, expectedLength, crops, cropNorms);
            if (!Double.isFinite(similarity)) continue;
            validPlaces++;
            if (similarity > best) {
                runnerUp = best;
                best = similarity;
                bestId = id;
            } else if (similarity > runnerUp) {
                runnerUp = similarity;
            }
        }
        double minimum = validPlaces == 1 ? SINGLE_PLACE_SIMILARITY : MULTI_PLACE_SIMILARITY;
        return best >= minimum && (validPlaces == 1 || best - runnerUp >= MIN_LEAD)
                ? bestId : null;
    }

    private static double scorePlace(float[] packed, int length, float[][] crops, double[] cropNorms) {
        double best = -1.0;
        for (int offset = 0; offset < packed.length; offset += length) {
            double squared = 0.0;
            for (int i = 0; i < length; ++i) {
                float value = packed[offset + i];
                if (!Float.isFinite(value)) return Double.NaN;
                squared += (double) value * value;
            }
            if (squared <= 0.0) return Double.NaN;
            double storedNorm = Math.sqrt(squared);
            for (int index = 0; index < crops.length; ++index) {
                float[] crop = crops[index];
                if (cropNorms[index] <= 0.0 || crop.length != length) continue;
                double dot = 0.0;
                for (int i = 0; i < length; ++i) dot += (double) crop[i] * packed[offset + i];
                best = Math.max(best, dot / (cropNorms[index] * storedNorm));
            }
        }
        return best;
    }


    private static double norm(float[] values) {
        if (values == null || values.length == 0 || values.length > MAX_FEATURES) return 0.0;
        double squared = 0.0;
        for (float value : values) {
            if (!Float.isFinite(value)) return 0.0;
            squared += (double) value * value;
        }
        return Math.sqrt(squared);
    }

    private static boolean normalize(float[] values) {
        double scale = norm(values);
        if (scale <= 0.0) return false;
        for (int i = 0; i < values.length; ++i) values[i] = (float) (values[i] / scale);
        return true;
    }

    private static void clear(ByteBuffer buffer) {
        if (buffer == null) return;
        buffer.clear();
        while (buffer.hasRemaining()) buffer.putFloat(0f);
    }

    private void closeInterpreter() {
        if (interpreter != null) {
            try {
                interpreter.close();
            } catch (RuntimeException | LinkageError ignored) {
                // No local inference can run after a runtime failure.
            } finally {
                interpreter = null;
            }
        }
        modelBuffer = null;
    }

    @Override
    public synchronized void close() {
        closed = true;
        closeInterpreter();
    }
}
