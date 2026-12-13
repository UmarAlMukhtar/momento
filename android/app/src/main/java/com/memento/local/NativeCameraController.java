package com.memento.local;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import com.memento.local.data.MemoryModels;
import com.memento.local.data.PhotoStore;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Arrays;

/**
 * Pure Android Camera2 controller for Memento's full-screen quiet viewfinder.
 *
 * - Camera stays OFF until start() is called after an intentional user action
 *   and granted CAMERA permission.
 * - Never captures automatically; captureStill() takes ONE user-triggered still
 *   and compresses it through PhotoStore (<= 640 px, <= 96 KiB).
 * - Releases session, device, ImageReader, and background thread cleanly on
 *   stop/cancel/error/background/destroy.
 */
public final class NativeCameraController {
    public interface Listener {
        void onCameraReady();
        default void onFirstPreviewFrame(long frameElapsedMs) {}
        void onCameraStopped();
        void onCameraError(String message);
        void onStillCaptured(MemoryModels.PhotoContext photo);
    }

    private final Context appContext;
    private final PhotoStore photoStore;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;

    private TextureView textureView;
    private volatile Preview preview;
    private volatile long previewGeneration;
    private int retiringPreviews;
    private long lastTextureTimestamp;
    private long lastPreviewFrameElapsedMs = -1L;

    // Each preview owns its camera objects and callback handler until the device closes.
    private final class Preview {
        final HandlerThread thread = new HandlerThread("memento-camera2");
        final Handler handler;
        volatile CameraDevice device;
        CameraCaptureSession session;
        ImageReader imageReader;
        SurfaceTexture texture;
        Surface surface;
        Size size = new Size(1280, 720);
        int orientation = 90;
        volatile long firstCaptureTimestamp;
        boolean awaitingDeviceClose;
        boolean cleanupComplete;
        boolean openScheduled;
        boolean capturingStill;

        Preview() {
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        boolean isCurrent() {
            return preview == this;
        }

        void close() {
            if (session != null) {
                session.close();
                session = null;
            }
            if (device != null) {
                device.close();
                device = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
            if (surface != null) {
                surface.release();
                surface = null;
            }
            // A stop can run while openCamera is still awaiting an Android callback.
            // Keep its handler alive so a late onOpened can close that device.
            cleanupComplete = true;
            if (!awaitingDeviceClose) finishClosing();
        }

        void finishClosing() {
            thread.quitSafely();
            mainHandler.post(() -> {
                retiringPreviews--;
                scheduleOpen();
            });
        }
    }

    public NativeCameraController(Context context, PhotoStore photoStore, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.photoStore = photoStore;
        this.listener = listener;
    }

    public boolean isActive() {
        Preview current = preview;
        return current != null && current.device != null;
    }

    public void start(TextureView view) {
        if (!hasCameraPermission()) {
            listener.onCameraError("Camera permission was not granted. Voice and typing still work.");
            return;
        }
        if (preview != null) return;
        textureView = view;
        Preview current = new Preview();
        preview = current;
        ++previewGeneration;
        lastTextureTimestamp = 0L;
        lastPreviewFrameElapsedMs = -1L;
        scheduleOpen();

        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                attachSurface(current, surface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                if (current.isCurrent()) configureTransform(current, width, height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                if (current.isCurrent()) stop();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                long firstTimestamp = current.firstCaptureTimestamp;
                long timestamp = surface.getTimestamp();
                if (current.isCurrent() && firstTimestamp > 0L && timestamp >= firstTimestamp
                        && timestamp > lastTextureTimestamp) {
                    boolean firstFrame = lastPreviewFrameElapsedMs < 0L;
                    lastTextureTimestamp = timestamp;
                    lastPreviewFrameElapsedMs = SystemClock.elapsedRealtime();
                    if (firstFrame) listener.onFirstPreviewFrame(lastPreviewFrameElapsedMs);
                }
            }
        });
        if (view.isAvailable()) attachSurface(current, view.getSurfaceTexture());
    }

    private void attachSurface(Preview current, SurfaceTexture texture) {
        if (texture == null || !current.isCurrent()) return;
        current.handler.post(() -> {
            if (!current.isCurrent()) return;
            current.texture = texture;
            createPreviewSession(current);
        });
    }

    public long getPreviewGeneration() {
        return previewGeneration;
    }

    public boolean hasFreshPreviewFrame() {
        Preview current = preview;
        return current != null && current.firstCaptureTimestamp > 0L && lastPreviewFrameElapsedMs >= 0L
                && SystemClock.elapsedRealtime() - lastPreviewFrameElapsedMs <= 700L;
    }

    public void captureStill() {
        Preview current = preview;
        if (current == null) return;
        current.handler.post(() -> {
            if (!current.isCurrent() || !hasCameraPermission() || current.device == null
                    || current.session == null || current.imageReader == null || current.capturingStill) return;
            current.capturingStill = true;
            try {
                CaptureRequest.Builder req = current.device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                req.addTarget(current.imageReader.getSurface());
                req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                req.set(CaptureRequest.JPEG_ORIENTATION, current.orientation);
                current.session.capture(req.build(), null, current.handler);
            } catch (CameraAccessException | IllegalStateException failed) {
                current.capturingStill = false;
                reportPhotoError(current, "Could not capture photo. Try again or continue without a photo.");
            }
        });
    }

    public void stop() {
        Preview current = preview;
        preview = null;
        long stoppedGeneration = ++previewGeneration;
        if (current != null) {
            retiringPreviews++;
            current.handler.post(current::close);
        }
        mainHandler.post(() -> {
            if (preview == null && previewGeneration == stoppedGeneration) listener.onCameraStopped();
        });
    }

    private void scheduleOpen() {
        Preview current = preview;
        if (current != null && retiringPreviews == 0 && !current.openScheduled) {
            current.openScheduled = true;
            current.handler.post(() -> openCamera(current));
        }
    }

    private boolean hasCameraPermission() {
        return appContext.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canOpenCamera(Preview current) {
        if (!current.isCurrent() || !hasCameraPermission()) return false;
        KeyguardManager keyguard = appContext.getSystemService(KeyguardManager.class);
        return keyguard == null || !keyguard.isKeyguardLocked();
    }

    private void failPreview(Preview current, String message) {
        mainHandler.post(() -> {
            if (!current.isCurrent()) return;
            stop();
            if (message != null) listener.onCameraError(message);
        });
    }

    private void openCamera(Preview current) {
        if (!canOpenCamera(current)) {
            failPreview(current, null);
            return;
        }
        CameraManager manager = appContext.getSystemService(CameraManager.class);
        if (manager == null) {
            failPreview(current, "Camera service unavailable on this device.");
            return;
        }

        try {
            String cameraId = null;
            CameraCharacteristics chars = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics candidate = manager.getCameraCharacteristics(id);
                Integer facing = candidate.get(CameraCharacteristics.LENS_FACING);
                boolean back = facing != null && facing == CameraCharacteristics.LENS_FACING_BACK;
                if (cameraId == null || back) {
                    cameraId = id;
                    chars = candidate;
                }
                if (back) break;
            }
            if (chars == null) {
                failPreview(current, "No camera found. Voice and typing still work.");
                return;
            }

            Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            current.orientation = orientation == null ? 90 : orientation;
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                current.size = chooseBestSize(map.getOutputSizes(SurfaceTexture.class), 1280, 960);
                Size stillSize = chooseBestSize(map.getOutputSizes(ImageFormat.JPEG), 1280, 960);
                current.imageReader = ImageReader.newInstance(
                        stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 2);
                current.imageReader.setOnImageAvailableListener(
                        reader -> handleCapturedImage(current, reader), current.handler);
            }

            if (!canOpenCamera(current)) {
                failPreview(current, null);
                return;
            }
            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    if (!canOpenCamera(current)) {
                        camera.close();
                        failPreview(current, null);
                        return;
                    }
                    current.device = camera;
                    createPreviewSession(current);
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    failPreview(current, "Camera disconnected. Voice and typing still work.");
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    camera.close();
                    failPreview(current, "Camera disconnected. Voice and typing still work.");
                }

                @Override
                public void onClosed(CameraDevice camera) {
                    current.awaitingDeviceClose = false;
                    if (current.cleanupComplete) current.finishClosing();
                }
            }, current.handler);
            // Camera callbacks run on the same handler, after this task.
            current.awaitingDeviceClose = true;
        } catch (CameraAccessException | RuntimeException failed) {
            failPreview(current, "Camera could not open. Voice and typing still work.");
        }
    }

    private void createPreviewSession(Preview current) {
        if (current.device == null || current.texture == null || current.surface != null) return;
        if (!canOpenCamera(current)) {
            failPreview(current, null);
            return;
        }
        mainHandler.post(() -> {
            if (current.isCurrent()) configureTransform(current, textureView.getWidth(), textureView.getHeight());
        });
        try {
            current.texture.setDefaultBufferSize(current.size.getWidth(), current.size.getHeight());
            current.surface = new Surface(current.texture);

            CaptureRequest.Builder request = current.device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(current.surface);
            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);

            java.util.List<Surface> targets = current.imageReader == null
                    ? Arrays.asList(current.surface)
                    : Arrays.asList(current.surface, current.imageReader.getSurface());

            //noinspection deprecation
            current.device.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (!canOpenCamera(current)) {
                        session.close();
                        failPreview(current, null);
                        return;
                    }
                    current.session = session;
                    try {
                        session.setRepeatingRequest(request.build(), new CameraCaptureSession.CaptureCallback() {
                            @Override
                            public void onCaptureStarted(CameraCaptureSession source, CaptureRequest request,
                                    long timestamp, long frameNumber) {
                                if (current.isCurrent() && current.firstCaptureTimestamp == 0L) {
                                    current.firstCaptureTimestamp = timestamp;
                                }
                            }
                        }, current.handler);
                        mainHandler.post(() -> {
                            if (current.isCurrent()) listener.onCameraReady();
                        });
                    } catch (CameraAccessException | IllegalStateException failed) {
                        failPreview(current, "Camera preview failed.");
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    session.close();
                    failPreview(current, "Camera preview could not be configured.");
                }
            }, current.handler);
        } catch (CameraAccessException | RuntimeException failed) {
            failPreview(current, "Camera preview could not start.");
        }
    }

    private void handleCapturedImage(Preview current, ImageReader reader) {
        Image image = null;
        try {
            if (!current.isCurrent() || !hasCameraPermission()) return;
            image = reader.acquireLatestImage();
            if (image == null) {
                current.capturingStill = false;
                return;
            }
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] jpegBytes = new byte[buffer.remaining()];
            buffer.get(jpegBytes);
            Bitmap decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.length);
            if (decoded == null) {
                current.capturingStill = false;
                reportPhotoError(current, "Captured photo could not be decoded.");
                return;
            }
            MemoryModels.PhotoContext saved = photoStore.saveCapturedBitmap(decoded, 0, Instant.now().toString());
            decoded.recycle();
            current.capturingStill = false;
            mainHandler.post(() -> {
                if (!current.isCurrent() || !hasCameraPermission()) {
                    if (saved != null) photoStore.deleteQuietly(saved.fileName);
                    return;
                }
                // Stop live camera once still is taken for review; retake reopens cleanly.
                stop();
                listener.onStillCaptured(saved);
            });
        } catch (Exception failed) {
            current.capturingStill = false;
            reportPhotoError(current, "Could not process captured still: " + failed.getMessage());
        } finally {
            if (image != null) image.close();
        }
    }

    private void reportPhotoError(Preview current, String message) {
        mainHandler.post(() -> {
            if (current.isCurrent()) listener.onCameraError(message);
        });
    }

    private void configureTransform(Preview current, int viewWidth, int viewHeight) {
        if (textureView == null || viewWidth <= 0 || viewHeight <= 0) return;
        Matrix matrix = new Matrix();
        float viewRatio = (float) viewWidth / (float) viewHeight;
        // Portrait sensor dimensions swapped relative to landscape current.size.
        float bufW = (current.orientation == 90 || current.orientation == 270) ? current.size.getHeight() : current.size.getWidth();
        float bufH = (current.orientation == 90 || current.orientation == 270) ? current.size.getWidth() : current.size.getHeight();
        float bufRatio = bufW / bufH;
        float scaleX = 1f;
        float scaleY = 1f;
        if (bufRatio > viewRatio) {
            scaleX = bufRatio / viewRatio;
        } else {
            scaleY = viewRatio / bufRatio;
        }
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f);
        textureView.setTransform(matrix);
    }

    private static Size chooseBestSize(Size[] sizes, int maxW, int maxH) {
        if (sizes == null || sizes.length == 0) return new Size(1280, 720);
        Size best = sizes[0];
        int bestArea = 0;
        for (Size s : sizes) {
            if (s.getWidth() <= maxW && s.getHeight() <= maxH) {
                int area = s.getWidth() * s.getHeight();
                if (area > bestArea) {
                    bestArea = area;
                    best = s;
                }
            }
        }
        return best;
    }

}
