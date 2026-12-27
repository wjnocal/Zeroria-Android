package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import okhttp3.*;
import okio.ByteString;

/** Only public MangaDex metadata may leave the app for enrichment. */
public final class ComicMetadata {
    private ComicMetadata() {}
    private static final OkHttpClient CLIENT=new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(15,TimeUnit.SECONDS).build();
    private static String norm(String s) {
        return java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    public static Manga match(Manga work,List<Manga> results) {
        Manga found=null;
        Set<String> titles=new HashSet<>();
        for (String s:work.aliases) if (!norm(s).isEmpty()) titles.add(norm(s));
        for (Manga candidate:results) {
            boolean exact=titles.contains(norm(candidate.original)) || titles.contains(norm(candidate.title));
            if (!exact) continue;
            boolean year=!work.year.isEmpty() && work.year.equals(candidate.year);
            boolean author=false;
            for (String a:candidate.aliases) if (!norm(a).isEmpty() && norm(a).equals(norm(work.author))) author=true;
            boolean twoNames=!norm(candidate.original).equals(norm(candidate.title))
                    && titles.contains(norm(candidate.original)) && titles.contains(norm(candidate.title));
            if (!year && !author && !twoNames) continue;
            if (!work.year.isEmpty() && !candidate.year.isEmpty() && !year && !author) continue;
            if (found!=null) return null;
            found=candidate;
        }
        return found;
    }
    public static String display(Context c,String s) {
        return DownloadText.display(s,ChapterCatalog.prefs(c).getInt("comicScript",0));
    }
    private static boolean chinese(String value) {
        return value.matches("(?s).*?[一-鿿].*") && !value.matches("(?s).*?[ぁ-ヿ].*");
    }
    public static void enrich(Context c,Manga m,boolean detail) {
        if (!ComicSources.DEX.equals(m.source)) return;
        SharedPreferences p=ChapterCatalog.prefs(c);
        if (p.getBoolean("original."+m.id,false)) return;
        SharedPreferences cache=c.getSharedPreferences("comic_metadata",0);
        if (new ComicSources(c).enabled(ComicSources.BGM)) try {
            String data=cache.getString(m.id,"");
            if (detail && (data.isEmpty() || System.currentTimeMillis()-cache.getLong("time."+m.id,0)>604800000L)) {
                String q=m.nativeName.isEmpty()?m.title:m.nativeName;
                Manga match=match(m,new ComicSources(c).search(ComicSources.BGM,q,0,""));
                JSONObject patch=new JSONObject();
                if (match!=null) patch.put("title",match.chineseTitle?match.title:"")
                        .put("summary",match.description).put("score",match.score).put("cover",match.coverUrl);
                data=patch.toString();
                cache.edit().putString(m.id,data).putLong("time."+m.id,System.currentTimeMillis()).apply();
            }
            if (!data.isEmpty()) {
                JSONObject patch=new JSONObject(data);
                String title=patch.optString("title"),summary=patch.optString("summary");
                if (!m.chineseTitle && !title.isEmpty()) { m.title=title; m.chineseTitle=true; }
                if (!m.chineseSummary && chinese(summary)) { m.description=summary; m.chineseSummary=true; }
                if (m.coverUrl==null || m.coverUrl.isEmpty()) m.coverUrl=patch.optString("cover");
                m.score=patch.optString("score");
                if (patch.length()>0) m.note="Bangumi 补充资料";
            }
        } catch (Exception ignored) { /* Preserve source metadata if optional lookup fails. */ }
        String base=p.getString("translator","");
        if (!base.isEmpty() && !m.chineseSummary && !m.description.isEmpty()) {
            String k="translation."+ByteString.encodeUtf8(base+"|"+m.description).sha256().hex();
            String translated=cache.getString(k,"");
            if (detail && translated.isEmpty()) try {
                FormBody body=new FormBody.Builder().add("q",m.description).add("source","auto")
                        .add("target","zh").add("format","text").build();
                Request req=new Request.Builder().url(KomgaSource.normalize(base)+"/translate").post(body).build();
                try (Response response=CLIENT.newCall(req).execute()) {
                    if (response.isSuccessful() && response.body()!=null)
                        translated=new JSONObject(response.body().string()).getString("translatedText").trim();
                }
                if (!translated.isEmpty()) cache.edit().putString(k,translated).apply();
            } catch (Exception ignored) { /* Keep the original text. */ }
            if (!translated.isEmpty()) { m.description=translated; m.note="机器翻译"; }
            else if (detail) m.note="翻译不可用 · 显示原文";
        }
    }
}
