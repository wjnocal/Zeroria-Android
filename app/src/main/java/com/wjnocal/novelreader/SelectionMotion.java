// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

import androidx.core.view.OneShotPreDrawListener;

/** Draw beneath the existing controls, preserving child order, TalkBack and tour targets. */
final class SelectionMotion extends DrawableWrapper {
    private static final String ORIGIN = "navigation.from";
    private final LinearLayout bar;
    private final Drawable pill;
    private final int target;
    private float position;

    static void departure(Activity from, Intent intent) {
        Object selected = from.getWindow().getDecorView().getTag(R.id.bottomNavBar);
        if (selected instanceof Integer) intent.putExtra(ORIGIN, (int) selected);
    }

    static void navigation(Activity host, LinearLayout bar, int active) {
        View decor = host.getWindow().getDecorView();
        Object previous = decor.getTag(R.id.bottomNavBar);
        int start = host.getIntent().getIntExtra(ORIGIN, previous instanceof Integer ? (int) previous : active);
        host.getIntent().removeExtra(ORIGIN);
        decor.setTag(R.id.bottomNavBar, active);
        new SelectionMotion(bar, active, start, Ink.card(host, 25), Ink.shape(host, Ink.SOFT, 20));
    }

    static void tabs(LinearLayout bar, int active, float start) {
        new SelectionMotion(bar, active, start, Ink.shape(bar.getContext(), Ink.SOFT, 18),
                Ink.card(bar.getContext(), 15));
    }

    static float position(View bar, int fallback) {
        return bar != null && bar.getBackground() instanceof SelectionMotion
                ? ((SelectionMotion) bar.getBackground()).position : fallback;
    }

    private SelectionMotion(LinearLayout bar, int active, float start, Drawable base, Drawable pill) {
        super(base);
        this.bar = bar;
        this.pill = pill;
        target = active;
        position = start >= 0 && start < bar.getChildCount() && Ink.motionEnabled(bar.getContext())
                ? start : active;
        bar.setBackground(this);
        if (position != target) OneShotPreDrawListener.add(bar, this::animate);
    }

    private void animate() {
        if (bar.getBackground() != this) return;
        View selected = bar.getChildAt(target);
        ValueAnimator slide = ValueAnimator.ofFloat(position, target);
        slide.setDuration(245);
        slide.setInterpolator(new PathInterpolator(.22f, 0f, .15f, 1f));
        slide.addUpdateListener(a -> {
            if (bar.getBackground() != this || !bar.isAttachedToWindow()) {
                position = target;
                selected.setScaleX(1f);
                selected.setScaleY(1f);
                a.cancel();
                return;
            }
            position = (float) a.getAnimatedValue();
            float scale = 1f + .055f * (float) Math.sin(Math.PI * a.getAnimatedFraction());
            selected.setScaleX(scale);
            selected.setScaleY(scale);
            invalidateSelf();
        });
        slide.start();
    }

    @Override public void draw(Canvas canvas) {
        super.draw(canvas);
        int first = (int) position;
        View left = bar.getChildAt(first);
        View right = bar.getChildAt((int) Math.ceil(position));
        if (left == null || right == null) return;
        float t = position - first;
        pill.setBounds(left.getLeft() + Math.round(t * (right.getLeft() - left.getLeft())),
                left.getTop(), left.getRight() + Math.round(t * (right.getRight() - left.getRight())),
                left.getBottom());
        pill.draw(canvas);
    }
}
