package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Supplier;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;
import java.util.*;
import okhttp3.HttpUrl;

final class ComicWeb {
    private ComicWeb() {}
    private static SharedPreferences marks(Context c) {
        return c.getSharedPreferences("comic_links", Context.MODE_PRIVATE);
    }

    static boolean bookmarkable(String url) {
        if (url==null) return false;
        HttpUrl u=HttpUrl.parse(url);
        if (u==null || !u.isHttps() || !u.username().isEmpty() || !u.password().isEmpty()) return false;
        String host=u.host();
        if (!(host.equals("www.pixiv.net") || host.equals("comic.pixiv.net") || host.equals("pixiv.net")
                || host.equals("bgm.tv"))) return false;
        if (u.encodedPath().matches("(?i).*(login|oauth|callback|settings|password|account|authorize).*")) return false;
        for (String key:u.queryParameterNames()) {
            if (!Arrays.asList("p","page","mode","content","date","order","word","s_mode","nick","q","type","lang","offset").contains(key)) return false;
        }
        return true;
    }

    static void open(Activity a,String url) {
        a.startActivity(BrowserActivity.createIntent(a,url).putExtra("comic_web",true));
    }

    static void toggle(Activity a,String url,String title) {
        if (!bookmarkable(url)) {
            Toast.makeText(a,"请在作品、作者或榜单页面添加书签",Toast.LENGTH_SHORT).show();
            return;
        }
        SharedPreferences prefs=marks(a);
        if (prefs.contains(url)) {
            new Ink.Prompt(a).setTitle("漫画网页书签").setMessage("移除这个网页书签？").setNegativeButton("取消",null)
                    .setPositiveButton("移除",(d,i)->prefs.edit().remove(url).apply()).show();
        } else {
            prefs.edit().putString(url,title==null || title.trim().isEmpty()?url:title).apply();
            Toast.makeText(a,"已添加到漫画网页书签",Toast.LENGTH_SHORT).show();
        }
    }

    static void history(Activity host,String url,String title) {
        if(!bookmarkable(url)) return;
        HttpUrl link=HttpUrl.parse(url);
        if(link==null || !link.host().endsWith(".pixiv.net")
                || !link.encodedPath().matches("/(?:[a-z]{2}/)?(?:artworks|users|works|episodes)/[0-9]+/?")) return;
        SharedPreferences p=host.getSharedPreferences("comic_sources",0);
        String path=link.newBuilder().query(null).fragment(null).build().toString();
        try {
            org.json.JSONArray old=new org.json.JSONArray(p.getString("pixiv.history","[]"));
            org.json.JSONArray entries=new org.json.JSONArray().put(new org.json.JSONObject().put("url",path)
                    .put("title",title==null?path:title));
            for(int i=0;i<old.length() && entries.length()<30;i++)
                if(!path.equals(old.getJSONObject(i).getString("url"))) entries.put(old.get(i));
            p.edit().putString("pixiv.history",entries.toString()).apply();
        } catch(org.json.JSONException ignored) {}
    }

    static void recent(Activity a) {
        SharedPreferences p=a.getSharedPreferences("comic_sources",0);
        try {
            org.json.JSONArray entries=new org.json.JSONArray(p.getString("pixiv.history","[]"));
            String[] titles=new String[entries.length()];
            for(int i=0;i<titles.length;i++) titles[i]=entries.getJSONObject(i).getString("title");
            androidx.appcompat.app.AlertDialog.Builder dialog=Ink.alert(a).setTitle("最近浏览 · Pixiv")
                    .setNegativeButton("关闭",null)
                    .setNeutralButton("清空记录",(d,i)->p.edit().remove("pixiv.history").apply());
            if (entries.length()==0) dialog.setMessage("暂无作品记录");
            else dialog.setItems(titles,(d,i)->{
                String link=entries.optJSONObject(i).optString("url");
                if(bookmarkable(link))open(a,link);
            });
            dialog.show();
        } catch(org.json.JSONException ignored) {}
    }

    static void bookmarks(Activity a) {
        Map<String,?> saved=marks(a).getAll();
        List<String> urls=new ArrayList<>(saved.keySet());
        if (urls.isEmpty()) {
            Toast.makeText(a,"在漫画网页点「书签」保存当前页面",Toast.LENGTH_LONG).show();
            return;
        }
        Collections.sort(urls);
        String[] labels=new String[urls.size()];
        for (int i=0;i<labels.length;i++) labels[i]=saved.get(urls.get(i))+"\n"+Uri.parse(urls.get(i)).getHost();
        Ink.alert(a).setTitle("漫画网页书签").setItems(labels,(d,i)->{
            String url=urls.get(i);
            Ink.alert(a).setTitle(String.valueOf(saved.get(url))).setMessage(url)
                    .setPositiveButton("打开",(v,j)->open(a,url))
                    .setNeutralButton("移除",(v,j)->marks(a).edit().remove(url).apply())
                    .setNegativeButton("取消",null).show();
        }).show();
    }

    static void pixiv(Activity a,String keyword) {
        LinearLayout panel=Ink.column(a);
        Dialog sheet=Ink.sheet(a,panel);
        panel.addView(pixivOptions(a,()->keyword,sheet::dismiss));
        sheet.show();
    }

    static LinearLayout pixivOptions(Activity a, Supplier<String> keyword, Runnable close) {
        LinearLayout panel=Ink.column(a);
        Ink.pad(panel,18,14,18,18);
        LinearLayout header=Ink.row(a);
        TextView title=Ink.text(a,"pixiv",28,Ink.ACCENT,true);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(title,Ink.flex());
        TextView account=Ink.text(a,"登录与账号",13,Ink.MUTED,false);
        account.setCompoundDrawables(null,null,Ink.icon(a,15,Ink.MUTED,16),null);
        account.setCompoundDrawablePadding(Ink.dp(a,4));
        account.setOnClickListener(v->{close.run();pixivLink(a,8,"");});
        Ink.ripple(account);
        account.setMinHeight(Ink.dp(a,48));
        header.addView(account);
        panel.addView(header);
        String[] names={"漫画","插画","作者","日榜","周榜","月榜","漫画频道","Pixiv Comic"};
        String[] sections={"按关键词搜索","漫画排行榜","浏览作品"};
        for(int group=0;group<3;group++) {
            TextView heading=Ink.text(a,sections[group],14,Ink.MUTED,true);
            Ink.pad(heading,0,18,0,9);
            panel.addView(heading);
            List<TextView> links=new ArrayList<>();
            for(int i=group*3;i<Math.min(group*3+3,names.length);i++) {
                final int index=i;
                TextView link=Ink.text(a,names[i],15,Ink.TEXT,true);
                link.setGravity(Gravity.CENTER);
                link.setBackground(group==0?Ink.shape(a,Ink.SOFT,14):Ink.card(a,14));
                link.setMinHeight(Ink.dp(a,50));
                Ink.pad(link,8,8,8,8);
                Ink.ripple(link);
                link.setOnClickListener(v->{
                    String term=keyword.get();
                    if(index<3 && term.isEmpty()) {
                        Toast.makeText(a,"请先输入标签或作者",Toast.LENGTH_SHORT).show();
                        return;
                    }
                    close.run();
                    pixivLink(a,index,term);
                });
                links.add(link);
            }
            panel.addView(Ink.actionRow(links.toArray(new TextView[0])));
        }
        LinearLayout.LayoutParams p=Ink.size(a,-1,-2);
        p.topMargin=Ink.dp(a,12);
        panel.addView(Ink.action(a,"最近浏览 · Pixiv",false,v->{close.run();recent(a);}),p);
        return panel;
    }

    private static void pixivLink(Activity a, int index, String keyword) {
        String tag=Uri.encode(keyword);
        String root="https://www.pixiv.net/";
        String[] urls={root+"tags/"+tag+"/manga?mode=safe",root+"tags/"+tag+"/illustrations?mode=safe",
                root+"search_user.php?nick="+tag,root+"ranking.php?mode=daily&content=manga",
                root+"ranking.php?mode=weekly&content=manga",root+"ranking.php?mode=monthly&content=manga",
                root+"manga","https://comic.pixiv.net/","https://accounts.pixiv.net/login?return_to=https%3A%2F%2Fwww.pixiv.net%2F"};
        open(a,urls[index]);
    }
}
