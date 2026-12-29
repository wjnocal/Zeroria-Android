package com.wjnocal.novelreader.ui;

/** Initial scale for a comic page. Explicit width, height and native scale override this. */
public final class ComicPageFit {
    private ComicPageFit() {}

    public static float smart(boolean tablet, int pageWidth, int pageHeight, int viewWidth, int viewHeight) {
        float width = (float) viewWidth / pageWidth;
        float height = (float) viewHeight / pageHeight;
        // A short landscape viewport does not turn a portrait page into a strip.
        // Use the same long-page threshold as the Pixiv reader on large screens.
        boolean strip = tablet ? pageHeight > pageWidth * 2.6f : width > height * 1.6f;
        return strip ? width : Math.min(width, height);
    }
}
