package com.memento.local;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.provider.Settings;
import android.view.View;

/**
 * Restrained native acoustic globe/orb displayed next to the microphone inside
 * the Camera2 viewfinder.
 *
 * Guarantees:
 * - Reacts STRICTLY to real incoming audio level (normalized 0..1) computed from
 *   actual AudioRecord PCM RMS or RecognitionListener.onRmsChanged(rmsdB).
 * - NEVER uses random values, timers, or repeating pretend animations.
 * - Keeps the surrounding Camera2 viewfinder unobstructed and translucent.
 * - Honors Android reduced motion (ANIMATOR_DURATION_SCALE == 0f) by rendering
 *   a calm static active ring instead of dynamic expansion.
 */
public final class AudioOrbView extends View {
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean listening;
    private float smoothedLevel; // Strictly driven by real onAudioLevel() calls, 0..1

    public AudioOrbView(Context context) {
        super(context);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(context.getResources().getDisplayMetrics().density * 1.5f);
        specularPaint.setColor(0x55FFF3E6);
        setContentDescription("Offline microphone acoustic indicator");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setListening(boolean active) {
        if (this.listening == active && (active || smoothedLevel == 0f)) return;
        this.listening = active;
        if (!active) {
            smoothedLevel = 0f;
        }
        invalidate();
    }

    /**
     * Updates the orb strictly from an actual measured RMS value normalized to [0, 1].
     * No timers or synthetic oscillations are ever scheduled.
     */
    public void setRealAudioLevel(float normalizedLevel) {
        if (!listening) {
            if (smoothedLevel != 0f) {
                smoothedLevel = 0f;
                invalidate();
            }
            return;
        }
        float clamped = Math.max(0f, Math.min(1f, normalizedLevel));
        // Gentle exponential smoothing over real incoming frames only.
        smoothedLevel = smoothedLevel * 0.45f + clamped * 0.55f;
        invalidate();
    }

    public float getCurrentLevel() {
        return smoothedLevel;
    }

    private boolean isReducedMotion() {
        return Settings.Global.getFloat(
                getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f) == 0f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float maxR = Math.min(w, h) * 0.48f;
        float effectiveLevel = (!listening || isReducedMotion()) ? 0f : smoothedLevel;

        // 1. Translucent outer acoustic halo (expands strictly with real RMS)
        float haloR = listening
                ? maxR * (0.62f + 0.38f * effectiveLevel)
                : maxR * 0.50f;
        int haloAlpha = listening ? (int) (46 + 96 * effectiveLevel) : 22;
        int haloColor = (haloAlpha << 24) | 0x00D47443;
        haloPaint.setShader(new RadialGradient(
                cx, cy, Math.max(1f, haloR),
                new int[]{haloColor, 0x00D47443},
                new float[]{0.25f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, haloR, haloPaint);

        // 2. Crisp warm acoustic ring
        float ringR = listening
                ? maxR * (0.54f + 0.24f * effectiveLevel)
                : maxR * 0.46f;
        ringPaint.setColor(listening
                ? (isReducedMotion() ? 0xCCD47443 : (((int) (130 + 115 * effectiveLevel)) << 24) | 0x00E48E5E)
                : 0x558F8378);
        canvas.drawCircle(cx, cy, ringR, ringPaint);

        // 3. Smoked-glass + ember core globe
        float coreR = listening
                ? maxR * (0.36f + 0.14f * effectiveLevel)
                : maxR * 0.30f;
        int centerCol = listening ? 0xFFF3B184 : 0xFF6B5F55;
        int edgeCol = listening ? 0xFFD47443 : 0xFF332B25;
        corePaint.setShader(new RadialGradient(
                cx - coreR * 0.28f, cy - coreR * 0.28f, Math.max(1f, coreR * 1.25f),
                new int[]{centerCol, edgeCol, 0xCC1E1814},
                new float[]{0f, 0.65f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, coreR, corePaint);

        // Subtle warm glass highlight
        canvas.drawCircle(cx - coreR * 0.30f, cy - coreR * 0.30f, coreR * 0.22f, specularPaint);
    }

    /** Pure helper: maps 16-bit PCM RMS (0..32768) to normalized [0, 1] visual level. */
    public static float normalizePcmRms(double rms) {
        if (rms <= 120.0) return 0f;
        double norm = (rms - 120.0) / 2800.0;
        return (float) Math.max(0.0, Math.min(1.0, norm));
    }

    /** Pure helper: maps Android RecognitionListener.onRmsChanged dB (-2..10+) to [0, 1]. */
    public static float normalizeRmsDb(float rmsdB) {
        if (Float.isNaN(rmsdB) || rmsdB <= -2f) return 0f;
        float norm = (rmsdB + 2f) / 12f;
        return Math.max(0f, Math.min(1f, norm));
    }
}
