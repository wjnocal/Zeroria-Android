// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;

import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.ui.BooksAdapter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Reposition only attached covers. No bitmaps, off-screen holders, or extra layout passes per frame. */
final class ShelfMotion {
    private final RecyclerView grid;
    private final BooksAdapter books;
    private final DefaultItemAnimator changes = new DefaultItemAnimator();
    private OneShotPreDrawListener pending;
    private ValueAnimator morph;

    ShelfMotion(RecyclerView grid, BooksAdapter books) {
        this.grid = grid;
        this.books = books;
        changes.setSupportsChangeAnimations(false);
        changes.setRemoveDuration(150);
        changes.setMoveDuration(235);
        changes.setAddDuration(175);
        grid.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override public boolean onInterceptTouchEvent(RecyclerView view, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) cancel();
                return false;
            }
        });
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override public void onChildViewAttachedToWindow(View v) {}
            @Override public void onChildViewDetachedFromWindow(View v) {
                // A recycled row must never inherit a transform from a previous book.
                if (morph != null) morph.cancel();
            }
        });
        refresh();
    }

    void refresh() {
        RecyclerView.ItemAnimator animator = Ink.motionEnabled(grid.getContext()) ? changes : null;
        if (grid.getItemAnimator() != animator) grid.setItemAnimator(animator);
    }

    void cancel() {
        if (pending != null) {
            pending.removeListener();
            pending = null;
            refresh();
        }
        if (morph != null) morph.cancel();
    }

    /** Commit the new viewport and the new order as one frame under the exiting reader. */
    void settleRows() {
        cancel();
        if (grid.getItemAnimator() == null || !grid.isAttachedToWindow()) return;
        grid.setItemAnimator(null);
        pending = OneShotPreDrawListener.add(grid, () -> {
            pending = null;
            refresh();
        });
    }

    void switchShelf(boolean comics) {
        grid.animate().cancel();
        boolean animate = Ink.motionEnabled(grid.getContext());
        grid.setAlpha(animate ? .55f : 1f);
        grid.setTranslationX(animate ? Ink.dp(grid.getContext(), comics ? 18 : -18) : 0);
        if (animate) grid.animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(225)
                .setInterpolator(new PathInterpolator(.22f, 0, .15f, 1)).start();
    }

    private static Rect bounds(View row) {
        View cover = row.findViewById(R.id.bookCover);
        if (cover == null) cover = row.findViewById(R.id.folderCoverBox);
        if (cover == null) cover = row.findViewById(R.id.addBookBox);
        if (cover == null) cover = row;
        int[] xy = new int[2];
        cover.getLocationInWindow(xy);
        return new Rect(xy[0], xy[1], xy[0] + cover.getWidth(), xy[1] + cover.getHeight());
    }

    /** Layout managers may change the width and center of the entire shelf, especially on tablets. */
    void rearrange(String folder, Runnable change) {
        cancel();
        if (!Ink.motionEnabled(grid.getContext()) || !grid.isShown() || grid.getChildCount() == 0) {
            change.run();
            return;
        }
        grid.setItemAnimator(null);
        Map<String, Rect> before = new HashMap<>();
        for (int i = 0; i < grid.getChildCount(); i++) {
            View row = grid.getChildAt(i);
            String key = books.rowKey(grid.getChildAdapterPosition(row));
            if (!key.isEmpty()) before.put(key, bounds(row));
        }
        change.run();
        pending = OneShotPreDrawListener.add(grid, () -> {
            pending = null;
            refresh();
            if (grid.getItemAnimator() == null || !grid.isShown()) return;
            Rect origin = folder == null ? null : before.get("folder:" + folder);
            ArrayList<Move> moves = new ArrayList<>();
            for (int i = 0; i < grid.getChildCount(); i++) {
                View row = grid.getChildAt(i);
                Rect from = origin != null ? origin : before.get(books.rowKey(grid.getChildAdapterPosition(row)));
                moves.add(new Move(row, from, bounds(row), origin != null));
            }
            animate(moves);
        });
        grid.invalidate();
    }

    private void animate(ArrayList<Move> moves) {
        morph = ValueAnimator.ofFloat(0f, 1f);
        morph.setInterpolator(new PathInterpolator(.22f, 0f, .13f, 1f));
        morph.setDuration(285);
        morph.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            for (int i = 0; i < moves.size(); i++) moves.get(i).apply(progress);
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                for (Move move : moves) move.apply(1f);
                morph = null;
            }
        });
        morph.start();
    }

    private static final class Move {
        private final View row;
        private final float x, y, scale, fade;
        private final Rect cover;
        private final Rect clip = new Rect();

        Move(View row, Rect from, Rect to, boolean folder) {
            this.row = row;
            if (from == null || to.isEmpty()) {
                x = 0;
                y = Ink.dp(row.getContext(), 12);
                scale = .96f;
                fade = 1;
                cover = null;
            } else {
                scale = folder ? .38f : Math.max(.38f, Math.min(2.25f, (float) from.width() / to.width()));
                int[] start = new int[2];
                row.getLocationInWindow(start);
                cover = new Rect(to);
                cover.offset(-start[0], -start[1]);
                // Offset the row around the cover center while leaving RecyclerView's own pivot alone.
                x = from.exactCenterX() - to.exactCenterX()
                        + (1f - scale) * (to.exactCenterX() - start[0] - row.getPivotX());
                y = from.exactCenterY() - to.exactCenterY()
                        + (1f - scale) * (to.exactCenterY() - start[1] - row.getPivotY());
                fade = folder ? 1f : .38f;
            }
        }

        void apply(float progress) {
            float left = 1f - progress;
            row.setTranslationX(left * x);
            row.setTranslationY(left * y);
            row.setScaleX(1f + left * (scale - 1f));
            row.setScaleY(row.getScaleX());
            row.setAlpha(1f - left * fade);
            // A wide list row would otherwise draw its enlarged labels across the neighboring covers.
            if (cover != null) {
                if (progress >= 1) {
                    row.setClipBounds(null);
                } else {
                    float hide = Math.min(1, left / .36f);
                    clip.set(Math.round(cover.left * hide), Math.round(cover.top * hide),
                            row.getWidth() - Math.round((row.getWidth() - cover.right) * hide),
                            row.getHeight() - Math.round((row.getHeight() - cover.bottom) * hide));
                    row.setClipBounds(clip);
                }
            }
        }
    }
}
