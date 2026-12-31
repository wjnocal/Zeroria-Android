package com.wjnocal.novelreader.online;

import android.content.Context;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import com.wjnocal.novelreader.data.AppDatabase;
import java.io.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.*;
import okio.ByteString;

/** Import into an isolated directory. Archive and provider names never become output paths. */
public final class ArchiveSource implements ComicSource {
    public static final String ID="local-archive";
    private final Context context;
    private final File root;
    public ArchiveSource(Context context) {
        this.context=context.getApplicationContext();
        root=new File(context.getFilesDir(),"manga/"+ID);
    }
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final Pattern IMAGE = Pattern.compile(".*\\.(png|jpe?g|gif|webp|bmp|avif)$");

    static String sortKey(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        Matcher numbers = NUMBER.matcher(lower);
        StringBuilder key = new StringBuilder(lower.length() + 20);
        int last = 0;
        while (numbers.find()) {
            key.append(lower, last, numbers.start());
            int first = numbers.start(), end = numbers.end();
            while (first < end - 1 && lower.charAt(first) == '0') first++;
            // Same minimum width as %020d, including very long digit sequences.
            for (int i = end - first; i < 20; i++) key.append('0');
            key.append(lower, first, end);
            last = end;
        }
        return key.append(lower, last, lower.length()).toString();
    }
    private static boolean picture(String name) {
        return name.length()<1024 && !name.contains("__MACOSX") && !name.contains("..") &&
                IMAGE.matcher(name.toLowerCase(Locale.ROOT)).matches();
    }
    private static class Importer {
        private final File dir;
        private final List<String> names=new ArrayList<>();
        private final Map<String,File> files=new HashMap<>();
        private final byte[] buffer = new byte[32768];
        long sum;
        Importer(File dir) {this.dir=dir;}
        void page(InputStream stream,String name) throws IOException {
            if(stream==null || files.containsKey(name) || names.size()>=5000) throw new IOException("页数或文件名异常");
            File file=new File(dir,"tmp"+names.size());
            try(FileOutputStream out=new FileOutputStream(file)) {
                int n;
                long size=0;
                while((n=stream.read(buffer))!=-1) {
                    if ((size+=n)>40L*1024*1024 || (sum+=n)>2L*1024*1024*1024 || Thread.currentThread().isInterrupted())
                        throw new IOException("漫画过大或已取消");
                    out.write(buffer,0,n);
                }
            }
            BitmapFactory.Options b=new BitmapFactory.Options();
            b.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.toString(),b);
            if (b.outWidth<=0 || b.outHeight<=0) throw new IOException("图片格式不支持");
            files.put(name,file);
            names.add(name);
        }
        void finish(String title) throws IOException {
            if(names.isEmpty()) throw new IOException("未找到支持的图片");
            Map<String, String> keys = new HashMap<>();
            for (String name : names) keys.put(name, sortKey(name));
            names.sort(Comparator.comparing(keys::get));
            for(int i=0;i<names.size();i++)
                if(!files.get(names.get(i)).renameTo(new File(dir,"p"+i))) throw new IOException("无法保存图片");
            try(DataOutputStream out=new DataOutputStream(new FileOutputStream(new File(dir,"index")))) {
                out.writeInt(names.size());out.writeUTF(title);
            }
        }
    }
    public synchronized long add(Uri uri,boolean folder) throws Exception {
        String id=ByteString.encodeUtf8(uri.toString()).sha256().hex();
        AppDatabase db=AppDatabase.getInstance(context);
        com.wjnocal.novelreader.data.MangaRemoteBook old=db.mangaRemoteBookDao().find(ID,id);
        if(old!=null && new File(root,id+"/index").isFile()) return old.bookId;
        if(!root.mkdirs() && !root.isDirectory()) throw new IOException("无法建立目录");
        File temp=new File(root,"part-"+UUID.randomUUID());
        if(!temp.mkdir()) throw new IOException("存储空间不足");
        try {
            String title="本地漫画";
            Uri doc=folder?DocumentsContract.buildDocumentUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri)):uri;
            try(Cursor cursor=context.getContentResolver().query(doc,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                if(cursor!=null && cursor.moveToFirst()) title=cursor.getString(0).replaceFirst("(?i)\\.(zip|cbz)$","");
            }
            Importer importer=new Importer(temp);
            if(folder) {
                Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri));
                try(Cursor list=context.getContentResolver().query(children,new String[]{"document_id","_display_name"},null,null,null)) {
                    if (list==null) throw new IOException("无法访问图片文件夹");
                    while(list.moveToNext()) {
                        String name=list.getString(1);
                        if (!picture(name)) continue;
                        Uri child=DocumentsContract.buildDocumentUriUsingTree(uri,list.getString(0));
                        try(InputStream in=context.getContentResolver().openInputStream(child)){importer.page(in,name);}
                    }
                }
            } else {
                try(InputStream in=context.getContentResolver().openInputStream(uri)) { readZip(in,importer); }
            }
            importer.finish(title);
            if (!temp.renameTo(new File(root,id))) throw new IOException("无法保存漫画");
            long bookId=MangaShelf.save(context,detail(id),directory(id));
            db.bookDao().updateMangaCover(bookId,new File(root,id+"/p0").getPath());
            return bookId;
        } finally {
            File[] left=temp.listFiles();
            if(left!=null) for(File f:left) f.delete();
            temp.delete();
        }
    }
    private static void readZip(InputStream input,Importer importer) throws IOException {
        if (input==null) throw new IOException("文件不可用");
        File zip=new File(importer.dir,"input");
        try {
            try(OutputStream out=new FileOutputStream(zip)){
                byte[] bytes=new byte[65536]; int n; long size=0;
                while((n=input.read(bytes))!=-1){
                    if((size+=n)>2L*1024*1024*1024)throw new IOException("压缩包超过限制");
                    out.write(bytes,0,n);
                }
            }
            try(ZipFile archive=new ZipFile(zip)) {
                if(archive.size()>10000)throw new IOException("压缩包条目过多");
                Enumeration<? extends ZipEntry> entries=archive.entries();
                while(entries.hasMoreElements()) {
                    ZipEntry e=entries.nextElement();
                    if (e.isDirectory() || !picture(e.getName())) continue;
                    try(InputStream in=archive.getInputStream(e)){importer.page(in,e.getName());}
                }
            }
        } finally { zip.delete(); }
    }
    static void importZip(InputStream in,File dir,String name) throws IOException {
        Importer importer=new Importer(dir); readZip(in,importer); importer.finish(name);
    }
    /** Import only numbered page entries. Remote names and metadata never become paths. */
    public static void restorePages(File archive, File dir, int count, String title) throws IOException {
        Importer importer = new Importer(dir);
        try (ZipFile zip = new ZipFile(archive)) {
            if (count < 1 || count > 5000 || zip.size() != count) throw new IOException("同步漫画页数异常");
            for (int i = 0; i < count; i++) {
                String name = "p" + i;
                ZipEntry entry = zip.getEntry(name);
                if (entry == null || entry.isDirectory()) throw new IOException("同步漫画缺少页面");
                try (InputStream page = zip.getInputStream(entry)) {
                    importer.page(page, name);
                }
            }
        }
        importer.finish(title);
    }

    public Manga detail(String id) throws Exception {
        if(!id.matches("[0-9a-f]{64}"))throw new IOException("本地漫画编号错误");
        try(DataInputStream in=new DataInputStream(new FileInputStream(new File(root,id+"/index")))) {
            Manga m=new Manga();m.source=ID;m.id=id;m.author="本地漫画 · "+in.readInt()+" 页";m.title=in.readUTF();
            m.description="";m.coverUrl="";m.webUrl=null;return m;
        }
    }
    public List<Chapter> directory(String id) throws Exception {
        Chapter c=new Chapter();c.id=id;c.title=detail(id).title;c.number=c.language=c.volume="";c.group="本地";
        c.pageCount=pageCount(id);
        return Collections.singletonList(c);
    }
    private int pageCount(String id) throws IOException {
        if(!id.matches("[0-9a-f]{64}"))throw new IOException("本地漫画编号错误");
        try(DataInputStream in=new DataInputStream(new FileInputStream(new File(root,id+"/index")))) {
            int count=in.readInt();
            if(count<1 || count>5000)throw new IOException("本地漫画页数异常");
            return count;
        }
    }
    public List<String> pages(String id) throws IOException {
        int count=pageCount(id);
        List<String> result=new ArrayList<>(count);
        for(int i=0;i<count;i++)result.add(id+"/p"+i);
        return result;
    }
    public File image(String path,File ignored) throws IOException {
        if(!path.matches("[0-9a-f]{64}/p[0-9]+")) throw new IOException("图片路径无效");
        return new File(root,path);
    }
    public List<Manga> find(String keyword,int page,String feed){return Collections.emptyList();}
}
