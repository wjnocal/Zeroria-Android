package com.wjnocal.novelreader.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import android.view.animation.DecelerateInterpolator;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.TabletLayout;

/** A shared dark control surface keeps navigation legible over any paper or image. */
public final class ReaderChrome {
    private ReaderChrome() {}

    /** The toolbar stays dark even when the app or reading paper is light. */
    public static void systemIcons(Activity host, int paper) {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                host.getWindow(), host.getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(ColorUtils.calculateLuminance(paper) > .5);
    }

    public static void layoutTray(View host, View tray, Insets safe, int margin, boolean tablet) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) tray.getLayoutParams();
        int available = host.getWidth() - safe.left - safe.right;
        int gap = Ink.dp(host.getContext(), margin);
        if (tablet) gap = Math.max(gap, (available - Ink.dp(host.getContext(), 704)) / 2);
        int bottom = safe.bottom + Ink.dp(host.getContext(), 12);
        if (params.leftMargin == safe.left + gap && params.rightMargin == safe.right + gap
                && params.bottomMargin == bottom) return;
        params.setMargins(safe.left + gap, 0, safe.right + gap, bottom);
        tray.setLayoutParams(params);
    }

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
        boolean tablet = TabletLayout.enabled(panel.getContext());
        int offset = Ink.dp(panel.getContext(), tablet ? offsetDp * .65f : offsetDp);
        if (hidden) {
            panel.setTranslationY(offset);
            panel.setAlpha(0);
            panel.setVisibility(View.VISIBLE);
        }
        panel.animate().alpha(show ? 1 : 0).translationY(show ? 0 : offset)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .setDuration(tablet ? (show ? 215 : 160) : (show ? 190 : 140))
                .withEndAction(() -> {
                    if (!show) {
                        panel.setVisibility(View.GONE);
                        panel.setTranslationY(0);
                        panel.setAlpha(1);
                    }
                }).start();
    }
}
