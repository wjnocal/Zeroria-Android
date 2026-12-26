package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.AlertDialog;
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
                || host.equals("www.deviantart.com") || host.equals("bgm.tv"))) return false;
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
            new AlertDialog.Builder(a).setMessage("移除这个网页书签？").setNegativeButton("取消",null)
                    .setPositiveButton("移除",(d,i)->prefs.edit().remove(url).apply()).show();
        } else {
            prefs.edit().putString(url,title==null || title.trim().isEmpty()?url:title).apply();
            Toast.makeText(a,"已添加到漫画网页书签",Toast.LENGTH_SHORT).show();
        }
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
        new AlertDialog.Builder(a).setTitle("漫画网页书签").setItems(labels,(d,i)->{
            String url=urls.get(i);
            new AlertDialog.Builder(a).setTitle(String.valueOf(saved.get(url))).setMessage(url)
                    .setPositiveButton("打开",(v,j)->open(a,url))
                    .setNeutralButton("移除",(v,j)->marks(a).edit().remove(url).apply())
                    .setNegativeButton("取消",null).show();
        }).show();
    }

    static void pixiv(Activity a,String keyword) {
        String tag=Uri.encode(keyword);
        String root="https://www.pixiv.net/";
        String[] names={"漫画 · 标签搜索","插画 · 标签搜索","作者搜索","漫画日榜","漫画周榜","漫画月榜","Pixiv 漫画频道","Pixiv Comic","登录 / 账号"};
        String[] urls={root+"tags/"+tag+"/manga?mode=safe",root+"tags/"+tag+"/illustrations?mode=safe",
                root+"search_user.php?nick="+tag,root+"ranking.php?mode=daily&content=manga",
                root+"ranking.php?mode=weekly&content=manga",root+"ranking.php?mode=monthly&content=manga",
                root+"manga","https://comic.pixiv.net/","https://accounts.pixiv.net/login?return_to=https%3A%2F%2Fwww.pixiv.net%2F"};
        new AlertDialog.Builder(a).setTitle("Pixiv · 官方网页").setItems(names,(d,i)->{
            if (i<3 && keyword.isEmpty()) {
                Toast.makeText(a,"请先在搜索框输入标签或作者",Toast.LENGTH_SHORT).show();
                return;
            }
            open(a,urls[i]);
        }).show();
    }
}
