package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.wjnocal.novelreader.Ink;

/** A shared dark control surface keeps navigation legible over any paper or image. */
public final class ReaderChrome {
    private ReaderChrome() {}

    public static GradientDrawable tray(Context context) {
        GradientDrawable tray = Ink.shape(context, Ink.PANEL, 22);
        tray.setStroke(Math.max(1, Ink.dp(context, .6f)), 0x35ffffff);
        return tray;
    }

    /** Reverse from the current position on a second tap rather than restarting the slide. */
    public static void visibility(View panel, boolean show, int offsetDp, boolean animate) {
        boolean hidden = panel.getVisibility() != View.VISIBLE;
        panel.animate().cancel();
        if (!animate || !Ink.motionEnabled(panel.getContext()) || (hidden && !show)) {
            panel.setVisibility(show ? View.VISIBLE : View.GONE);
            panel.setTranslationY(0);
            panel.setAlpha(1);
            return;
        }
        int offset = Ink.dp(panel.getContext(), offsetDp);
        if (hidden) {
            panel.setTranslationY(offset);
            panel.setAlpha(0);
            panel.setVisibility(View.VISIBLE);
        }
        panel.animate().alpha(show ? 1 : 0).translationY(show ? 0 : offset)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .setDuration(show ? 190 : 140)
                .withEndAction(() -> {
                    if (!show) {
                        panel.setVisibility(View.GONE);
                        panel.setTranslationY(0);
                        panel.setAlpha(1);
                    }
                }).start();
    }
}
