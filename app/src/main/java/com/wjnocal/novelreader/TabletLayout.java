package com.wjnocal.novelreader;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Device class controls opt-in. The window's current measured size controls layout. */
public final class TabletLayout {
    static final int NAV_WIDTH = 592;
    static final int SHELF_WIDTH = 1200;
    static final int LIST_WIDTH = 808;
    static final int FORM_WIDTH = 664;

    private TabletLayout() {}

    public static boolean enabled(Context context) {
        if (context.getResources().getConfiguration().smallestScreenWidthDp >= 600) return true;
        // A small tablet in split-screen can have a phone-sized configuration. Conversely,
        // using just the current width would change the UI of a phone in landscape.
        if (Build.VERSION.SDK_INT >= 30) {
            WindowManager wm = context.getSystemService(WindowManager.class);
            if (wm != null) {
                Rect max = wm.getMaximumWindowMetrics().getBounds();
                return Math.min(max.width(), max.height()) >= Ink.dp(context, 600);
            }
        }
        return false;
    }

    /** Keep the primary action reachable even if the fields need to scroll. */
    public static void editorFrame(Dialog dialog, LinearLayout content, LinearLayout actions) {
        Context context = content.getContext();
        LinearLayout frame = Ink.dialogFrame(context, false);
        ScrollView scroll = new ScrollView(context);
        Ink.pad(content, 20, 16, 20, 0);
        scroll.addView(content);
        // Password keyboards and suggestion bars can resize again after the first
        // focus request. Bring the entire input border back, not only the cursor.
        scroll.setSmoothScrollingEnabled(false);
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b - t != ob - ot) revealInput(v.findFocus());
        });
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        Ink.pad(actions, 20, 12, 20, 14);
        frame.addView(actions);
        dialog.setContentView(frame);
    }

    static void revealInput(View field) {
        if (field == null) return;
        field.post(() -> {
            if (field.isFocused() && field.isAttachedToWindow()) {
                field.requestRectangleOnScreen(new Rect(0, 0, field.getWidth(), field.getHeight()), true);
            }
        });
    }

    private static final class Editor {
        final Dialog dialog;
        final int gravity;
        final int y;

        Editor(Dialog dialog) {
            this.dialog = dialog;
            WindowManager.LayoutParams params = dialog.getWindow().getAttributes();
            gravity = params.gravity;
            y = params.y;
        }
    }

    /** Keep the editor scoped to this activity's decor. A reply can temporarily
     * cover another editor (the comments drawer) and hand focus back to it. */
    public static void showEditor(android.app.Activity activity, Dialog dialog) {
        showEditor(activity,dialog,false);
    }

    static void showEditor(android.app.Activity activity,Dialog dialog,boolean adjustPhone) {
        dialog.show();
        if ((!adjustPhone && !enabled(activity)) || dialog.getWindow() == null) return;
        View host = activity.getWindow().getDecorView();
        Editor previous = (Editor) host.getTag(R.id.tabletActiveEditor);
        Editor current = new Editor(dialog);
        // The host below already applies the keyboard bounds. Avoid simultaneous
        // platform pan/resize and app positioning on the same floating window.
        if (Build.VERSION.SDK_INT >= 30) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        host.setTag(R.id.tabletActiveEditor, current);
        dialog.setOnDismissListener(window -> {
            if (host.getTag(R.id.tabletActiveEditor) != current) return;
            boolean resume = previous != null && previous.dialog.isShowing();
            host.setTag(R.id.tabletActiveEditor, resume ? previous : null);
            if (resume) host.requestApplyInsets();
        });
        positionEditor(host, ViewCompat.getRootWindowInsets(host));
    }

    /** A floating dialog may receive only its own insets in split-screen. Use the
     * activity's viewport and position from its safe top to avoid a second IME offset. */
    public static void resizeEditor(View content) {
        View host = content.getRootView();
        // DrawerLayout and non-edge-to-edge content can already have consumed
        // the bars. Pair the full decor height with its unconsumed insets.
        if (host.getTag(R.id.tabletActiveEditor) != null) {
            positionEditor(host, ViewCompat.getRootWindowInsets(host));
        }
    }

    static void positionEditor(View host, WindowInsetsCompat insets) {
        Editor editor = (Editor) host.getTag(R.id.tabletActiveEditor);
        if (editor == null || !editor.dialog.isShowing() || insets == null || host.getHeight() == 0) return;
        Window window = editor.dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        int gravity = editor.gravity;
        int y = editor.y;
        int height = WindowManager.LayoutParams.WRAP_CONTENT;
        Insets keyboard = insets.getInsets(WindowInsetsCompat.Type.ime());
        if (keyboard.bottom > 0) {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int available = host.getHeight() - bars.top - Math.max(keyboard.bottom, bars.bottom);
            if (available <= 0 || lp.width <= 0) return;
            View body = editor.dialog.findViewById(android.R.id.content);
            body.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST));
            height = Math.min(available, body.getMeasuredHeight());
            gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            // Match the IME's bottom placement for a sheet that already fits. Moving it
            // to the center at the same time as the IME can leave the decor reporting
            // the system's old position even after the sheet has visibly moved.
            int remaining = available - height;
            y = (editor.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM
                    ? Math.max(0, remaining - editor.y) : remaining / 2;
        }
        if (lp.y != y || lp.height != height || lp.gravity != gravity) {
            lp.y = y;
            lp.height = height;
            lp.gravity = gravity;
            window.setAttributes(lp);
        }
    }

    /** Limit rows in a ConstraintLayout without hard coding the available width. */
    static void constrain(View view, int widthDp) {
        ConstraintLayout.LayoutParams params = (ConstraintLayout.LayoutParams) view.getLayoutParams();
        params.width = 0;
        params.matchConstraintMaxWidth = Ink.dp(view.getContext(), widthDp);
        view.setLayoutParams(params);
    }

    /** A full-width host lets the page background and window insets reach the screen edges. */
    public static View center(View child, int widthDp) {
        Context c = child.getContext();
        if (!enabled(c)) return child;
        int limit = Ink.dp(c, widthDp);
        FrameLayout frame = new FrameLayout(c) {
            @Override protected void onMeasure(int width, int height) {
                int gutter = Math.max(0, (MeasureSpec.getSize(width) - limit) / 2);
                if (getPaddingLeft() != gutter) setPadding(gutter, 0, gutter, 0);
                super.onMeasure(width, height);
            }
        };
        frame.addView(child, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
        return frame;
    }
}
