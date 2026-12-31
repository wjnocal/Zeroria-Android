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
        more = Ink.text(host, TabletLayout.enabled(host) ? "更多筛选" : "更多", 14, Ink.ACCENT, true);
        more.setMinWidth(Ink.dp(host, 48));
        more.setContentDescription("更多筛选");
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
                    String label = item.getText().toString();
                    switch (label) {
                        case "全部": menu.add(0, label, item::performClick); break;
                        case "在读": menu.add(21, label, item::performClick); break;
                        case "已读完": menu.add(34, label, item::performClick); break;
                        case NovelFilters.UNREAD: menu.add(11, label, item::performClick); break;
                        case NovelFilters.NEW:
                            menu.add(6, label, "近 7 天加入书架", item::performClick); break;
                        case NovelFilters.LATER:
                            menu.add(24, label, "至少 30 天未续读", item::performClick); break;
                        case NovelFilters.UPDATED:
                            menu.add(9, label, "追加章节后未打开", item::performClick); break;
                        default: menu.add(18, label, item::performClick);
                    }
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
