package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wjnocal.novelreader.online.FanqieWeb;

import static com.wjnocal.novelreader.Ink.*;

/** Shared platform account controls for the profile and the book preview. */
final class PlatformAccounts {
    private PlatformAccounts() {}

    static String label(Activity host) {
        return FanqieWeb.enabled(host) ? "账号管理" : "登录账号";
    }

    static void show(Activity host, Runnable openFanqie, Runnable onDisabled) {
        boolean enabled = FanqieWeb.enabled(host);
        LinearLayout body = column(host);
        pad(body, 18, 10, 18, 12);
        Dialog dialog = sheet(host, body);
        LinearLayout header = row(host);
        header.addView(text(host, label(host), 23, TEXT, true), flex());
        TextView close = new TextView(host);
        tool(close, 8, "关闭");
        close.setElevation(0);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        body.addView(header);

        LinearLayout account = group(host, body);
        pad(account, 14, 14, 14, 14);
        LinearLayout line = row(host);
        line.addView(mark(host, "番", true));
        LinearLayout names = column(host);
        pad(names, 12, 0, 6, 0);
        names.addView(text(host, "番茄小说", 17, TEXT, true));
        names.addView(text(host, enabled ? "已启用网页登录" : "SVIP 网页阅读", 13, MUTED, false));
        line.addView(names, flex());
        TextView login = action(host, enabled ? "管理" : "去登录", true, v -> {
            dialog.dismiss();
            openFanqie.run();
        });
        login.setMinHeight(dp(host, 48));
        line.setOnClickListener(v -> login.performClick());
        if (host.getResources().getConfiguration().fontScale <= 1.25f) line.addView(login);
        account.addView(line);
        TextView hint = text(host, enabled
                ? "所有番茄小说共用网页登录状态。切换或退出账号请前往官网。"
                : "在番茄官网登录后点「完成」，所有番茄小说的目录、下载和查更都会使用该账号的阅读权限。", 14, MUTED, false);
        hint.setLineSpacing(dp(host, 3), 1);
        pad(hint, 0, 12, 0, enabled ? 12 : 0);
        account.addView(hint);
        if (login.getParent() == null) {
            LinearLayout.LayoutParams lp = size(host, -1, -2);
            lp.setMargins(0, dp(host, 10), 0, enabled ? dp(host, 10) : 0);
            account.addView(login, lp);
        }
        if (enabled) {
            account.addView(action(host, "仅用公开章节", false, v ->
                    new Ink.Prompt(host).setTitle("所有番茄小说切回公开章节？")
                            .setMessage("正在下载的授权章节可能会暂停。已下载内容保留，官网账号不会退出。")
                            .setPositiveButton("全部切换", (d, which) -> {
                                FanqieWeb.setEnabled(host, false);
                                dialog.dismiss();
                                onDisabled.run();
                            }).setNegativeButton("取消", null).show()));
        }

        LinearLayout upcoming = group(host, body);
        upcoming.addView(placeholder(host, "起", "起点中文网"));
        View divider = new View(host);
        divider.setBackgroundColor(LINE);
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1, 1);
        rule.setMargins(dp(host, 66), 0, dp(host, 14), 0);
        upcoming.addView(divider, rule);
        upcoming.addView(placeholder(host, "···", "其他平台"));
        dialog.show();
    }

    private static LinearLayout group(Activity host, LinearLayout parent) {
        LinearLayout group = column(host);
        group.setBackground(card(host, 18));
        LinearLayout.LayoutParams params = size(host, -1, -2);
        params.topMargin = dp(host, 14);
        parent.addView(group, params);
        return group;
    }

    private static LinearLayout placeholder(Activity host, String glyph, String title) {
        LinearLayout row = row(host);
        pad(row, 14, 12, 14, 12);
        row.addView(mark(host, glyph, false));
        TextView name = text(host, title, 16, TEXT, false);
        pad(name, 12, 0, 8, 0);
        row.addView(name, flex());
        row.addView(text(host, "开发中", 14, MUTED, false));
        row.setEnabled(false);
        return row;
    }

    private static TextView mark(Activity host, String glyph, boolean active) {
        TextView view = text(host, glyph, 18, active ? WHITE : MUTED, true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setLayoutParams(size(host, 44, 44));
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setBackground(shape(host, active ? 0xffdc4d2a : PAPER, 13));
        return view;
    }
}
