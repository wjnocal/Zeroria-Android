package com.wjnocal.novelreader;

import android.content.*;
import org.json.*;
import java.util.*;
import com.wjnocal.novelreader.online.ComicSource.Manga;

/** Local only. Browsing and follows never use the website account. */
final class PixivLibrary {
    final SharedPreferences p;
    PixivLibrary(Context c){p=c.getSharedPreferences("pixiv_library",0);}
    List<String> list(String key){
        List<String> out=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(p.getString(key,"[]"));
            for(int i=0;i<a.length();i++)out.add(a.getString(i));
        }catch(JSONException ignored){}
        return out;
    }
    void remember(String key,String value,int limit){
        if(value.isEmpty()||value.length()>160)return;
        List<String> old=list(key);
        old.remove(value);
        old.add(0,value);
        p.edit().putString(key,new JSONArray(old.subList(0,Math.min(limit,old.size()))).toString()).apply();
    }
    void block(String id){
        Set<String> hidden=new HashSet<>(p.getStringSet("hidden",Collections.emptySet()));
        hidden.add(id);
        p.edit().putStringSet("hidden",hidden).apply();
    }
    boolean hidden(Manga work){
        Set<String> hidden=p.getStringSet("hidden",Collections.emptySet());
        if(hidden.contains(work.id)||hidden.contains("user."+work.creatorId))return true;
        return p.getStringSet("languages",Collections.emptySet()).contains(language(work.title));
    }
    static String language(String title){
        if(title.matches("(?s).*[ぁ-ヿ].*"))return "日文";
        if(title.matches("(?s).*[가-힣].*"))return "韩文";
        if(title.matches("(?s).*[一-鿿].*"))return "中文或纯汉字";
        if(title.matches("(?s).*[a-zA-Z].*"))return "拉丁字母";
        return "其他";
    }
    List<String> suggestions(String text){
        LinkedHashSet<String> result=new LinkedHashSet<>();
        if(!text.isEmpty())for(String group:new String[]{"猫咪 猫 ねこ ネコ","狗狗 犬 いぬ","风景 風景 背景","原创 オリジナル 創作","四格 4コマ","日常 ほのぼの","插画 イラスト","奇幻 ファンタジー","动物 動物","校园 学園","恋爱 恋愛","星空 夜空","樱花 桜 さくら","海洋 海 海辺"}){
            if(group.contains(text))for(String part:group.split(" "))if(!part.equals(text))result.add(part);
        }
        for(String key:new String[]{"queries","related","popular"}){
            for(String word:list(key))if(!word.equals(text) && word.toLowerCase(Locale.ROOT)
                    .contains(text.toLowerCase(Locale.ROOT)))result.add(word);
        }
        return new ArrayList<>(result);
    }
    void tags(String key,List<String> tags){
        List<String> clean=new ArrayList<>();
        for(String tag:tags)if(tag!=null && !tag.isEmpty() && tag.length()<64 &&
                !tag.toUpperCase(Locale.ROOT).contains("R-18"))clean.add(tag);
        if(!clean.isEmpty())p.edit().putString(key,new JSONArray(clean).toString()).apply();
    }
}
