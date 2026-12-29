package com.wjnocal.novelreader.online;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Export only author-licensed, locally verified originals. No custom source can opt in. */
public final class PepperArchive {
    private PepperArchive() {}

    public static void write(Context context,List<String> chapters,OutputStream destination) throws IOException {
        if (chapters.isEmpty() || chapters.size()>9999) throw new IOException("请先选择已下载章节");
        List<OfflineChapter> saved=new ArrayList<>();
        for (String chapter:chapters) {
            OfflineChapter snapshot=OfflineChapter.read(ComicOffline.folder(context,ComicSources.PEPPER,chapter));
            if (snapshot==null || snapshot.legacy() || snapshot.attribution.isEmpty())
                throw new IOException("此章节尚未完整下载");
            snapshot.verify();
            saved.add(snapshot);
        }
        writeVerified(chapters,saved,destination);
    }

    static void writeVerified(List<String> chapters,List<OfflineChapter> saved,OutputStream destination)
            throws IOException {
        StringBuilder credits=new StringBuilder();
        byte[] buffer=new byte[32768];
        try (ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(destination))) {
            zip.setLevel(0);
            for (int n=0;n<saved.size();n++) {
                OfflineChapter chapter=saved.get(n);
                credits.append(chapters.get(n)).append('\n').append(chapter.attribution).append('\n')
                        .append("保留原始画面与翻译署名，未修改图像内容。\n\n");
                for (int page=0;page<chapter.pages.size();page++) {
                    String filename=String.format(Locale.ROOT,"%04d-%05d.%s",n+1,page+1,
                            chapter.pages.get(page).extension);
                    zip.putNextEntry(new ZipEntry(filename));
                    try (InputStream input=new FileInputStream(chapter.file(page))) {
                        int count;
                        while ((count=input.read(buffer))!=-1) zip.write(buffer,0,count);
                    }
                    zip.closeEntry();
                }
            }
            zip.putNextEntry(new ZipEntry("CREDITS.txt"));
            zip.write(credits.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }
}
