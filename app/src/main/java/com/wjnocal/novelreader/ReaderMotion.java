// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Rect;
import android.view.View;
import android.view.Window;
import android.view.animation.PathInterpolator;

import androidx.core.view.OneShotPreDrawListener;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.transition.platform.MaterialContainerTransform;
import com.google.android.material.transition.platform.MaterialContainerTransformSharedElementCallback;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.online.MangaReaderActivity;
import com.wjnocal.novelreader.ui.ReaderActivity;

/** Material shared elements use the live book cover, not a full-screen bitmap or a file URI. */
public final class ReaderMotion {
    private static final String ELEMENT = "shelf.element";
    private ReaderMotion() {}

    public static String coverName(long id) { return "cover." + id; }

    static void open(Activity host, BookEntity book, View source) {
        if (host.isFinishing() || host.isDestroyed()) return;
        Intent intent = book.isRemoteManga() ? MangaReaderActivity.createIntent(host, book.id, -1)
                : ReaderActivity.createIntent(host, book.id);
        if (!Ink.motionEnabled(host)) {
            host.startActivity(intent, ActivityOptions.makeCustomAnimation(host, 0, 0).toBundle());
            return;
        }
        if (source == null || !source.isAttachedToWindow()
                || !source.getGlobalVisibleRect(new Rect())
                || !host.getWindow().hasFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)) {
            host.startActivity(intent);
            return;
        }
        String name = source.getId() == R.id.bookCover ? coverName(book.id) : "resume." + book.id;
        source.setTransitionName(name);
        intent.putExtra(ELEMENT, name);
        // The reader owns both directions. Re-running the default bounds transition on the
        // returning shelf briefly pauses input even after the reader has already closed.
        Window shelf = host.getWindow();
        shelf.setExitTransition(null);
        shelf.setReenterTransition(null);
        shelf.setSharedElementExitTransition(null);
        shelf.setSharedElementReenterTransition(null);
        shelf.setSharedElementsUseOverlay(false);
        host.setExitSharedElementCallback(new MaterialContainerTransformSharedElementCallback());
        host.startActivity(intent, ActivityOptions.makeSceneTransitionAnimation(host, source, name).toBundle());
    }

    public static void enter(Activity host, boolean recreated) {
        Window window = host.getWindow();
        String name = host.getIntent().getStringExtra(ELEMENT);
        if (name == null || recreated || !Ink.motionEnabled(host)
                || !window.hasFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)) return;
        View reader = host.findViewById(android.R.id.content);
        reader.setTransitionName(name);
        window.setEnterTransition(null);
        window.setReturnTransition(null);
        host.setEnterSharedElementCallback(new MaterialContainerTransformSharedElementCallback());
        window.setSharedElementEnterTransition(transform(host, true, name));
        window.setSharedElementReturnTransition(transform(host, false, name));
        host.postponeEnterTransition();
        // The local chapter loads asynchronously. A damaged file must never leave a hidden window.
        reader.postDelayed(() -> start(host), 420);
    }

    private static MaterialContainerTransform transform(Activity host, boolean opening, String name) {
        MaterialContainerTransform motion = new MaterialContainerTransform(host, opening);
        motion.addTarget(android.R.id.content);
        motion.setDuration(opening ? 305 : 255);
        motion.setInterpolator(new PathInterpolator(.2f, 0f, .1f, 1f));
        motion.setFadeMode(MaterialContainerTransform.FADE_MODE_THROUGH);
        motion.setScrimColor(0x30202331);
        motion.setElevationShadowEnabled(false);
        motion.setAllContainerColors(Ink.PAPER);
        ShapeAppearanceModel cover = ShapeAppearanceModel.builder()
                .setAllCornerSizes(Ink.dp(host, name.startsWith("resume.") ? 22 : 9)).build();
        ShapeAppearanceModel page = ShapeAppearanceModel.builder().setAllCornerSizes(0).build();
        motion.setStartShapeAppearanceModel(opening ? cover : page);
        motion.setEndShapeAppearanceModel(opening ? page : cover);
        return motion;
    }

    private static void start(Activity host) {
        if (!host.isDestroyed() && !host.isFinishing() && host.getIntent().hasExtra(ELEMENT)) {
            host.getIntent().removeExtra(ELEMENT);
            host.startPostponedEnterTransition();
        }
    }

    public static void ready(Activity host) {
        if (!host.getIntent().hasExtra(ELEMENT)) return;
        View content = host.findViewById(android.R.id.content);
        if (content.getTransitionName() != null) OneShotPreDrawListener.add(content, () -> start(host));
    }

    public static void close(Activity host) {
        if (host.isFinishing()) return;
        if (Ink.motionEnabled(host) && host.findViewById(android.R.id.content).getTransitionName() != null) {
            start(host);
            host.finishAfterTransition();
        } else {
            host.finish();
        }
    }
}
