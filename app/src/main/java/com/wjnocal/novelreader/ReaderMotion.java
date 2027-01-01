// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.online.MangaReaderActivity;
import com.wjnocal.novelreader.ui.ReaderActivity;

/** Let the window compositor reveal a full-size page from the visible part of the cover. */
public final class ReaderMotion {
    private static final String FROM_SHELF = "reader.fromShelf";

    private ReaderMotion() {}

    static void open(Activity host, BookEntity book, View source) {
        if (host.isFinishing() || host.isDestroyed()) return;
        Intent intent = book.isRemoteManga() ? MangaReaderActivity.createIntent(host, book.id, -1)
                : ReaderActivity.createIntent(host, book.id);
        intent.putExtra(FROM_SHELF, true);
        boolean animate = Ink.motionEnabled(host);
        Rect visible = new Rect();
        ActivityOptions options;
        if (animate && source != null && source.isAttachedToWindow() && source.getLocalVisibleRect(visible)) {
            // No shared-element handoff or wait for chapter I/O. The text never scales with the cover.
            options = ActivityOptions.makeClipRevealAnimation(source, visible.left, visible.top,
                    visible.width(), visible.height());
        } else {
            options = ActivityOptions.makeCustomAnimation(host, animate ? R.anim.ink_tab_in : 0, 0);
        }
        host.startActivity(intent, options.toBundle());
    }

    public static void enter(Activity host) {
        // The cover may have moved, been filtered out or disappeared. Reveal the updated shelf in place.
        if (Build.VERSION.SDK_INT >= 34 && host.getIntent().getBooleanExtra(FROM_SHELF, false)) {
            host.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0,
                    Ink.motionEnabled(host) ? R.anim.reader_close : 0);
        }
    }

    public static void close(Activity host) {
        if (host.isFinishing()) return;
        host.finish();
        if (Build.VERSION.SDK_INT < 34 && host.getIntent().getBooleanExtra(FROM_SHELF, false)) {
            host.overridePendingTransition(0, Ink.motionEnabled(host) ? R.anim.reader_close : 0);
        }
    }
}
