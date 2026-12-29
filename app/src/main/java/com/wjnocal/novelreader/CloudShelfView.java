package com.wjnocal.novelreader;

import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.ui.BooksAdapter;

import org.json.JSONObject;

import java.io.File;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.wjnocal.novelreader.Ink.*;

/** One recycled row layout for the cloud catalogue, device picker and activity log. */
final class CloudShelfView extends ListAdapter<CloudShelfView.Entry, CloudShelfView.Holder> {
    static final class Entry {
        final JSONObject data;
        final String key, title, byline, detail, terms;
        final int symbol;
        final boolean warning;

        Entry(JSONObject data, String key, int symbol, String title, String byline, String detail, boolean warning) {
            this.data = data;
            this.key = key;
            this.symbol = symbol;
            this.title = title;
            this.byline = byline;
            this.detail = detail;
            this.warning = warning;
            terms = (title + " " + byline).toLowerCase(Locale.ROOT);
        }
    }

    interface Listener {
        void open(Entry item, boolean longPress);
    }

    private final Listener listener;
    private final Set<String> checked;
    private final ExecutorService covers = Executors.newSingleThreadExecutor();
    private boolean selecting;

    CloudShelfView(Set<String> checked, Listener listener) {
        // The same immutable Entry instances are reused when searching and reordering a snapshot.
        super(new DiffUtil.ItemCallback<Entry>() {
            @Override public boolean areItemsTheSame(@NonNull Entry a, @NonNull Entry b) {
                return a == b || (a.symbol == b.symbol && !a.key.isEmpty() && a.key.equals(b.key));
            }
            @Override public boolean areContentsTheSame(@NonNull Entry a, @NonNull Entry b) {
                return a.symbol == b.symbol && a.warning == b.warning
                        && a.title.equals(b.title) && a.byline.equals(b.byline) && a.detail.equals(b.detail)
                        && a.data.optLong("localId") == b.data.optLong("localId");
            }
        });
        this.checked = checked;
        this.listener = listener;
    }

    void updateSelection(boolean active) {
        selecting = active;
        notifyItemRangeChanged(0, getItemCount());
    }

    @Override @NonNull public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Holder holder = new Holder(parent.getContext());
        holder.itemView.setOnClickListener(v -> activate(holder, false));
        holder.itemView.setOnLongClickListener(v -> activate(holder, true));
        return holder;
    }

    private boolean activate(Holder holder, boolean longPress) {
        int position = holder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return false;
        listener.open(getItem(position), longPress);
        return true;
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        Entry entry = getItem(position);
        boolean newBook = entry != holder.bound;
        holder.bind(entry, selecting, checked.contains(entry.key));
        long localId = entry.data.optLong("localId");
        if (!newBook || localId <= 0 || holder.jacket.getVisibility() != View.VISIBLE || covers.isShutdown()) return;
        Context context = holder.itemView.getContext().getApplicationContext();
        covers.execute(() -> {
            if (holder.bound != entry) return;
            // Never interpret a path or URL in a remote record as a local file.
            try {
                BookEntity book = AppDatabase.getInstance(context).bookDao().getById(localId);
                if (book == null || TextUtils.isEmpty(book.coverPath) || holder.bound != entry) return;
                Bitmap image = BooksAdapter.decodeCoverBitmap(new File(book.coverPath), 256);
                if (image != null) holder.itemView.post(() -> {
                    if (holder.bound != entry || covers.isShutdown()) return;
                    holder.letter.setVisibility(View.GONE);
                    ComicUi.setCover(holder.cover, image, true);
                });
            } catch (RuntimeException ignored) {
                // Missing thumbnails do not block offline browsing.
            }
        });
    }

    @Override public void onViewRecycled(@NonNull Holder holder) {
        holder.bound = null;
        ComicUi.setCover(holder.cover, null, false);
    }

    void release() {
        covers.shutdownNow();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView title, byline, detail, letter;
        final ImageView badge, arrow, cover;
        final FrameLayout jacket;
        volatile Entry bound;

        Holder(Context context) {
            super(row(context));
            LinearLayout row = (LinearLayout) itemView;
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
            params.bottomMargin = dp(context, 8);
            row.setLayoutParams(params);
            row.setFocusable(true);
            row.setMinimumHeight(dp(context, 74));
            pad(row, 14, 12, 12, 12);
            ripple(row);
            badge = new ImageView(context);
            pad(badge, 9, 9, 9, 9);
            row.addView(badge, size(context, 40, 40));
            jacket = new FrameLayout(context);
            jacket.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            ShelfArt.round(jacket, 7);
            letter = text(context, "", 20, ACCENT, true);
            letter.setGravity(Gravity.CENTER);
            letter.setSingleLine(true);
            jacket.addView(letter);
            cover = new ImageView(context);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            jacket.addView(cover);
            row.addView(jacket, size(context, 44, 59));
            LinearLayout labels = column(context);
            pad(labels, 12, 0, 8, 0);
            title = text(context, "", 16, TEXT, true);
            byline = text(context, "", 13, MUTED, false);
            detail = text(context, "", 13, ACCENT, false);
            for (TextView label : new TextView[]{title, byline, detail}) {
                label.setMaxLines(label == title ? 2 : 1);
                label.setEllipsize(TextUtils.TruncateAt.END);
                if (label != title) pad(label, 0, 3, 0, 0);
                labels.addView(label);
            }
            row.addView(labels, flex());
            arrow = new ImageView(context);
            row.addView(arrow, size(context, 22, 22));
        }

        void bind(Entry entry, boolean selecting, boolean selected) {
            Context context = itemView.getContext();
            boolean active = selecting && selected;
            itemView.setSelected(active);
            itemView.setBackground(active ? shape(context, SOFT, 18) : card(context, 18));
            if (bound != entry) {
                bound = entry;
                boolean book = entry.symbol == 29 || entry.symbol == 34;
                badge.setVisibility(book ? View.GONE : View.VISIBLE);
                jacket.setVisibility(book ? View.VISIBLE : View.GONE);
                ComicUi.setCover(cover, null, false);
                if (book) {
                    String name = entry.title.trim();
                    letter.setText(name.isEmpty() ? "书" : name.substring(0, name.offsetByCodePoints(0, 1)));
                    letter.setVisibility(View.VISIBLE);
                } else {
                    badge.setBackground(shape(context, SOFT, 13));
                    badge.setImageDrawable(icon(context, entry.symbol, ACCENT, 22));
                }
            }
            arrow.setBackground(selecting ? (active ? shape(context, FILL, 11) : card(context, 11)) : null);
            arrow.setImageDrawable(selecting ? (active ? icon(context, 23, WHITE, 16) : null)
                    : icon(context, 20, MUTED, 16));
            pad(arrow, 3, 3, 3, 3);
            title.setText(entry.title);
            byline.setText(entry.byline);
            byline.setVisibility(entry.byline.isEmpty() ? View.GONE : View.VISIBLE);
            detail.setText(entry.detail);
            detail.setTextColor(entry.warning ? danger() : ACCENT);
            detail.setVisibility(entry.detail.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }
}
