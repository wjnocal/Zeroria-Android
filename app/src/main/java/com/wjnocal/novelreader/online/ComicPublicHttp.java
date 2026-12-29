package com.wjnocal.novelreader.online;

import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.CookieJar;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Isolated GET-only transport for public catalogs, rule APIs and images. */
public final class ComicPublicHttp {
    private ComicPublicHttp() {}

    static final class RestrictedAddress extends UnknownHostException {
        private static final long serialVersionUID = 1L;
        RestrictedAddress() { super("漫画源域名指向非公网地址"); }
    }

    // Filter the addresses handed to the connection to avoid a second lookup.
    static List<InetAddress> publicRoutes(List<InetAddress> addresses, String fixedHost) throws UnknownHostException {
        if (addresses.isEmpty()) throw new UnknownHostException("域名解析失败");
        List<InetAddress> routes = new ArrayList<>();
        for (InetAddress address : addresses) {
            if (publicAddress(address) || syntheticRoute(fixedHost, address)) routes.add(address);
        }
        if (routes.isEmpty()) throw new RestrictedAddress();
        return routes;
    }

    // Only built-ins can obtain a synthetic route by name alone. Local rules need
    // separate user consent, a verified VPN route and sockets bound to that VPN.
    private static boolean syntheticRoute(String fixedHost, InetAddress address) {
        switch (fixedHost) {
            case "www.peppercarrot.com":
            case "dl.ndl.go.jp":
            case "ndlsearch.ndl.go.jp":
            case "xkcd.com":
            case "imgs.xkcd.com":
            case "raw.githubusercontent.com":
                return ComicVpn.synthetic(address);
            default:
                return false;
        }
    }

    private static final class Transport {
        // Separate pools prevent HTTP/2 reuse from skipping the stricter DNS policy.
        static final OkHttpClient PUBLIC = client(false);
        static final OkHttpClient FIXED = client(true);
    }

    private static OkHttpClient client(boolean fixed) {
        return new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(hostname -> publicRoutes(Dns.SYSTEM.lookup(hostname), fixed ? hostname : ""))
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(24, TimeUnit.SECONDS)
            .callTimeout(32, TimeUnit.SECONDS).build();
    }

    static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
        if (bytes.length == 4) {
            return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 192 && (b == 0 && (c == 0 || c == 2) || b == 88 && c == 99))
                    && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                    && !(a == 203 && b == 0 && c == 113);
        }
        // Only global unicast, excluding special-use, documentation and tunnelling prefixes.
        int d = bytes[3] & 255;
        return bytes.length == 16 && (a & 224) == 32
                && !(a == 32 && (b == 2 || b == 1 && (c < 2 || c == 13 && d == 184)))
                && !(a == 63 && (b & 240) == 240);
    }

    /** Pure syntax check. DNS is intentionally not queried during import previews. */
    public static String host(String httpsUrl) throws IOException {
        return checked(httpsUrl).host();
    }

    static HttpUrl checked(String value) throws IOException {
        String error = "仅支持公开 HTTPS 域名（不含账号、非标准端口或片段）";
        if (value == null || value.length() > 4096 || value.indexOf('\\') >= 0)
            throw new IOException(error);
        try {
            URI uri = new URI(value);
            HttpUrl url = HttpUrl.parse(value);
            if (url == null || !url.isHttps() || url.port() != 443 || uri.getRawUserInfo() != null
                    || uri.getHost() == null || !uri.getHost().equalsIgnoreCase(url.host())
                    || !url.username().isEmpty() || !url.password().isEmpty() || url.fragment() != null)
                throw new IOException(error);
            String name = url.host();
            if (name.length() > 253 || !name.matches("[a-z0-9.-]+\\.[a-z][a-z0-9-]{1,62}")
                    || name.endsWith(".localhost") || name.endsWith(".local") || name.endsWith(".internal")
                    || name.endsWith(".lan") || name.endsWith(".home.arpa") || name.endsWith(".onion"))
                throw new IOException(error);
            for (String label : name.split("\\.")) {
                if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-"))
                    throw new IOException(error);
            }
            return url;
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IOException(error);
        }
    }

    static HttpUrl allowed(String raw, Set<String> approvedHosts) throws IOException {
        HttpUrl url = checked(raw);
        if (!approvedHosts.contains(url.host())) throw new IOException("请求了未确认的漫画源域名");
        return url;
    }

    static HttpUrl redirect(HttpUrl base, String location, Set<String> approved) throws IOException {
        String error = "漫画源跳转地址无效";
        if (location == null || location.isEmpty() || location.length() > 4096 || location.indexOf('\\') >= 0)
            throw new IOException(error);
        try {
            URI link = new URI(location);
            if (link.getRawUserInfo() != null || link.getRawFragment() != null) throw new IOException(error);
            HttpUrl resolved = base.resolve(location);
            if (resolved == null) throw new IOException(error);
            return allowed(resolved.toString(), approved);
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IOException(error);
        }
    }

    static final class Failure extends IOException {
        private static final long serialVersionUID = 1L;
        final int status;
        Failure(int status) {
            super("漫画源请求失败 HTTP " + status);
            this.status = status;
        }
    }

    static Request request(HttpUrl url) {
        return new Request.Builder().url(url)
                .header("User-Agent", "Zeroria-Android/1 (https://github.com/wjnocal/Zeroria-Android)")
                .build();
    }

    private static void transfer(String raw, Set<String> hosts, int limit, OutputStream out,
                                 boolean image, boolean fixed, ComicVpn vpn) throws IOException {
        HttpUrl url = allowed(raw, hosts);
        for (int hop = 0; hop <= 5; hop++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            OkHttpClient client = fixed ? Transport.FIXED : Transport.PUBLIC;
            if (!fixed && vpn != null) client = vpn.client(client);
            try (Response res = client.newCall(request(url)).execute()) {
                if (res.isRedirect()) {
                    if (res.headers("Location").size() != 1) throw new IOException("漫画源跳转地址无效");
                    url = redirect(url, res.header("Location"), hosts);
                    continue;
                }
                ResponseBody body = res.body();
                if (res.code() != 200 || body == null) throw new Failure(res.code());
                if (image) {
                    String mime = res.header("Content-Type", "").split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
                    if (!mime.equals("image/jpeg") && !mime.equals("image/png") && !mime.equals("image/webp")
                            && !mime.equals("image/gif") && !mime.equals("image/avif"))
                        throw new IOException("图片响应格式错误");
                }
                String error = "漫画源响应过大";
                if (body.contentLength() > limit) throw new IOException(error);
                try (InputStream in = body.byteStream()) {
                    byte[] buf = new byte[16384];
                    int count = 0, n;
                    while ((n = in.read(buf)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        if (n > limit - count) throw new IOException(error);
                        out.write(buf, 0, n);
                        count += n;
                    }
                    if (count == 0) throw new IOException("漫画源响应为空");
                }
                return;
            }
        }
        throw new IOException("漫画源跳转次数过多");
    }

    public static byte[] get(String httpsUrl, Set<String> approvedHosts, int maxBytes) throws IOException {
        return get(httpsUrl, approvedHosts, maxBytes, false, null);
    }

    static byte[] getFixed(String httpsUrl, Set<String> approvedHosts, int maxBytes) throws IOException {
        return get(httpsUrl, approvedHosts, maxBytes, true, null);
    }

    static byte[] get(String httpsUrl, Set<String> approvedHosts, int maxBytes, boolean fixed, ComicVpn vpn) throws IOException {
        if (maxBytes < 1 || maxBytes > 8 * 1024 * 1024) throw new IOException("漫画源响应上限无效");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        transfer(httpsUrl, approvedHosts, maxBytes, bytes, false, fixed, vpn);
        return bytes.toByteArray();
    }

    static File image(String url, Set<String> hosts, File target, boolean fixed,
                      RuleComicSource.Fetch fetch, ComicVpn vpn) throws IOException {
        allowed(url, hosts);
        if (target.isFile() && target.length() > 0) return target;
        File parent = target.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()))
            throw new IOException("无法创建图片缓存");
        File part = File.createTempFile("comic", ".part", parent);
        try {
            try (FileOutputStream out = new FileOutputStream(part)) {
                final int limit = 40 << 20;
                if (fetch == null) transfer(url, hosts, limit, out, true, fixed, vpn);
                else {
                    byte[] data = fetch.get(url, hosts, limit);
                    if (data.length > limit) throw new IOException("漫画源响应过大");
                    out.write(data);
                }
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(part.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || (long)bounds.outWidth * bounds.outHeight > 120_000_000L
                    || Math.max(bounds.outWidth, bounds.outHeight) > 100_000)
                throw new IOException("漫画图片无法解码或尺寸过大");
            if (!part.renameTo(target)) throw new IOException("保存漫画图片失败");
            return target;
        } finally {
            if (part.exists()) part.delete();
        }
    }
}
