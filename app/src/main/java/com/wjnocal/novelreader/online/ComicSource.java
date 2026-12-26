package com.wjnocal.novelreader.online;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Readable sources share identifiers, ordered chapters and a page fetcher. */
public interface ComicSource {
    List<Manga> find(String keyword, int page, String feed) throws Exception;
    Manga detail(String id) throws Exception;
    List<Chapter> directory(String id) throws Exception;
    List<String> pages(String chapter) throws Exception;
    File image(String url, File target) throws Exception;

    final class Manga {
        public String source = MangaDexSource.ID;
        public String id;
        public String title;
        public String author;
        public String description;
        public boolean verified, chineseTitle, chineseSummary;
        public String original="", nativeName="", status="", score="", note="", year="", region="";
        public final Set<String> aliases=new HashSet<>();
        public final java.util.List<String> tags=new java.util.ArrayList<>();
        public String coverUrl;
        public String webUrl;
        public final Set<String> languages = new HashSet<>();
    }

    final class Chapter {
        public String id;
        public String title;
        public String volume;
        public String number;
        public String language;
        public String group = "";
        public long publishedAt;
        public boolean unavailable;
    }
}
