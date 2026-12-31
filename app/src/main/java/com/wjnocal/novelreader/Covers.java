package com.wjnocal.novelreader;

import android.content.*;
import android.net.Uri;
import android.os.*;
import android.graphics.*;
import android.util.LruCache;
import android.widget.ImageView;
import com.wjnocal.novelreader.data.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;
import okhttp3.*;
import org.json.*;

public final class Covers {
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final ExecutorService pool=Executors.newFixedThreadPool(4);
    // Opening a local shelf should not initialize the TLS stack.
    private static final class Network {
        static final OkHttpClient CLIENT = new OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build();
    }
    private static final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(12<<20){
        protected int sizeOf(String id,Bitmap image){return image.getByteCount();}
    };
    private static final Map<String,List<Consumer<Bitmap>>> loading=new HashMap<>();
    private static final Set<Long> pending=new LinkedHashSet<>();
    private static boolean busy;
    static WeakReference<MainActivity> shelf=new WeakReference<>(null);
    private static String clean(String s){
        return s==null?"":java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC)
                .replaceAll("[^\\p{L}\\p{N}]","").toLowerCase(Locale.ROOT);
    }
    static String key(String title,String author){
        String writer=clean(author),name=clean(title);
        return writer.isEmpty()||name.isEmpty()||writer.matches("未知|未知作者|佚名|匿名|不详")?"":name+"|"+writer;
    }
    static void index(Context c,JSONArray array){
        SharedPreferences index=c.getSharedPreferences("plaza-id",0);
        SharedPreferences.Editor save=index.edit();
        Map<String,String> batch=new HashMap<>();
        for(int i=0;i<array.length();i++){
            JSONObject item=array.optJSONObject(i);
            if(item==null)continue;
            String k=key(item.optString("title"),item.optString("author")),id=item.optString("id");
            if(k.isEmpty()||!id.matches("[0-9]{1,16}"))continue;
            String previous=batch.containsKey(k)?batch.get(k):index.getString(k,id);
            batch.put(k,id.equals(previous)?id:"ambiguous");
        }
        for(Map.Entry<String,String> e:batch.entrySet())save.putString(e.getKey(),e.getValue());
        save.apply();
    }
    static boolean missing(BookEntity b){
        return b!=null&&b.fileType!=null&&b.fileType.startsWith("online-")&&b.storageDirPath!=null
            &&(b.coverPath==null||b.coverPath.isEmpty())&&!key(b.title,b.author).isEmpty();
    }
    public static void enqueue(Context c,long id){
        if(c==null)return;
        Context app=c.getApplicationContext();
        main.post(()->{pending.add(id);next(app);});
    }
    public static void enqueueFanqie(Context c,long id,String workId,String url){
        String safe=FanqieCharts.imageUrl(url);
        if(safe.isEmpty() || !workId.matches("[0-9]{10,22}"))return;
        Context app=c.getApplicationContext();
        main.post(()->load(app,"fq-"+workId,safe,bitmap->{
            if(bitmap==null)return;
            pool.execute(()->{
                BookDao dao=AppDatabase.getInstance(app).bookDao();
                BookEntity book=dao.getById(id);
                if(missing(book))saveCover(dao,book,bitmap,"fq-"+workId);
            });
        }));
    }

    private static void saveCover(BookDao dao,BookEntity book,Bitmap bitmap,String name){
        File folder=new File(book.storageDirPath);
        if(!folder.isDirectory())return;
        File file=new File(folder,name+".jpg");
        try(FileOutputStream out=new FileOutputStream(file)){
            if(!bitmap.compress(Bitmap.CompressFormat.JPEG,93,out))return;
        }catch(IOException ignored){return;}
        if(dao.fillCover(book.id,book.title,book.author,book.storageDirPath,file.getAbsolutePath(),System.currentTimeMillis())>0){
            main.post(()->{MainActivity a=shelf.get();if(a!=null&&!a.isFinishing()&&!a.isDestroyed())a.onShelfUpdated();});
        }
    }

    private static void next(Context c){
        if(busy||pending.isEmpty())return;
        busy=true;long id=pending.iterator().next();
        Runnable done=()->{pending.remove(id);busy=false;main.postDelayed(()->next(c),600);};
        pool.execute(()->{
            BookDao dao=AppDatabase.getInstance(c).bookDao();
            BookEntity b=dao.getById(id);
            BookOrigin origin=dao.getOrigin(id);
            main.post(()->{
                if(!missing(b)||(origin!=null&&("fanqie".equals(origin.sourceId)||"tomato".equals(origin.sourceId)))){done.run();return;}
                String k=key(b.title,b.author);
                SharedPreferences ids=c.getSharedPreferences("plaza-id",0);
                Runnable save=()->{
                    String coverID=ids.getString(k,"");
                    if(!coverID.matches("[0-9]{1,16}")){done.run();return;}
                    load(c,coverID,bitmap->{
                        if(bitmap==null){done.run();return;}
                        pool.execute(()->{
                            try{saveCover(dao,b,bitmap,"qidian-"+coverID);}
                            finally{main.post(done);}
                        });
                    });
                };
                if(ids.contains(k)){save.run();return;}
                try{
                    Portal p=new Portal(c,"https://m.qidian.com/search?kw="+Uri.encode(b.title),true);
                    p.read(0,rows->{p.close();if(rows!=null)index(c,rows);save.run();});
                }catch(RuntimeException unavailable){done.run();}
            });
        });
    }
    static void bind(ImageView view,String id){
        bind(view,id,null);
    }
    static void bindFanqie(ImageView view,String id,String url){
        String safe=FanqieCharts.imageUrl(url);
        if(!safe.isEmpty() && id.matches("[0-9]{10,22}"))bind(view,"fq-"+id,safe);
    }
    private static void bind(ImageView view,String id,String url){
        view.setTag(id);view.setImageDrawable(null);
        WeakReference<ImageView> ref=new WeakReference<>(view);
        bind(ref,id,url,0);
    }
    private static void bind(WeakReference<ImageView> ref,String id,String url,int attempt){
        ImageView v=ref.get();
        if(v==null||!id.equals(v.getTag()))return;
        load(v.getContext().getApplicationContext(),id,url,image->{
            ImageView dest=ref.get();
            if(dest==null||!id.equals(dest.getTag()))return;
            if(image!=null){
                dest.animate().cancel();
                dest.setImageBitmap(image);
                if (Ink.motionEnabled(dest.getContext())) {
                    dest.setAlpha(.6f);
                    dest.animate().alpha(1).setDuration(160).start();
                } else dest.setAlpha(1f);
            }
            else if(attempt<2)main.postDelayed(()->{
                ImageView visible=ref.get();
                if(visible!=null&&visible.isAttachedToWindow())bind(ref,id,url,attempt+1);
            },attempt==0?12000:45000);
        });
    }
    private static void load(Context c,String id,Consumer<Bitmap> result){
        load(c,id,null,result);
    }
    private static void load(Context c,String id,String remote,Consumer<Bitmap> result){
        if(remote==null && !id.matches("[0-9]{1,16}")){result.accept(null);return;}
        Bitmap image=cache.get(id);
        if(image!=null){result.accept(image);return;}
        if(loading.containsKey(id)){loading.get(id).add(result);return;}
        List<Consumer<Bitmap>> waiting=new ArrayList<>();waiting.add(result);loading.put(id,waiting);
        pool.execute(()->{
            Bitmap loaded=null;
            try{loaded=fetch(c,id,remote);}catch(RuntimeException ignored){}
            Bitmap ready=loaded;
            main.post(()->{
                if(ready!=null)cache.put(id,ready);
                for(Consumer<Bitmap> callback:loading.remove(id))callback.accept(ready);
            });
        });
    }
    private static Bitmap fetch(Context c,String id,String remote){
        File folder=new File(c.getCacheDir(),"plaza-covers");folder.mkdirs();
        File file=new File(folder,id+".jpg");
        Bitmap old=file.isFile()?BitmapFactory.decodeFile(file.getPath()):null;
        if(old!=null&&System.currentTimeMillis()-file.lastModified()<604800000L)return old;
        for(int attempt=0;attempt<3;attempt++){
            if(attempt>0)SystemClock.sleep(attempt*450L);
            String url=remote!=null?remote:"https://bookcover.yuewen.com/qdbimg/349573/"+id+"/"+(attempt==2?"300":"180");
            try(Response response=Network.CLIENT.newCall(new Request.Builder().url(url).build()).execute()){
                if(response.code()==429||response.code()==403)break;
                if(!response.isSuccessful()||response.body()==null)continue;
                byte[] bytes=response.peekBody(2_000_001).bytes();
                if(bytes.length>2_000_000)continue;
                BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
                if(o.outWidth<80||o.outWidth>1600||o.outHeight<=o.outWidth||o.outHeight>2400)continue;
                Bitmap b=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                if(b==null)continue;
                try(FileOutputStream out=new FileOutputStream(file)){out.write(bytes);}catch(IOException ignored){}
                File[] files=folder.listFiles();
                if(files!=null&&files.length>400){
                    Arrays.sort(files,Comparator.comparingLong(File::lastModified));
                    for(int i=0;i<files.length-360;i++)files[i].delete();
                }
                return b;
            }catch(IOException ignored){}
        }
        return old;
    }
}
