package com.wjnocal.novelreader.online;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Compatibility entry point for callers that only need the bundled xkcd rule. */
public final class XkcdSource implements ComicSource {
    private RuleComicSource reader;

    private synchronized RuleComicSource reader() throws IOException {
        if (reader == null) reader = new RuleComicSource("xkcd", ComicRule.builtin("xkcd"));
        return reader;
    }

    @Override public List<Manga> find(String term, int page, String feed) throws IOException {
        return reader().find(term, page, feed);
    }

    @Override public Manga detail(String id) throws IOException { return reader().detail(id); }
    @Override public List<Chapter> directory(String id) throws IOException { return reader().directory(id); }
    @Override public List<String> pages(String id) throws IOException { return reader().pages(id); }
    @Override public File image(String url, File target) throws IOException { return reader().image(url, target); }
}
