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
    void visit(Manga m){
        List<String> old=list("history");
        remember("history",m.id,60);
        SharedPreferences.Editor edit=p.edit().putString("title."+m.id,m.title);
        old.removeAll(list("history"));
        for(String id:old)edit.remove("title."+id).remove("page."+id);
        edit.apply();
    }

    void history(android.app.Activity host){
        ComicUi.Menu menu=new ComicUi.Menu(host,"最近浏览 · Pixiv");
        List<String> history=list("history");
        if(history.isEmpty())menu.add(5,"浏览公开作品",()->host.startActivity(feed(host,"","")));
        for(String id:history){
            int page=p.getInt("page."+id,-1);
            menu.add(11,p.getString("title."+id,id)+(page<0?"":" · 第 "+(page+1)+" 页"),
                    ()->host.startActivity(MangaDetailActivity.createIntent(host,"pixiv",id)));
        }
        if(!history.isEmpty())menu.add(8,"清空浏览和试读记录",()->new android.app.AlertDialog.Builder(host)
                .setMessage("清空本机浏览记录和未收藏作品的进度？已收藏作品的进度会保留。")
                .setNegativeButton("取消",null).setPositiveButton("清空",(d,i)->{
                    SharedPreferences.Editor edit=p.edit().remove("history");
                    for(String id:history)edit.remove("page."+id).remove("title."+id);
                    edit.apply();
                }).show());
        menu.show();
    }

    List<String> follows(){return list("follows");}

    void follow(String id,String name,long last){
        List<String> ids=follows();
        SharedPreferences.Editor edit=p.edit();
        if(ids.remove(id))edit.remove("name."+id).remove("latest."+id).remove("unseen."+id);
        else{
            ids.add(0,id);
            edit.putString("name."+id,name).putLong("latest."+id,last);
        }
        edit.putString("follows",new JSONArray(ids).toString()).apply();
    }

    int checkFollowing(){
        int updated=0;
        List<String> ids=follows();
        if(ids.isEmpty())return 0;
        int index=p.getInt("cursor",0)%ids.size();
        for(int i=0;i<Math.min(10,ids.size()) && !Thread.currentThread().isInterrupted();i++){
            String id=ids.get(index);
            index=(index+1)%ids.size();
            try{
                List<Manga> works=new com.wjnocal.novelreader.online.PixivSource().artist(id).items;
                if(works.isEmpty()||!follows().contains(id))continue;
                long last=Long.parseLong(works.get(0).id),prior=p.getLong("latest."+id,0);
                if(last>prior){
                    if(prior>0)updated++;
                    p.edit().putLong("latest."+id,last).putBoolean("unseen."+id,prior>0).apply();
                }
            }catch(Exception ignored){ /* Keep the last known post on a transient failure. */ }
        }
        p.edit().putInt("cursor",index).apply();
        return updated;
    }

    static Intent feed(Context host,String section,String value){
        return new Intent(host,MangaSearchActivity.class).putExtra("pixivTerm","")
                .putExtra("pixivSection",section).putExtra("pixivId",value);
    }

    void showFollows(android.app.Activity host){
        ComicUi.Menu menu=new ComicUi.Menu(host,"关注的画师");
        if(follows().isEmpty())menu.add(5,"从画师主页添加关注",()->host.startActivity(feed(host,"","")));
        else menu.add(9,"查看近期投稿",()->host.startActivity(feed(host,"following","")));
        for(String id:follows()){
            menu.add(1,p.getString("name."+id,id)+(p.getBoolean("unseen."+id,false)?"  · 有新作":""),
                    ()->host.startActivity(new Intent(host,MangaSearchActivity.class)
                            .putExtra("pixivCategory",2).putExtra("pixivTerm",id)));
        }
        menu.show();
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
