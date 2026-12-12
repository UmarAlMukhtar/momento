package com.memento.local;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.IntConsumer;

/** Shared anchored menu for the viewfinder. */
final class PlaceMenu {
    private PlaceMenu() {
    }

    static PopupWindow show(View anchor, String[] labels, int selectedIndex,
            boolean alignEnd, IntConsumer onPick) {
        return show(anchor, labels, selectedIndex, alignEnd, false, onPick);
    }

    static PopupWindow showPlaces(View anchor, String[] labels, int selectedIndex,
            IntConsumer onPick) {
        return show(anchor, labels, selectedIndex, false, true, onPick);
    }

    private static PopupWindow show(View anchor, String[] labels, int selectedIndex,
            boolean alignEnd, boolean hasClearRow, IntConsumer onPick) {
        if (!anchor.isAttachedToWindow() || labels.length == 0) return null;
        Context context = anchor.getContext();
        Rect available = new Rect();
        anchor.getWindowVisibleDisplayFrame(available);
        int edge = UiKit.dp(context, 8);
        int desiredWidth = UiKit.dp(context, alignEnd ? 196 : 222);
        if (!alignEnd && anchor instanceof Button) {
            desiredWidth = Math.max(UiKit.dp(context, 180),
                    Math.min(anchor.getWidth(), UiKit.dp(context, 360)));
        }
        int width = Math.min(desiredWidth, available.width() - 2 * edge);
        if (width <= 0) return null;
        int gap = UiKit.dp(context, 6);
        boolean rtl = anchor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int idealLeft = location[0] + (anchor.getWidth() - width) / 2;
        if (alignEnd) idealLeft = rtl ? location[0] : location[0] + anchor.getWidth() - width;
        int left = Math.max(available.left + edge,
                Math.min(idealLeft, available.right - edge - width));

        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(UiKit.dp(context, 6), UiKit.dp(context, 6),
                UiKit.dp(context, 6), UiKit.dp(context, 6));
        rows.setLayoutDirection(anchor.getLayoutDirection());
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(rows, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        GradientDrawable surface = UiKit.rounded(UiKit.CARD, UiKit.BORDER, 19, context);
        PopupWindow popup = new PopupWindow(scroll, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(surface);
        popup.setElevation(UiKit.dp(context, 12));
        popup.setOutsideTouchable(true);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        int maxHeight = Math.min(UiKit.dp(context, 320), popup.getMaxAvailableHeight(anchor, gap));
        if (maxHeight <= 0) return null;

        View selectedRow = null;
        for (int index = 0; index < labels.length; index++) {
            int choice = index;
            boolean selected = choice == selectedIndex;
            boolean clearRow = hasClearRow && choice == labels.length - 1;
            if (clearRow && choice > 0) {
                View divider = new View(context);
                divider.setBackgroundColor(UiKit.BORDER);
                LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(context, 1));
                dividerParams.setMarginStart(UiKit.dp(context, 12));
                dividerParams.setMarginEnd(UiKit.dp(context, 12));
                dividerParams.topMargin = UiKit.dp(context, 4);
                dividerParams.bottomMargin = UiKit.dp(context, 4);
                rows.addView(divider, dividerParams);
            }
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(UiKit.dp(context, hasClearRow ? 52 : 48));
            row.setPadding(UiKit.dp(context, 12), UiKit.dp(context, 8),
                    UiKit.dp(context, 12), UiKit.dp(context, 8));
            int fill = selected ? UiKit.EMBER_DARK : Color.TRANSPARENT;
            ColorStateList interaction = new ColorStateList(
                    new int[][] {new int[] {android.R.attr.state_focused}, new int[] {}},
                    new int[] {0x46F0A06D, 0x28F0A06D});
            row.setBackground(new RippleDrawable(interaction,
                    UiKit.rounded(fill, 0, 12, context),
                    UiKit.rounded(UiKit.INK, 0, 12, context)));

            TextView name = new TextView(context);
            name.setText(labels[choice]);
            name.setTextColor(selected ? UiKit.INK : clearRow ? UiKit.INK_MUTED : UiKit.INK_SOFT);
            name.setTextSize(16);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (selectedIndex >= 0) {
                TextView mark = new TextView(context);
                mark.setText(selected ? "✓" : "");
                mark.setTextColor(0xFFF0A06D);
                mark.setTextSize(17);
                mark.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(mark, new LinearLayout.LayoutParams(
                        UiKit.dp(context, 26), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            row.setContentDescription(labels[choice]);
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host,
                        AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                    info.setSelected(selected);
                }
            });
            row.setSelected(selected);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                popup.dismiss();
                onPick.accept(choice);
            });
            rows.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (selected) selectedRow = row;
        }
        scroll.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        popup.setHeight(scroll.getMeasuredHeight());

        View.OnAttachStateChangeListener onDetach = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                popup.dismiss();
            }
        };
        scroll.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                anchor.addOnAttachStateChangeListener(onDetach);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                anchor.removeOnAttachStateChangeListener(onDetach);
            }
        });
        popup.showAsDropDown(anchor, left - location[0], gap, Gravity.LEFT);
        View rowToReveal = selectedRow;
        if (rowToReveal != null) scroll.post(() -> {
            if (rowToReveal.getBottom() > scroll.getHeight()) {
                scroll.scrollTo(0, rowToReveal.getTop() - rows.getPaddingTop());
            }
        });
        return popup;
    }
}
