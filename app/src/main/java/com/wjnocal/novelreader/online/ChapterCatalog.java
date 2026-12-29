package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import java.math.BigDecimal;
import com.wjnocal.novelreader.online.ComicSource.Chapter;

/** Keeps canonical reading order separate from the presentation order and translations. */
public final class ChapterCatalog {
    public static final String[] MODES={"简体优先","繁体优先","全部版本","英文","日文"};
    public static final String[] CODES={"zh","zh-hk","*","en","ja"};
    private static final Map<String,List<Chapter>> cache = new LinkedHashMap<>();
    private static final Map<String,Long> expires = new HashMap<>();
    private ChapterCatalog() {}

    // Evidence of a decoded page is distinct from the site's language tags and directory.
    // Do not persist it across launches or rule changes.
    private static final Map<String,Long> recentImages = new LinkedHashMap<>();
    private static final long RECENT_NS = java.util.concurrent.TimeUnit.MINUTES.toNanos(10);

    public static synchronized void verifiedImage(String source,String workId) {
        if (source==null || workId==null || workId.isEmpty()) return;
        String k=key(source,workId);
        recentImages.remove(k);
        if (recentImages.size()>=128) recentImages.remove(recentImages.keySet().iterator().next());
        recentImages.put(k,System.nanoTime());
    }

    public static synchronized boolean hasVerifiedImage(String source,String workId) {
        Long stamp=recentImages.get(key(source,workId));
        return stamp!=null && System.nanoTime()-stamp < RECENT_NS;
    }

    public static synchronized void clearProof(String source) {
        recentImages.keySet().removeIf(k->k.startsWith(source+"."));
    }

    /** Only run after the user requests a test on an individual work. */
    public static void checkImage(Context c,ComicSource source,Chapter chapter) throws Exception {
        if (chapter.unavailable) throw new java.io.IOException("章节不可用");
        List<String> urls=source.pages(chapter.id);
        if (urls.isEmpty()) throw new java.io.IOException("章节无图片");
        java.io.File target=java.io.File.createTempFile("comic-test-", ".part", c.getCacheDir());
        try {
            java.io.File image=source.image(urls.get(0),target);
            android.graphics.Bitmap sample=ComicImages.decode(image,160000);
            sample.recycle();
        } finally {
            target.delete();
        }
    }

    public static boolean chinese(String code) {
        if (code==null) return false;
        switch (code.toLowerCase(Locale.ROOT).replace('_','-')) {
            case "cn": case "zh": case "zh-cn": case "zh-sg": case "zh-hans":
            case "zh-tw": case "zh-hant": case "zh-hk": case "zh-mo":
                return true;
            default: return false;
        }
    }

    public static boolean hasChinese(List<Chapter> rows) {
        for (Chapter ch:rows) if (!ch.unavailable && chinese(ch.language)) return true;
        return false;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("comic_sources",0);
    }

    public static String key(String source,String id) { return source+"."+id; }

    public static int mode(Context c,String source,String id) {
        int saved=prefs(c).getInt("language."+key(source,id),0);
        return saved>=0 && saved<CODES.length ? saved : 0;
    }

    public static String number(String raw) {
        if (raw==null || raw.trim().isEmpty()) return "";
        try { return new BigDecimal(raw.trim()).stripTrailingZeros().toString(); }
        catch (NumberFormatException e) { return raw.trim(); }
    }

    public static String identity(String volume,String number,String id) {
        return number==null || number.isEmpty() ? "@"+id : number(volume)+"/"+number(number);
    }

    public static String identity(Chapter ch) { return identity(ch.volume,ch.number,ch.id); }

    static int compare(String a,String b) {
        try { return new BigDecimal(a).compareTo(new BigDecimal(b)); }
        catch (NumberFormatException e) {
            if (a.isEmpty() || b.isEmpty()) return a.isEmpty() ? (b.isEmpty()?0:1) : -1;
            return a.compareToIgnoreCase(b);
        }
    }

    public static List<Chapter> select(List<Chapter> raw,int mode,String preferred) {
        List<Chapter> sorted=new ArrayList<>(raw);
        sorted.sort(Comparator.comparing((Chapter a)->a.volume,ChapterCatalog::compare)
                .thenComparing(a->a.number,ChapterCatalog::compare)
                .thenComparing(a->a.unavailable)
                .thenComparing(a->!preferred.isEmpty() && !preferred.equals(a.group))
                .thenComparing(a->!CODES[mode].equals(a.language))
                .thenComparingLong(a->a.publishedAt));
        if (mode==2) return sorted;
        Set<String> seen=new HashSet<>();
        sorted.removeIf(c->!seen.add(identity(c)));
        return sorted;
    }

    public static boolean readable(List<Chapter> rows) {
        for (Chapter row:rows) if (!row.unavailable) return true;
        return false;
    }

    public static List<Chapter> load(ComicSource source,String id,int mode,boolean refresh) throws Exception {
        if (!(source instanceof MangaDexSource)) return source.directory(id);
        String lang=mode>=3 ? CODES[mode] : "chinese";
        String k=id+"."+lang;
        synchronized(cache) {
            if (!refresh && expires.getOrDefault(k,0L)>System.currentTimeMillis()) return cache.get(k);
        }
        List<Chapter> data=mode>=3 ? MangaDexSource.getChapters(id,lang) : source.directory(id);
        synchronized(cache) {
            while (cache.size()>=24) {
                String first=cache.keySet().iterator().next();
                cache.remove(first);
                expires.remove(first);
            }
            cache.put(k,data);
            expires.put(k,System.currentTimeMillis()+120000L);
        }
        return data;
    }

    public static List<Chapter> chosen(Context c,String source,String id,List<Chapter> rows) {
        return MangaDexSource.ID.equals(source) ?
            select(rows,mode(c,source,id),prefs(c).getString("group."+key(source,id),"")) : rows;
    }

    public static String label(Chapter ch) {
        String n=ch.number.isEmpty() ? "" : "第 "+ch.number+" 话";
        return (ch.volume.isEmpty()?"":"卷 "+ch.volume+" · ")+n+
            (ch.title.isEmpty() || ch.title.equals(n) ? "" : (n.isEmpty()?"":"  ")+ch.title);
    }
}
