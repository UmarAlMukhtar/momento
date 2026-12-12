package com.memento.local;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.provider.Settings;
import android.view.View;

/** Draws the mic control using measured audio levels, without an animation loop. */
public final class AudioOrbView extends View {
    private static final float FILAMENT_RIGHT = 0.91f;
    private static final int FILAMENT_COUNT = 8;

    // Shaders are defined in orb coordinates. Reusing them keeps audio callbacks allocation-free.
    private final Paint glow = gradient(new RadialGradient(0, 0, 1.29f,
            new int[] {0x85F9A468, 0x48EB8048, 0x00EB8048},
            new float[] {0.46f, 0.80f, 1f}, Shader.TileMode.CLAMP));
    private final Paint sphere = gradient(new RadialGradient(-0.44f, -0.55f, 1.63f,
            new int[] {0xFFFFE6BC, 0xFFF9A978, 0xFFB74829, 0xFF381B18},
            new float[] {0f, 0.32f, 0.75f, 1f}, Shader.TileMode.CLAMP));
    private final Paint clearCoat = gradient(new RadialGradient(-0.51f, -0.61f, 0.88f,
            new int[] {0x6FFFF1D8, 0x19FFE7C6, 0x00FFE7C6},
            new float[] {0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path filament = new Path();
    private final Path disc = new Path();

    private boolean listening;
    private boolean reducedMotion;
    private float smoothedLevel;
    private float phase;

    public AudioOrbView(Context context) {
        super(context);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        disc.addCircle(0, 0, 0.98f, Path.Direction.CW);
    }

    private static Paint gradient(Shader shader) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(shader);
        return paint;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshMotionPreference();
    }

    public void setListening(boolean active) {
        if (listening == active) return;
        listening = active;
        refreshMotionPreference();
        if (!active) {
            smoothedLevel = 0f;
            phase = 0f;
        }
        invalidate();
    }

    /** Changes the globe only when the recognizer provides a measured RMS sample. */
    public void setRealAudioLevel(float normalizedLevel) {
        if (!listening || !Float.isFinite(normalizedLevel)) return;
        float sample = Math.max(0f, Math.min(1f, normalizedLevel));
        if (sample == 0f && smoothedLevel == 0f) return;
        float smoothing = sample > smoothedLevel ? 0.45f : 0.25f;
        smoothedLevel += (sample - smoothedLevel) * smoothing;
        if (smoothedLevel < 0.003f) smoothedLevel = 0f;
        if (reducedMotion || !isShown() || getWindowVisibility() != VISIBLE) return;
        phase = (phase + smoothedLevel * 0.14f) % 6.2831855f;
        postInvalidateOnAnimation();
    }

    public float getCurrentLevel() {
        return smoothedLevel;
    }

    private void refreshMotionPreference() {
        reducedMotion = Settings.Global.getFloat(
                getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f) == 0f;
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float extent = Math.min(getWidth(), getHeight());
        if (extent <= 0f) return;
        float level = listening && !reducedMotion ? smoothedLevel : 0f;
        float radius = extent * (0.395f + level * 0.045f);
        if (isPressed()) radius *= 0.966f;

        int layer = canvas.save();
        canvas.translate(getWidth() * 0.5f, getHeight() * 0.5f);
        canvas.scale(radius, radius);

        glow.setAlpha(listening ? (int) (166 + 89 * level) : 125);
        canvas.drawCircle(0, 0, 1.29f, glow);

        // Near-black edge separates the globe from bright camera footage.
        fill.setColor(0xD5361B17);
        canvas.drawCircle(0, 0.026f, 1.022f, fill);
        canvas.drawCircle(0, 0, 0.99f, sphere);
        drawFilaments(canvas, level);
        canvas.drawCircle(0, 0, 0.98f, clearCoat);

        stroke.setColor(listening ? 0xC8FFBD8C : 0xB4FFD4AB);
        stroke.setStrokeWidth(0.029f);
        canvas.drawCircle(0, 0, 0.974f, stroke);

        if (isClickable()) drawControlGlyph(canvas);
        canvas.restoreToCount(layer);
    }

    private void drawFilaments(Canvas canvas, float level) {
        int layer = canvas.save();
        canvas.clipPath(disc);
        canvas.rotate(-27f + level * 8f);
        stroke.setStrokeWidth(0.014f + level * 0.009f);
        for (int index = 0; index < FILAMENT_COUNT; index++) {
            float position = (index - 3.5f) / 3.5f;
            float sweep = (float) Math.sin(phase + index * 0.58f);
            float bow = 0.28f + position * 0.12f + sweep * level * 0.18f;
            float spread = 0.79f + level * 0.06f;
            filament.rewind();
            filament.moveTo(-1.07f, position * spread - 0.06f);
            filament.cubicTo(-0.58f, position * 0.59f + bow,
                    0.27f, position * 0.52f - bow, FILAMENT_RIGHT, position * spread + 0.04f);
            filament.quadTo(1.03f, position * 0.71f, 1.1f, position * 0.64f);
            int alpha = (int) (48 + (index % 3) * 17 + level * 41);
            stroke.setColor((alpha << 24) | 0x00FFF1D5);
            canvas.drawPath(filament, stroke);
        }
        canvas.restoreToCount(layer);
    }

    private void drawControlGlyph(Canvas canvas) {
        // Smoke behind the glyph makes the control legible throughout its brightest state.
        fill.setColor(isPressed() ? 0xB052271E : 0xA0401D17);
        canvas.drawCircle(0, 0, 0.44f, fill);
        fill.setColor(0xFFFFF7EC);
        if (listening) {
            canvas.drawRoundRect(-0.17f, -0.17f, 0.17f, 0.17f, 0.05f, 0.05f, fill);
            return;
        }
        canvas.drawRoundRect(-0.115f, -0.26f, 0.115f, 0.085f, 0.115f, 0.115f, fill);
        stroke.setColor(0xFFFFF7EC);
        stroke.setStrokeWidth(0.056f);
        canvas.drawArc(-0.205f, -0.16f, 0.205f, 0.19f, 0, 180, false, stroke);
        canvas.drawLine(0, 0.19f, 0, 0.29f, stroke);
        canvas.drawLine(-0.088f, 0.29f, 0.088f, 0.29f, stroke);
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
