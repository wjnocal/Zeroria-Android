package com.wjnocal.novelreader.online;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Readable sources share identifiers, ordered chapters and a page fetcher. */
public interface ComicSource {
    List<Manga> find(String keyword, int page, String feed) throws Exception;
    /** A nonempty next token belongs to this source and to this exact query only. */
    final class SearchPage {
        public final List<Manga> items;
        public final String next;
        public SearchPage(List<Manga> items, String next) {
            this.items = items;
            this.next = next == null ? "" : next;
        }
    }

    default SearchPage findPage(String keyword, int page, String feed, String cursor) throws Exception {
        return new SearchPage(find(keyword, page, feed), "");
    }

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
        public final java.util.List<Manga> editions=new java.util.ArrayList<>();
        public boolean verified, chineseTitle, chineseSummary, catalogChecked, chineseChapters;
        public String original="", nativeName="", status="", score="", note="", year="", region="";
        public final Set<String> aliases=new HashSet<>();
        public final java.util.List<String> tags=new java.util.ArrayList<>();
        public String zhTitle="",zhCaption="";
        public final java.util.Map<String,String> tagNames=new java.util.HashMap<>();
        public String seriesId="",seriesTitle="",previous="",next="";
        public String creatorId="",avatar="";
        public int pageCount,width,height,rank,views;
        public String coverUrl;
        public String webUrl;
        public Manga metadataCopy() {
            Manga copy=new Manga();
            copy.source=source; copy.id=id; copy.title=title; copy.author=author; copy.description=description;
            copy.coverUrl=coverUrl; copy.webUrl=webUrl; copy.original=original; copy.nativeName=nativeName;
            copy.chineseTitle=chineseTitle; copy.chineseSummary=chineseSummary;
            copy.verified=verified; copy.catalogChecked=catalogChecked; copy.chineseChapters=chineseChapters;
            copy.zhTitle=zhTitle;copy.zhCaption=zhCaption;copy.tagNames.putAll(tagNames);
            copy.seriesId=seriesId;copy.seriesTitle=seriesTitle;copy.previous=previous;copy.next=next;
            copy.creatorId=creatorId; copy.avatar=avatar; copy.pageCount=pageCount;
            copy.width=width; copy.height=height; copy.rank=rank;copy.views=views;
            copy.status=status; copy.score=score; copy.note=note; copy.year=year; copy.region=region;
            copy.aliases.addAll(aliases); copy.tags.addAll(tags); copy.languages.addAll(languages);
            return copy;
        }
        public final Set<String> languages = new HashSet<>();
    }

    final class Chapter {
        public String id;
        public String title;
        public String volume;
        public String number;
        public String language;
        public String group = "";
        public int pageCount;
        public long publishedAt;
        public boolean unavailable;
    }
}
