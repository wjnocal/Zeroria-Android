package com.wjnocal.novelreader.online;

import android.graphics.*;
import java.io.*;
import java.util.List;

/** Per-page image processing; a spread never crosses a chapter boundary. */
final class ComicPages {
    static int start(int page,int mode){ return mode==3?page-page%2:page; }
    static int step(int page,int direction,int mode){ return start(page,mode)+direction*(mode==3?2:1); }

    static Bitmap trim(Bitmap src) {
        int w=src.getWidth(),h=src.getHeight();
        int left=0,top=0,right=w-1,bottom=h-1;
        while (top<h/6 && white(src,top,true)) top++;
        while (bottom>h-h/6 && white(src,bottom,true)) bottom--;
        while (left<w/6 && white(src,left,false)) left++;
        while (right>w-w/6 && white(src,right,false)) right--;
        return Bitmap.createBitmap(src,left,top,right-left+1,bottom-top+1);
    }
    private static boolean white(Bitmap b,int axis,boolean row) {
        int n=row?b.getWidth():b.getHeight();
        for (int i=0;i<n;i+=Math.max(1,n/180)) {
            int pixel=row?b.getPixel(i,axis):b.getPixel(axis,i);
            if (Color.red(pixel)<246 || Color.blue(pixel)<246 || Color.green(pixel)<246) return false;
        }
        return true;
    }
    static Bitmap combine(Bitmap a,Bitmap b,int gap,int background) {
        int h=Math.min(2400,Math.max(a.getHeight(),b.getHeight()));
        float ratio1=(float)a.getWidth()/a.getHeight(),ratio2=(float)b.getWidth()/b.getHeight();
        h=Math.max(1,Math.min(h,(int)(3600/(ratio1+ratio2))));
        int w1=Math.max(1,Math.round(h*ratio1)),w2=Math.max(1,Math.round(h*ratio2));
        Bitmap result=Bitmap.createBitmap(w1+w2+gap,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(result);
        canvas.drawColor(background);
        Paint p=new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(a,null,new Rect(0,0,w1,h),p);
        canvas.drawBitmap(b,null,new Rect(w1+gap,0,w1+gap+w2,h),p);
        return result;
    }
    static Bitmap decode(File file,int pixels,boolean crop) throws IOException {
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.toString(),bounds);
        Bitmap image;
        if (bounds.outHeight>4096 && bounds.outHeight>bounds.outWidth*4) {
            image=tiles(file,bounds.outWidth,bounds.outHeight,pixels);
        } else image=ComicImages.decodeWithBounds(file,pixels,bounds);
        if (!crop) return image;
        Bitmap trimmed = trim(image);
        if (trimmed != image) image.recycle();
        return trimmed;
    }

    // Only the combined bitmap is published to the view. The private inputs can
    // be released immediately, including when decoding the second page fails.
    static Bitmap decodeSpread(File left, File right, boolean crop, int gap, int background) throws IOException {
        Bitmap first = decode(left, 2_000_000, crop);
        Bitmap second = null;
        try {
            second = decode(right, 2_000_000, crop);
            return combine(first, second, gap, background);
        } finally {
            first.recycle();
            if (second != null) second.recycle();
        }
    }

    // Tile decode into one bounded surface; never allocate the full source strip.
    private static Bitmap tiles(File file,int w,int h,int pixels) throws IOException {
        BitmapRegionDecoder reader=BitmapRegionDecoder.newInstance(file.toString(),false);
        if (reader==null) return ComicImages.decode(file,pixels);
        try {
            float factor=(float)Math.min(8192.0/h,Math.sqrt((double)pixels/w/h));
            int width=Math.max(1,Math.round(w*factor)), height=Math.max(1,Math.round(h*factor));
            Bitmap out=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(out);
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inSampleSize=1;
            while (options.inSampleSize*2*factor<=1) options.inSampleSize*=2;
            int chunk=1024*options.inSampleSize;
            for (int top=0;top<h;top+=chunk) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                int bottom=Math.min(h,top+chunk);
                Bitmap tile=reader.decodeRegion(new Rect(0,top,w,bottom),options);
                if (tile==null) throw new IOException("长图分块加载失败");
                canvas.drawBitmap(tile,null,new Rect(0,Math.round(top*factor),width,Math.round(bottom*factor)),null);
                tile.recycle();
            }
            return out;
        } finally { reader.recycle(); }
    }
}
