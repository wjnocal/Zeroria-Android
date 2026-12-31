package com.wjnocal.novelreader;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import androidx.core.content.res.ResourcesCompat;
import com.wjnocal.novelreader.data.*;
import java.io.*;
import java.util.*;
import org.json.*;

public final class ShelfArt {
    private static volatile Bitmap[] panels;
    private static final java.util.concurrent.atomic.AtomicBoolean warming = new java.util.concurrent.atomic.AtomicBoolean();
    public static final String[] TITLES={"赤壁赋","记承天寺夜游","桃花源记"};
    public static final String[] AUTHORS={"苏轼","苏轼","陶渊明"};

    private static int jacketIndex(String title) {
        for (int i = 0; i < TITLES.length; i++) if (TITLES[i].equals(title)) return i;
        return Math.floorMod(Objects.hashCode(title), TITLES.length);
    }

    public static int jacketInk(String title) {
        return jacketIndex(title)==1?Ink.WHITE:0xff202027;
    }

    // Overlap the first decode with inflation. Use the framework's drawable cache
    // for the large hero so that it can be released when the shelf goes away.
    static void warmUp(Context context) {
        if (!warming.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            Drawable art = ResourcesCompat.getDrawable(app.getResources(), R.drawable.river, null);
            if (art instanceof BitmapDrawable) ((BitmapDrawable) art).getBitmap().prepareToDraw();
            for (Bitmap panel : loadPanels(app)) panel.prepareToDraw();
        }, "ShelfArtwork").start();
    }

    private static synchronized Bitmap[] loadPanels(Context c) {
        if (panels != null) return panels;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        Bitmap all = BitmapFactory.decodeResource(c.getResources(), R.drawable.jackets, options);
        Bitmap[] decoded = new Bitmap[TITLES.length];
        int w = all.getWidth() / decoded.length;
        for (int i = 0; i < decoded.length; i++) {
            decoded[i] = Bitmap.createBitmap(all, i * w + 2, 0, w - 4, all.getHeight());
        }
        all.recycle();
        panels = decoded;
        return decoded;
    }

    public static Bitmap jacket(Context c, String title) {
        Bitmap[] current = panels;
        return (current != null ? current : loadPanels(c))[jacketIndex(title)];
    }

    public static void round(View v,int radius){
        v.setBackground(Ink.shape(v.getContext(),Ink.SOFT,radius));v.setClipToOutline(true);
    }

    public static Drawable folderBack(Context c) {
        return folderBack(c, 8f);
    }

    public static Drawable folderBack(Context c, float radiusDp) {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFEBD99E, 0xFFDCC378}
        );
        bg.setCornerRadius(Ink.dp(c, radiusDp));
        return bg;
    }

    public static Drawable folderPocket(Context c) {
        return folderPocket(c, true);
    }

    public static Drawable folderPocket(Context c, boolean showDots) {
        final float d = c.getResources().getDisplayMetrics().density;
        return new Drawable() {
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint dotShadow = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                shadow.setColor(0x22000000);
                rim.setStyle(Paint.Style.STROKE);
                rim.setStrokeWidth(Math.max(1f, 0.95f * d));
                rim.setColor(0xB8FFF8DC);
                dot.setColor(0xFFFFFFFF);
                dotShadow.setColor(0x28000000);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                float w = b.width(), h = b.height();
                if (w <= 0 || h <= 0) return;
                canvas.save();
                canvas.translate(b.left, b.top);

                float yLow = h * 0.26f;
                float yHigh = h * 0.06f;

                Path lip = new Path();
                lip.moveTo(0f, yLow);
                lip.lineTo(w * 0.48f, yLow);
                lip.cubicTo(w * 0.56f, yLow, w * 0.58f, yHigh, w * 0.66f, yHigh);
                lip.lineTo(w, yHigh);

                Path body = new Path(lip);
                body.lineTo(w, h);
                body.lineTo(0f, h);
                body.close();

                canvas.save();
                canvas.translate(0f, -1.2f * d);
                canvas.drawPath(body, shadow);
                canvas.restore();

                fill.setShader(new LinearGradient(
                        0f, yHigh, 0f, h,
                        new int[]{0xFFF4E3A3, 0xFFE6CE84, 0xFFC7AD60},
                        new float[]{0f, 0.46f, 1f},
                        Shader.TileMode.CLAMP
                ));
                canvas.drawPath(body, fill);
                canvas.drawPath(lip, rim);

                if (showDots) {
                    float cx = w * 0.82f;
                    float cy = (yHigh + h) * 0.52f;
                    float gap = 5.6f * d;
                    float r = 1.75f * d;
                    for (int i = -1; i <= 1; i++) {
                        float x = cx + i * gap;
                        canvas.drawCircle(x, cy + 0.55f * d, r, dotShadow);
                        canvas.drawCircle(x, cy, r, dot);
                    }
                }
                canvas.restore();
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    public static Drawable moreDots(Context c) {
        final float d = c.getResources().getDisplayMetrics().density;
        return new Drawable() {
            private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0) return;
                dot.setColor(Ink.MUTED);
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float gap = 5.8f * d;
                float r = 1.8f * d;
                for (int i = -1; i <= 1; i++) {
                    canvas.drawCircle(cx + i * gap, cy, r, dot);
                }
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    static long importClassic(Context c,AppDatabase db,int index)throws Exception{
        BookEntity old=db.bookDao().getNovelByTitle(TITLES[index]);
        if(old!=null)return old.id;
        String json;
        try(InputStream in=c.getAssets().open("classics.json");Scanner scanner=new Scanner(in,"UTF-8")){
            json=scanner.useDelimiter("\\A").next();
        }
        String text=new JSONArray(json).getJSONObject(index).getString("body");
        BookEntity b=new BookEntity();b.title=TITLES[index];b.author=AUTHORS[index];b.fileType="txt";
        b.syncId=UUID.randomUUID().toString();b.createdAt=b.updatedAt=b.syncUpdatedAt=System.currentTimeMillis();
        b.totalChapters=1;
        File dir=new File(c.getFilesDir(),"books/"+b.syncId);
        File body=new File(dir,"chapters/0000.txt");
        if(!body.getParentFile().mkdirs())throw new IOException();
        b.storageDirPath=dir.getAbsolutePath();
        File original=new File(dir,b.title+".txt");b.originalFilePath=original.getAbsolutePath();
        try(FileOutputStream out=new FileOutputStream(original)){out.write((b.title+"\n\n"+text).getBytes("UTF-8"));}
        try(FileOutputStream out=new FileOutputStream(body)){out.write(text.getBytes("UTF-8"));}
        db.runInTransaction(()->{
            ChapterEntity chapter=new ChapterEntity();
            b.id=db.bookDao().insert(b);chapter.bookId=b.id;
            chapter.title=b.title;chapter.contentPath=body.getAbsolutePath();
            db.chapterDao().insertAll(Collections.singletonList(chapter));
        });
        return b.id;
    }

    static View comicWelcome(Context c,View.OnClickListener open) {
        LinearLayout welcome=Ink.row(c);
        Ink.pad(welcome,18,16,16,16);
        welcome.setBackground(Ink.shape(c,Ink.SOFT,20));
        LinearLayout copy=Ink.column(c);
        copy.addView(Ink.text(c,"漫画与插画",21,Ink.TEXT,true));
        TextView browse=Ink.text(c,"搜索作品、作者或标签",13,Ink.ACCENT,false);
        Ink.pad(browse,0,5,0,0);
        copy.addView(browse);
        welcome.addView(copy,Ink.flex());
        View pages=ComicTutorial.illustration(c);
        pages.setScaleX(.85f);
        pages.setScaleY(.85f);
        android.content.res.Configuration config=c.getResources().getConfiguration();
        if(config.screenWidthDp>=350 && config.fontScale<=1.15f)
            welcome.addView(pages,Ink.size(c,150,88));
        welcome.setOnClickListener(open);
        Ink.ripple(welcome);
        return welcome;
    }

    static View hero(Context c,BookEntity book,View.OnClickListener open) {
        return hero(c, book, 0, 1, open);
    }

    static View hero(Context c, BookEntity book, int position, int count, View.OnClickListener open) {
        // Size to the text, never to the source artwork's pixel height.
        ImageView art=new ImageView(c);
        LinearLayout info=Ink.column(c);
        FrameLayout frame=new FrameLayout(c) {
            @Override protected void onMeasure(int width,int height) {
                measureChild(info,width,height);
                setMeasuredDimension(resolveSize(info.getMeasuredWidth(),width),resolveSize(info.getMeasuredHeight(),height));
                art.measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(),MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight(),MeasureSpec.EXACTLY));
            }
        };
        round(frame,22);
        art.setImageResource(R.drawable.river);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(art,new FrameLayout.LayoutParams(-1,-1));
        boolean night=androidx.core.graphics.ColorUtils.calculateLuminance(Ink.PAPER)<.5;
        int[] colors=night?new int[]{0xf4191b22,0xbf191b22,0x30191b22}
                :new int[]{0xfffbedd8,0xdafbefde,0x00fbefde};
        art.setForeground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,colors));
        Ink.pad(info,18,16,18,16);
        info.setGravity(Gravity.CENTER_VERTICAL);
        int ink=night?Ink.WHITE:0xff252330;
        boolean started = book != null && book.novelReadAt > 0;
        boolean finished = book != null && book.finishedAt > 0;
        if (book != null) {
            frame.setTransitionName("resume." + book.id);
            String caption = finished ? "已读完" : started ? "继续阅读" : "新书上架";
            if (count > 1) caption += "   " + (position + 1) + " / " + count;
            info.addView(Ink.text(c, caption, 12, ink, true));
        }
        TextView heading=Ink.text(c,book==null?"开卷，入山海":book.title,book==null?26:22,ink,true);
        heading.setMaxLines(1);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(heading);
        String byline = "从文件添加 TXT 或 EPUB";
        if (book != null) {
            String chapter = book.novelChapterTitle;
            if (android.text.TextUtils.isEmpty(chapter)) chapter = "第 " + (book.currentChapterIndex + 1) + " 章";
            int progress = book.chapterProgressPercent();
            byline = started ? "已读 " + progress + "%  ·  " + chapter
                    : android.text.TextUtils.isEmpty(book.author) ? chapter : book.author;
        }
        TextView detail=Ink.text(c,byline,13,ink,false);
        detail.setSingleLine();
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ink.pad(detail,0,3,0,12);
        info.addView(detail);
        TextView go=Ink.text(c,book==null?"导入书籍":finished?"打开书籍":started?"接着读":"开始阅读",14,Ink.WHITE,true);
        go.setBackground(Ink.shape(c,Ink.FILL,13));
        go.setCompoundDrawables(null,null,Ink.icon(c,book==null?6:20,Ink.WHITE,16),null);
        go.setCompoundDrawablePadding(Ink.dp(c,9));
        Ink.pad(go,14,9,12,9);
        info.addView(go,Ink.size(c,-2,-2));
        frame.addView(info,new FrameLayout.LayoutParams(-1,-2));
        frame.setOnClickListener(open);
        Ink.ripple(frame);
        return frame;
    }

    static View classic(Context c,int i,View.OnClickListener open){
        LinearLayout panel=Ink.column(c);
        FrameLayout wrap=new FrameLayout(c);round(wrap,8);wrap.setElevation(Ink.dp(c,3));
        ImageView iv=new ImageView(c);iv.setImageBitmap(jacket(c,TITLES[i]));iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wrap.addView(iv,new FrameLayout.LayoutParams(-1,-1));
        TextView name=Ink.text(c,TITLES[i],i==1?15:17,i==1?Ink.WHITE:0xff202027,true);
        if(i==1)name.setText("记承天寺\n夜游");
        name.setMaxLines(3);name.setEllipsize(android.text.TextUtils.TruncateAt.END);name.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);Ink.pad(name,7,15,7,0);wrap.addView(name);
        int height=Math.min(215,Math.round((c.getResources().getDisplayMetrics().widthPixels/c.getResources().getDisplayMetrics().density-74)*.47f));
        panel.addView(wrap,Ink.size(c,-1,height));
        TextView title=Ink.text(c,TITLES[i],14,Ink.TEXT,true);Ink.pad(title,0,8,0,1);panel.addView(title);
        panel.addView(Ink.text(c,AUTHORS[i],12,Ink.MUTED,false));
        panel.setOnClickListener(open);Ink.ripple(panel);return panel;
    }
}
