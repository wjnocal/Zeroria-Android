package com.wjnocal.novelreader.ui;

import com.wjnocal.novelreader.ShelfArt;
import com.wjnocal.novelreader.TabletLayout;
import com.wjnocal.novelreader.Ink;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.BookEntity;
import com.google.android.material.card.MaterialCardView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class BooksAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    public static final int DISPLAY_GRID = 0;
    public static final int DISPLAY_LIST = 1;
    private static final int TYPE_BOOK_GRID = 0;
    private static final int TYPE_BOOK_LIST = 1;
    private static final int TYPE_FOLDER_LIST = 2;
    private static final int TYPE_ADD_BOOK = 3;
    private static final int TYPE_FOLDER_GRID = 4;
    private static final int GRID_COVER_PX = 768;

    public interface Listener {
        void onBookClick(BookEntity book);

        void onBookLongClick(BookEntity book, View anchor);

        void onFolderClick(String folderName);

        void onFolderLongClick(String folderName, View anchor);

        void onAddToFolderClick(String folderName);
    }

    public static class FolderItem {
        public final String name;
        public final List<BookEntity> books;
        public final long pinnedAt;
        public final long updatedAt;

        public FolderItem(String name, List<BookEntity> books, long pinnedAt, long updatedAt) {
            this.name = name;
            this.books = books;
            this.pinnedAt = pinnedAt;
            this.updatedAt = updatedAt;
        }
    }

    public static class AddBookItem {
        public final String folderName;

        public AddBookItem(String folderName) {
            this.folderName = folderName;
        }
    }

    private final Listener listener;
    private static final Object DECORATION = new Object();
    private final RowList<Object> items = new RowList<>(this, BooksAdapter::snapshot);
    private final Set<Long> selectedBookIds = new HashSet<>();
    private boolean selectionMode;
    private int displayMode = DISPLAY_GRID;
    private boolean compactGrid;
    private int jacketStyle = BookJacket.MIXED;
    private boolean fitNovelGrid;

    public void configureJackets(int style, boolean fit) {
        if (jacketStyle == style && fitNovelGrid == fit) return;
        jacketStyle = style;
        fitNovelGrid = fit;
        if (!items.isEmpty()) notifyItemRangeChanged(0, items.size());
    }
    private int initialCoverCount;
    private final ShelfCoverLoader.FirstScreen initialCovers = new ShelfCoverLoader.FirstScreen();
    private long highlightedBookId = -1L;

    public BooksAdapter(Listener listener) {
        this.listener = listener;
    }

    // Called by the shelf loader off the UI thread. A restored cover can replace
    // a file without changing its path, and local content can disappear externally.
    public static void readFileState(BookEntity book) {
        book.shelfFileMissing = isFileMissing(book);
        book.coverModifiedAt = book.coverPath == null || book.coverPath.isEmpty()
                ? 0 : new File(book.coverPath).lastModified();
    }

    private static RowList.State snapshot(Object item) {
        if (item instanceof FolderItem) {
            FolderItem folder = (FolderItem) item;
            List<Object> preview = new ArrayList<>();
            for (int i = 0; i < Math.min(3, folder.books.size()); i++) {
                BookEntity book = folder.books.get(i);
                preview.add(book.title);
                preview.add(book.coverPath);
                preview.add(book.coverModifiedAt);
            }
            return new RowList.State("folder:" + folder.name, folder.pinnedAt, folder.updatedAt,
                    formatRelativeTime(folder.updatedAt), folder.books.size(), preview);
        }
        if (item instanceof AddBookItem) {
            return new RowList.State("add:" + ((AddBookItem) item).folderName);
        }
        BookEntity book = (BookEntity) item;
        return new RowList.State(book.id, book.title, book.author, book.fileType, book.description,
                book.coverPath, book.coverModifiedAt, book.shelfFileMissing, book.totalChapters,
                book.currentChapterIndex, book.currentPageIndex, book.scrollY, book.finishedAt,
                book.pinnedAt, book.unread, book.remoteChapterLabel, book.latestComic,
                book.offlineComic, book.novelReadAt > 0, book.appendedChapters, book.chapterProgressPercent(),
                formatRelativeTime(book.isComic() ? book.updatedAt : book.novelReadAt));
    }

    public void submitBooks(List<BookEntity> books) {
        submitShelfItems(books);
    }

    public void submitShelfItems(List<?> newItems) {
        if (!selectedBookIds.isEmpty()) {
            Set<Long> visible = new HashSet<>();
            for (Object item : newItems) {
                if (item instanceof BookEntity) visible.add(((BookEntity) item).id);
            }
            selectedBookIds.retainAll(visible);
        }
        // Overlap initial image loading with header layout. Warming on a
        // folder transition only benefits the smaller phone grid.
        if (displayMode == DISPLAY_GRID && (items.isEmpty() || (compactGrid && items.get(0) instanceof FolderItem))) {
            initialCovers.warm(newItems, GRID_COVER_PX, initialCoverCount);
        } else {
            initialCovers.cancel();
        }
        items.submit(newItems);
    }

    public void setDisplayMode(int displayMode) {
        if (this.displayMode == displayMode) return;
        initialCovers.cancel();
        this.displayMode = displayMode;
        // A grid/list switch changes the view type of every book and folder.
        if (!items.isEmpty()) notifyItemRangeChanged(0, items.size());
    }

    public void setSelectionMode(boolean selectionMode) {
        if (this.selectionMode == selectionMode && (selectionMode || selectedBookIds.isEmpty())) return;
        this.selectionMode = selectionMode;
        // List rows also show/hide their overflow button when entering selection mode.
        if (displayMode == DISPLAY_LIST) {
            if (!selectionMode) selectedBookIds.clear();
            if (!items.isEmpty()) notifyItemRangeChanged(0, items.size(), DECORATION);
        } else if (!selectionMode && !selectedBookIds.isEmpty()) {
            Set<Long> previous = new HashSet<>(selectedBookIds);
            selectedBookIds.clear();
            for (int i = 0; i < items.size(); i++) {
                Object item = items.get(i);
                if (item instanceof BookEntity && previous.contains(((BookEntity) item).id)) {
                    notifyItemChanged(i, DECORATION);
                }
            }
        }
    }

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public void setBookSelected(BookEntity book, boolean selected) {
        boolean changed = selected ? selectedBookIds.add(book.id) : selectedBookIds.remove(book.id);
        if (changed) refreshDecoration(book.id);
    }

    public void toggleBookSelected(BookEntity book) {
        setBookSelected(book, !selectedBookIds.contains(book.id));
    }

    private void refreshDecoration(long id) {
        int position = findPositionById(id);
        if (position != RecyclerView.NO_POSITION) notifyItemChanged(position, DECORATION);
    }

    public long[] selectedIds() {
        long[] ids = new long[selectedBookIds.size()];
        int index = 0;
        for (long id : selectedBookIds) ids[index++] = id;
        return ids;
    }

    /** Restore only once, before submitting the first non-placeholder shelf. The submit
     * operation intersects these IDs with the new rows, even if a book vanished or moved. */
    public void restoreSelection(long[] ids) {
        selectedBookIds.clear();
        for (long id : ids) selectedBookIds.add(id);
        selectionMode = !selectedBookIds.isEmpty();
    }

    public int getSelectedCount() {
        return selectedBookIds.size();
    }

    public List<BookEntity> getSelectedBooks() {
        List<BookEntity> selectedBooks = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof BookEntity) {
                BookEntity book = (BookEntity) item;
                if (selectedBookIds.contains(book.id)) {
                    selectedBooks.add(book);
                }
            }
        }
        return selectedBooks;
    }

    /** Stable across reordering, column changes and independent comic/novel filters. */
    public String rowKey(int position) {
        if (position < 0 || position >= items.size()) return "";
        Object item = items.get(position);
        if (item instanceof FolderItem) return "folder:" + ((FolderItem) item).name;
        if (item instanceof AddBookItem) return "add:" + ((AddBookItem) item).folderName;
        return "book:" + ((BookEntity) item).id;
    }

    public int positionOf(String key) {
        for (int i = 0; i < items.size(); i++) {
            if (rowKey(i).equals(key)) return i;
        }
        return RecyclerView.NO_POSITION;
    }

    public int findPositionById(long bookId) {
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            if (item instanceof BookEntity && ((BookEntity) item).id == bookId) {
                return i;
            }
        }
        return RecyclerView.NO_POSITION;
    }

    public boolean isFolderPosition(int position) {
        return position >= 0 && position < items.size() && items.get(position) instanceof FolderItem;
    }

    public void setHighlight(long bookId, boolean highlightOn) {
        long previous = highlightedBookId;
        highlightedBookId = highlightOn ? bookId : -1L;
        if (highlightedBookId == previous) return;
        if (previous >= 0) refreshDecoration(previous);
        if (highlightedBookId >= 0) refreshDecoration(highlightedBookId);
    }

    public void clearHighlight() {
        setHighlight(-1L, false);
    }

    @Override
    public int getItemViewType(int position) {
        Object item = items.get(position);
        if (item instanceof FolderItem) {
            return displayMode == DISPLAY_LIST ? TYPE_FOLDER_LIST : TYPE_FOLDER_GRID;
        }
        if (item instanceof AddBookItem) {
            return TYPE_ADD_BOOK;
        }
        return displayMode == DISPLAY_LIST ? TYPE_BOOK_LIST : TYPE_BOOK_GRID;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_FOLDER_GRID) {
            View view = inflater.inflate(R.layout.item_folder_grid, parent, false);
            return new FolderGridViewHolder(view);
        }
        if (viewType == TYPE_FOLDER_LIST) {
            View view = inflater.inflate(R.layout.item_folder, parent, false);
            return new FolderViewHolder(view);
        }
        if (viewType == TYPE_ADD_BOOK) {
            View view = inflater.inflate(R.layout.item_add_book, parent, false);
            return new AddBookViewHolder(view);
        }
        int layoutRes = viewType == TYPE_BOOK_LIST ? R.layout.item_book_list : R.layout.item_book;
        View view = inflater.inflate(layoutRes, parent, false);
        return new BookViewHolder(view,(RecyclerView)parent);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                 @NonNull List<Object> payloads) {
        if (payloads.contains(DECORATION)) {
            if (holder instanceof BookViewHolder) {
                bindDecoration((BookViewHolder) holder, (BookEntity) items.get(position));
            }
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Object item = items.get(position);
        if (item instanceof FolderItem) {
            if (holder instanceof FolderGridViewHolder) {
                bindFolderGrid((FolderGridViewHolder) holder, (FolderItem) item);
            } else {
                bindFolder((FolderViewHolder) holder, (FolderItem) item);
            }
        } else if (item instanceof AddBookItem) {
            bindAddBook((AddBookViewHolder) holder, (AddBookItem) item);
        } else {
            bindBook((BookViewHolder) holder, (BookEntity) item);
        }
    }

    @Override public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        // Reuse a screen of grid cells when returning from a folder. The pool
        // grows only on demand and onViewRecycled releases the cover bitmaps.
        compactGrid = !TabletLayout.enabled(recyclerView.getContext());
        android.content.res.Configuration config = recyclerView.getResources().getConfiguration();
        initialCoverCount = compactGrid ? 6 : tabletPreviewLimit(config.screenWidthDp, config.screenHeightDp);
        int cells = compactGrid ? 9 : 24;
        recyclerView.getRecycledViewPool().setMaxRecycledViews(TYPE_BOOK_GRID, cells);
    }

    // At attachment the grid has no measured size yet. Estimate from its
    // 180 dp column pitch and 300 dp rows, reserving space for the controls.
    static int tabletPreviewLimit(int widthDp, int heightDp) {
        int columns = Math.max(2, (widthDp + 179) / 180);
        int rows = Math.max(1, (heightDp - 220 + 299) / 300);
        return Math.min(24, rows * columns);
    }

    @Override public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        initialCovers.cancel();
        initialCoverCount = 0;
        super.onDetachedFromRecyclerView(recyclerView);
    }

    @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof BookViewHolder) {
            releaseCover(((BookViewHolder) holder).coverImage);
        } else if (holder instanceof FolderGridViewHolder) {
            FolderGridViewHolder grid = (FolderGridViewHolder) holder;
            releaseCover(grid.stackFrontImage);
            releaseCover(grid.stackMidImage);
            releaseCover(grid.stackBackImage);
        } else if (holder instanceof FolderViewHolder) {
            FolderViewHolder list = (FolderViewHolder) holder;
            releaseCover(list.stackFrontImage);
            releaseCover(list.stackMidImage);
            releaseCover(list.stackBackImage);
        }
        super.onViewRecycled(holder);
    }

    private static void releaseCover(ImageView image) {
        if (image == null) return;
        ShelfCoverLoader.cancel(image);
        image.setImageDrawable(null);
    }

    private void bindFolderGrid(FolderGridViewHolder holder, FolderItem folder) {
        holder.title.setText(folder.name);
        holder.count.setText(holder.itemView.getContext().getString(R.string.shelf_book_count, folder.books.size()));
        holder.pinnedIndicator.setVisibility(folder.pinnedAt > 0 ? View.VISIBLE : View.GONE);
        holder.card.setCardBackgroundColor(0x00000000);
        holder.card.setStrokeColor(Ink.LINE);
        holder.card.setStrokeWidth(1);
        if (holder.coverBox instanceof ShelfCover) ((ShelfCover) holder.coverBox).setFit(fitNovelGrid);
        holder.coverBox.setBackground(ShelfArt.folderBack(holder.itemView.getContext()));
        holder.coverBox.setClipToOutline(true);
        holder.pocketFlap.setBackground(ShelfArt.folderPocket(holder.itemView.getContext()));

        bindFolderStackSlot(holder.stackFront, holder.stackFrontImage, holder.stackFrontTitle, folder.books, 0, 6);
        bindFolderStackSlot(holder.stackMid, holder.stackMidImage, null, folder.books, 1, 5);
        bindFolderStackSlot(holder.stackBack, holder.stackBackImage, null, folder.books, 2, 5);

        holder.itemView.setOnClickListener(v -> listener.onFolderClick(folder.name));
        holder.itemView.setOnLongClickListener(v -> {
            listener.onFolderLongClick(folder.name, holder.itemView);
            return true;
        });
        if (holder.moreButton != null) {
            holder.moreButton.setOnClickListener(v -> listener.onFolderLongClick(folder.name, holder.itemView));
        }
    }

    private void bindFolder(FolderViewHolder holder, FolderItem folder) {
        holder.title.setText(folder.name);
        holder.count.setText(holder.itemView.getContext().getString(R.string.shelf_book_count, folder.books.size()));
        String rel = formatRelativeTime(folder.updatedAt);
        String summary = folderSummary(folder.books);
        holder.summary.setText(rel.isEmpty() ? summary : (rel + " · " + summary));
        holder.pinnedIndicator.setVisibility(folder.pinnedAt > 0 ? View.VISIBLE : View.GONE);
        holder.card.setCardBackgroundColor(0x00000000);
        holder.card.setStrokeWidth(0);
        holder.coverBox.setBackground(ShelfArt.folderBack(holder.itemView.getContext(), 6f));
        holder.coverBox.setClipToOutline(true);
        holder.pocketFlap.setBackground(ShelfArt.folderPocket(holder.itemView.getContext(), false));

        bindFolderStackSlot(holder.stackFront, holder.stackFrontImage, holder.stackFrontTitle, folder.books, 0, 4);
        bindFolderStackSlot(holder.stackMid, holder.stackMidImage, null, folder.books, 1, 4);
        bindFolderStackSlot(holder.stackBack, holder.stackBackImage, null, folder.books, 2, 4);

        holder.itemView.setOnClickListener(v -> listener.onFolderClick(folder.name));
        holder.itemView.setOnLongClickListener(v -> {
            listener.onFolderLongClick(folder.name, holder.itemView);
            return true;
        });
        if (holder.moreButton != null) {
            holder.moreButton.setBackground(ShelfArt.moreDots(holder.itemView.getContext()));
            holder.moreButton.setOnClickListener(v -> listener.onFolderLongClick(folder.name, holder.itemView));
        }
    }

    private void bindAddBook(AddBookViewHolder holder, AddBookItem item) {
        boolean isList = displayMode == DISPLAY_LIST;
        holder.card.setCardBackgroundColor(Ink.SOFT);
        holder.card.setStrokeColor(Ink.LINE);
        holder.card.setStrokeWidth(1);
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) holder.card.getLayoutParams();
        if (lp != null) {
            int side = Ink.dp(holder.itemView.getContext(), 6);
            int bottom = Ink.dp(holder.itemView.getContext(), isList ? 12 : 17);
            lp.setMarginStart(side);
            lp.setMarginEnd(side);
            lp.bottomMargin = bottom;
            holder.card.setLayoutParams(lp);
        }
        if (holder.box != null) {
            ViewGroup.LayoutParams boxLp = holder.box.getLayoutParams();
            if (holder.box instanceof ShelfCover) {
                ((ShelfCover) holder.box).setGrid(!isList);
                ((ShelfCover) holder.box).setFit(fitNovelGrid);
            }
            boxLp.height = Ink.dp(holder.itemView.getContext(), isList ? 76 : 142);
            holder.box.setLayoutParams(boxLp);
        }
        if (holder.plus != null) {
            holder.plus.setTextColor(Ink.MUTED);
        }
        holder.itemView.setOnClickListener(v -> listener.onAddToFolderClick(item.folderName));
        holder.itemView.setOnLongClickListener(v -> true);
    }

    private void bindBook(BookViewHolder holder, BookEntity book) {
        holder.coverBox.setTransitionName(com.wjnocal.novelreader.ReaderMotion.coverName(book.id));
        holder.title.setText(book.title);
        int chapterNumber = book.totalChapters == 0 ? 0 : Math.min(book.currentChapterIndex + 1, book.totalChapters);
        int progressPercent = book.chapterProgressPercent();
        boolean missing = book.shelfFileMissing;
        if (missing && holder.statusBadge.getVisibility() != View.VISIBLE) {
            holder.statusBadge.setText("缺失");
            holder.statusBadge.setBackground(Ink.shape(holder.itemView.getContext(), 0xff94372f, 9));
        }
        holder.statusBadge.setVisibility(missing ? View.VISIBLE : View.GONE);
        boolean isList = displayMode == DISPLAY_LIST;
        if (isList) {
            bindBookCover(holder, book, true);
            holder.meta.setText(buildListMeta(book, chapterNumber, progressPercent));
            holder.progress.setText(buildListDescription(book, chapterNumber));
            if (holder.moreButton != null) {
                holder.moreButton.setBackground(ShelfArt.moreDots(holder.itemView.getContext()));
                holder.moreButton.setOnClickListener(v -> {
                    BookEntity current = currentBook(holder);
                    if (current == null) return;
                    if (selectionMode) {
                        listener.onBookClick(current);
                    } else {
                        listener.onBookLongClick(current, current.isComic() ? v : holder.itemView);
                    }
                });
            }
        } else {
            bindBookCover(holder, book, false);
            if (holder.meta.length() != 0) holder.meta.setText("");
            holder.progress.setText(book.appendedChapters > 0 ? "新增 " + book.appendedChapters + " 章"
                    : book.finishedAt > 0 ? "已读完" : book.isComic() ? book.comicPosition()
                    : book.novelReadAt == 0 ? "未读" : "已读 " + progressPercent + "%");
        }
        bindDecoration(holder, book);
        holder.itemView.setOnClickListener(v -> {
            BookEntity current = currentBook(holder);
            if (current != null) listener.onBookClick(current);
        });
        holder.itemView.setOnLongClickListener(v -> {
            BookEntity current = currentBook(holder);
            if (current == null) return false;
            listener.onBookLongClick(current, holder.itemView);
            return true;
        });
    }

    // An unchanged row may now correspond to a new Room instance with newer sync fields.
    private BookEntity currentBook(BookViewHolder holder) {
        int position = holder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return null;
        Object current = items.get(position);
        return current instanceof BookEntity ? (BookEntity) current : null;
    }

    private void bindDecoration(BookViewHolder holder, BookEntity book) {
        boolean isList = displayMode == DISPLAY_LIST;
        if (holder.moreButton != null) {
            holder.moreButton.setVisibility(selectionMode ? View.INVISIBLE : View.VISIBLE);
        }
        boolean selected = selectedBookIds.contains(book.id);
        boolean highlighted = highlightedBookId == book.id;
        holder.pinnedIndicator.setVisibility(book.pinnedAt > 0 ? View.VISIBLE : View.GONE);
        holder.card.setCardBackgroundColor(selected || highlighted ? Ink.SOFT : isList ? Ink.SURFACE : 0);
        holder.card.setStrokeColor(selected || highlighted ? Ink.ACCENT : Ink.LINE);
        holder.card.setStrokeWidth(Ink.dp(holder.itemView.getContext(),
                highlighted ? 2.5f : selected ? 2 : isList ? .6f : 0));
        holder.itemView.setSelected(selected);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String folderSummary(List<BookEntity> books) {
        if (books.isEmpty()) {
            return "暂无书籍";
        }
        StringBuilder builder = new StringBuilder();
        int count = Math.min(3, books.size());
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                builder.append("、");
            }
            builder.append(books.get(i).title);
        }
        if (books.size() > count) {
            builder.append("等");
        }
        return builder.toString();
    }

    private static String shortFolderName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "分组";
        }
        String clean = name.trim();
        return clean.length() <= 3 ? clean : clean.substring(0, 3);
    }

    public static Bitmap decodeCoverBitmap(File coverFile, int maxPx) {
        return ShelfCoverLoader.decode(coverFile, maxPx);
    }

    private static String buildListMeta(BookEntity book, int chapterNumber, int progressPercent) {
        String author = book.author == null ? "" : book.author.trim();
        if (book.isComic()) {
            String type = book.isRemoteManga() ? "在线漫画" : "EPUB 漫画";
            return type + " · " + (book.finishedAt > 0 ? "已读完" : book.comicPosition()+(book.latestComic.isEmpty()?"":" · 最新 "+book.latestComic));
        }
        String progressPart;
        if (book.appendedChapters > 0) {
            progressPart = "新增 " + book.appendedChapters + " 章";
        } else if (book.finishedAt > 0) {
            progressPart = "已读完";
        } else if (book.totalChapters > 0) {
            boolean untouched = book.novelReadAt == 0;
            if (untouched) {
                progressPart = book.totalChapters + "章未读";
            } else {
                int unread = Math.max(0, book.totalChapters - chapterNumber);
                progressPart = unread > 0
                        ? (unread + "章未读 · 已读" + progressPercent + "%")
                        : ("已读 " + progressPercent + "%");
            }
        } else {
            progressPart = safeUpper(book.fileType);
        }
        return author.isEmpty() ? progressPart : (author + " · " + progressPart);
    }

    private static String buildListDescription(BookEntity book, int chapterNumber) {
        String desc = cleanDescription(book.description);
        if (!desc.isEmpty()) {
            return desc;
        }
        if (book.isComic()) return "共 " + book.totalChapters + (book.isRemoteManga() ? " 话" : " 页");
        String rel = book.novelReadAt == 0 ? "" : formatRelativeTime(book.novelReadAt);
        String progressInfo;
        if (book.totalChapters > 0) {
            boolean untouched = book.novelReadAt == 0;
            progressInfo = untouched
                    ? ("共 " + book.totalChapters + " 章")
                    : ("读至第 " + chapterNumber + "/" + book.totalChapters + " 章");
        } else {
            String type = safeUpper(book.fileType);
            progressInfo = type.isEmpty() ? "本地书籍" : (type + " 书籍");
        }
        return rel.isEmpty() ? progressInfo : (rel + " · " + progressInfo);
    }

    private static String cleanDescription(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        return raw.replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String formatRelativeTime(long timestamp) {
        if (timestamp <= 0L) {
            return "";
        }
        long diff = Math.max(0L, System.currentTimeMillis() - timestamp);
        long minutes = diff / 60_000L;
        if (minutes < 1L) {
            return "刚刚";
        }
        if (minutes < 60L) {
            return minutes + "分钟前";
        }
        long hours = minutes / 60L;
        if (hours < 24L) {
            return hours + "小时前";
        }
        long days = hours / 24L;
        if (days < 30L) {
            return days + "天前";
        }
        long months = days / 30L;
        if (months < 12L) {
            return months + "个月前";
        }
        return (days / 365L) + "年前";
    }

    private static void resizeCover(View cover, RecyclerView list) {
        if (!(list.getLayoutManager() instanceof androidx.recyclerview.widget.GridLayoutManager)) return;
        int cols=((androidx.recyclerview.widget.GridLayoutManager)list.getLayoutManager()).getSpanCount();
        int w=(list.getMeasuredWidth()-list.getPaddingLeft()-list.getPaddingRight())/cols-Ink.dp(list.getContext(),14);
        if (w>0) cover.getLayoutParams().height=Math.round(w*4f/3f);
    }

    private void bindBookCover(BookViewHolder holder, BookEntity book, boolean compact) {
        View coverBox = holder.coverBox;
        if (coverBox != null) {
            int radius = book.isComic() ? 11 : compact ? 6 : 8;
            if (holder.radius != radius || holder.coverColor != Ink.SOFT) {
                ShelfArt.round(coverBox, radius);
                holder.radius = radius;
                holder.coverColor = Ink.SOFT;
            }
            if (coverBox instanceof ShelfCover) ((ShelfCover) coverBox).setFit(fitNovelGrid);
            if (!compact && coverBox instanceof ShelfCover && ((ShelfCover) coverBox).isTablet()) {
                ((ShelfCover) coverBox).setComic(book.isComic());
                holder.coverImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
                holder.coverImage.setBackgroundColor(Ink.SOFT);
                holder.title.setMinLines(2);
            } else if (!compact) {
                if (book.isComic()) resizeCover(coverBox,holder.shelf);
                else coverBox.getLayoutParams().height=Ink.dp(coverBox.getContext(),142);
            }
            if (coverBox instanceof FrameLayout) holder.bindBadges((FrameLayout) coverBox, book);
        }
        holder.coverImage.setVisibility(View.VISIBLE);
        if (!ShelfCoverLoader.bind(holder.coverImage, holder.coverTitle, book, compact ? 512 : GRID_COVER_PX, initialCovers)) {
            holder.coverTitle.setTextColor(BookJacket.display(holder.coverImage, book.title,
                    book.isComic() ? BookJacket.LANDSCAPE : jacketStyle));
            if (compact) {
                Ink.pad(holder.coverTitle, 4, 7, 4, 0);
            } else {
                Ink.pad(holder.coverTitle, 6, 12, 6, 0);
            }
            holder.coverTitle.setText(buildCoverTitle(book.title));
        }
    }

    private void bindFolderStackSlot(
            View slot,
            ImageView image,
            TextView titleView,
            List<BookEntity> books,
            int index,
            int radiusDp
    ) {
        if (slot == null || image == null) {
            return;
        }
        if (books == null || index >= books.size()) {
            slot.setVisibility(View.GONE);
            ShelfCoverLoader.cancel(image);
            image.setImageDrawable(null);
            if (titleView != null) {
                titleView.setText("");
            }
            return;
        }
        BookEntity book = books.get(index);
        slot.setVisibility(View.VISIBLE);
        slot.setBackground(Ink.shape(slot.getContext(), 0xFFF7F4EC, radiusDp));
        slot.setClipToOutline(true);
        if (!ShelfCoverLoader.bind(image, titleView, book, 512)) {
            int ink = BookJacket.display(image, book.title, book.isComic() ? BookJacket.LANDSCAPE : jacketStyle);
            if (titleView != null) {
                titleView.setTextColor(ink);
                titleView.setText(buildCoverTitle(book.title));
            }
        }
    }

    private static boolean isFileMissing(BookEntity book) {
        if (book.isRemoteManga()) return false;
        if (book.storageDirPath == null || book.storageDirPath.trim().isEmpty()) return book.totalChapters == 0;
        return !new File(book.storageDirPath).exists();
    }

    private static String buildCoverTitle(String title) {
        String clean = title == null ? "未命名" : title.trim();
        if (clean.isEmpty()) {
            clean = "未命名";
        }
        return clean.codePointCount(0, clean.length()) <= 18 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 18));
    }

    private static String safeUpper(String value) {
        return value == null ? "" : value.toUpperCase(Locale.US);
    }

    static class BookViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final TextView coverTitle;
        final TextView title;
        final TextView meta;
        final TextView progress;
        final View pinnedIndicator;
        final ImageView coverImage;
        final TextView statusBadge;
        final View moreButton;

        final RecyclerView shelf;
        final View coverBox;
        private int radius, coverColor;
        private TextView unread;
        private ImageView offline;

        BookViewHolder(@NonNull View itemView,RecyclerView shelf) {
            super(itemView);
            this.shelf=shelf;
            coverBox = itemView.findViewById(R.id.bookCover);
            card = (MaterialCardView) itemView;
            coverTitle = itemView.findViewById(R.id.bookCoverTitle);
            title = itemView.findViewById(R.id.bookTitle);
            meta = itemView.findViewById(R.id.bookMeta);
            progress = itemView.findViewById(R.id.bookProgress);
            pinnedIndicator = itemView.findViewById(R.id.pinnedIndicator);
            coverImage = itemView.findViewById(R.id.bookCoverImage);
            statusBadge = itemView.findViewById(R.id.bookStatusBadge);
            statusBadge.setVisibility(View.GONE);
            moreButton = itemView.findViewById(R.id.bookMore);
        }

        // The same holder can move between the novel and comic shelves.
        void bindBadges(FrameLayout frame, BookEntity book) {
            if (book.isComic() && book.unread > 0) {
                if (unread == null) {
                    unread = Ink.text(frame.getContext(), "", 11, android.graphics.Color.WHITE, true);
                    unread.setTag("comicUnread");
                    unread.setBackground(Ink.shape(frame.getContext(), Ink.FILL, 8));
                    Ink.pad(unread, 6, 3, 6, 3);
                    frame.addView(unread, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
                }
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) unread.getLayoutParams();
                int margin = book.pinnedAt > 0 ? Ink.dp(frame.getContext(), 32) : 0;
                if (lp.getMarginEnd() != margin) {
                    lp.setMarginEnd(margin);
                    unread.requestLayout();
                }
                unread.setText(book.unread > 99 ? "99+" : String.valueOf(book.unread));
                unread.setVisibility(View.VISIBLE);
            } else if (unread != null) {
                unread.setVisibility(View.GONE);
            }
            if (book.isComic() && (book.offlineComic || !book.isRemoteManga())) {
                if (offline == null) {
                    offline = new ImageView(frame.getContext());
                    offline.setTag("offline");
                    offline.setImageDrawable(Ink.icon(frame.getContext(), 17, Ink.WHITE, 14));
                    offline.setContentDescription("可离线阅读");
                    offline.setBackground(Ink.shape(frame.getContext(), 0xbe202027, 12));
                    Ink.pad(offline, 4, 4, 4, 4);
                    int d = Ink.dp(frame.getContext(), 22);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(d, d, Gravity.BOTTOM | Gravity.START);
                    lp.leftMargin = lp.bottomMargin = Ink.dp(frame.getContext(), 5);
                    frame.addView(offline, lp);
                }
                offline.setVisibility(View.VISIBLE);
            } else if (offline != null) {
                offline.setVisibility(View.GONE);
            }
        }
    }

    static class FolderViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final View coverBox;
        final View pocketFlap;
        final View moreButton;
        final View stackFront;
        final ImageView stackFrontImage;
        final TextView stackFrontTitle;
        final View stackMid;
        final ImageView stackMidImage;
        final View stackBack;
        final ImageView stackBackImage;
        final TextView title;
        final TextView count;
        final TextView summary;
        final ImageView pinnedIndicator;

        FolderViewHolder(@NonNull View itemView) {
            super(itemView);
            card = (MaterialCardView) itemView;
            coverBox = itemView.findViewById(R.id.folderCoverBox);
            pocketFlap = itemView.findViewById(R.id.folderPocketFlap);
            moreButton = itemView.findViewById(R.id.folderMore);
            stackFront = itemView.findViewById(R.id.folderStackFront);
            stackFrontImage = itemView.findViewById(R.id.folderStackFrontImage);
            stackFrontTitle = itemView.findViewById(R.id.folderStackFrontTitle);
            stackMid = itemView.findViewById(R.id.folderStackMid);
            stackMidImage = itemView.findViewById(R.id.folderStackMidImage);
            stackBack = itemView.findViewById(R.id.folderStackBack);
            stackBackImage = itemView.findViewById(R.id.folderStackBackImage);
            title = itemView.findViewById(R.id.folderTitle);
            count = itemView.findViewById(R.id.folderCount);
            summary = itemView.findViewById(R.id.folderSummary);
            pinnedIndicator = itemView.findViewById(R.id.folderPinnedIndicator);
        }
    }

    static class FolderGridViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final View coverBox;
        final View pocketFlap;
        final View moreButton;
        final View stackFront;
        final ImageView stackFrontImage;
        final TextView stackFrontTitle;
        final View stackMid;
        final ImageView stackMidImage;
        final View stackBack;
        final ImageView stackBackImage;
        final TextView title;
        final TextView count;
        final ImageView pinnedIndicator;

        FolderGridViewHolder(@NonNull View itemView) {
            super(itemView);
            card = (MaterialCardView) itemView;
            coverBox = itemView.findViewById(R.id.folderCoverBox);
            pocketFlap = itemView.findViewById(R.id.folderPocketFlap);
            moreButton = itemView.findViewById(R.id.folderMore);
            stackFront = itemView.findViewById(R.id.folderStackFront);
            stackFrontImage = itemView.findViewById(R.id.folderStackFrontImage);
            stackFrontTitle = itemView.findViewById(R.id.folderStackFrontTitle);
            stackMid = itemView.findViewById(R.id.folderStackMid);
            stackMidImage = itemView.findViewById(R.id.folderStackMidImage);
            stackBack = itemView.findViewById(R.id.folderStackBack);
            stackBackImage = itemView.findViewById(R.id.folderStackBackImage);
            title = itemView.findViewById(R.id.folderTitle);
            count = itemView.findViewById(R.id.folderCount);
            pinnedIndicator = itemView.findViewById(R.id.folderPinnedIndicator);
        }
    }

    static class AddBookViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final View box;
        final TextView plus;

        AddBookViewHolder(@NonNull View itemView) {
            super(itemView);
            card = (MaterialCardView) itemView;
            box = itemView.findViewById(R.id.addBookBox);
            plus = itemView.findViewById(R.id.addBookPlus);
        }
    }
}
