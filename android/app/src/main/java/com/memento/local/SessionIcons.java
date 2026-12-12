package com.memento.local;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.ImageButton;
import android.widget.ImageView;

/** Compact viewfinder controls sized for a 48 dp touch target. */
final class SessionIcons {
    private static final int SMOKE = 0xB0211B18;
    private static final int AMBER = 0xFFDF8456;
    private static final int DARK_INK = 0xFF1C1511;
    private static final int VIEWPORT = 24;

    private SessionIcons() {}

    static ImageButton button(Context context, String icon, String description) {
        boolean isSend = "send".equals(icon);
        int touchSize = UiKit.dp(context, 48);
        int backgroundInset = UiKit.dp(context, 3);
        int glyphInset = UiKit.dp(context, 12);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(isSend ? AMBER : SMOKE);

        ImageButton button = new ImageButton(context);
        button.setMinimumWidth(touchSize);
        button.setMinimumHeight(touchSize);
        button.setBackground(new InsetDrawable(new RippleDrawable(
                ColorStateList.valueOf(isSend ? 0x23000000 : 0x35FFFFFF), background, null),
                backgroundInset));
        button.setPadding(glyphInset, glyphInset, glyphInset, glyphInset);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setImageDrawable(new Glyph(icon, isSend ? DARK_INK : Color.WHITE,
                UiKit.dp(context, VIEWPORT)));
        button.setContentDescription(description);
        button.setFocusable(true);
        return button;
    }

    static Drawable glyph(Context context, String icon) {
        return new Glyph(icon, Color.WHITE, UiKit.dp(context, 20));
    }

    private static final class Glyph extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final String icon;
        private final int size;

        Glyph(String icon, int color, int size) {
            this.icon = icon;
            this.size = size;
            paint.setColor(color);
            paint.setStrokeWidth(1.9f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float side = Math.min(bounds.width(), bounds.height());
            if (side <= 0) return;
            int saved = canvas.save();
            canvas.translate(bounds.exactCenterX() - side / 2f, bounds.exactCenterY() - side / 2f);
            canvas.scale(side / VIEWPORT, side / VIEWPORT);
            paint.setStyle(Paint.Style.STROKE);
            switch (icon) {
                case "close":
                    canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint);
                    canvas.drawLine(6.5f, 17.5f, 17.5f, 6.5f, paint);
                    break;
                case "more":
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(6f, 12f, 1.45f, paint);
                    canvas.drawCircle(12f, 12f, 1.45f, paint);
                    canvas.drawCircle(18f, 12f, 1.45f, paint);
                    break;
                case "camera":
                    drawCamera(canvas);
                    break;
                case "keyboard":
                    drawKeyboard(canvas);
                    break;
                case "send":
                    polyline(canvas, 6.5f, 12f, 12f, 6.5f, 17.5f, 12f);
                    canvas.drawLine(12f, 6.5f, 12f, 18f, paint);
                    break;
                case "back":
                    polyline(canvas, 11.5f, 6.5f, 6f, 12f, 11.5f, 17.5f);
                    canvas.drawLine(6f, 12f, 18.5f, 12f, paint);
                    break;
                case "pin":
                    drawPin(canvas);
                    break;
                case "chevron":
                    polyline(canvas, 7.5f, 10f, 12f, 14.5f, 16.5f, 10f);
                    break;
                default:
                    break;
            }
            canvas.restoreToCount(saved);
        }

        private void drawCamera(Canvas canvas) {
            path.reset();
            path.moveTo(8f, 6.5f);
            path.lineTo(9.7f, 4.5f);
            path.lineTo(14.3f, 4.5f);
            path.lineTo(16f, 6.5f);
            path.lineTo(19f, 6.5f);
            path.quadTo(21.5f, 6.5f, 21.5f, 9f);
            path.lineTo(21.5f, 17f);
            path.quadTo(21.5f, 19.5f, 19f, 19.5f);
            path.lineTo(5f, 19.5f);
            path.quadTo(2.5f, 19.5f, 2.5f, 17f);
            path.lineTo(2.5f, 9f);
            path.quadTo(2.5f, 6.5f, 5f, 6.5f);
            path.close();
            canvas.drawPath(path, paint);
            canvas.drawCircle(12f, 13f, 3.2f, paint);
        }

        private void drawKeyboard(Canvas canvas) {
            canvas.drawRoundRect(2.5f, 5.5f, 21.5f, 18.5f, 2.6f, 2.6f, paint);
            paint.setStyle(Paint.Style.FILL);
            for (int index = 0; index < 4; index++) {
                canvas.drawCircle(6.5f + index * 3.65f, 10f, 0.83f, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(9f, 14.3f, 15f, 14.3f, paint);
        }

        private void drawPin(Canvas canvas) {
            path.reset();
            path.moveTo(12f, 21.2f);
            path.cubicTo(10f, 18.3f, 5.7f, 13.9f, 5.7f, 9.6f);
            path.cubicTo(5.7f, 6f, 8.5f, 3.2f, 12f, 3.2f);
            path.cubicTo(15.5f, 3.2f, 18.3f, 6f, 18.3f, 9.6f);
            path.cubicTo(18.3f, 13.9f, 14f, 18.3f, 12f, 21.2f);
            path.close();
            canvas.drawPath(path, paint);
            canvas.drawCircle(12f, 9.5f, 2.1f, paint);
        }

        private void polyline(Canvas canvas, float x1, float y1, float x2, float y2,
                float x3, float y3) {
            path.reset();
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            path.lineTo(x3, y3);
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }
    }
}
