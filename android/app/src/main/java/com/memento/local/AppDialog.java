package com.memento.local;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** Shared styling for dialogs whose content and actions belong to Memento. */
final class AppDialog {
    private AppDialog() {
    }

    static final class Builder {
        private final Activity activity;
        private CharSequence title;
        private CharSequence message;
        private View content;
        private CharSequence positiveLabel;
        private CharSequence negativeLabel;
        private DialogInterface.OnClickListener positiveListener;
        private DialogInterface.OnClickListener negativeListener;

        Builder(Activity activity) {
            this.activity = activity;
        }

        Builder setTitle(CharSequence title) {
            this.title = title;
            return this;
        }

        Builder setMessage(CharSequence message) {
            this.message = message;
            return this;
        }

        Builder setView(View content) {
            this.content = content;
            return this;
        }

        Builder setPositiveButton(CharSequence label, DialogInterface.OnClickListener listener) {
            positiveLabel = label;
            positiveListener = listener;
            return this;
        }

        Builder setNegativeButton(CharSequence label, DialogInterface.OnClickListener listener) {
            negativeLabel = label;
            negativeListener = listener;
            return this;
        }

        Dialog create() {
            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout panel = column();
            int padding = UiKit.dp(activity, 18);
            panel.setPadding(padding, padding, padding, padding);
            panel.setBackground(UiKit.rounded(UiKit.CARD, UiKit.BORDER, 22, activity));
            panel.setFocusableInTouchMode(true);

            if (title != null && title.length() > 0) {
                dialog.setTitle(title);
                TextView heading = UiKit.title(activity, title.toString(), 20);
                if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                panel.addView(heading, UiKit.matchWrap(0, activity));
            }

            if (message != null || content != null) {
                // Give the body the flexible space. The heading and actions stay visible.
                LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                bodyParams.topMargin = UiKit.dp(activity, 12);
                panel.addView(scrollableBody(), bodyParams);
            }

            addAction(panel, dialog, positiveLabel, positiveListener, DialogInterface.BUTTON_POSITIVE);
            addAction(panel, dialog, negativeLabel, negativeListener, DialogInterface.BUTTON_NEGATIVE);
            dialog.setContentView(panel);
            panel.requestFocus();

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0.52f);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                dialog.setOnShowListener(ignored -> {
                    int sideMargins = UiKit.dp(activity, 40);
                    int available = activity.getResources().getDisplayMetrics().widthPixels;
                    int width = Math.min(UiKit.dp(activity, 460), Math.max(1, available - sideMargins));
                    window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                });
            }
            return dialog;
        }

        Dialog show() {
            Dialog dialog = create();
            dialog.show();
            return dialog;
        }

        private LinearLayout column() {
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            return column;
        }

        private View scrollableBody() {
            if (message == null && content instanceof ScrollView) return content;

            LinearLayout body = column();
            if (message != null) {
                body.addView(UiKit.body(activity, message.toString()), UiKit.matchWrap(0, activity));
            }
            if (content != null) {
                // A caller-supplied ScrollView already owns its content. Unwrap it
                // only when the message needs to share the same scroll surface.
                View bodyContent = content;
                if (content instanceof ScrollView) {
                    ScrollView suppliedScroll = (ScrollView) content;
                    bodyContent = suppliedScroll.getChildAt(0);
                    if (bodyContent != null) suppliedScroll.removeView(bodyContent);
                }
                if (bodyContent != null) {
                    body.addView(bodyContent, UiKit.matchWrap(message == null ? 0 : 10, activity));
                }
            }
            ScrollView scroll = new ScrollView(activity);
            scroll.addView(body);
            return scroll;
        }

        private void addAction(LinearLayout panel, Dialog dialog, CharSequence label,
                DialogInterface.OnClickListener listener, int which) {
            if (label == null || label.length() == 0) return;
            String text = label.toString();
            Button button;
            if (which == DialogInterface.BUTTON_NEGATIVE) {
                button = UiKit.secondaryButton(activity, text);
            } else if (text.toLowerCase(Locale.ROOT).matches("^(delete|remove|clear)( .*)?$")) {
                button = UiKit.dangerButton(activity, text);
            } else {
                button = UiKit.primaryButton(activity, text);
            }
            button.setOnClickListener(view -> {
                try {
                    if (listener != null) listener.onClick(dialog, which);
                } finally {
                    dialog.dismiss();
                }
            });
            panel.addView(button, UiKit.matchWrap(10, activity));
        }
    }
}
