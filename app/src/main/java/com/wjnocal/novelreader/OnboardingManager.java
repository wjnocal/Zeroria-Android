package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;

/** Only the guide cursor is versioned. Real visits and checklist preferences survive replay. */
public final class OnboardingManager {
    private static final int VERSION = 2;
    private static final String VERSION_KEY = "tutorialVersion";
    private static final String CURSOR = "tutorialStep";
    public static final String DEMO = "com.wjnocal.novelreader.GUIDED_PREVIEW";

    private OnboardingManager() {}

    public enum Step {
        NAV("认识导航", "在「书架」继续阅读，去「发现」搜书，去「广场」看榜单。「足迹」记录阅读统计，「我的」可以管理账号和设置。", 0),
        BOOKS("导入书籍", "点小说书架右上角的「＋」，或到「我的 → 本机导入」选择 TXT 或 EPUB。导入后可离线阅读，进度、书签和笔记保存在本机。", 6),
        FIND("发现与广场", "在「发现」输入书名、作者、网址或番茄作品 ID，选择书源。也可以去「广场」逛起点和番茄榜单，点开作品查看详情。", 1),
        SVIP("番茄 SVIP", "我的 → 登录账号 → 番茄小说 → 去登录。\n在官网登录后点「完成」，所有番茄书共用登录状态。SVIP 可读取网页授权章节，登录后仍需手动选书下载。", 4),
        READ("阅读与下载", "在「发现」预览目录，选 TXT 或 EPUB。到「下载管理」查看进度、暂停或续传。\n轻触正文中间打开阅读菜单，长按文字可做标记和笔记。", 0),
        PROFILE("我的与同步", "在「我的」用 WebDAV 同步书架与进度，也能备份和恢复数据。删书后可能仍有临时副本，可到「清除缓存 → 清除在线章节缓存」单独清理。", 9),

        DISCOVER("发现 · 在线搜书", "知道书名或作者时，从这里搜索。"),
        PLAZA("广场 · 逛榜单", "还没想好读什么？这里有起点和番茄的热门作品。"),
        IMPORT("本机导入", "选择手机里的 TXT 或 EPUB，导入后到书架打开。"),
        SEARCH("输入你想找的书", "输入书名、作者、详情页网址或番茄作品 ID，再点「搜索」。"),
        SOURCES("选择书源", "可以同时搜索多个书源，也可以点「只搜番茄」。点开同名作品后再挑选版本。"),
        FORMAT("选择下载格式", "在目录预览中选择 TXT 或 EPUB，确认可读章节后再下载。这里仅演示格式选择。"),
        TASKS("查看下载任务", "在下载管理查看进度。出现「立即阅读」后，就能边下边读。"),
        SITES("切换榜单来源", "在起点中文网和番茄小说之间切换，右上角可选男频、女频。"),
        CHARTS("浏览全部榜单", "从这里挑选起点榜单。点开作品可在线搜书，番茄作品还可直接查看目录。"),
        ACCOUNT("管理番茄账号", "未登录时点「登录账号」。已启用网页登录后，到「账号管理 → 番茄小说」切换「仅用公开章节」。"),
        SYNC("WebDAV 同步", "配置自己的服务器，在多台设备间同步书架、阅读进度、书签和笔记。"),
        DOWNLOADS("我的 · 下载管理", "这里也能查看下载。原生下载可暂停并保留进度，再点「续传」继续。"),
        CACHE("清除缓存", "选择「清除在线章节缓存」释放临时空间。书架上的书和阅读进度会保留。"),
        MENU("轻触正文中间", "轻点正文中央即可显示阅读菜单，再点一次就能收起。"),
        CATALOG("目录", "打开目录，点章节标题跳转，也可以查看书签和笔记。阅读菜单里的「上一章」「下一章」可以快速切换章节。"),
        BOOKMARK("收藏这一页", "点「收藏」添加书签，再次点击可取消。长按正文选中文字，还可以标记或写评论。"),
        SETTINGS("设置阅读方式", "调整字号、行距、字体和纸张主题，选择左右翻页或上下滚动。"),

        // Alternative end of the tour when no text book is available.
        EMPTY("打开第一本书", "在「我的 → 本机导入」选择 TXT 或 EPUB，或从「发现」下载。第一次打开小说时，会继续介绍阅读菜单。");

        final String title, body;
        final int icon;

        Step(String title, String body) { this(title, body, -1); }
        Step(String title, String body, int icon) {
            this.title = title;
            this.body = body;
            this.icon = icon;
        }

        boolean welcome() { return icon >= 0; }
        public boolean reader() { return ordinal() >= MENU.ordinal() && ordinal() <= SETTINGS.ordinal(); }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("onboarding", Context.MODE_PRIVATE);
    }

    private static Step saved(Context context) {
        SharedPreferences p = prefs(context);
        if (p.getInt(VERSION_KEY, 0) < VERSION) return Step.NAV;
        String name = p.getString(CURSOR, null);
        if (name == null) return null;
        try { return Step.valueOf(name); }
        catch (IllegalArgumentException outdated) { return Step.NAV; }
    }

    // A deferred reader guide is only shown when the user opens a local text book.
    public static Step current(Context context) {
        return prefs(context).getBoolean("deferredReader", false) ? null : saved(context);
    }

    public static Step deferredReader(Context context) {
        if (!prefs(context).getBoolean("deferredReader", false)) return null;
        Step step = saved(context);
        return step != null && step.reader() ? step : null;
    }

    static void save(Context context, Step step, boolean deferred) {
        prefs(context).edit().putInt(VERSION_KEY, VERSION)
                .putString(CURSOR, step == null ? null : step.name())
                .putBoolean("deferredReader", deferred).apply();
    }

    static void recognizeUpgrade(SharedPreferences p,SharedPreferences.Editor e) {
        if(p.getInt(VERSION_KEY,0)<VERSION)e.putInt(VERSION_KEY,VERSION);
    }

    static void replay(Context context) {
        new ComicGuideProgress(context).replayFull();
        save(context, Step.NAV, false);
    }

    public static void markReaderOpened(Context context) {
        if (!hasOpenedReader(context)) prefs(context).edit().putBoolean("readerOpened", true).apply();
    }

    static boolean hasOpenedReader(Context context) {
        return prefs(context).getBoolean("readerOpened", prefs(context).getBoolean("readerDone", false));
    }

    static boolean hasVisitedOnlineSearch(Context context) {
        return prefs(context).getBoolean("onlineVisited", false);
    }

    static void markOnlineSearchVisited(Context context) {
        prefs(context).edit().putBoolean("onlineVisited", true).apply();
    }

    static boolean isChecklistDismissed(Context context) {
        return prefs(context).getBoolean("checklistDismissed", false);
    }

    static void dismissChecklist(Context context) {
        prefs(context).edit().putBoolean("checklistDismissed", true).apply();
    }
}
