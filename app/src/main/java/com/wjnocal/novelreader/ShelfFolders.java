package com.wjnocal.novelreader;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.FolderMetaDao;
import com.wjnocal.novelreader.data.FolderMetaEntity;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Shelf-specific metadata. Books retain their display names for older clients and backups. */
final class ShelfFolders {
    private ShelfFolders() {}

    // Keep existing novel keys. Scope only metadata, never the visible category.
    static String key(String name, boolean comics) {
        return comics ? "\u2063comic:" + name : name;
    }

    static List<FolderMetaEntity> load(AppDatabase database, List<BookEntity> books) {
        FolderMetaDao dao = database.folderMetaDao();
        List<FolderMetaEntity> rows = dao.getAll();
        if (rows.isEmpty()) return rows;

        Set<String> names = new HashSet<>();
        for (FolderMetaEntity row : rows) names.add(row.name);
        Set<String> novels = new HashSet<>(), legacy = new HashSet<>();
        for (BookEntity book : books) {
            if (book.category == null) continue;
            String name = book.category.trim();
            if (!book.isComic()) novels.add(name);
            else if (names.contains(name) && !names.contains(key(name, true))) legacy.add(name);
        }
        if (legacy.isEmpty()) return rows;

        // Pre-split builds shared one pin record. Preserve its ID on the original shelf,
        // and give the comic copy an independent ID only when both shelves used it.
        database.runInTransaction(() -> {
            for (String name : legacy) {
                FolderMetaEntity row = dao.getByName(name);
                if (row == null || dao.getByName(key(name, true)) != null) continue;
                if (novels.contains(name)) row.syncId = UUID.randomUUID().toString();
                else dao.deleteByName(name);
                row.name = key(name, true);
                dao.save(row);
            }
        });
        return dao.getAll();
    }

    // Return a tombstone only when the old metadata was dissolved or merged into an existing folder.
    static String move(AppDatabase database, String from, String to, boolean comics, long now) {
        if (from.equals(to)) return null;
        return database.runInTransaction(() -> {
            database.bookDao().renameCategory(from, to, now, comics);
            FolderMetaDao dao = database.folderMetaDao();
            String oldKey = key(from, comics);
            String newKey = key(to, comics);
            FolderMetaEntity old = dao.getByName(oldKey);
            String removed = old == null ? null : old.syncId;
            if (!"未分类".equals(to)) {
                FolderMetaEntity target = dao.getByName(newKey);
                if (target == null) target = old == null ? new FolderMetaEntity() : old;
                target.name = newKey;
                if (old != null) target.pinnedAt = Math.max(target.pinnedAt, old.pinnedAt);
                target.updatedAt = now;
                if (target.syncId.isEmpty()) target.syncId = UUID.randomUUID().toString();
                if (target.syncId.equals(removed)) removed = null;
                dao.save(target);
            }
            dao.deleteByName(oldKey);
            return removed;
        });
    }
}
