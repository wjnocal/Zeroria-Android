package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jsoup.Jsoup;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class FanqieWebTest {
    private final Context app = new ContextWrapper(InstrumentationRegistry.getInstrumentation().getTargetContext()) {
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return super.getSharedPreferences("test_" + name, mode);
        }
    };

    @org.junit.Before @org.junit.After public void clearTestSettings() {
        app.getSharedPreferences("fanqie_web_books", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void previousBookPermissionMigratesOnceAndCanBeDisabled() {
        SharedPreferences prefs = app.getSharedPreferences("fanqie_web_books", Context.MODE_PRIVATE);
        String legacy = FanqieSource.PAGE + "0000000000000000001";
        prefs.edit().putBoolean(legacy, true).apply();
        assertNotNull(FanqieWeb.session(app));
        assertFalse(prefs.contains(legacy));
        FanqieWeb.setEnabled(app, false);
        assertNull(FanqieWeb.session(app));
    }

    @Test public void oneLoginCoversDifferentBooksAndNewClients() throws Exception {
        String first = "0000000000000000001", second = "0000000000000000003";
        String base = "https://fanqienovel.com/api/reader/directory/detail";
        String attributes = "; Secure; HttpOnly; Path=/api/reader/directory/detail";
        CookieManager cookies = CookieManager.getInstance();
        AtomicInteger requests = new AtomicInteger();
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            String header = chain.request().header("Cookie");
            boolean authorized = header != null && header.contains("zeroria_catalog=present");
            int index = requests.getAndIncrement();
            assertEquals(index == 1 || index == 2, authorized);
            assertEquals(index == 1 ? first : second, chain.request().url().queryParameter("bookId"));
            String response = "{\"code\":0,\"data\":{\"allItemIds\":[\"0000000000000000011\"],"
                    + "\"chapterListWithVolume\":[[{\"itemId\":\"0000000000000000011\","
                    + "\"title\":\"第一章\",\"isChapterLock\":false,\"needPay\":0}]]}}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(response, MediaType.get("application/json"))).build();
        }).build();
        OnlineBookSource source = new OnlineSourceRepository(app).findById(FanqieSource.ID);
        try {
            cookies.setCookie(base, "zeroria_catalog=present" + attributes);
            for (int i = 0; i < 4; i++) {
                if (i == 1) FanqieWeb.setEnabled(app, true);
                if (i == 3) FanqieWeb.setEnabled(app, false);
                String book = i == 1 ? first : second;
                FanqieSource.Catalog catalog = FanqieSource.catalog(new OnlineHttpClient(transport), source,
                        FanqieSource.PAGE + book, Jsoup.parse(""), null, FanqieWeb.session(app));
                assertEquals(i == 1 || i == 2, catalog.chapters.get(0).session != null);
            }
            assertEquals(4, requests.get());
        } finally {
            cookies.setCookie(base, "zeroria_catalog=; Max-Age=0" + attributes);
        }
    }

    @Test public void sessionIsOptInAndRevocable() throws Exception {
        String path = "/reader/0000000000000000002";
        String url = "https://fanqienovel.com" + path;
        OnlineBookSource source = new OnlineSourceRepository(app).findById(FanqieSource.ID);
        CookieManager cookies = CookieManager.getInstance();
        String attributes = "; Secure; HttpOnly; Path=" + path;
        AtomicInteger requests = new AtomicInteger();
        // Terminate every request in memory. No test data goes to the website.
        OnlineHttpClient http = new OnlineHttpClient(new OkHttpClient.Builder().addInterceptor(chain -> {
            String header = chain.request().header("Cookie");
            if (requests.getAndIncrement() == 0) assertNull(header);
            else assertTrue(header != null && header.contains("zeroria_test=present"));
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create("<p>test</p>", MediaType.get("text/html"))).build();
        }).build());
        try {
            cookies.setCookie(url, "zeroria_test=present" + attributes);
            assertNull(FanqieWeb.session(app));
            http.get(url, source, null);
            FanqieWeb.setEnabled(app, true);
            FanqieWeb.Session session = FanqieWeb.session(app);
            assertNotNull(session);
            http.get(url, source, null, 0, session);
            FanqieWeb.setEnabled(app, false);
            assertThrows(IOException.class, () -> http.get(url, source, null, 0, session));
            assertEquals(2, requests.get());
        } finally {
            cookies.setCookie(url, "zeroria_test=; Max-Age=0" + attributes);
        }
    }
}
