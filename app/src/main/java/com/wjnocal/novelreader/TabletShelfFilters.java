package com.wjnocal.novelreader;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Keep whole filter labels and the active selection visible as the pane narrows. */
final class TabletShelfFilters extends LinearLayout {
    final LinearLayout choices;
    private final TextView more;

    public TabletShelfFilters(Context host) {
        super(host);
        setGravity(Gravity.CENTER_VERTICAL);
        choices = Ink.row(host);
        addView(choices, new LayoutParams(-2, -2));
        more = Ink.text(host, "更多筛选", 14, Ink.ACCENT, true);
        more.setMinHeight(Ink.dp(host, 48));
        more.setGravity(Gravity.CENTER);
        Ink.pad(more, 10, 6, 10, 6);
        Ink.ripple(more);
        more.setOnClickListener(v -> {
            if (!(host instanceof Activity)) return;
            ComicUi.Menu menu = new ComicUi.Menu((Activity) host, "书架筛选");
            for (int i = 0; i < choices.getChildCount(); i++) {
                TextView item = (TextView) choices.getChildAt(i);
                if (item.getVisibility() == GONE) {
                    menu.add(18, item.getText().toString(), item::performClick);
                }
            }
            menu.show();
        });
        addView(more, new LayoutParams(-2, -2));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(widthSpec);
        int natural = 0;
        int selected = 0;
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < choices.getChildCount(); i++) {
            View item = choices.getChildAt(i);
            // Measure hidden items too, so a wider window restores the full row.
            item.measure(free, free);
            natural += item.getMeasuredWidth();
            if (item.isSelected()) selected += item.getMeasuredWidth();
        }
        more.measure(free, free);
        boolean overflow = natural > width;
        more.setVisibility(overflow ? VISIBLE : GONE);
        int available = width - (overflow ? more.getMeasuredWidth() : 0);
        boolean keepSelected = selected <= available;
        if (keepSelected) available -= selected;
        for (int i = 0; i < choices.getChildCount(); i++) {
            View item = choices.getChildAt(i);
            boolean reserved = item.isSelected() && keepSelected;
            boolean show = reserved || item.getMeasuredWidth() <= available;
            item.setVisibility(show ? VISIBLE : GONE);
            if (show && !reserved) available -= item.getMeasuredWidth();
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
