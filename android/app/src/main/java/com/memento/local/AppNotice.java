package com.memento.local;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Brief feedback inside the current app window. */
final class AppNotice extends TextView {
    private static final Object NOTICE_TAG = new Object();
    private final Runnable dismissNotice = this::dismiss;

    private AppNotice(Activity activity) {
        super(activity);
        setTag(NOTICE_TAG);
        setTextColor(UiKit.INK);
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        setGravity(Gravity.CENTER);
        setPadding(UiKit.dp(activity, 16), UiKit.dp(activity, 9),
                UiKit.dp(activity, 16), UiKit.dp(activity, 9));
        setBackground(UiKit.rounded(UiKit.CARD, UiKit.BORDER, 20, activity));
        setElevation(UiKit.dp(activity, 6));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    static void show(Activity activity, CharSequence text, int duration) {
        show(activity, text, duration, true);
    }

    private static void show(Activity activity, CharSequence text, int duration, boolean canRetry) {
        if (activity.isFinishing() || activity.isDestroyed() || text == null || text.length() == 0) {
            return;
        }
        View contentView = activity.findViewById(android.R.id.content);
        if (!(contentView instanceof FrameLayout) || !contentView.isAttachedToWindow()
                || contentView.getWindowVisibility() != View.VISIBLE || contentView.getWidth() == 0) {
            // A permission or document picker result can arrive before the app window returns.
            if (canRetry) {
                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> show(activity, text, duration, false), 200);
            }
            return;
        }
        FrameLayout content = (FrameLayout) contentView;
        AppNotice previous = content.findViewWithTag(NOTICE_TAG);
        if (previous != null) {
            if (!canRetry) return;
            previous.dismiss();
        }

        AppNotice notice = new AppNotice(activity);
        int sideMargin = UiKit.dp(activity, 16);
        notice.setMaxWidth(Math.max(1, Math.min(content.getWidth() - 2 * sideMargin,
                UiKit.dp(activity, 380))));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.setMargins(sideMargin, UiKit.dp(activity, 68) + topInsetInside(content), sideMargin, 0);
        content.addView(notice, params);
        notice.setText(text);

        int timeout = duration == Toast.LENGTH_LONG ? 3500 : 2000;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            AccessibilityManager manager = activity.getSystemService(AccessibilityManager.class);
            if (manager != null) {
                timeout = manager.getRecommendedTimeoutMillis(timeout, AccessibilityManager.FLAG_CONTENT_TEXT);
            }
        }
        notice.postDelayed(notice.dismissNotice, timeout);
    }

    @SuppressWarnings("deprecation")
    private static int topInsetInside(View content) {
        WindowInsets insets = content.getRootWindowInsets();
        if (insets == null) return 0;
        int[] contentOrigin = new int[2];
        content.getLocationInWindow(contentOrigin);
        return Math.max(0, insets.getSystemWindowInsetTop() - contentOrigin[1]);
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible && isAttachedToWindow()) post(dismissNotice);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(dismissNotice);
        super.onDetachedFromWindow();
    }

    private void dismiss() {
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
    }
}
