package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import okio.BufferedSource;

/** Anonymous access to public Pixiv web results. No WebView cookies, account tokens or redirects. */
public final class PixivSource implements ComicSource {
    private static final String ROOT="https://www.pixiv.net/";
    private static final OkHttpClient HTTP=new OkHttpClient.Builder()
            .callTimeout(22,TimeUnit.SECONDS).connectTimeout(9,TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build();
    private static final int JSON_LIMIT=5*1024*1024;
    private Manga current;
    private volatile List<String> previews=Collections.emptyList();
    private volatile boolean tall;

    List<String> previews(){return previews;}
    boolean tall(){return tall;}
    String nextId(){return current==null?"":current.next;}

    public static final class Results {
        public final List<Manga> items=new ArrayList<>();
        public String artistName="",bio="",avatar="",banner="",heading="";
        public boolean more;
        public final List<String> suggestions=new ArrayList<>();
    }

    private static boolean validId(String id){
        return id!=null && id.matches("[1-9][0-9]{0,14}");
    }

    public static String publicId(String input,boolean artist){
        if(input==null)return "";
        String value=input.trim();
        if(validId(value))return value;
        HttpUrl url=HttpUrl.parse(value);
        if(url==null || !url.isHttps() || !url.host().equals("www.pixiv.net") || url.port()!=443
                || !url.username().isEmpty() || !url.password().isEmpty()
                || !url.encodedPath().matches("/([a-z]{2}(-[a-z]{2})?/)?"+(artist?"users":"artworks")+"/[1-9][0-9]{0,14}/?"))return "";
        return url.encodedPath().replaceFirst("/$","").replaceFirst(".*/","");
    }

    public static String workLink(String id){
        if(!validId(id))throw new IllegalArgumentException("作品 ID 无效");
        return ROOT+"artworks/"+id;
    }

    static HttpUrl picture(String raw) throws IOException {
        HttpUrl url=raw==null?null:HttpUrl.parse(raw);
        if(url==null || !url.isHttps() || !"i.pximg.net".equals(url.host()) || url.port()!=443
                || !url.username().isEmpty() || !url.password().isEmpty() || url.encodedPath().contains("/limit/"))
            throw new IOException("图片不可用，请前往原站");
        return url;
    }

    private static Request request(HttpUrl url){
        return new Request.Builder().url(url).header("Referer",ROOT).build();
    }

    private static JSONObject json(HttpUrl url) throws Exception {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        try(Response r=HTTP.newCall(request(url)).execute()){
            if(r.code()==429)throw new IOException("请求频繁，请稍后重试");
            if(!r.isSuccessful()||r.body()==null)throw new IOException("Pixiv 请求失败，HTTP "+r.code());
            BufferedSource src=r.body().source();
            if(src.request(JSON_LIMIT+1L))throw new IOException("Pixiv 返回的数据过大");
            JSONObject data=new JSONObject(src.readUtf8());
            if(data.optBoolean("error"))throw new IOException("暂时无法访问，请在 Pixiv 原站查看");
            return data;
        }
    }

    private static HttpUrl.Builder endpoint(String path){
        return HttpUrl.get(ROOT+"ajax/"+path).newBuilder().addQueryParameter("lang","zh");
    }

    private static String string(JSONObject obj,String key){
        return obj==null || obj.isNull(key)?"":obj.optString(key,"").trim();
    }

    private static boolean allowed(JSONObject item,boolean ranked){
        if(item==null)return false;
        if(ranked){
            JSONObject flags=item.optJSONObject("illust_content_type");
            return flags!=null && flags.optInt("sexual",-1)==0 && !flags.optBoolean("grotesque")
                    && !item.optBoolean("is_masked",true);
        }
        return item.optInt("xRestrict",-1)==0 && item.optInt("restrict",-1)==0
                && item.optInt("visibilityScope",0)==0 && !item.optBoolean("isMasked")
                && !item.optBoolean("isUnlisted") && !item.optBoolean("isLoginOnly");
    }

    static String chinese(String text){
        return text.matches("(?s).*[一-鿿].*") && !text.matches("(?s).*[ぁ-ヿ].*")?text:"";
    }
    private static void localize(Manga m,String tag,JSONObject labels){
        for(String lang:new String[]{"zh","zh_tw","en"}){
            String name=chinese(string(labels,lang));
            if(!name.isEmpty()){m.tagNames.put(tag,name);return;}
        }
    }

    static Manga parse(JSONObject item,boolean ranked) {
        if(!allowed(item,ranked))return null;
        int type=item.optInt(ranked?"illust_type":"illustType",-1);
        String id=string(item,ranked?"illust_id":"id");
        int pages=item.optInt(ranked?"illust_page_count":"pageCount",0);
        if(!validId(id) || (type!=0 && type!=1) || pages<1 || pages>1000)return null;
        Manga m=new Manga();
        m.source=ComicSources.PIX;
        m.id=id;
        m.webUrl=workLink(id);
        m.title=string(item,"title");
        if(m.title.isEmpty())m.title="作品 "+id;
        JSONObject translation=item.optJSONObject("titleCaptionTranslation");
        m.zhTitle=chinese(string(translation,"workTitle"));
        m.zhCaption=chinese(Jsoup.parseBodyFragment(string(translation,"workCaption")).text());
        m.author=string(item,ranked?"user_name":"userName");
        m.creatorId=string(item,ranked?"user_id":"userId");
        if(!validId(m.creatorId))m.creatorId="";
        m.avatar=string(item,ranked?"profile_img":"profileImageUrl");
        m.status=type==1?"漫画":"插画";
        m.pageCount=pages;
        m.width=item.optInt("width");
        m.height=item.optInt("height");
        m.views=ranked?item.optInt("view_count"):0;
        m.rank=ranked?item.optInt("rank"):0;
        m.coverUrl=string(item,"url");
        if(m.coverUrl.isEmpty()){
            JSONObject urls=item.optJSONObject("urls");
            m.coverUrl=string(urls,"small");
            if(m.coverUrl.isEmpty())m.coverUrl=string(urls,"regular");
        }
        try {picture(m.coverUrl);} catch(IOException invalid){return null;}
        String date=string(item,"createDate");
        if(date.length()>=10)m.year=date.substring(0,10);
        String description=string(item,"description");
        if(!description.isEmpty())m.description=Jsoup.parseBodyFragment(description).text();
        else m.description="";
        JSONObject tagGroup=item.optJSONObject("tags");
        JSONArray tags=tagGroup==null?item.optJSONArray("tags"):tagGroup.optJSONArray("tags");
        if(tags!=null)for(int i=0;i<tags.length() && m.tags.size()<24;i++){
            JSONObject tag=tags.optJSONObject(i);
            String text=tag!=null?string(tag,"tag"):tags.optString(i,"");
            if("R-18".equalsIgnoreCase(text)||"R-18G".equalsIgnoreCase(text))return null;
            if(!text.isEmpty())m.tags.add(text);
            if(tag!=null)localize(m,text,tag.optJSONObject("translation"));
        }
        JSONObject nav=item.optJSONObject("seriesNavData");
        if(nav!=null && validId(string(nav,"seriesId"))){
            m.seriesId=string(nav,"seriesId");m.seriesTitle=string(nav,"title");
            String previous=string(nav.optJSONObject("prev"),"id"),next=string(nav.optJSONObject("next"),"id");
            if(validId(previous))m.previous=previous;
            if(validId(next))m.next=next;
        }
        m.note=m.status+" · "+m.pageCount+" 页";
        return m;
    }

    static Results results(JSONArray data,boolean ranked,boolean more) throws Exception {
        Results result=new Results();
        for(int i=0;i<data.length();i++){
            Manga m=parse(data.optJSONObject(i),ranked);
            if(m!=null)result.items.add(m);
        }
        result.more=more && data.length()>0;
        return result;
    }

    /** Empty queries are the public charts. Web page numbers start at one. */
    public Results browse(String term,int page,boolean illustration,boolean title,String period) throws Exception {
        if(page<1)throw new IOException("页码无效");
        String type=illustration?"illust":"manga";
        if(term.isEmpty()){
            if(!Arrays.asList("daily","weekly","monthly").contains(period))throw new IOException("榜单无效");
            HttpUrl url=HttpUrl.get(ROOT+"ranking.php").newBuilder().addQueryParameter("mode",period)
                    .addQueryParameter("content",type).addQueryParameter("format","json")
                    .addQueryParameter("p",String.valueOf(page)).build();
            JSONObject o=json(url);
            return results(o.getJSONArray("contents"),true,o.optInt("next",0)>page);
        }
        if(term.length()>160 || term.equals(".") || term.equals(".."))throw new IOException("请换一个搜索词");
        HttpUrl url=endpoint("search/"+(illustration?"illustrations":"manga"))
                .addPathSegment(term).addQueryParameter("word",term).addQueryParameter("mode","safe")
                .addQueryParameter("s_mode",title?"s_tc":"s_tag").addQueryParameter("type",type)
                .addQueryParameter("p",String.valueOf(page)).build();
        JSONObject body=json(url).getJSONObject("body");
        JSONObject group=body.getJSONObject(type);
        Results found=results(group.getJSONArray("data"),false,group.optInt("lastPage",page)>page);
        JSONObject translations=body.optJSONObject("tagTranslation");
        if(translations!=null)for(Manga item:found.items)
            for(String tag:item.tags)localize(item,tag,translations.optJSONObject(tag));
        JSONArray tags=body.optJSONArray("relatedTags");
        if(tags!=null)for(int i=0;i<tags.length();i++)found.suggestions.add(tags.optString(i));
        return found;
    }

    public Results discover(int page,boolean illustration,String mode)throws Exception {
        if("latest".equals(mode))return browse(illustration?"イラスト":"漫画",page,illustration,false,"daily");
        if(!"recommended".equals(mode))return browse("",page,illustration,false,mode);
        JSONObject body=json(endpoint("search/suggestion").build()).getJSONObject("body");
        Results results=results(body.getJSONArray("thumbnails"),false,false);
        results.items.removeIf(m->illustration!="插画".equals(m.status));
        JSONObject tags=body.getJSONObject("popularTags");
        JSONArray popular=tags.optJSONArray(illustration?"illust":"manga");
        if(popular==null)popular=tags.optJSONArray("illust");
        if(popular!=null)for(int i=0;i<popular.length();i++)
            results.suggestions.add(string(popular.optJSONObject(i),"tag"));
        if(results.items.isEmpty())results.items.addAll(browse("",1,illustration,false,"weekly").items);
        return results;
    }

    public Results related(String id)throws Exception{
        workLink(id);
        JSONObject body=json(endpoint("illust/"+id+"/recommend/init").addQueryParameter("limit","18").build())
                .getJSONObject("body");
        Results out=results(body.getJSONArray("illusts"),false,false);
        out.heading="相似作品";
        return out;
    }

    public Results series(String id,int page)throws Exception{
        if(!validId(id)||page<1)throw new IOException("系列编号无效");
        JSONObject body=json(endpoint("series/"+id).addQueryParameter("p",String.valueOf(page)).build()).getJSONObject("body");
        JSONObject book=body.getJSONArray("illustSeries").getJSONObject(0);
        JSONArray order=body.getJSONObject("page").getJSONArray("series");
        Map<String,Integer> indexes=new HashMap<>();
        for(int i=0;i<order.length();i++){
            JSONObject row=order.getJSONObject(i);
            indexes.put(row.getString("workId"),row.getInt("order"));
        }
        Results result=results(body.getJSONObject("thumbnails").getJSONArray("illust"),false,false);
        result.items.removeIf(item->!indexes.containsKey(item.id));
        for(Manga m:result.items)m.rank=indexes.get(m.id);
        result.items.sort((a,b)->Integer.compare(b.rank,a.rank));
        result.more=!indexes.isEmpty() && Collections.min(indexes.values())>1;
        result.heading=string(book,"title")+" · "+book.optInt("total")+" 篇";
        return result;
    }

    public Results profile(String user,int page,int type)throws Exception{
        if(!validId(user)||page<1)throw new IOException("画师 ID 无效");
        Results out=new Results();
        if(page==1){
            JSONObject info=json(endpoint("user/"+user).addQueryParameter("full","1").build()).getJSONObject("body");
            out.artistName=string(info,"name");out.bio=string(info,"comment");out.avatar=string(info,"imageBig");
            JSONObject bg=info.optJSONObject("background");
            if(bg!=null && !bg.optBoolean("isPrivate"))out.banner=string(bg,"url");
        }
        JSONObject all=json(endpoint("user/"+user+"/profile/all").build()).getJSONObject("body");
        List<String> ids=new ArrayList<>();
        for(String key:new String[]{"manga","illusts"}){
            if(type==1 && key.equals("illusts")||type==2 && key.equals("manga"))continue;
            JSONObject group=all.optJSONObject(key);
            if(group==null)continue;
            Iterator<String> it=group.keys();
            while(it.hasNext()){String id=it.next();if(validId(id))ids.add(id);}
        }
        ids.sort((a,b)->Long.compare(Long.parseLong(b),Long.parseLong(a)));
        int start=(page-1)*24,end=Math.min(start+24,ids.size());
        if(start>=end)return out;
        HttpUrl.Builder url=endpoint("user/"+user+"/profile/illusts")
                .addQueryParameter("work_category",type==1?"manga":"illustManga")
                .addQueryParameter("is_first_page",page==1?"1":"0");
        for(int i=start;i<end;i++)url.addQueryParameter("ids[]",ids.get(i));
        JSONObject works=json(url.build()).getJSONObject("body").optJSONObject("works");
        if(works!=null)for(int i=start;i<end;i++){
            Manga m=parse(works.optJSONObject(ids.get(i)),false);
            if(m!=null && user.equals(m.creatorId))out.items.add(m);
        }
        out.more=end<ids.size();
        return out;
    }

    public Results artist(String user) throws Exception {
        if(!validId(user))throw new IOException("请填写画师 ID 或主页链接");
        JSONObject body=json(endpoint("user/"+user+"/profile/top").build()).getJSONObject("body");
        Results result=new Results();
        for(String type:new String[]{"manga","illusts"}){
            JSONObject entries=body.optJSONObject(type);
            if(entries==null)continue;
            Iterator<String> keys=entries.keys();
            while(keys.hasNext()){
                Manga m=parse(entries.optJSONObject(keys.next()),false);
                if(m!=null && user.equals(m.creatorId))result.items.add(m);
            }
        }
        result.items.sort((a,b)->Long.compare(Long.parseLong(b.id),Long.parseLong(a.id)));
        return result;
    }

    @Override public List<Manga> find(String term,int page,String feed) throws Exception {
        return browse(term,page+1,false,false,"daily").items;
    }

    @Override public Manga detail(String id) throws Exception {
        workLink(id);
        Manga m=parse(json(endpoint("illust/"+id).build()).getJSONObject("body"),false);
        if(m==null || !m.id.equals(id))throw new IOException("仅支持公开的全年龄漫画和静态插画，请前往原站");
        current=m;
        return m;
    }

    @Override public List<Chapter> directory(String id) throws Exception {
        Manga m=current!=null && id.equals(current.id)?current:detail(id);
        Chapter chapter=new Chapter();
        chapter.id=id;
        chapter.number=chapter.volume="";
        chapter.title=m.status+" · 全 "+m.pageCount+" 页";
        chapter.language="原文";
        chapter.group=m.author;
        chapter.pageCount=m.pageCount;
        return Collections.singletonList(chapter);
    }

    static List<String> pageLinks(JSONArray entries,int count) throws Exception {
        if(count<=0 || entries.length()!=count)throw new IOException("作品页数变化，请刷新详情");
        List<String> pages=new ArrayList<>();
        for(int i=0;i<count;i++){
            JSONObject urls=entries.getJSONObject(i).getJSONObject("urls");
            pages.add(picture(string(urls,"regular")).toString());
        }
        return pages;
    }

    @Override public List<String> pages(String id)throws Exception{return pages(id,0);}
    public List<String> pages(String id,int quality)throws Exception{
        Manga m=detail(id);
        JSONArray data=json(endpoint("illust/"+id+"/pages").build()).getJSONArray("body");
        List<String> links=pageLinks(data,m.pageCount),thumbs=new ArrayList<>();
        int longPages=0;
        for(int i=0;i<data.length();i++){
            JSONObject page=data.getJSONObject(i),urls=page.getJSONObject("urls");
            if(page.optInt("width")>0 && page.optInt("height")>2.6*page.optInt("width"))longPages++;
            String small=string(urls,"small");
            thumbs.add(small.isEmpty()?links.get(i):picture(small).toString());
            String url=string(urls,quality==1?"small":quality==2?"original":"regular");
            if(!url.isEmpty())links.set(i,picture(url).toString());
        }
        previews=thumbs;
        tall=longPages*2>=data.length();
        return links;
    }

    @Override public File image(String url,File target) throws Exception {
        return ComicImages.fetch(HTTP,request(picture(url)),target);
    }
}
