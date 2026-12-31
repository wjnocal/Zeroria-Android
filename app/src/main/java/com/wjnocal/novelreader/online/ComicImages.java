package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import java.util.Arrays;
import java.util.Comparator;
import okhttp3.*;
import okio.ByteString;

public final class ComicImages {
    private static final long LIMIT = 256L << 20;
    private static final String DIRECTORY = "mangadex-pages";
    private ComicImages() {}

    static File fetch(OkHttpClient client, Request request, File target) throws IOException {
        if (target.isFile() && target.length() > 0) return target;
        File parent = target.getParentFile();
        if (parent == null || (!parent.mkdirs() && !parent.isDirectory())) throw new IOException("无法建立缓存目录");
        try (Response res = client.newCall(request).execute()) {
            if (!res.isSuccessful() || res.body() == null) throw new IOException("图片请求失败 HTTP " + res.code());
            File part = File.createTempFile("img", ".part", parent);
            try {
                long size = 0;
                try (InputStream in = res.body().byteStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        if ((size += n) > (40L << 20)) throw new IOException("图片超过 40 MB");
                        out.write(buf, 0, n);
                    }
                }
                if (size == 0 || !part.renameTo(target)) throw new IOException("无法保存图片");
            } finally {
                if (part.exists()) part.delete();
            }
        }
        return target;
    }

    private static String prefix(String source){
        String group=source.startsWith("komga-")?ComicSources.SERVER:source;
        return "src-"+ByteString.encodeUtf8(group).sha256().hex().substring(0,16)+"-";
    }
    private static File cached(Context c,String source,String key){
        File dir=new File(c.getCacheDir(),DIRECTORY);
        File target=new File(dir,prefix(source)+key);
        File previous=new File(dir,key);
        if(!target.exists() && previous.isFile())previous.renameTo(target);
        return target;
    }

    static File page(Context c, ComicSource src, String source, String chapter, int page, String url) throws Exception {
        if (url.startsWith("offline:")) {
            if (!ComicOffline.supports(source)) throw new IOException("无效的离线章节");
            return ComicOffline.page(c, source, chapter, page, url);
        }
        String variant = (ComicSources.PIX.equals(source) || src instanceof RuleComicSource) ? "/" + url : url.contains("/data-saver/") ? "/small" : "";
        String key = ByteString.encodeUtf8(source + "/" + chapter + "/" + page + variant).sha256().hex();
        File file=cached(c,source,key);
        try {
            return src.image(url,file);
        } catch (IOException error) {
            if(!(error instanceof java.net.SocketTimeoutException || error instanceof java.net.SocketException)
                    && !String.valueOf(error.getMessage()).matches(".*HTTP 5[0-9]{2}"))throw error;
            if (Thread.currentThread().isInterrupted()) throw error;
            Thread.sleep(320);
            return src.image(url,file);
        }
    }

    public static Bitmap thumbnail(Context context, ComicSources sources, ComicSource.Manga manga) throws Exception {
        String url = manga.coverUrl;
        if (MangaDexSource.ID.equals(manga.source) && url.startsWith("https://uploads.mangadex.org/")) url += ".256.jpg";
        String key = ByteString.encodeUtf8(manga.source + ":" + url).sha256().hex();
        File target=cached(context,manga.source,"cover-"+key);
        if (ComicSources.requiresConsent(manga.source) || ComicRule.legacyId(manga.source)) {
            // A cached cover must still be authorized by the currently active rule.
            sources.reader(manga.source).image(url,target);
        } else if (!target.isFile()) {
            if ((ComicSources.BGM.equals(manga.source) || ComicSources.DEX.equals(manga.source))
                    && url.startsWith("https://lain.bgm.tv/")) {
                fetch(Thumbnails.CLIENT, new Request.Builder().url(url).build(), target);
            } else {
                ComicSource source = sources.reader(manga.source);
                source.image(url, target);
            }
        }
        return decode(target, url.contains("/user-profile/")?36000:160000);
    }

    private static final class Thumbnails {
        static final OkHttpClient CLIENT = new OkHttpClient.Builder().followRedirects(false)
                .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build();
    }

    static Bitmap decode(File file, int pixels) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), o);
        return decodeWithBounds(file, pixels, o);
    }

    static Bitmap decodeWithBounds(File file, int pixels, BitmapFactory.Options o) throws IOException {
        o.inSampleSize = 1;
        while ((long)o.outWidth / o.inSampleSize * o.outHeight / o.inSampleSize > pixels
                || Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 4096) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
        if (b == null) {
            if (file.getParentFile()!=null && DIRECTORY.equals(file.getParentFile().getName())) file.delete();
            throw new IOException("图片无法解码");
        }
        return b;
    }

    public static long manage(Context context,boolean clear){return manage(context,null,clear);}
    public static synchronized long manage(Context context,String source,boolean clear) {
        String group=source==null?"":prefix(source);
        File[] files=new File(context.getCacheDir(),DIRECTORY).listFiles(file->file.getName().startsWith(group));
        if (files == null) return 0;
        long size = 0;
        for (File f : files) size += f.length();
        long limit = clear ? 0 : source==null?LIMIT:Long.MAX_VALUE;
        if (size > limit) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified));
            for (File f : files) {
                if (size <= limit) break;
                if (f.getName().endsWith(".part") && System.currentTimeMillis()-f.lastModified()<60000) continue;
                long bytes = f.length();
                if (f.delete()) size -= bytes;
            }
        }
        return size;
    }
}
