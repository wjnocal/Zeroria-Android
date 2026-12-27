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
        return hidden.contains(work.id)||hidden.contains("user."+work.creatorId);
    }
    List<String> suggestions(String text){
        LinkedHashSet<String> result=new LinkedHashSet<>();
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
