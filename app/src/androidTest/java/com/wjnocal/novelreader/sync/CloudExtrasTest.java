package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;

import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.DailyReadingEntity;
import com.wjnocal.novelreader.data.ReaderSettingsEntity;
import com.wjnocal.novelreader.data.ReadingEventEntity;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import okhttp3.OkHttpClient;

import static org.junit.Assert.*;

/** Isolated preferences, files, in-memory database and fake avatar store. */
public final class CloudExtrasTest {
    private final String tag = "extras-test-" + UUID.randomUUID();
    private final Set<String> prefs = new HashSet<>();
    private final SyncCancellationToken token = new SyncCancellationToken();
    private Context app, isolated;
    private File root;
    private AppDatabase db;
    private SyncRepository repo;
    private CloudLedger ledger;
    private JSONObject baseline;
    private AvatarStore store;

    private static SyncPreferences.Config config() {
        SyncPreferences.Config config = new SyncPreferences.Config();
        config.url = "https://dav.invalid/";
        return config;
    }

    private static final class AvatarStore extends WebDavClient {
        byte[] download;
        int requests;
        AvatarStore() {
            super(config(), null, new OkHttpClient.Builder().addInterceptor(chain -> {
                throw new AssertionError("No external transport");
            }).build());
        }
        @Override public boolean exists(String path) {
            requests++;
            return false;
        }
        @Override public void putAtomic(String path, File source, String etag) throws Exception {
            requests++;
            assertEquals(SyncRepository.ROOT + "avatars/" + BookArchive.sha256(source) + ".png", path);
        }
        @Override public void download(String path, File destination) throws IOException {
            requests++;
            assertTrue(path.startsWith(SyncRepository.ROOT + "avatars/"));
            try (FileOutputStream out = new FileOutputStream(destination)) { out.write(download); }
        }
    }

    @Before public void setup() throws Exception {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        root = new File(app.getCacheDir(), tag);
        assertTrue(root.mkdir());
        isolated = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return root; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                prefs.add(tag + name);
                return app.getSharedPreferences(tag + name, Context.MODE_PRIVATE);
            }
        };
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase.class).build();
        repo = new SyncRepository(isolated, db);
        ledger = new CloudLedger(Collections.emptyList());
        baseline = new JSONObject();
        store = new AvatarStore();
    }

    @After public void cleanup() {
        if (db != null) db.close();
        BookArchive.deleteRecursively(root);
        for (String name : prefs) app.deleteSharedPreferences(name);
    }

    private void sync(JSONObject options) throws Exception {
        CloudExtras.sync(isolated, repo, store, token, ledger, options, baseline,
                (kind, data) -> ledger.apply(ledger.event("test", kind, "test", data)));
        baseline = CloudLedger.copy(baseline);
    }

    @Test public void disabledGroupsRemainPrivateAndLocalLayoutIsIndependent() throws Exception {
        UserProfile.saveNameFromSync(isolated, "只在本机", 3);
        JSONObject options = CloudLedger.defaults();
        sync(options);
        assertTrue(ledger.events.isEmpty());
        assertEquals(0, baseline.length());
        options.put("layout", true);
        sync(options);
        assertEquals(1, ledger.events.size());
        JSONObject data = ledger.events.get(0).getJSONObject("data");
        assertEquals(1, data.length());
        assertTrue(data.has("layout"));
        assertFalse(data.toString().contains("只在本机"));
        assertFalse(data.toString().contains("textSizeSp"));
        assertEquals(0, store.requests);
        sync(options);
        assertEquals(1, ledger.events.size());
    }

    @Test public void cloudFirstThenFieldMergePreservesLocalChangesWithoutDrift() throws Exception {
        ReaderSettingsEntity local = new ReaderSettingsEntity();
        local.themeMode = 3;
        local.fontMode = 2;
        db.readerSettingsDao().save(local);
        JSONObject font = new JSONObject().put("fontMode", 0).put("textSizeSp", 20);
        ledger.globals.put("font", font).put("theme", new JSONObject().put("themeMode", 5));
        JSONObject options = new JSONObject().put("font", true);
        sync(options);
        assertTrue(ledger.events.isEmpty());
        ReaderSettingsEntity reader = db.readerSettingsDao().get();
        assertEquals(3, reader.themeMode);
        assertEquals(0, reader.fontMode);
        assertEquals(20, reader.textSizeSp, 0);
        reader.fontMode = 1;
        db.readerSettingsDao().save(reader);
        font.put("textSizeSp", 23);
        sync(options);
        assertEquals(1, ledger.events.size());
        assertEquals(1, ledger.globals.getJSONObject("font").getInt("fontMode"));
        assertEquals(23, db.readerSettingsDao().get().textSizeSp, 0);
        sync(options);
        assertEquals(1, ledger.events.size());
        options.put("theme", true);
        sync(options);
        assertEquals(5, db.readerSettingsDao().get().themeMode);
        assertEquals(1, ledger.events.size());
    }

    @Test public void avatarIsVerifiedBeforeReplacingTheOriginal() throws Exception {
        File avatar = new File(root, "avatars/current_avatar.png");
        assertTrue(avatar.getParentFile().mkdirs());
        try (FileOutputStream out = new FileOutputStream(avatar)) { out.write(1); }
        String original = BookArchive.sha256(avatar);
        UserProfile.saveNameFromSync(isolated, "原名", 1);
        UserProfile.saveAvatarFromSync(isolated, Uri.fromFile(avatar), 1);
        Bitmap image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        image.recycle();
        File reference = new File(root, "reference.png");
        try (FileOutputStream out = new FileOutputStream(reference)) { bytes.writeTo(out); }
        String hash = BookArchive.sha256(reference);
        JSONObject profile = new JSONObject().put("name", "云端").put("avatarHash", hash);
        ledger.globals.put("profile", profile);
        JSONObject options = new JSONObject().put("profile", true);
        store.download = new byte[]{3};
        assertThrows(IOException.class, () -> sync(options));
        assertEquals(original, BookArchive.sha256(avatar));
        assertEquals("原名", UserProfile.name(isolated));
        assertEquals(1, avatar.getParentFile().list().length);
        assertEquals(0, baseline.length());
        store.download = bytes.toByteArray();
        sync(options);
        assertEquals(hash, BookArchive.sha256(avatar));
        assertEquals("云端", UserProfile.name(isolated));
        assertEquals(hash, SyncPreferences.avatarHash(isolated));
        sync(options);
        assertEquals(2, store.requests);
        assertTrue(ledger.events.isEmpty());
    }

    @Test public void durationsAreOptInAndOnlyUnrepresentedTimeIsMigrated() throws Exception {
        DailyReadingEntity day = new DailyReadingEntity();
        day.date = "2026-11-12";
        day.readingMillis = 100;
        db.dailyReadingDao().save(day);
        ReadingEventEntity session = new ReadingEventEntity();
        session.date = day.date;
        session.syncId = "local";
        session.readingMillis = 60;
        session.createdAt = 1;
        db.readingEventDao().insert(session);
        JSONObject remote = new JSONObject().put("syncId", "remote").put("date", day.date)
                .put("readingMillis", 20).put("createdAt", 2);
        ledger.stats.put("remote", remote);
        JSONObject options = new JSONObject();
        sync(options);
        assertTrue(ledger.events.isEmpty());
        assertEquals(100, db.dailyReadingDao().getByDate(day.date).readingMillis);
        options.put("statistics", true);
        sync(options);
        assertEquals(1, ledger.events.size());
        JSONArray sent = ledger.events.get(0).getJSONObject("data").getJSONArray("events");
        assertEquals(2, sent.length());
        assertEquals(3, ledger.stats.size());
        assertEquals(3, db.readingEventDao().getAll().size());
        assertEquals(120, db.dailyReadingDao().getByDate(day.date).readingMillis);
        assertEquals(120, isolated.getSharedPreferences("reader_stats", Context.MODE_PRIVATE)
                .getLong("totalReadingMillis", 0L));
        sync(options);
        assertEquals(1, ledger.events.size());
        assertEquals(120, db.dailyReadingDao().getByDate(day.date).readingMillis);
        assertEquals(0, store.requests);
    }
}
