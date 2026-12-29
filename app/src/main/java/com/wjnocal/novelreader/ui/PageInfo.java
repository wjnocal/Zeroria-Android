package com.wjnocal.novelreader.ui;

public class PageInfo {
    public final int start;
    public final int end;

    final int middle;

    public PageInfo(int start, int end) {
        this(start, -1, end);
    }

    PageInfo(int start, int middle, int end) {
        this.middle = middle;
        this.start = start;
        this.end = end;
    }
}
