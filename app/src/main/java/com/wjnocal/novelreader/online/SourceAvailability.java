package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;

/** Local, advisory status. Never filters sources or changes the user's selection. */
public final class SourceAvailability {
    public static final int LIMIT = 3;
    static final long EXPIRY = TimeUnit.MINUTES.toMillis(30);
    static final long RECHECK_INTERVAL = TimeUnit.DAYS.toMillis(1);
    private static final String PREFS = "novel_source_availability";
    private static final Status UNTESTED = new Status(0, 0);

    private SourceAvailability() {}

    public enum Check { SUCCESS, FAILED, OFFLINE, RESTRICTED, VERIFICATION, RATE_LIMITED, UNKNOWN }

    public static boolean isRestriction(Check result) {
        return result == Check.VERIFICATION || result == Check.RESTRICTED || result == Check.RATE_LIMITED;
    }

    public static String restrictionLabel(Check result) {
        if (result == Check.VERIFICATION) return "需要网页验证";
        if (result == Check.RATE_LIMITED) return "站点限流";
        if (result == Check.RESTRICTED) return "站点拒绝访问";
        return "未能确认";
    }

    static final class Verification extends IOException {
        Verification() { super("站点要求网页验证，请打开原网页查看"); }
    }

    public static final class Status {
        public final int failures;
        public final long lastChecked;
        public final Check result;

        Status(int failures, long lastChecked) {
            this(failures, lastChecked, lastChecked == 0 ? Check.UNKNOWN : failures > 0 ? Check.FAILED : Check.SUCCESS);
        }

        private Status(int failures, long lastChecked, Check result) {
            this.failures = failures;
            this.lastChecked = lastChecked;
            this.result = result;
        }

        public boolean unavailable() { return failures >= LIMIT; }
        public boolean available() { return result == Check.SUCCESS; }
        /** The next local UI change, or no deadline for a site without a recent result. */
        public long expiresAt() { return lastChecked == 0 ? Long.MAX_VALUE : lastChecked + EXPIRY; }

        Status at(long now) {
            return now < lastChecked || now - lastChecked >= EXPIRY ? UNTESTED : this;
        }

        Status after(Check result, long started, long now) {
            if (result == Check.SUCCESS) return new Status(0, now);
            // Concurrent requests which started before another completed check are one observation.
            if (started < lastChecked) return this;
            // A challenge / denial proves that the site replied, but not that its content is accessible.
            if (isRestriction(result)) return new Status(0, now, result);
            if (result == Check.FAILED) return new Status(Math.min(LIMIT, failures + 1), now);
            return this;
        }
    }

    private static String key(OnlineBookSource source) {
        return source.id + ":" + source.ruleVersion;
    }

    public static synchronized Status status(Context context, OnlineBookSource source) {
        if (context == null) return UNTESTED;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = key(source);
        long at = prefs.getLong(key + ".at", 0);
        String restriction = prefs.getString(key + ".restriction", null);
        if (restriction != null) {
            for (Check result : Check.values()) {
                if (isRestriction(result) && result.name().equals(restriction)) {
                    return new Status(0, at, result).at(System.currentTimeMillis());
                }
            }
        }
        return new Status(prefs.getInt(key, 0), at).at(System.currentTimeMillis());
    }

    private static synchronized Status record(Context context, OnlineBookSource source, Check result, long started) {
        Status previous = status(context, source);
        long now = System.currentTimeMillis();
        Status next = previous.after(result, started, now);
        if (previous != next) {
            String key = key(source);
            SharedPreferences.Editor editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(key, next.failures).putLong(key + ".at", next.lastChecked)
                    .putString(key + ".restriction", isRestriction(next.result) ? next.result.name() : null);
            // The optional daily recheck outlives the 30-minute UI warning. A successful or
            // restricted response retires it immediately, including during a manual search.
            if (next.unavailable()) editor.putLong(key + ".retry", now);
            else if (result != Check.FAILED) editor.remove(key + ".retry");
            editor.apply();
        }
        return next;
    }

    static synchronized boolean reserveRecheck(Context app, OnlineBookSource source, long now) {
        if (!source.enabled) return false;
        String key = key(source);
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long pending = prefs.getLong(key + ".retry", 0);
        if (pending <= 0 || now - Math.max(pending, prefs.getLong(key + ".at", 0)) < RECHECK_INTERVAL) {
            return false;
        }
        // Reserve before issuing the request. Never retry immediately on cancellation or on an
        // inconclusive response. Do not contact a site on an unvalidated network.
        if (network(app) == null) return false;
        prefs.edit().putLong(key + ".retry", now).apply();
        return true;
    }

    private static Network network(Context context) {
        try {
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm == null) return null;
            Network network = cm.getActiveNetwork();
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return network;
        } catch (SecurityException ignored) {
            // A device policy can hide network state. Do not attribute this to a site.
        }
        return null;
    }

    public static Check response(int code) {
        if (code >= 200 && code < 300) return Check.SUCCESS;
        if (code == 408 || (code >= 500 && code < 600)) return Check.FAILED;
        if (code == 429) return Check.RATE_LIMITED;
        if (code == 401 || code == 403) return Check.RESTRICTED;
        return Check.UNKNOWN;
    }

    static Check failure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CancellationException || cause instanceof InterruptedException) return Check.UNKNOWN;
            if (cause instanceof Verification) return Check.VERIFICATION;
            if (cause instanceof OnlineHttpClient.HttpFailure) {
                return response(((OnlineHttpClient.HttpFailure) cause).status);
            }
            if (cause instanceof SSLException || cause instanceof SocketTimeoutException
                    || cause instanceof SocketException || cause instanceof UnknownHostException
                    || (cause instanceof InterruptedIOException && "timeout".equals(cause.getMessage()))) {
                return Check.FAILED;
            }
        }
        return Check.UNKNOWN;
    }

    /** Captures network identity for one request, including asynchronous chapter navigation. */
    public static final class Observation {
        private final Context context;
        private final Network before;
        private final long started = System.currentTimeMillis();

        public Observation(Context context) {
            this.context = context.getApplicationContext();
            before = network(this.context);
        }

        private boolean sameNetwork() {
            return before != null && before.equals(network(context));
        }

        public Status finish(OnlineBookSource source, Check result) {
            if (source == null || !source.enabled) return UNTESTED;
            if (result == Check.SUCCESS || ((isRestriction(result) || result == Check.FAILED) && sameNetwork())) {
                return record(context, source, result, started);
            }
            return UNTESTED;
        }
    }

    interface Work<T> { T run() throws Exception; }

    static final class Unavailable extends IOException {
        Unavailable(OnlineBookSource source, Exception cause) {
            super(source.name + "：站点暂时不可用，请稍后重试或切换书源", cause);
        }
    }

    // Measure only the final result, outside the retry, fallback and pagination loops.
    static <T> T measure(Context context, OnlineBookSource source, OnlineDownloadCancelToken token,
                         Work<T> operation) throws Exception {
        if (context == null) return operation.run();
        OnlineHttpClient.checkCancelled(token);
        Observation attempt = new Observation(context);
        T result;
        try {
            result = operation.run();
        } catch (Exception error) {
            OnlineHttpClient.checkCancelled(token);
            Check problem = failure(error);
            Status status = attempt.finish(source, problem);
            if (problem == Check.FAILED && status.unavailable()) {
                throw new Unavailable(source, error);
            }
            if (problem == Check.RESTRICTED || problem == Check.RATE_LIMITED) {
                String hint = problem == Check.RESTRICTED ? "，请打开原网页查看" : "，请稍后重试";
                throw new IOException(source.name + "：" + restrictionLabel(problem) + hint, error);
            }
            throw error;
        }
        if (!Thread.currentThread().isInterrupted() && (token == null || !token.isCancelled())) {
            attempt.finish(source, Check.SUCCESS);
        }
        return result;
    }

    /** Home-page check. Never uses a query, search cookies or a reading session. */
    public static Check probe(Context context, OnlineBookSource source, OnlineDownloadCancelToken token) {
        OnlineHttpClient.checkCancelled(token);
        if (!source.enabled) return Check.UNKNOWN;
        Observation attempt = new Observation(context);
        if (attempt.before == null) return Check.OFFLINE;
        Check result;
        try {
            result = response(OnlineHttpClient.homepage(source, token));
        } catch (IOException error) {
            result = failure(error);
        }
        OnlineHttpClient.checkCancelled(token);
        if (!attempt.sameNetwork()) return Check.OFFLINE;
        if (result == Check.SUCCESS || result == Check.FAILED || isRestriction(result)) {
            record(context, source, result, attempt.started);
        }
        return result;
    }
}
