package com.wjnocal.novelreader;

import android.app.*;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.*;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.ui.BooksAdapter;
import java.io.File;
import java.util.*;
import static com.wjnocal.novelreader.Ink.*;

final class ComicUi {
    private ComicUi() {}

    static ImageButton button(Context c,int icon,String label,Runnable action) {
        ImageButton b=new ImageButton(c);
        b.setContentDescription(label);
        b.setImageDrawable(Ink.icon(c,icon,TEXT,22));
        b.setBackground(null);
        pad(b,13,13,13,13);
        ripple(b);
        b.setOnClickListener(v->action.run());
        return b;
    }

    static void styleSwitch(com.google.android.material.materialswitch.MaterialSwitch control) {
        int[][] states={{android.R.attr.state_checked},{}};
        control.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{WHITE,MUTED}));
        control.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{FILL,LINE}));
        control.setMinimumHeight(dp(control.getContext(),48));
    }

    /** Clear any in-flight transition when an image cell is recycled. */
    static void setCover(ImageView image,Bitmap bitmap,boolean fresh) {
        image.animate().cancel();
        image.setImageBitmap(bitmap);
        if(bitmap!=null && fresh && motionEnabled(image.getContext())) {
            image.setAlpha(.15f);
            image.animate().alpha(1f).setDuration(170).start();
        } else image.setAlpha(1f);
    }

    static void loading(View placeholder,boolean show) {
        placeholder.clearAnimation();
        placeholder.setVisibility(show?View.VISIBLE:View.GONE);
        if(!show || !motionEnabled(placeholder.getContext()))return;
        android.view.animation.AlphaAnimation pulse=new android.view.animation.AlphaAnimation(.55f,1f);
        pulse.setDuration(750);
        pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
        pulse.setRepeatCount(android.view.animation.Animation.INFINITE);
        placeholder.startAnimation(pulse);
    }

    static LinearLayout group(LinearLayout body,String label) {
        Context c=body.getContext();
        if (!label.isEmpty()) {
            TextView heading=text(c,label,14,ACCENT,true);
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading,true);
            pad(heading,4,19,4,9);
            body.addView(heading);
        }
        LinearLayout box=column(c);
        box.setBackground(card(c,19));
        // Draw separators without changing the menu's accessibility tree.
        GradientDrawable hairline=shape(c,LINE,0);
        hairline.setSize(1,Math.max(1,dp(c,.5f)));
        box.setDividerDrawable(new InsetDrawable(hairline,dp(c,16),0,dp(c,16),0));
        box.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        body.addView(box);
        return box;
    }

    static LinearLayout option(LinearLayout box,int symbol,String title,String sub,Runnable open) {
        Context c=box.getContext();
        LinearLayout line=row(c);
        line.setMinimumHeight(dp(c,sub.isEmpty()?56:70));
        pad(line,13,10,14,10);
        if(symbol>=0) {
            ImageView icon=new ImageView(c);
            boolean selected=symbol==23;
            icon.setImageDrawable(Ink.icon(c,symbol,selected?WHITE:ACCENT,20));
            icon.setBackground(shape(c,selected?FILL:SOFT,11));
            pad(icon,7,7,7,7);
            line.addView(icon,size(c,34,34));
        }
        LinearLayout labels=column(c);
        pad(labels,symbol<0?0:12,0,8,0);
        labels.addView(text(c,title,16,symbol==23?ACCENT:TEXT,symbol==23));
        if (!sub.isEmpty()) {
            TextView subtitle=text(c,sub,13,MUTED,false);
            subtitle.setTag("optionSummary");
            subtitle.setLineSpacing(dp(c,2),1f);
            pad(subtitle,0,3,0,0);
            labels.addView(subtitle);
        }
        line.addView(labels,flex());
        if(open!=null) {
            ImageView arrow=new ImageView(c);
            arrow.setImageDrawable(Ink.icon(c,20,MUTED,16));
            line.addView(arrow,size(c,16,16));
            line.setOnClickListener(v->open.run());
            ripple(line);
        }
        box.addView(line);
        return line;
    }

    static final class Menu {
        final Dialog dialog;
        final LinearLayout body,box;
        Menu(Activity host,String title) {
            body=column(host);
            pad(body,16,6,16,12);
            dialog=sheet(host,body);
            TextView heading=text(host,title,22,TEXT,true);
            heading.setMaxLines(2);
            heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
            pad(heading,4,6,8,6);
            LinearLayout bar=row(host);
            bar.addView(heading,flex());
            bar.addView(button(host,8,"关闭",dialog::dismiss),size(host,48,48));
            pad(bar,0,0,0,10);
            body.addView(bar);
            box=group(body,"");
        }
        LinearLayout add(int icon,String title,Runnable action) {
            return add(icon,title,"",action);
        }
        LinearLayout add(int icon,String title,String note,Runnable action) {
            return option(box,icon,title,note,()->{dialog.dismiss();action.run();});
        }
        void show(){dialog.show();}
    }

    private static long recent(BookEntity b) {
        return b.isRemoteManga()?b.comicReadAt:b.updatedAt;
    }

    static View carousel(Context c,List<BookEntity> books,java.util.function.BiConsumer<BookEntity,View> open) {
        List<BookEntity> rows=new ArrayList<>();
        for (BookEntity b:books) if (b.finishedAt==0 && recent(b)>0) rows.add(b);
        if (rows.isEmpty())return null;
        rows.sort((a,b)->Long.compare(recent(b),recent(a)));
        RecyclerView pager=new RecyclerView(c);
        pager.setLayoutManager(new LinearLayoutManager(c,RecyclerView.HORIZONTAL,false));
        new PagerSnapHelper().attachToRecyclerView(pager);
        pager.setAdapter(new RecyclerView.Adapter<Card>() {
            public int getItemCount(){return Math.min(8,rows.size());}
            public Card onCreateViewHolder(ViewGroup p,int t){return new Card(c);}
            public void onBindViewHolder(Card card,int pos){
                BookEntity book=rows.get(pos);
                card.bind(book,pos,getItemCount());
                card.itemView.setTransitionName("resume." + book.id);
                card.itemView.setOnClickListener(v->open.accept(book, v));
            }
        });
        return pager;
    }

    private static final class Card extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView caption,title,page;
        final ProgressBar progress;
        Card(Context c) {
            super(row(c));
            LinearLayout row=(LinearLayout)itemView;
            row.setLayoutParams(new RecyclerView.LayoutParams(-1,-1));
            pad(row,14,10,14,10);
            cover=new ImageView(c);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ShelfArt.round(cover,10);
            row.addView(cover,size(c,66,88));
            LinearLayout details=column(c);
            pad(details,14,0,10,0);
            caption=text(c,"",12,ACCENT,true);
            title=text(c,"",17,TEXT,true);
            page=text(c,"",13,MUTED,false);
            for(TextView line:new TextView[]{caption,title,page}) {
                line.setSingleLine();
                line.setEllipsize(android.text.TextUtils.TruncateAt.END);
                details.addView(line);
            }
            pad(title,0,4,0,3);
            progress=new ProgressBar(c,null,android.R.attr.progressBarStyleHorizontal);
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LINE));
            LinearLayout.LayoutParams lp=size(c,-1,5);
            lp.topMargin=dp(c,8);
            details.addView(progress,lp);
            row.addView(details,flex());
            ImageView play=new ImageView(c);
            play.setBackground(shape(c,FILL,20));
            play.setImageDrawable(icon(c,21,WHITE,18));
            pad(play,9,9,9,9);
            row.addView(play,size(c,36,36));
            ripple(row);
        }
        void bind(BookEntity b,int pos,int length) {
            Context c=itemView.getContext();
            Bitmap bmp=BooksAdapter.decodeCoverBitmap(b.coverPath==null?null:new File(b.coverPath),512);
            int color=ACCENT;
            cover.setBackground(shape(c,SOFT,10));
            if (bmp!=null) {
                cover.setImageBitmap(bmp);
                color=bmp.getPixel(bmp.getWidth()/2,bmp.getHeight()/3);
            } else cover.setImageDrawable(icon(c,0,ACCENT,32));
            GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{ColorUtils.blendARGB(SURFACE,color,.14f)|0xff000000,SURFACE});
            bg.setCornerRadius(dp(c,20));
            bg.setStroke(Math.max(1,dp(c,.5f)),LINE);
            itemView.setBackground(bg);
            caption.setText(length==1?"继续阅读":"继续阅读    "+(pos+1)+" / "+length);
            title.setText(b.title);
            page.setText(b.comicPosition());
            int total=b.isRemoteManga()?b.chapterPages:b.totalChapters;
            progress.setVisibility(total>0?View.VISIBLE:View.GONE);
            progress.setMax(Math.max(1,total));
            progress.setProgress(1+(b.isRemoteManga()?b.currentPageIndex:b.currentChapterIndex));
        }
    }
}
