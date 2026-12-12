package com.memento.local;

import android.Manifest;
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
    private HandlerThread bgThread;
    private Handler bgHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private Size previewSize = new Size(1280, 720);
    private int sensorOrientation = 90;
    private volatile boolean started;
    private volatile long previewGeneration;
    private volatile long firstCaptureTimestamp;
    private long lastTextureTimestamp;
    private long lastPreviewFrameElapsedMs = -1L;
    private boolean capturingStill;

    public NativeCameraController(Context context, PhotoStore photoStore, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.photoStore = photoStore;
        this.listener = listener;
    }

    public boolean isActive() {
        return started && cameraDevice != null;
    }

    public void start(TextureView view) {
        this.textureView = view;
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            listener.onCameraError("Camera permission was not granted. Voice and typing still work.");
            return;
        }
        if (started) return;
        started = true;
        long generation = ++previewGeneration;
        firstCaptureTimestamp = 0L;
        lastTextureTimestamp = 0L;
        lastPreviewFrameElapsedMs = -1L;
        startBackgroundThread();

        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                if (started && previewGeneration == generation) openCamera(width, height);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                configureTransform(width, height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                if (previewGeneration == generation) stop();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                long firstTimestamp = firstCaptureTimestamp;
                long timestamp = surface.getTimestamp();
                if (started && previewGeneration == generation && firstTimestamp > 0L
                        && timestamp >= firstTimestamp && timestamp > lastTextureTimestamp) {
                    boolean firstFrame = lastPreviewFrameElapsedMs < 0L;
                    lastTextureTimestamp = timestamp;
                    lastPreviewFrameElapsedMs = SystemClock.elapsedRealtime();
                    if (firstFrame) listener.onFirstPreviewFrame(lastPreviewFrameElapsedMs);
                }
            }
        });
        if (view.isAvailable()) openCamera(view.getWidth(), view.getHeight());
    }

    public long getPreviewGeneration() {
        return previewGeneration;
    }

    public boolean hasFreshPreviewFrame() {
        return started && firstCaptureTimestamp > 0L && lastPreviewFrameElapsedMs >= 0L
                && SystemClock.elapsedRealtime() - lastPreviewFrameElapsedMs <= 700L;
    }

    public void captureStill() {
        if (!started || cameraDevice == null || captureSession == null || imageReader == null || capturingStill) {
            return;
        }
        capturingStill = true;
        try {
            CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(imageReader.getSurface());
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            req.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation);
            captureSession.capture(req.build(), null, bgHandler);
        } catch (CameraAccessException | IllegalStateException failed) {
            capturingStill = false;
            mainHandler.post(() -> listener.onCameraError("Could not capture photo. Try again or continue without a photo."));
        }
    }

    public void stop() {
        started = false;
        long stoppedGeneration = ++previewGeneration;
        firstCaptureTimestamp = 0L;
        capturingStill = false;
        if (captureSession != null) {
            try {
                captureSession.close();
            } catch (RuntimeException ignored) {
                // Already closed.
            }
            captureSession = null;
        }
        if (cameraDevice != null) {
            try {
                cameraDevice.close();
            } catch (RuntimeException ignored) {
                // Already closed.
            }
            cameraDevice = null;
        }
        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (RuntimeException ignored) {
                // Already closed.
            }
            imageReader = null;
        }
        stopBackgroundThread();
        mainHandler.post(() -> {
            if (!started && previewGeneration == stoppedGeneration) listener.onCameraStopped();
        });
    }

    private void openCamera(int viewWidth, int viewHeight) {
        long generation = previewGeneration;
        CameraManager manager = appContext.getSystemService(CameraManager.class);
        if (manager == null) {
            stop();
            mainHandler.post(() -> listener.onCameraError("Camera service unavailable on this device."));
            return;
        }

        try {
            String cameraId = selectBackCamera(manager);
            if (cameraId == null) {
                stop();
                mainHandler.post(() -> listener.onCameraError("No camera found. Voice and typing still work."));
                return;
            }
            CameraCharacteristics chars = manager.getCameraCharacteristics(cameraId);
            Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = orientation == null ? 90 : orientation;

            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] previewSizes = map.getOutputSizes(SurfaceTexture.class);
                previewSize = chooseBestSize(previewSizes, 1280, 960);
                Size[] jpegSizes = map.getOutputSizes(ImageFormat.JPEG);
                Size stillSize = chooseBestSize(jpegSizes, 1280, 960);
                imageReader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 2);
                imageReader.setOnImageAvailableListener(this::handleCapturedImage, bgHandler);
            }

            mainHandler.post(() -> configureTransform(viewWidth, viewHeight));

            if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                stop();
                return;
            }
            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    if (!started || previewGeneration != generation) {
                        camera.close();
                        return;
                    }
                    cameraDevice = camera;
                    createPreviewSession(generation);
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    if (previewGeneration != generation) return;
                    cameraDevice = null;
                    stop();
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    camera.close();
                    if (previewGeneration != generation) return;
                    cameraDevice = null;
                    stop();
                    mainHandler.post(() -> listener.onCameraError("Camera disconnected. Voice and typing still work."));
                }
            }, bgHandler);
        } catch (CameraAccessException | RuntimeException failed) {
            stop();
            mainHandler.post(() -> listener.onCameraError("Camera could not open. Voice and typing still work."));
        }
    }

    private void createPreviewSession(long generation) {
        if (cameraDevice == null || textureView == null || !textureView.isAvailable()) return;
        try {
            SurfaceTexture st = textureView.getSurfaceTexture();
            if (st == null) return;
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface previewSurface = new Surface(st);

            CaptureRequest.Builder previewRequest = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewRequest.addTarget(previewSurface);
            previewRequest.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);

            java.util.List<Surface> targets = imageReader == null
                    ? Arrays.asList(previewSurface)
                    : Arrays.asList(previewSurface, imageReader.getSurface());

            //noinspection deprecation
            cameraDevice.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (!started || previewGeneration != generation || cameraDevice == null) {
                        session.close();
                        return;
                    }
                    captureSession = session;
                    try {
                        session.setRepeatingRequest(previewRequest.build(), new CameraCaptureSession.CaptureCallback() {
                            @Override
                            public void onCaptureStarted(CameraCaptureSession source, CaptureRequest request,
                                    long timestamp, long frameNumber) {
                                if (started && previewGeneration == generation && firstCaptureTimestamp == 0L) {
                                    firstCaptureTimestamp = timestamp;
                                }
                            }
                        }, bgHandler);
                        mainHandler.post(() -> {
                            if (started && previewGeneration == generation) listener.onCameraReady();
                        });
                    } catch (CameraAccessException | IllegalStateException failed) {
                        stop();
                        mainHandler.post(() -> listener.onCameraError("Camera preview failed."));
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    if (previewGeneration != generation) {
                        session.close();
                        return;
                    }
                    stop();
                    mainHandler.post(() -> listener.onCameraError("Camera preview could not be configured."));
                }
            }, bgHandler);
        } catch (CameraAccessException | IllegalStateException failed) {
            stop();
            mainHandler.post(() -> listener.onCameraError("Camera preview could not start."));
        }
    }

    private void handleCapturedImage(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                capturingStill = false;
                return;
            }
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] jpegBytes = new byte[buffer.remaining()];
            buffer.get(jpegBytes);
            Bitmap decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.length);
            if (decoded == null) {
                capturingStill = false;
                mainHandler.post(() -> listener.onCameraError("Captured photo could not be decoded."));
                return;
            }
            MemoryModels.PhotoContext saved = photoStore.saveCapturedBitmap(decoded, 0, Instant.now().toString());
            decoded.recycle();
            capturingStill = false;
            mainHandler.post(() -> {
                // Stop live camera once still is taken for review; retake reopens cleanly.
                stop();
                listener.onStillCaptured(saved);
            });
        } catch (Exception failed) {
            capturingStill = false;
            mainHandler.post(() -> listener.onCameraError("Could not process captured still: " + failed.getMessage()));
        } finally {
            if (image != null) image.close();
        }
    }

    private void configureTransform(int viewWidth, int viewHeight) {
        if (textureView == null || viewWidth <= 0 || viewHeight <= 0) return;
        Matrix matrix = new Matrix();
        float viewRatio = (float) viewWidth / (float) viewHeight;
        // Portrait sensor dimensions swapped relative to landscape previewSize.
        float bufW = (sensorOrientation == 90 || sensorOrientation == 270) ? previewSize.getHeight() : previewSize.getWidth();
        float bufH = (sensorOrientation == 90 || sensorOrientation == 270) ? previewSize.getWidth() : previewSize.getHeight();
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

    private static String selectBackCamera(CameraManager manager) throws CameraAccessException {
        String fallback = null;
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics chars = manager.getCameraCharacteristics(id);
            Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id;
            }
            if (fallback == null) fallback = id;
        }
        return fallback;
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

    private void startBackgroundThread() {
        bgThread = new HandlerThread("memento-camera2");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (bgThread != null) {
            bgThread.quitSafely();
            try {
                bgThread.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            bgThread = null;
            bgHandler = null;
        }
    }
}
