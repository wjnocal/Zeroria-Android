package com.wjnocal.novelreader.online;

import android.app.*;
import android.content.*;
import android.view.*;
import android.content.res.ColorStateList;
import androidx.appcompat.widget.SwitchCompat;
import android.widget.*;
import com.wjnocal.novelreader.Ink;

final class ReaderOptions {
    final SharedPreferences prefs;
    final Activity host;
    final String prefix;
    private final String sourceId;

    ReaderOptions(Activity a, long book, String sourceId) {
        this.sourceId = sourceId;
        host=a; prefs=ChapterCatalog.prefs(a); prefix="reader."+book+".";
    }
    boolean on(String key) { return prefs.getBoolean(prefix+key,false); }
    int value(String key) {return prefs.getInt(prefix+key,0);}
    int background(){return new int[]{0xff101014,0xfff7f6f2,Ink.PAPER}[value("paper")];}
    void apply() {
        Window window=host.getWindow();
        if (on("awake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp=window.getAttributes();
        lp.screenBrightness=value("light")==0?-1:Math.max(.03f,value("light")/100f);
        window.setAttributes(lp);
    }
    private LinearLayout section(LinearLayout parent, String name) {
        TextView heading = Ink.text(host, name, 14, Ink.MUTED, true);
        Ink.pad(heading, 6, 14, 6, 8);
        parent.addView(heading);
        LinearLayout group = Ink.column(host);
        group.setBackground(Ink.card(host, 18));
        Ink.pad(group, 0, 4, 0, 4);
        parent.addView(group);
        return group;
    }

    private void toggle(LinearLayout box, String key, String text) {
        SwitchCompat button = new SwitchCompat(host);
        button.setTextColor(Ink.TEXT);
        button.setTextSize(15);
        button.setText(text);
        int[][] checks = {new int[]{android.R.attr.state_checked}, new int[0]};
        button.setTrackTintList(new ColorStateList(checks, new int[]{Ink.FILL, Ink.LINE}));
        button.setThumbTintList(new ColorStateList(checks, new int[]{Ink.WHITE, Ink.MUTED}));
        button.setSwitchPadding(Ink.dp(host, 10));
        button.setMinHeight(Ink.dp(host, 50));
        button.setGravity(Gravity.CENTER_VERTICAL);
        Ink.pad(button, 14, 8, 12, 8);
        button.setChecked(on(key));
        button.setOnCheckedChangeListener((v, b) -> prefs.edit().putBoolean(prefix + key, b).apply());
        Ink.ripple(button);
        box.addView(button);
    }

    private void choice(LinearLayout box, String key, String heading, String... options) {
        LinearLayout row = Ink.row(host);
        row.setMinimumHeight(Ink.dp(host, 50));
        Ink.pad(row, 14, 8, 12, 8);
        row.addView(Ink.text(host, heading, 15, Ink.TEXT, false), Ink.flex());
        TextView choice = Ink.text(host, options[value(key)], 15, Ink.ACCENT, true);
        choice.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        choice.setCompoundDrawables(null, null, Ink.icon(host, 20, Ink.MUTED, 16), null);
        choice.setCompoundDrawablePadding(Ink.dp(host, 6));
        row.setOnClickListener(v -> Ink.alert(host).setTitle(heading)
                .setSingleChoiceItems(options, value(key), (dialog, index) -> {
                    prefs.edit().putInt(prefix + key, index).apply();
                    choice.setText(options[index]);
                    dialog.dismiss();
                }).show());
        Ink.ripple(row);
        row.addView(choice, Ink.flex());
        box.addView(row);
    }

    private String lightLabel(int n) {
        return n == 0 ? "跟随系统" : n + "%";
    }

    void show(Runnable done) {
        LinearLayout panel = Ink.column(host);
        Ink.pad(panel, 14, 6, 14, 4);
        Dialog sheet = Ink.sheetFrame(host, panel);
        LinearLayout header = Ink.row(host);
        Ink.pad(header, 4, 0, 0, 8);
        header.addView(Ink.text(host, "阅读设置", 22, Ink.TEXT, true), Ink.flex());
        header.addView(Ink.action(host, "完成", true, v -> sheet.dismiss()));
        panel.addView(header);

        ScrollView scroll = new ScrollView(host);
        LinearLayout body = Ink.column(host);
        scroll.addView(body);
        panel.addView(scroll, Ink.size(host, -1, -2));

        LinearLayout screen = Ink.column(host);
        screen.setBackground(Ink.card(host, 18));
        Ink.pad(screen, 0, 12, 0, 4);
        LinearLayout level = Ink.row(host);
        Ink.pad(level, 14, 0, 14, 0);
        level.addView(Ink.text(host, "亮度", 15, Ink.TEXT, false), Ink.flex());
        TextView current = Ink.text(host, lightLabel(value("light")), 15, Ink.ACCENT, true);
        level.addView(current);
        screen.addView(level);
        SeekBar light = new SeekBar(host);
        light.setContentDescription("亮度，最左侧跟随系统");
        light.setMax(100);
        light.setProgress(value("light"));
        light.setProgressTintList(ColorStateList.valueOf(Ink.ACCENT));
        light.setThumbTintList(ColorStateList.valueOf(Ink.ACCENT));
        light.setProgressBackgroundTintList(ColorStateList.valueOf(Ink.LINE));
        light.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar v) {}
            public void onStopTrackingTouch(SeekBar v) {}
            public void onProgressChanged(SeekBar v, int n, boolean user) {
                if (!user) return;
                current.setText(lightLabel(n));
                prefs.edit().putInt(prefix + "light", n).apply();
                apply();
            }
        });
        screen.addView(light, Ink.size(host, -1, 48));
        choice(screen, "paper", "背景", "深黑", "米白", "跟随主题");
        choice(screen, "orientation", "屏幕方向", "跟随系统", "横屏", "竖屏");
        toggle(screen, "awake", "阅读时保持屏幕常亮");
        body.addView(screen);

        LinearLayout image = section(body, "画面");
        choice(image, "fit", "单页缩放", "智能适应", "适应宽度", "适应高度", "原始比例");
        choice(image, "gap", "页间距", "无", "小", "中", "大");
        toggle(image, "crop", "裁剪白边");
        if (ComicSources.PIX.equals(sourceId)) {
            choice(image, "pixivQuality", "图片画质", "标准", "省流", "高清原图");
            toggle(image, "noAutoStrip", "关闭长图自动纵向阅读");
        } else if (ComicSources.DEX.equals(sourceId)) {
            toggle(image, "economy", "MangaDex 节流画质");
        }
        LinearLayout reading = section(body, "翻页与显示");
        choice(reading, "speed", "自动滚动", "关闭", "慢速", "中速", "快速");
        toggle(reading, "volume", "使用音量键翻页");
        toggle(reading, "cross", "滚动到底后继续下一话");
        toggle(reading, "clock", "显示时间和电量");
        toggle(reading, "noPage", "隐藏页码");
        sheet.setOnDismissListener(d -> {
            apply();
            done.run();
        });
        sheet.show();
    }
}
