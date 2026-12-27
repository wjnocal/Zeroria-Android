package com.wjnocal.novelreader.ui;

import android.view.View;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;

/** Name the same actions for touch, keyboard activation and accessibility services. */
public final class ReaderActions {
    private ReaderActions() {}

    public static void click(View view, @StringRes int label, Runnable action) {
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
        ViewCompat.replaceAccessibilityAction(view, AccessibilityActionCompat.ACTION_CLICK,
                view.getResources().getString(label), (v, args) -> v.performClick());
    }

    public static void add(View view, @StringRes int label, Runnable action) {
        ViewCompat.addAccessibilityAction(view, view.getResources().getString(label), (v, args) -> {
            action.run();
            return true;
        });
    }
}
