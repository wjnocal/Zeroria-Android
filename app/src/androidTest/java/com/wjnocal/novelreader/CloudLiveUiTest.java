package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.NetworkSecurityPolicy;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.sync.CloudSync;
import com.wjnocal.novelreader.sync.SyncPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import okio.BufferedSource;
import okio.ByteString;
import okio.Okio;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

/** Real Activity, real DAV client, disposable account and in-memory HTTP server on the phone. */
@RunWith(AndroidJUnit4.class)
public final class CloudLiveUiTest {
    private static final String GUIDE = "cloudShelfV2";
    private static final String TITLE = "云上试读集";
    private static final String BOOK = "qa-chosen";
    private static final String HOST = "127.0.0.1";

    @Test public void enableImportOneBookChangeSettingsAndReopen() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("com.wjnocal.novelreader.davqa.guidecheck.preview".equals(app.getPackageName()));
        assertTrue("Loopback HTTP requires the debug security config",
                NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(HOST));
        SharedPreferences account = app.getSharedPreferences("webdav_sync", Context.MODE_PRIVATE);
        for (String key : new String[]{"url", "username", "password"}) {
            assumeFalse("Requires an unconfigured QA installation", account.contains(key));
        }
        ReadingWindowTest.foreground();
        SharedPreferences onboarding = app.getSharedPreferences("onboarding", Context.MODE_PRIVATE);
        SharedPreferences updates = app.getSharedPreferences("novel_rule_updates", Context.MODE_PRIVATE);
        SharedPreferences.Editor restoreAccount = restoreFlag(account, "enabled");
        SharedPreferences.Editor restoreGuide = restoreFlag(onboarding, GUIDE);
        SharedPreferences.Editor restoreUpdates = restoreFlag(updates, "check");
        try (Loopback dav = new Loopback()) {
            SyncPreferences.Config config = dav.config;
            ProxySelector selector = ProxySelector.getDefault();
            if (selector != null) {
                List<Proxy> routes = selector.select(URI.create(config.url));
                for (Proxy route : routes) assumeTrue(route.type() == Proxy.Type.DIRECT);
            }
            String space = ByteString.encodeUtf8(config.url + "\n" + config.username).sha256().hex();
            File cache = new File(app.getCacheDir(), "dav2/" + space);
            String preferences = CloudSync.localStoreName(app, space);
            assertFalse(cache.exists());
            assertTrue(app.getSharedPreferences(preferences, Context.MODE_PRIVATE).getAll().isEmpty());
            try {
                onboarding.edit().putBoolean(GUIDE, true).apply();
                updates.edit().putBoolean("check", false).apply();
                SyncPreferences.save(app, config);
                CloudSync.chooseMode(app, true);
                try (ActivityScenario<CloudShelfActivity> screen = ActivityScenario.launch(CloudShelfActivity.class)) {
                    await(screen, dav, "启用云端书架");
                    onView(withText("启用云端书架")).perform(scrollTo(), click());
                    menu("启用新版");
                    await(screen, dav, "预览旧版书架");
                    assertTrue(CloudSync.enabled(app));
                    assertEquals(1, dav.count("device"));
                    assertEquals(0, dav.count("import"));

                    onView(withText("预览旧版书架")).perform(scrollTo(), click());
                    await(screen, dav, "旧库预览");
                    await(screen, dav, TITLE);
                    assertEquals(0, dav.count("import"));
                    onView(withText(TITLE)).perform(click());
                    menu("确认迁移");
                    await(screen, dav, "仅在云端  ·  第 1 章");
                    assertEquals(1, dav.count("import"));
                    assertEquals(BOOK, dav.event("import").getString("target"));
                    assertEquals(0, dav.count("select"));
                    assertTrue(dav.objectChecks.get() > 0);

                    onView(withText("设备")).perform(click());
                    await(screen, dav, "本机设置");
                    String model = dav.event("device").getJSONObject("data").getString("name");
                    await(screen, dav, model + "（本机）");
                    onView(withText("本机设置")).perform(click());
                    menu("自动同步");
                    menu("保存设置");
                    await(screen, dav, "本机设置");
                    assertEquals(2, dav.count("device"));

                    onView(withText("云端")).perform(click());
                    await(screen, dav, TITLE);
                    onView(withText(TITLE)).perform(click());
                    menu("本书同步设置");
                    menu("笔记");
                    menu("保存设置");
                    await(screen, dav, "多选");
                    assertEquals(1, dav.count("options"));
                    JSONObject change = dav.event("options").getJSONObject("data");
                    assertEquals(BOOK, change.getString("id"));
                    assertFalse(change.getJSONObject("options").getBoolean("notes"));

                    // Force a fresh DAV listing rather than only checking the in-memory widgets.
                    int previousLists = dav.listings.get();
                    screen.recreate();
                    await(screen, dav, "多选");
                    assertTrue(dav.listings.get() > previousLists);
                    await(screen, dav, TITLE);
                    onView(withText(TITLE)).perform(click());
                    menu("本书同步设置");
                    onView(withText("笔记")).inRoot(isDialog()).perform(scrollTo()).check(matches(not(isChecked())));
                    pressBack();
                    onView(withText("设备")).perform(click());
                    onView(withText("本机设置")).perform(click());
                    onView(withText("自动同步")).inRoot(isDialog()).perform(scrollTo()).check(matches(not(isChecked())));
                    onView(withText("笔记")).inRoot(isDialog()).perform(scrollTo()).check(matches(isChecked()));
                    pressBack();
                    assertEquals(1, dav.count("import"));
                    assertEquals(0, dav.count("select"));
                    assertNull(dav.failure);
                }
            } finally {
                // These three fields were verified absent. Do not clear any other account or library state.
                boolean restored = restoreAccount.remove("url").remove("username").remove("password").commit();
                restoreGuide.apply();
                restoreUpdates.apply();
                app.deleteSharedPreferences(preferences);
                File[] files = cache.listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file.isFile() && (file.getName().endsWith(".verified") || file.getName().endsWith(".tmp"))) {
                            assertTrue("Could not remove disposable event", file.delete());
                        }
                    }
                    assertTrue("Could not remove disposable event cache", cache.delete());
                }
                assertTrue("Failed to restore the unconfigured QA account", restored);
                assertFalse(account.contains("url") || account.contains("username") || account.contains("password"));
            }
        }
    }

    private static SharedPreferences.Editor restoreFlag(SharedPreferences prefs, String key) {
        return prefs.contains(key) ? prefs.edit().putBoolean(key, prefs.getBoolean(key, false)) : prefs.edit().remove(key);
    }

    private static void menu(String label) {
        onView(withText(label)).inRoot(isDialog()).perform(scrollTo(), click());
    }

    private static boolean contains(View view, String value) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof TextView && value.contentEquals(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (contains(group.getChildAt(i), value)) return true;
            }
        }
        return false;
    }

    private static void await(ActivityScenario<CloudShelfActivity> screen, Loopback dav, String text) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        boolean[] found = {false};
        do {
            if (dav.failure != null) throw new AssertionError("Loopback DAV failed", dav.failure);
            screen.onActivity(a -> found[0] = contains(a.findViewById(android.R.id.content), text));
            if (found[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Waiting for " + text + " after " + dav.listings.get() + " listings and " + dav.events.size() + " events");
    }

    static final class Loopback implements Closeable {
        final SyncPreferences.Config config = new SyncPreferences.Config();
        final Map<String, byte[]> events = new ConcurrentHashMap<>();
        final AtomicInteger listings = new AtomicInteger(), objectChecks = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        final String prefix, root, directory, authorization, object;
        final byte[] manifest, archive;
        final ServerSocket server;
        final Thread thread;
        volatile Throwable failure;

        Loopback() throws Exception {
            prefix = "/" + UUID.randomUUID() + "/";
            root = prefix + "NovelReaderSync/";
            directory = root + "v2/events/";
            archive = archive();
            String hash = ByteString.of(archive).sha256().hex();
            object = root + "objects/" + hash + ".zip";
            JSONArray books = new JSONArray();
            books.put(fixture(BOOK, TITLE, hash));
            books.put(fixture("qa-unselected", "留在旧书架", hash));
            manifest = utf8(new JSONObject().put("schema", 1).put("books", books).toString());
            config.username = "local-" + UUID.randomUUID();
            config.password = UUID.randomUUID().toString();
            authorization = "Basic " + ByteString.encodeUtf8(config.username + ":" + config.password).base64();
            server = new ServerSocket();
            server.bind(new InetSocketAddress(InetAddress.getByName(HOST), 0));
            config.url = "http://" + HOST + ":" + server.getLocalPort() + prefix;
            thread = new Thread(this::serve, "cloud-loopback-fixture");
            thread.start();
        }

        private static JSONObject fixture(String id, String title, String hash) throws Exception {
            return new JSONObject().put("syncId", id).put("title", title).put("author", "本机演练")
                    .put("fileType", "txt").put("totalChapters", 1).put("currentChapterIndex", 0)
                    .put("updatedAt", 2L).put("createdAt", 1L).put("contentHash", hash);
        }

        private static byte[] archive() throws Exception {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            String path = "payload/chapters/00000/chapter.txt";
            JSONObject chapter = new JSONObject().put("index", 0).put("title", "一").put("path", path);
            JSONObject meta = new JSONObject().put("format", 1).put("original", "").put("cover", "")
                    .put("chapters", new JSONArray().put(chapter));
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("book.json"));
                zip.write(utf8(meta.toString()));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry(path));
                zip.write(utf8("仅供独立安装包在本机演练。"));
                zip.closeEntry();
            }
            return bytes.toByteArray();
        }

        int count(String kind) throws Exception {
            int count = 0;
            for (byte[] data : events.values()) if (kind.equals(parse(data).getString("kind"))) count++;
            return count;
        }

        JSONObject event(String kind) throws Exception {
            for (byte[] data : events.values()) {
                JSONObject event = parse(data);
                if (kind.equals(event.getString("kind"))) return event;
            }
            throw new AssertionError("Missing event " + kind);
        }

        private static JSONObject parse(byte[] body) throws Exception {
            return new JSONObject(new String(body, StandardCharsets.UTF_8));
        }

        private static byte[] utf8(String value) {
            return value.getBytes(StandardCharsets.UTF_8);
        }

        private void serve() {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    handle(socket);
                } catch (Exception error) {
                    if (!server.isClosed()) failure = error;
                    break;
                }
            }
        }

        private void handle(Socket socket) throws Exception {
            BufferedSource input = Okio.buffer(Okio.source(socket));
            String[] request = input.readUtf8LineStrict(4096).split(" ");
            String method = request[0], path = request[1];
            boolean allowed = false, createOnly = false;
            int length = 0;
            for (int i = 0; i < 64; i++) {
                String header = input.readUtf8LineStrict(8192);
                if (header.isEmpty()) break;
                int colon = header.indexOf(':');
                if (colon < 0) throw new IOException("Invalid request header");
                String name = header.substring(0, colon), value = header.substring(colon + 1).trim();
                if ("Authorization".equalsIgnoreCase(name)) allowed = authorization.equals(value);
                if ("If-None-Match".equalsIgnoreCase(name)) createOnly = "*".equals(value);
                if ("Content-Length".equalsIgnoreCase(name)) length = Integer.parseInt(value);
            }
            boolean probe = "PROPFIND".equals(method) && path.equals(prefix);
            if (!allowed || (!probe && !path.startsWith(root)) || length < 0 || length > 65536) {
                throw new IOException("Unexpected fixture request");
            }
            byte[] body = input.readByteArray(length);
            int status = 404;
            byte[] result = new byte[0];
            if (probe) {
                probes.incrementAndGet();
                result = utf8("<d:multistatus xmlns:d=\"DAV:\"/>");
                status = 207;
            } else if ("MKCOL".equals(method)) {
                status = 201;
            } else if ("PROPFIND".equals(method) && path.equals(directory)) {
                listings.incrementAndGet();
                StringBuilder xml = new StringBuilder("<d:multistatus xmlns:d=\"DAV:\">");
                for (String key : events.keySet()) {
                    xml.append("<d:response><d:href>").append(key)
                            .append("</d:href><d:status>HTTP/1.1 200 OK</d:status></d:response>");
                }
                result = utf8(xml.append("</d:multistatus>").toString());
                status = 207;
            } else if ("PUT".equals(method) && path.startsWith(directory) && createOnly) {
                JSONObject event = parse(body);
                if (!path.equals(directory + event.getString("id") + ".json")) throw new IOException("Invalid event path");
                status = events.putIfAbsent(path, body) == null ? 201 : 412;
            } else if ("HEAD".equals(method) && path.equals(object)) {
                objectChecks.incrementAndGet();
                status = 200;
            } else if ("GET".equals(method)) {
                if (path.equals(root + "manifest.json")) result = manifest;
                else if (path.equals(object)) result = archive;
                else if (events.containsKey(path)) result = events.get(path);
                if (result.length > 0) status = 200;
            }
            OutputStream out = socket.getOutputStream();
            out.write(utf8("HTTP/1.1 " + status + " Fixture\r\nConnection: close\r\nContent-Length: "
                    + result.length + "\r\n\r\n"));
            out.write(result);
            out.flush();
        }

        @Override public void close() throws IOException {
            server.close();
            try {
                thread.join(4000);
                if (thread.isAlive()) throw new IOException("Fixture did not stop");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        }
    }
}
