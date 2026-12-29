package com.wjnocal.novelreader.online;

import java.util.List;

public interface OnlineSearchProgress {
    /** Only a confirmed failure from this live search. Cached results never emit this callback. */
    default void onUnavailable(OnlineBookSource source) {}

    /** One verified access restriction from the live request. Never emitted for a cache hit. */
    default void onRestricted(OnlineBookSource source, SourceAvailability.Check problem) {}

    /** One completed source per callback, including empty results. Called on a search worker. */
    void onSourceComplete(List<OnlineBookResult> results, int completed, int total);
}
