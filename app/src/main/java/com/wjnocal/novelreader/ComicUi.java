package com.wjnocal.novelreader;

import android.app.*;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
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

    static LinearLayout group(LinearLayout body,String label) {
        Context c=body.getContext();
        if (!label.isEmpty()) {
            TextView heading=text(c,label,14,MUTED,true);
            pad(heading,6,18,6,8);
            body.addView(heading);
        }
        LinearLayout box=column(c);
        box.setBackground(shape(c,SURFACE,19));
        body.addView(box);
        return box;
    }

    static LinearLayout option(LinearLayout box,int symbol,String title,String sub,Runnable open) {
        Context c=box.getContext();
        LinearLayout line=row(c);
        line.setMinimumHeight(dp(c,sub.isEmpty()?54:68));
        pad(line,14,10,14,10);
        if(symbol>=0) {
            ImageView icon=new ImageView(c);
            icon.setImageDrawable(Ink.icon(c,symbol,ACCENT,21));
            line.addView(icon,size(c,22,22));
        }
        LinearLayout labels=column(c);
        pad(labels,symbol<0?0:12,0,8,0);
        labels.addView(text(c,title,16,TEXT,false));
        if (!sub.isEmpty()) {
            TextView subtitle=text(c,sub,13,MUTED,false);
            subtitle.setTag("optionSummary");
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
            pad(body,16,8,16,12);
            dialog=sheet(host,body);
            TextView heading=text(host,title,22,TEXT,true);
            pad(heading,6,4,6,16);
            body.addView(heading);
            box=group(body,"");
        }
        void add(int icon,String title,Runnable action) {
            option(box,icon,title,"",()->{dialog.dismiss();action.run();});
        }
        void show(){dialog.show();}
    }

    private static long recent(BookEntity b) {
        return b.isRemoteManga()?b.comicReadAt:b.updatedAt;
    }

    static View carousel(Context c,List<BookEntity> books,androidx.core.util.Consumer<BookEntity> open) {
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
                card.itemView.setOnClickListener(v->open.accept(book));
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
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(FILL));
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
            if (bmp!=null) {
                cover.setImageBitmap(bmp);
                color=bmp.getPixel(bmp.getWidth()/2,bmp.getHeight()/3);
            } else cover.setImageDrawable(icon(c,0,ACCENT,32));
            GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{ColorUtils.blendARGB(SURFACE,color,.14f)|0xff000000,SURFACE});
            bg.setCornerRadius(dp(c,20));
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
