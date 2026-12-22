package com.wjnocal.novelreader.online;

public interface OnlineDownloadProgress {
    void onProgress(String message);

    default void onBookAvailable(long bookId) { }

    default void onBookUpdated(int added) { }

    default void onFanqieCatalog(int count, String signature) { }

    default void onTomatoComplete(int count, int images) { }
}
