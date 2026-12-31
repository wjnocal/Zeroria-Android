// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import com.wjnocal.novelreader.data.BookEntity;

import java.util.concurrent.TimeUnit;

/** These are views of local books. They never trigger a catalog request or change a category. */
final class NovelFilters {
    static final String NEW = "最近添加";
    static final String UNREAD = "未读";
    static final String UPDATED = "有更新";
    static final String LATER = "长期未读";
    static final String[] EXTRA = {UNREAD, UPDATED, NEW, LATER};

    private NovelFilters() {}

    static boolean matches(String name, BookEntity book, long now) {
        switch (name) {
            case UNREAD:
                return book.finishedAt == 0 && book.novelReadAt == 0;
            case UPDATED:
                return book.appendedChapters > 0;
            case NEW:
                return book.createdAt > 0 && book.createdAt >= now - TimeUnit.DAYS.toMillis(7);
            case LATER:
                return book.finishedAt == 0 && book.novelReadAt > 0
                        && book.novelReadAt <= now - TimeUnit.DAYS.toMillis(30);
            default:
                return false;
        }
    }

    static String empty(String name) {
        switch (name) {
            case UNREAD: return "还没有未读的小说";
            case NEW: return "近 7 天没有添加小说";
            case LATER: return "暂无 30 天未续读的小说";
            case UPDATED: return "暂无新增章节\n追加章节后，书籍会在这里保留到下次打开";
            default: return "这里暂时没有小说";
        }
    }
}
