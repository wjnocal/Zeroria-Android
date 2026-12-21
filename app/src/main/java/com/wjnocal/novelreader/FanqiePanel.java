package com.wjnocal.novelreader;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import static com.wjnocal.novelreader.Ink.*;

/** The two home sections have independent requests and caches. */
final class FanqiePanel {
    final LinearLayout root;
    private final PlazaActivity a;
    private final SharedPreferences cache;
    private final LinearLayout picks, boards, rows;
    private final ExecutorService pages = Executors.newFixedThreadPool(2);
    private final ExecutorService details = Executors.newFixedThreadPool(4);
    private final List<Future<?>> work = new ArrayList<>();
    private final TextView[] tabs = new TextView[2];
    private final TextView categoryButton;
    private int channel, rotation, homeTicket;
    private volatile int rankTicket;
    private String category, name;
    private boolean fresh;
    private JSONArray choices = new JSONArray();
    private JSONArray selected = new JSONArray();
    private static final long AGE = 15 * 60_000L;

    FanqiePanel(PlazaActivity activity) {
        a = activity;
        cache = a.getSharedPreferences("fanqie-plaza",0);
        root = column(a);
        picks = column(a);
        root.addView(picks);
        boards = row(a);
        boards.setBackground(shape(a, SURFACE, 18));
        pad(boards,4,4,8,4);
        for(int i=0;i<2;i++) {
            final boolean newBooks = i==1;
            TextView t = text(a,newBooks?"新书榜":"阅读榜",15,TEXT,true);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(v -> {
                if(fresh==newBooks)return;
                fresh=newBooks;
                cache.edit().putBoolean("fresh-"+channel,fresh).apply();
                rank(false);
            });
            tabs[i]=t;
            boards.addView(t,size(a,78,38));
        }
        boards.addView(new View(a),spacer());
        categoryButton=a.link("全部分类",v->choose());
        categoryButton.setSingleLine(true);
        boards.addView(categoryButton);
        root.addView(boards);
        rows=column(a);
        root.addView(rows);
    }

    void pause() {
        ++homeTicket; ++rankTicket;
        for(Future<?> f:work)f.cancel(true);
        work.clear();
    }
    void close() { pause(); pages.shutdownNow(); details.shutdownNow(); }

    void show(int sex, boolean force) {
        pause();
        channel=sex;
        rotation=0;
        fresh=cache.getBoolean("fresh-"+channel,false);
        category=cache.getString("category-"+channel,FanqieCharts.DEFAULTS[channel]);
        name=cache.getString("name-"+channel,FanqieCharts.DEFAULT_NAMES[channel]);
        try { choices=new JSONArray(cache.getString("choices-"+channel,"[]")); }
        catch(JSONException e){choices=new JSONArray();}
        home(force);
        rank(force);
    }

    private JSONObject cached(String key) {
        try { return new JSONObject(cache.getString(key,"{}")); }
        catch(JSONException e){return new JSONObject();}
    }
    private void home(boolean force) {
        int ticket=++homeTicket, sex=channel;
        String key="featured-"+sex;
        JSONObject saved=cached(key);
        selected=saved.optJSONArray("books");
        if(selected==null)selected=new JSONArray();
        boolean reload=force || selected.length()==0 || System.currentTimeMillis()-saved.optLong("time")>AGE;
        renderPicks(reload,false);
        if(!reload)return;
        work.add(pages.submit(()->{
            try {
                JSONObject state=FanqieCharts.state(FanqieCharts.get("/"),"home");
                JSONArray books=FanqieCharts.parseBooks(state,sex,"");
                String update=new JSONObject().put("books",books).put("time",System.currentTimeMillis()).toString();
                a.runOnUiThread(()->{
                    if(ticket!=homeTicket)return;
                    cache.edit().putString(key,update).apply();
                    selected=books;
                    renderPicks(false,false);
                });
            } catch(Exception error) {
                a.runOnUiThread(()->{if(ticket==homeTicket)renderPicks(false,true);});
            }
        }));
    }
    private void renderPicks(boolean loading,boolean error) {
        picks.removeAllViews();
        LinearLayout header=row(a);
        header.addView(text(a,channel==0?"男频精选":"女频精选",22,TEXT,true),flex());
        if(error)header.addView(a.link("重试",v->home(true)));
        else if(selected.length()>3)header.addView(a.link("换一批",v->{
            rotation=(rotation+3)%selected.length();
            renderPicks(false,false);
            picks.setAlpha(.55f);picks.animate().alpha(1).setDuration(190).start();
        }));
        picks.addView(header);
        if(selected.length()==0){
            TextView hint=text(a,loading?"正在读取精选作品…":"精选暂不可用",14,MUTED,false);
            pad(hint,0,12,0,22);picks.addView(hint);return;
        }
        LinearLayout line=row(a);line.setGravity(Gravity.TOP);pad(line,0,12,0,20);
        picks.addView(line);
        int height=Math.min(235,Math.round((a.getResources().getConfiguration().screenWidthDp-72)*.46f));
        for(int i=0;i<Math.min(3,selected.length());i++){
            JSONObject book=selected.optJSONObject((rotation+i)%selected.length());
            LinearLayout tile=column(a);LinearLayout.LayoutParams p=flex();
            if(i>0)p.leftMargin=dp(a,16);
            line.addView(tile,p);tile.addView(a.cover(book),size(a,-1,height));
            TextView title=a.label(book);title.setTextSize(14);title.setMinLines(2);pad(title,0,9,0,2);
            tile.addView(title);
            TextView author=text(a,book.optString("author"),12,MUTED,false);
            author.setSingleLine();tile.addView(author);
            tile.setOnClickListener(v->a.detail(book));ripple(tile);
        }
    }

    private void choose() {
        LinearLayout content=column(a);pad(content,16,14,16,12);
        Dialog sheet=sheet(a,content);
        content.addView(text(a,(channel==0?"男频":"女频")+(fresh?"新书榜":"阅读榜")+" · 分类",21,TEXT,true));
        LinearLayout line=null;
        for(int i=0;i<choices.length();i++) {
            JSONObject choice=choices.optJSONObject(i);
            if(choice==null || !choice.optString("id").matches("[0-9]{1,9}"))continue;
            String id=choice.optString("id"),label=choice.optString("name");
            if(line==null||line.getChildCount()==3){line=row(a);content.addView(line);}
            TextView t=text(a,label,14,id.equals(category)?ACCENT:TEXT,true);
            t.setGravity(Gravity.CENTER);t.setBackground(shape(a,id.equals(category)?SOFT:SURFACE,15));
            t.setSelected(id.equals(category));ripple(t);
            LinearLayout.LayoutParams p=flex();p.height=dp(a,46);p.topMargin=dp(a,10);
            if(line.getChildCount()>0)p.leftMargin=dp(a,6);
            line.addView(t,p);
            t.setOnClickListener(v->{
                sheet.dismiss();if(category.equals(id))return;
                category=id;name=label;
                cache.edit().putString("category-"+channel,id).putString("name-"+channel,label).apply();
                rank(false);
            });
        }
        if(choices.length()==0)content.addView(a.link("重新读取分类",v->{sheet.dismiss();rank(true);}));
        content.addView(a.link("查看番茄原榜  ↗",v->a.open(FanqieCharts.SITE+path())));
        sheet.show();
    }
    private String path(){return FanqieCharts.path(channel,fresh,category);}

    private void rank(boolean force) {
        final int ticket=++rankTicket,sex=channel;
        final String path=path(),cat=category,label=name;
        for(int i=0;i<tabs.length;i++){
            boolean on=fresh==(i==1);
            tabs[i].setSelected(on);
            tabs[i].setTextColor(on?ACCENT:MUTED);
            tabs[i].setBackground(on?shape(a,SOFT,15):null);
        }
        categoryButton.setText(name+"  ﹀");
        JSONObject last=cached(path);
        boolean reload=force || !last.has("books") || System.currentTimeMillis()-last.optLong("time")>AGE;
        render(last,reload,false);
        if(!reload)return;
        work.removeIf(Future::isDone);
        work.add(pages.submit(()->{
            try {
                JSONObject data=FanqieCharts.state(FanqieCharts.get(path),"rank");
                if(ticket!=rankTicket)return;
                JSONArray books=FanqieCharts.parseBooks(data,sex,cat);
                JSONArray options=data.getJSONObject("rankCategoryTypeList").getJSONArray(sex==0?"male":"female");
                a.runOnUiThread(()->{
                    if(ticket!=rankTicket)return;
                    choices=options;
                    cache.edit().putString("choices-"+sex,options.toString()).apply();
                });
                List<Future<JSONObject>> tasks=new ArrayList<>();
                for(int i=0;i<books.length();i++) {
                    final JSONObject b=books.getJSONObject(i);
                    b.put("category",label);
                    tasks.add(details.submit(()->{
                        if(ticket!=rankTicket)return null;
                        if(!b.optString("title").isEmpty()&&!b.optString("author").isEmpty())return b;
                        try {
                            JSONObject meta=FanqieCharts.metadata(FanqieCharts.get("/page/"+b.getString("id")));
                            return b.put("title",meta.getString("title")).put("author",meta.optString("author"))
                                    .put("intro",meta.optString("intro"));
                        }catch(Exception e){return null;}
                    }));
                }
                JSONArray visible=new JSONArray();
                for(Future<JSONObject> task:tasks) {
                    JSONObject b=task.get();
                    if(ticket!=rankTicket)return;
                    if(b!=null)visible.put(b);
                }
                if(visible.length()==0 && books.length()>0)throw new JSONException("未读到作品详情");
                boolean partial=books.length()!=visible.length();
                JSONObject update=new JSONObject().put("books",visible).put("time",System.currentTimeMillis())
                        .put("total",data.optInt("total_num")).put("partial",partial);
                a.runOnUiThread(()->{
                    if(ticket!=rankTicket)return;
                    if(!partial)cache.edit().putString(path,update.toString()).apply();
                    render(update,false,false);
                });
            } catch(Exception e){
                a.runOnUiThread(()->{if(ticket==rankTicket)render(last,false,true);});
            }
        }));
    }

    private void render(JSONObject page,boolean loading,boolean error){
        rows.removeAllViews();
        JSONArray books=page.optJSONArray("books");
        int count=books==null?0:books.length();
        LinearLayout info=row(a);
        String status=loading?"正在更新…":error?(count>0?"已保留上次结果":"暂未获取榜单"):
                page.optBoolean("partial")?"部分书名未返回":count==0?"该分类暂无上榜作品":"按在读人数排名";
        info.addView(text(a,status,13,MUTED,false),flex());
        if(!loading)info.addView(a.link(error?"重试":"刷新",v->rank(true)));
        info.addView(a.link("原榜 ↗",v->a.open(FanqieCharts.SITE+path())));
        rows.addView(info);
        for(int i=0;i<count;i++)a.addRow(rows,books.optJSONObject(i));
        if(!loading && (count==0||page.optInt("total")>count))
            rows.addView(action(a,count==0?"选择其他分类":"到番茄查看完整榜单  ↗",false,
                    v->{if(count==0)choose();else a.open(FanqieCharts.SITE+path());}));
    }
}
