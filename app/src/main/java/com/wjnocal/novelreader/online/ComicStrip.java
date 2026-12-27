package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.ui.ReaderActions;
import com.wjnocal.novelreader.R;
import java.io.File;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

/** Only mounted pages keep decoded bitmaps. Keep the chosen page until scrolling, then track the viewport. */
final class ComicStrip extends RecyclerView {
    private final LinearLayoutManager layout;
    private final ExecutorService loaders = Executors.newFixedThreadPool(2);
    private final IntConsumer progress;
    private boolean touching, tap;
    private float downX, downY;
    private Runnable advance;
    private int last = NO_POSITION, requested = NO_POSITION;
    boolean crop;
    int gap;

    public ComicStrip(Context context) {
        this(context, null);
    }

    ComicStrip(Context context, IntConsumer progress) {
        super(context);
        this.progress=progress;
        layout=new LinearLayoutManager(context);
        setLayoutManager(layout);
        setItemViewCacheSize(1);
        setItemAnimator(null);
        addOnScrollListener(new OnScrollListener() {
            @Override public void onScrolled(RecyclerView v,int dx,int dy) {
                if (dy != 0) {
                    requested = NO_POSITION;
                    report();
                }
            }
        });
    }

    void setPageActions(Runnable toggle, Runnable advance) {
        this.advance = advance;
        setContentDescription(getResources().getString(R.string.accessible_comic_strip));
        ReaderActions.click(this, R.string.accessible_reader_controls, toggle);
    }

    boolean touching() { return touching; }

    @Override public boolean performClick() {
        return isEnabled() && ready() && super.performClick();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            touching = true;
            tap = getScrollState() == SCROLL_STATE_IDLE;
        }
        if (event.getPointerCount() > 1 || Math.abs(event.getX() - downX) >= Ink.dp(getContext(), 6)
                || Math.abs(event.getY() - downY) >= Ink.dp(getContext(), 6)) tap = false;
        boolean handled = super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touching = false;
            if (handled && action == MotionEvent.ACTION_UP) {
                if (tap && event.getEventTime() - event.getDownTime() < 300) performClick();
                else if (advance != null && downY - event.getY() > Ink.dp(getContext(), 60)
                        && !canScrollVertically(1)) post(advance);
            }
            tap = false;
        }
        return handled;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed,l,t,r,b);
        // Resizing a decoded row may not change the set of visible positions.
        report();
    }

    void clear() {
        if (advance != null) removeCallbacks(advance);
        touching = tap = false;
        setAdapter(null);
        last = requested = NO_POSITION;
    }
    void release() { clear(); loaders.shutdownNow(); }
    void go(int index) {
        requested = index;
        layout.scrollToPositionWithOffset(index,0);
    }

    void display(ComicSource source,String key,String chapter,List<String> urls,int page) {
        clear();
        setAdapter(new Adapter<Row>() {
            @Override public int getItemCount() {return urls.size();}
            @Override public Row onCreateViewHolder(ViewGroup parent,int type) {
                return new Row(new FrameLayout(parent.getContext()));
            }
            @Override public void onViewRecycled(Row row) {row.cancel();}
            @Override public void onBindViewHolder(Row row,int index) {
                row.cancel();
                row.itemView.setPadding(0,0,0,gap);
                row.setHeight(Math.max(1,getWidth()*4/3));
                row.status.setText(getContext().getString(R.string.comic_page_loading, index + 1));
                row.status.setVisibility(VISIBLE);
                row.status.setOnClickListener(null);
                int version=row.version;
                row.job=loaders.submit(()->{
                    try {
                        File f=ComicImages.page(getContext(),source,key,chapter,index,urls.get(index));
                        Bitmap b=ComicPages.decode(f,3000000,crop);
                        post(()->{
                            if (row.version!=version || getAdapter()!=this) { b.recycle(); return; }
                            row.image.setImageBitmap(b);
                            row.setHeight(Math.max(1,Math.round((float)getWidth()*b.getHeight()/b.getWidth())+gap));
                            row.status.setVisibility(GONE);
                        });
                    } catch (Exception e) {
                        post(()->{
                            if (row.version!=version || getAdapter()!=this) return;
                            row.status.setText(getContext().getString(R.string.comic_page_retry, index + 1));
                            row.status.setOnClickListener(v->notifyItemChanged(index));
                        });
                    }
                });
            }
        });
        go(page);
    }

    boolean lastPageReady(int count) {
        if(count<1 || layout.findLastVisibleItemPosition()!=count-1)return false;
        View last=layout.findViewByPosition(count-1);
        return last!=null && ((Row)getChildViewHolder(last)).image.getDrawable()!=null;
    }

    private View currentRow() {
        if (getChildCount()==0 || getAdapter()==null) return null;
        // A whole chapter can be shorter than the screen. In that case the
        // center may be empty, and two different page selections can look alike.
        if (requested!=NO_POSITION) {
            View target=layout.findViewByPosition(requested);
            if (target!=null && target.getBottom()>0 && target.getTop()<getHeight()) return target;
        }
        View first=layout.findViewByPosition(0);
        if (first!=null && first.getTop()>=getPaddingTop()) return first;
        View end=layout.findViewByPosition(getAdapter().getItemCount()-1);
        if (end!=null && end.getBottom()<=getHeight()-getPaddingBottom()) return end;
        return findChildViewUnder(getWidth()/2f,getHeight()/2f);
    }

    private int loadedPosition() {
        View row=currentRow();
        if (row==null || ((Row)getChildViewHolder(row)).image.getDrawable()==null) return NO_POSITION;
        return getChildAdapterPosition(row);
    }

    boolean ready() { return loadedPosition()!=NO_POSITION; }

    private void report() {
        int pos=loadedPosition();
        if (pos!=NO_POSITION && pos!=last) {
            last=pos;
            if (progress != null) progress.accept(pos);
        }
    }

    static final class Row extends ViewHolder {
        final ImageView image;
        final TextView status;
        int version;
        Future<?> job;
        Row(FrameLayout root) {
            super(root);
            image=new ImageView(root.getContext());
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(image,new FrameLayout.LayoutParams(-1,-1));
            status=Ink.text(root.getContext(),"",15,Color.WHITE,false);
            status.setGravity(Gravity.CENTER);
            status.setBackgroundColor(0x9f181822);
            root.addView(status,new FrameLayout.LayoutParams(-1,-1));
        }
        void cancel() {
            version++;
            if (job!=null) job.cancel(true);
            image.setImageDrawable(null);
        }
        void setHeight(int height) {
            // RecyclerView stores its ViewHolder in these layout params after binding.
            ViewGroup.LayoutParams params=itemView.getLayoutParams();
            if (params==null) params=new RecyclerView.LayoutParams(-1,height);
            params.height=height;
            itemView.setLayoutParams(params);
        }
    }
}
