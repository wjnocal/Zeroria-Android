// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import com.google.android.material.appbar.AppBarLayout;

/** The resume panel scrolls away first. Then the same tabs dock next to the tool buttons. */
public final class ShelfHeading extends LinearLayout implements AppBarLayout.OnOffsetChangedListener {
    private final Rect crop = new Rect();
    private LinearLayout tools, tabs;
    private View title, panel;
    private ViewGroup origin;
    private int offset;
    private boolean dock;

    public ShelfHeading(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /** View clip bounds constrain drawing and accessibility, but not Android's hit testing. */
    public static final class Panel extends android.widget.FrameLayout {
        private final Rect visible = new Rect();
        public Panel(Context context, AttributeSet attrs) { super(context, attrs); }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && getClipBounds(visible)
                    && !visible.contains((int) event.getX(), (int) event.getY())) return false;
            return super.dispatchTouchEvent(event);
        }
    }

    void bind(LinearLayout toolbar, View label, ViewGroup originalParent) {
        tools = toolbar;
        title = label;
        origin = originalParent;
        panel = getChildAt(0);
        ((AppBarLayout) getParent()).addOnOffsetChangedListener(this);
    }

    void arrange(boolean enabled, LinearLayout switches) {
        if (tabs != null && tabs != switches) removeView(tabs);
        tabs = switches;
        if (enabled) {
            if (tools.getParent() != this) {
                origin.removeView(tools);
                addView(tools, 0);
            }
            if (tabs != null && tabs.getParent() != this) {
                LayoutParams lp = new LayoutParams(-1, -2);
                lp.bottomMargin = Ink.dp(getContext(), 12);
                addView(tabs, 1, lp);
            }
            setVisibility(VISIBLE);
        } else {
            if (tools.getParent() == this) {
                removeView(tools);
                origin.addView(tools, 0);
            }
            setVisibility(GONE);
            tools.setTranslationY(0);
            title.setAlpha(1);
            title.setTranslationY(0);
            title.setScaleX(1);
            title.setScaleY(1);
            title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            panel.setClipBounds(null);
            setMinimumHeight(0);
        }
    }

    @Override protected void onMeasure(int width, int height) {
        super.onMeasure(width, height);
        if (tools == null || tools.getParent() != this) return;
        // Never squeeze two 48dp tap targets or large labels into a narrow title slot.
        float textScale = getResources().getConfiguration().fontScale;
        dock = tabs != null && title.getMeasuredWidth() >= Ink.dp(getContext(), 68 + 64 * textScale)
                && textScale <= 1.25f;
        int pin = tools.getMeasuredHeight() - Ink.dp(getContext(), 12);
        if (tabs != null) {
            pin = dock ? Math.max(pin, tabs.getMeasuredHeight() + Ink.dp(getContext(), 4))
                    : getMeasuredHeight() - panel.getMeasuredHeight() - Ink.dp(getContext(), 12);
        }
        if (getMinimumHeight() != pin) setMinimumHeight(Math.max(0, pin));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        position();
    }

    @Override public void onOffsetChanged(AppBarLayout bar, int verticalOffset) {
        offset = Math.max(0, -verticalOffset);
        position();
    }

    private void position() {
        if (tools == null || tools.getParent() != this || getWidth() == 0) return;
        int panelHeight = panel.getHeight();
        int range = Math.max(0, getHeight() - getMinimumHeight());
        int shift = Math.min(range, offset);
        float progress = Math.max(0, shift - panelHeight) / (float) Math.max(1, range - panelHeight);
        int inset = Math.round(Ink.dp(getContext(), 6) * progress);
        tools.setTranslationY(shift - inset);
        float scale = 1 - .16f * progress;
        title.setPivotX(0);
        title.setScaleX(scale);
        title.setScaleY(scale);
        title.setAlpha(dock ? Math.max(0, 1 - 2.5f * progress) : 1);
        title.setTranslationY(dock ? -progress * tools.getHeight() : 0);
        title.setImportantForAccessibility(title.getAlpha() == 0 ? IMPORTANT_FOR_ACCESSIBILITY_NO
                : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (tabs != null) {
            int target = (getMinimumHeight() - tabs.getHeight()) / 2;
            tabs.setTranslationY(dock ? shift + (target - tabs.getTop()) * progress
                    : shift - 2 * inset);
            // Resize just this pair of labels, without remeasuring the grid during a drag.
            int shrinkStart = Math.max(0, panelHeight - Ink.dp(getContext(), 64));
            int shrinkEnd = Math.max(panelHeight, range / 2);
            float narrow = dock ? Math.min(1, Math.max(0, (shift - shrinkStart)
                    / (float) Math.max(1, shrinkEnd - shrinkStart))) : 0;
            int width = getWidth() - Math.round(narrow * (getWidth() - title.getWidth()));
            if (width > 0 && tabs.getWidth() != width && tabs.getHeight() > 0) {
                tabs.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(tabs.getHeight(), MeasureSpec.EXACTLY));
                int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() - width : 0;
                tabs.layout(left, tabs.getTop(), left + width, tabs.getBottom());
            }
        }
        crop.set(0, Math.min(shift, panelHeight), panel.getWidth(), panelHeight);
        panel.setClipBounds(crop);
        panel.setImportantForAccessibility(shift >= panelHeight
                ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
}
