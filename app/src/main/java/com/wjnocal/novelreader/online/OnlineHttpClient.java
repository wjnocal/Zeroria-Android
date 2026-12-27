package com.wjnocal.novelreader.online;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Shared connections, start-to-start pacing and cancellable requests. */
final class OnlineHttpClient {
    private static final OkHttpClient SHARED = new OkHttpClient.Builder()
            .connectionPool(new ConnectionPool(12, 5, TimeUnit.MINUTES))
            .build();
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";
    private final OkHttpClient client;
    private final Map<String, RequestGate> gates = new ConcurrentHashMap<>();
    // The search activity creates a new client for each query. Keep site cooldowns across queries.
    private static final Map<String, RequestGate> searchGates = new ConcurrentHashMap<>();
    private static final RequestGate fanqieWebGate = new RequestGate();

    OnlineHttpClient() { this(SHARED); }
    OnlineHttpClient(OkHttpClient client) { this.client = client; }

    // Validate the initial request and each redirect *before* sending it. A catalog or
    // chapter link on a different site must never turn into a fallback book source.
    static OnlineHttpClient forOrigin(String baseUrl) {
        return new OnlineHttpClient(SHARED.newBuilder().followRedirects(false)
                .addInterceptor(originGuard(baseUrl)).build());
    }

    private static okhttp3.Interceptor originGuard(String baseUrl) {
        HttpUrl base = HttpUrl.parse(baseUrl);
        return chain -> {
            Request request = chain.request();
            for (int hop = 0; hop <= 5; hop++) {
                HttpUrl target = request.url();
                boolean httpsUpgrade = base != null && !base.isHttps() && base.port() == 80
                        && target.isHttps() && target.port() == 443;
                if (base == null || !target.username().isEmpty() || !target.password().isEmpty()
                        || (!httpsUpgrade && (target.port() != base.port() || !target.scheme().equals(base.scheme())))
                        || !OnlineSourceRepository.matchesSourceUrl(target.toString(), baseUrl)) {
                    throw new IOException("更新地址不属于原书源");
                }
                Response response = chain.proceed(request);
                if (!response.isRedirect() || request.header("Cookie") != null) return response;
                String location = response.header("Location");
                response.close();
                HttpUrl next = location == null ? null : request.url().resolve(location);
                if (next == null) throw new IOException("书源重定向无效");
                if (verificationPath(next)) throw new SourceAvailability.Verification();
                if (request.isHttps() && !next.isHttps()) throw new IOException("书源重定向不安全");
                Request.Builder follow = request.newBuilder().url(next);
                if (request.body() != null && response.code() != 307 && response.code() != 308) {
                    follow.get().removeHeader("Content-Type").removeHeader("Content-Length");
                }
                request = follow.build();
            }
            throw new IOException("书源重定向次数过多");
        };
    }

    private static String userAgent(OnlineBookSource source) {
        return source.desktopBrowser() ? OnlineBookSource.DESKTOP_AGENT : USER_AGENT;
    }

    private static boolean verificationPath(HttpUrl url) {
        String path = url.encodedPath().toLowerCase(java.util.Locale.ROOT);
        return path.startsWith("/waf/verify/") || path.startsWith("/cdn-cgi/challenge-platform/")
                || path.equals("/captcha") || path.equals("/captcha/");
    }

    // Some sites return an HTML challenge with HTTP 200. Ordinary pages can include
    // analytics from the same provider, so a provider name by itself is not a signal.
    private static void checkVerification(Response response) throws IOException {
        if (verificationPath(response.request().url())
                || "challenge".equalsIgnoreCase(response.header("cf-mitigated"))) {
            throw new SourceAvailability.Verification();
        }
        if (response.body() == null || (response.code() != 200 && response.code() != 403
                && response.code() != 503)) return;
        MediaType type = response.body().contentType();
        if (type != null && !type.subtype().contains("html")) return;
        String head = response.peekBody(8192).string().toLowerCase(java.util.Locale.ROOT);
        if (head.contains("window._cf_chl_opt") || head.contains("id=\"challenge-form\"")
                || head.contains("<title>just a moment...")
                || head.contains("<title>安全验证") || head.contains("<title>人机验证")) {
            throw new SourceAvailability.Verification();
        }
    }

    static int homepage(OnlineBookSource source, OnlineDownloadCancelToken token) throws IOException {
        HttpUrl base = source.baseUrl == null ? null : HttpUrl.parse(source.baseUrl);
        if (base == null || !base.username().isEmpty() || !base.password().isEmpty()) {
            throw new IOException("站点地址无效");
        }
        HttpUrl home = base.newBuilder().encodedPath("/").query(null).fragment(null).build();
        OkHttpClient transport = forOrigin(home.toString()).client.newBuilder()
                .callTimeout(8, TimeUnit.SECONDS).retryOnConnectionFailure(false).build();
        Call call = transport.newCall(new Request.Builder().url(home).header("User-Agent", userAgent(source)).build());
        Runnable cancel = call::cancel;
        if (token != null) token.register(cancel);
        try (Response response = call.execute()) {
            checkVerification(response);
            return response.code();
        } catch (IOException error) {
            throw transportFailure(error);
        } finally {
            if (token != null) token.unregister(cancel);
        }
    }

    Document get(String url, OnlineBookSource source, OnlineDownloadCancelToken token) throws Exception {
        return get(url, source, token, 0);
    }

    Document get(String url, OnlineBookSource source, OnlineDownloadCancelToken token, int timeoutMillis) throws Exception {
        return get(url, source, token, timeoutMillis, null);
    }

    Document get(String url, OnlineBookSource source, OnlineDownloadCancelToken token, int timeoutMillis,
                 FanqieWeb.Session session) throws Exception {
        return execute(url, source, null, token, false, timeoutMillis, session == null ? source.crawl.maxRetries : 0, session);
    }

    // Optional version metadata should not occupy a worker for several long download retries.
    Document preview(String url, OnlineBookSource source, OnlineDownloadCancelToken token) throws Exception {
        int timeout = source.book.timeoutMillis > 0 ? Math.min(30_000, source.book.timeoutMillis)
                : Math.min(12_000, source.crawl.timeoutMillis);
        return execute(url, source, null, token, false, timeout, 0, null);
    }

    Document search(String url, OnlineBookSource source, FormBody form, OnlineDownloadCancelToken token) throws Exception {
        return execute(url, source, form, token, true, source.search.timeoutMillis, source.crawl.maxRetries, null);
    }

    private Document execute(String url, OnlineBookSource source, FormBody form,
                             OnlineDownloadCancelToken token, boolean search, int timeoutMillis, int maxRetries,
                             FanqieWeb.Session session) throws Exception {
        RequestGate gate = session != null ? fanqieWebGate : (search && source.search.minIntervalMillis > 0 ? searchGates : gates)
                .computeIfAbsent(source.id, ignored -> new RequestGate());
        int timeout = timeoutMillis > 0 ? timeoutMillis : source.crawl.timeoutMillis;
        OkHttpClient.Builder transport = client.newBuilder();
        if (source.downloadedRule && client.followRedirects()) {
            transport.addInterceptor(originGuard(SourceRuleValidator.requestOrigin(source, search)));
        }
        OkHttpClient configured = transport
                .followRedirects(!source.downloadedRule && session == null && !FanqieSource.is(source) && client.followRedirects())
                .retryOnConnectionFailure(session == null && client.retryOnConnectionFailure())
                .callTimeout(timeout, TimeUnit.MILLISECONDS)
                .connectTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS).build();
        Request.Builder builder = new Request.Builder().url(url)
                .header("User-Agent", session == null ? userAgent(source) : FanqieWeb.DESKTOP_UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                // Some sources reject the root Referer when it has a trailing slash.
                .header("Referer", source.baseUrl.replaceFirst("/+$", ""));
        if (form != null) {
            builder.post(form);
            if (source.search.cookies != null && !source.search.cookies.isEmpty()) {
                builder.header("Cookie", source.search.cookies);
            }
        }
        int attempts = Math.max(1, maxRetries + 1);
        for (int attempt = 0; ; attempt++) {
            gate.await(source, token, search);
            checkCancelled(token);
            if (session != null) builder.header("Cookie", FanqieWeb.cookieHeader(session, source, url));
            Call call = configured.newCall(builder.build());
            Runnable cancelCall = call::cancel;
            if (token != null) token.register(cancelCall);
            try (Response response = call.execute()) {
                checkCancelled(token);
                if (session == null && !FanqieSource.is(source)) checkVerification(response);
                if (!response.isSuccessful()) {
                    int code = response.code();
                    if (session != null && (response.isRedirect() || code == 401 || code == 403)) {
                        throw new IOException("番茄网页未授权访问，请在应用内重新登录并刷新目录");
                    }
                    boolean retryable = code == 408 || code == 429 || code >= 500;
                    long delay = retryDelay(response.header("Retry-After"), attempt);
                    if (retryable) gate.defer(delay);
                    if (retryable && attempt + 1 < attempts) continue;
                    throw new HttpFailure(code, retryable, delay, url);
                }
                ResponseBody body = response.body();
                if (body == null) throw new IOException("网页响应为空：" + url);
                if (FanqieSource.is(source) && (search || url.startsWith(FanqieSource.DIRECTORY))) {
                    // Keep JSON strings intact, including literal HTML in book summaries.
                    Document raw = Document.createShell(url);
                    raw.body().appendText(body.string());
                    return raw;
                }
                if (search && "quanben5".equals(source.id)) {
                    // JSONP contains quoted HTML; parsing it as HTML first would
                    // discard markup and corrupt the JSON string.
                    String raw = body.string();
                    java.util.regex.Matcher matcher = java.util.regex.Pattern
                            .compile("^\\s*search\\((\\{.*\\})\\)\\s*;?\\s*$", java.util.regex.Pattern.DOTALL).matcher(raw);
                    if (!matcher.find()) throw new IOException("搜索 JSONP 响应格式异常");
                    String html = new JSONObject(matcher.group(1)).optString("content");
                    return Jsoup.parse(html, source.baseUrl);
                }
                MediaType type = body.contentType();
                Charset charset = type == null ? null : type.charset();
                try (InputStream input = body.byteStream()) {
                    // Jsoup still inspects meta charset / BOM when HTTP has no charset.
                    Document doc = Jsoup.parse(input, charset == null ? null : charset.name(), response.request().url().toString());
                    if (FanqieSource.is(source) && url.startsWith(FanqieSource.PAGE)) {
                        FanqieSource.prepareDetail(doc, url);
                    }
                    return doc;
                }
            } catch (IOException error) {
                checkCancelled(token);
                if (error instanceof HttpFailure || error instanceof SourceAvailability.Verification) throw error;
                if (attempt + 1 >= attempts) throw transportFailure(error);
                gate.defer(retryDelay(null, attempt));
            } finally {
                if (token != null) token.unregister(cancelCall);
            }
        }
    }

    // Only classify truncated streams here, where the stream is known to be an HTTP
    // response. EOF from a local archive, resume file or cache is not a site failure.
    private static IOException transportFailure(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.io.EOFException || (cause instanceof java.net.ProtocolException
                    && "unexpected end of stream".equals(cause.getMessage()))) {
                java.net.SocketException closed = new java.net.SocketException("站点提前断开连接");
                closed.initCause(error);
                return closed;
            }
        }
        return error;
    }

    static long retryDelay(String retryAfter, int attempt) {
        if (retryAfter != null) {
            try { return Math.min(120_000, Math.max(0, Long.parseLong(retryAfter.trim()) * 1000)); }
            catch (NumberFormatException ignored) {
                try {
                    java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", java.util.Locale.US);
                    return Math.min(120_000, Math.max(0, date.parse(retryAfter).getTime() - System.currentTimeMillis()));
                } catch (java.text.ParseException invalid) { }
            }
        }
        return Math.min(30_000, 1000L << Math.min(attempt, 5));
    }

    static void checkCancelled(OnlineDownloadCancelToken token) {
        if (token != null) token.throwIfCancelled();
        else if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("下载已取消");
    }

    static final class HttpFailure extends IOException {
        final int status;
        final boolean retryable;
        final long delayMillis;
        HttpFailure(int status, boolean retryable, long delayMillis, String url) {
            super("HTTP " + status + "：" + url);
            this.status = status;
            this.retryable = retryable;
            this.delayMillis = delayMillis;
        }
    }

    private static final class RequestGate {
        private long nextStart;
        synchronized void defer(long millis) {
            nextStart = Math.max(nextStart, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis));
        }
        void await(OnlineBookSource source, OnlineDownloadCancelToken token, boolean search) throws InterruptedException {
            for (;;) {
                checkCancelled(token);
                long wait;
                synchronized (this) {
                    wait = nextStart - System.nanoTime();
                    if (wait <= 0) {
                        int min = Math.max(0, source.crawl.minIntervalMillis);
                        int max = Math.max(min, source.crawl.maxIntervalMillis);
                        long interval = min == max ? min : ThreadLocalRandom.current().nextLong(min, (long) max + 1);
                        int concurrency = Math.max(1, Math.min(8, source.crawl.concurrency));
                        long delay = Math.max(interval / concurrency, search ? source.search.minIntervalMillis : 0);
                        if (this == fanqieWebGate) delay = Math.max(1000, interval);
                        nextStart = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay);
                        return;
                    }
                }
                TimeUnit.NANOSECONDS.sleep(Math.min(wait, TimeUnit.MILLISECONDS.toNanos(100)));
            }
        }
    }
}
