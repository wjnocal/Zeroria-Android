package com.wjnocal.novelreader.online;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import okio.ByteString;

/**
 * Per-chapter store. Only replacing "complete" publishes a set of immutable pages.
 * Receipts are checkpoints for in-flight work, never an offline reading index.
 * No server address, authorization header or temporary URL is persisted.
 */
final class OfflineChapter {
    private static final int FORMAT = 0x5a434232; // ZCB2. Legacy indices contain only a page count.
    static final int PAGE_LIMIT = 50_000;
    static final long BYTE_LIMIT = 40L << 20;
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
    private static final String PREFIX = "offline:";
    private final File dir;
    final String edition;
    final List<Entry> pages = new ArrayList<>();
    final String attribution;

    static String digest(String value) {
        return ByteString.encodeUtf8(value).sha256().hex();
    }

    /** Scope includes source, edition, language, quality and revision. Never match by page position alone. */
    static String identity(String scope, List<String> links) throws IOException {
        if (links.isEmpty() || links.size()>PAGE_LIMIT) throw new IOException("章节页数不正确");
        MessageDigest ordered=sha256();
        ordered.update(ByteString.encodeUtf8(scope).sha256().toByteArray());
        for (String link:links) {
            if (link==null || link.isEmpty()) throw new IOException("缺少页图");
            ordered.update(ByteString.encodeUtf8(link).sha256().toByteArray());
        }
        return ByteString.of(ordered.digest()).hex();
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    static String hash(File file) throws IOException {
        MessageDigest digest=sha256();
        try (InputStream input=new FileInputStream(file)) {
            byte[] buffer=new byte[32768];
            int count;
            while ((count=input.read(buffer))!=-1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                digest.update(buffer,0,count);
            }
        }
        return ByteString.of(digest.digest()).hex();
    }

    static final class Entry {
        final String id, hash, extension;
        final long length;
        final int width,height;

        Entry(String id,String hash,long length,int width,int height,String extension) throws IOException {
            if (!HASH.matcher(id).matches() || !HASH.matcher(hash).matches() ||
                    length<=0 || length>BYTE_LIMIT || width<=0 || height<=0 ||
                    ((long)width*height)>200_000_000L ||
                    !Arrays.asList("jpg","png","gif","webp","avif","heif","bmp").contains(extension)) {
                throw new IOException("无效的离线页");
            }
            this.id=id;
            this.hash=hash;
            this.length=length;
            this.width=width;
            this.height=height;
            this.extension=extension;
        }

        Entry(DataInputStream in) throws IOException {
            this(in.readUTF(),in.readUTF(),in.readLong(),in.readInt(),in.readInt(),in.readUTF());
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(id);
            out.writeUTF(hash);
            out.writeLong(length);
            out.writeInt(width);
            out.writeInt(height);
            out.writeUTF(extension);
        }

        boolean matches(File file,boolean verify) throws IOException {
            return file.length()==length && (!verify || hash.equals(hash(file)));
        }
    }

    OfflineChapter(File dir,String edition,String attribution) {
        this.dir=dir;
        this.edition=edition;
        this.attribution=attribution;
    }

    boolean legacy() { return edition.isEmpty(); }

    static OfflineChapter read(File dir) {
        File index=new File(dir,"complete");
        if (!index.isFile() || index.length()>(10L<<20)) return null;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(index)))) {
            int version=in.readInt();
            boolean old=version!=FORMAT;
            int count=old?version:in.readInt();
            if (count<1 || count>PAGE_LIMIT) return null;
            String edition=old?"":in.readUTF();
            if (!old && !HASH.matcher(edition).matches()) return null;
            OfflineChapter chapter=new OfflineChapter(dir,edition,old?"":in.readUTF());
            for (int i=0;i<count;i++) chapter.pages.add(old?null:new Entry(in));
            return in.read()==-1?chapter:null;
        } catch (IOException badIndex) { return null; }
    }

    private File blob(Entry row) { return new File(dir,"b-"+row.hash); }

    File file(int index) {
        return legacy()?new File(dir,"p"+index):blob(pages.get(index));
    }

    static File resolve(File dir,int index,String token) throws IOException {
        if (!token.startsWith(PREFIX) || index<0 || index>=PAGE_LIMIT) throw new IOException("离线页不存在");
        String id=token.substring(PREFIX.length());
        if (id.equals(Integer.toString(index))) return new File(dir,"p"+index);
        if (!HASH.matcher(id).matches()) throw new IOException("离线标识无效");
        File file=new File(dir,"b-"+id);
        if (file.length()==0 || file.length()>BYTE_LIMIT || !id.equals(hash(file))) throw new IOException("离线页损坏");
        return file;
    }

    /** Pin page content, so a later re-order cannot substitute a different page for an open reader. */
    List<String> links() throws IOException {
        List<String> links=new ArrayList<>(pages.size());
        for (int i=0;i<pages.size();i++) {
            Entry row=pages.get(i);
            if (legacy()?file(i).length()<=0:!row.matches(file(i),false)) return null;
            links.add(PREFIX+(legacy()?Integer.toString(i):row.hash));
        }
        return links;
    }

    /** A single small receipt per page keeps interruption-safe checkpoints linear in chapter size. */
    private File receipt(int index) { return new File(dir,"done-"+index); }

    Entry resume(OfflineChapter prior,int index,String pageId) throws IOException {
        Entry entry=null;
        if (prior!=null && edition.equals(prior.edition) && index<prior.pages.size()) {
            entry=prior.pages.get(index);
            if (pageId.equals(entry.id) && entry.matches(blob(entry),true)) return entry;
        }
        File marker=receipt(index);
        if (!marker.isFile() || marker.length()>512) return null;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(marker)))) {
            if (!edition.equals(in.readUTF())) return null;
            entry=new Entry(in);
            if (in.read()!=-1 || !pageId.equals(entry.id)) return null;
        } catch (IOException corrupt) { return null; }
        return entry.matches(blob(entry),true)?entry:null;
    }

    void record(int index,File temp,Entry entry) throws IOException {
        File target=blob(entry);
        if (!temp.renameTo(target)) throw new IOException("离线页写入失败");
        write(receipt(index),out->{
            out.writeUTF(edition);
            entry.write(out);
        });
    }

    void verify() throws IOException {
        if (pages.isEmpty() || pages.size()>PAGE_LIMIT || legacy()) throw new IOException("离线目录不完整");
        for (Entry page:pages) {
            if (!page.matches(blob(page),true)) throw new IOException("离线页损坏");
        }
    }

    void publish() throws IOException {
        write(new File(dir,"complete"),out->{
            out.writeInt(FORMAT);
            out.writeInt(pages.size());
            out.writeUTF(edition);
            out.writeUTF(attribution);
            for (Entry entry:pages) entry.write(out);
        });
    }

    /** Called after publication. Keep pages still pinned by any active readers. */
    void prune(Set<String> pinned) {
        Set<String> keep=new HashSet<>(pinned);
        for (int i=0;i<pages.size();i++) keep.add(file(i).getName());
        File[] files=dir.listFiles();
        if (files==null) return;
        for (File file:files) {
            String name=file.getName();
            if (!keep.contains(name) && (name.startsWith("done-") || name.startsWith("b-")
                    || name.matches("p[0-9]+") || name.endsWith(".part") || name.endsWith(".tmp"))) {
                file.delete();
            }
        }
    }

    private interface Writer { void send(DataOutputStream stream) throws IOException; }

    private static void write(File target,Writer writer) throws IOException {
        File temp=File.createTempFile("commit-", ".tmp",target.getParentFile());
        try {
            try (FileOutputStream file=new FileOutputStream(temp);
                 DataOutputStream out=new DataOutputStream(new BufferedOutputStream(file))) {
                writer.send(out);
                out.flush();
                file.getFD().sync();
            }
            if (!temp.renameTo(target)) throw new IOException("不能保存离线目录");
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
