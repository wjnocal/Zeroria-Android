package com.wjnocal.novelreader.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.wjnocal.novelreader.sync.CloudLedger.byId;
import static com.wjnocal.novelreader.sync.CloudLedger.copy;
import static com.wjnocal.novelreader.sync.CloudLedger.digest;
import static com.wjnocal.novelreader.sync.CloudLedger.ids;
import static org.junit.Assert.*;

/** Pure JVM replay fixtures. No Room, Android context, network or wall-clock ordering. */
public final class CloudLedgerTest {
    @Test public void annotationDigestMatchesCrossPlatformFixture() throws Exception {
        JSONObject note = new JSONObject().put("updatedAt", 42L).put("syncId", "note-1").put("noteText", "试读");
        assertEquals("51c86b170539bbb993ccd8f2473dce4a166e25af690e047b4464d859e298e455", CloudLedger.digest(note));
    }

    private static final String BOOK = "book-1", PHONE = "phone", PAD = "pad";

    private static JSONObject obj(Object... pairs) throws JSONException {
        JSONObject value = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) value.put((String) pairs[i], pairs[i + 1]);
        return value;
    }

    private static JSONArray array(Object... values) {
        return new JSONArray(Arrays.asList(values));
    }

    private static Set<String> set(String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    private static JSONObject position(int chapter, int offset, int page, int scroll) throws JSONException {
        return obj("currentChapterIndex", chapter, "currentPageStartOffset", offset,
                "currentPageIndex", page, "scrollY", scroll);
    }

    private static JSONObject book() throws JSONException {
        return obj("title", "同一本书", "content", obj("contentHash", "edition-A"),
                "category", "默认", "progress", position(2, 0, 0, 0));
    }

    private static JSONObject event(long seq, String id, String source, String kind, String target,
                                    JSONObject data) throws JSONException {
        return obj("schema", 2, "seq", seq, "time", 1700000000000L + seq, "id", id,
                "device", source, "kind", kind, "target", target, "data", data);
    }

    private static JSONObject first(JSONObject book) throws JSONException {
        return event(1, "initial", PHONE, "book", BOOK, book);
    }

    private static JSONObject baseline(JSONObject book, Set<String> fields) throws Exception {
        JSONObject result = new JSONObject();
        CloudMerge.remember(result, book, book, fields);
        return result;
    }

    @Test public void concurrentSelectionsReplayInSequenceOrderAndDuplicatesAreIdempotent() throws Exception {
        // Both devices add to the tablet's selection without ever publishing a replacement list.
        List<JSONObject> log = Arrays.asList(
                event(1, "phone-start", PHONE, "device", PHONE, obj("name", "手机")),
                event(1, "pad-start", PAD, "device", PAD, obj("name", "平板")),
                event(2, "add-a", PHONE, "select", PAD, obj("ids", array(BOOK, "old"), "on", true)),
                event(2, "add-b", PAD, "select", PAD, obj("ids", array("book-2"), "on", true)),
                event(2, "add-c", PAD, "select", PHONE, obj("ids", array("old"), "on", true)),
                event(3, "drop", PAD, "select", PAD, obj("ids", array("old"), "on", false)),
                event(4, "stats-a", PHONE, "statistics", PHONE, obj("events", array(obj("syncId", "read", "readingMillis", 600L)))),
                event(4, "stats-b", PAD, "statistics", PAD, obj("events", array(obj("syncId", "read", "readingMillis", 600L))))
        );
        List<JSONObject> replay = new ArrayList<>(log);
        Collections.reverse(replay);
        replay.addAll(log);
        CloudLedger ordered = new CloudLedger(log), repeated = new CloudLedger(replay);
        for (JSONObject e : log) repeated.apply(copy(e));
        assertEquals(log.size(), repeated.events.size());
        assertEquals(4L, repeated.clock);
        assertEquals(set(BOOK, "book-2"), ids(repeated.devices.get(PAD).getJSONArray("ids")));
        assertEquals(set("old"), ids(repeated.devices.get(PHONE).getJSONArray("ids")));
        assertEquals(digest(ordered.devices.get(PAD)), digest(repeated.devices.get(PAD)));
        assertEquals(digest(new JSONArray(ordered.events)), digest(new JSONArray(repeated.events)));
        assertEquals(1, repeated.stats.size());
        assertEquals(600L, repeated.stats.get("read").getLong("readingMillis"));
        assertEquals(5L, repeated.event(PHONE, "device", PHONE, obj()).getLong("seq"));
    }

    @Test public void concurrentPositionsKeepBothHeadsUntilAnExplicitChoiceJoinsThem() throws Exception {
        JSONObject initial = first(book());
        CloudLedger phone = new CloudLedger(Collections.singletonList(initial));
        CloudLedger pad = new CloudLedger(Collections.singletonList(initial));
        JSONObject a = phone.event(PHONE, "book", BOOK, obj("progress", position(3, 120, 1, 0)))
                .put("id", "a").put("time", 2000L);
        JSONObject b = pad.event(PAD, "book", BOOK, obj("progress", position(3, 420, 4, 0)))
                .put("id", "b").put("time", 1000L);
        assertEquals(set("initial"), ids(a.getJSONArray("parents")));
        assertEquals(set("initial"), ids(b.getJSONArray("parents")));
        CloudLedger both = new CloudLedger(Arrays.asList(b, initial, a, copy(a)));
        assertEquals(set("a", "b"), both.progressHeads.get(BOOK).keySet());
        JSONObject local = a.getJSONObject("data"), remote = both.books.get(BOOK);
        assertEquals(420, remote.getJSONObject("progress").getInt("currentPageStartOffset"));
        Set<String> fields = set("progress");
        JSONObject before = baseline(initial.getJSONObject("data"), fields);
        CloudMerge unresolved = new CloudMerge(local, remote, before, fields, set(), true, null);
        assertEquals(fields, unresolved.blocked);
        assertTrue(unresolved.pull.isEmpty());
        assertEquals(0, unresolved.patch.length());
        for (boolean chooseRemote : new boolean[]{false, true}) {
            CloudMerge choice = new CloudMerge(local, remote, before, fields, set(), true, chooseRemote);
            assertEquals(chooseRemote, choice.pull.contains("progress"));
            assertTrue(choice.blocked.isEmpty());
            JSONObject decision = both.event(PHONE, "book", BOOK, choice.patch).put("id", "decision").put("time", 3000L);
            assertEquals(set("a", "b"), ids(decision.getJSONArray("parents")));
            CloudLedger joined = new CloudLedger(Arrays.asList(decision, b, a, initial, copy(decision)));
            assertEquals(set("decision"), joined.progressHeads.get(BOOK).keySet());
            assertEquals(chooseRemote ? 420 : 120,
                    joined.books.get(BOOK).getJSONObject("progress").getInt("currentPageStartOffset"));
        }
    }

    @Test public void sameTextOffsetOnDifferentLayoutsDoesNotConflictOrBounceBack() throws Exception {
        JSONObject a = position(3, 315, 8, 0), b = position(3, 315, 0, 1040);
        assertTrue(CloudMerge.samePosition(a, b));
        assertFalse(CloudMerge.samePosition(a, position(3, 316, 8, 0)));
        assertFalse(CloudMerge.samePosition(a, position(4, 315, 8, 0)));
        assertFalse(CloudMerge.samePosition(position(1, 0, 3, 0), position(1, 0, 4, 0)));
        assertFalse(CloudMerge.samePosition(copy(a).put("remoteChapterId", "a"), copy(a).put("remoteChapterId", "b")));
        Set<String> fields = set("progress");
        JSONObject before = baseline(book(), fields), local = obj("progress", a), remote = obj("progress", b);
        CloudMerge same = new CloudMerge(local, remote, before, fields, set(), false, null);
        assertTrue(same.blocked.isEmpty());
        assertEquals(0, same.patch.length());
        CloudMerge.remember(before, local, remote, fields);
        CloudMerge next = new CloudMerge(local, remote, before, fields, set(), false, null);
        assertTrue(next.pull.isEmpty());
        assertTrue(next.blocked.isEmpty());
        assertEquals(0, next.patch.length());
    }

    @Test public void categoryAndProgressFromDifferentDevicesMergeIndependently() throws Exception {
        JSONObject original = book();
        JSONObject phone = copy(original).put("category", "科幻");
        JSONObject pad = copy(original).put("progress", position(8, 91, 2, 0));
        Set<String> selected = set("category", "progress");
        JSONObject before = baseline(original, selected);
        CloudMerge a = new CloudMerge(phone, pad, before, selected, set(), false, null);
        CloudMerge b = new CloudMerge(pad, phone, before, selected, set(), false, null);
        assertEquals(set("progress"), a.pull);
        assertEquals(set("category"), b.pull);
        assertEquals(1, a.patch.length());
        assertEquals(1, b.patch.length());
        assertTrue(a.blocked.isEmpty() && b.blocked.isEmpty());
        CloudLedger log = new CloudLedger(Collections.singletonList(first(original)));
        JSONObject progress = log.event(PAD, "book", BOOK, b.patch).put("id", "progress");
        JSONObject category = log.event(PHONE, "book", BOOK, a.patch).put("id", "category");
        CloudLedger combined = new CloudLedger(Arrays.asList(progress, category, first(original)));
        assertEquals("科幻", combined.books.get(BOOK).getString("category"));
        assertEquals(8, combined.books.get(BOOK).getJSONObject("progress").getInt("currentChapterIndex"));
        assertEquals(set("progress"), combined.progressHeads.get(BOOK).keySet());
    }

    @Test public void deletionRequiresMatchingTypeBaselineAndUnchangedRemoteItem() throws Exception {
        JSONObject mark = obj("syncId", "same", "summary", "书签");
        JSONObject note = obj("syncId", "same", "noteText", "笔记", "updatedAt", 2L);
        JSONObject original = book().put("bookmarks", array(mark, obj("syncId", "keep")))
                .put("notes", array(note, obj("syncId", "remove")));
        Set<String> fields = set("bookmarks", "notes");
        JSONObject before = baseline(original, fields);
        CloudLedger ledger = new CloudLedger(Collections.singletonList(first(original)));
        JSONObject edited = copy(note).put("noteText", "平板上改过").put("updatedAt", 3L);
        ledger.apply(ledger.event(PAD, "book", BOOK, obj("notes", array(edited), "bookmarks", array())));
        JSONObject remote = ledger.books.get(BOOK);
        assertEquals(2, remote.getJSONArray("bookmarks").length());
        assertEquals(2, remote.getJSONArray("notes").length());
        JSONObject empty = obj("notes", array(), "bookmarks", array());
        CloudMerge absent = new CloudMerge(empty, remote, before, fields, set(), false, null);
        assertEquals(0, absent.patch.length());
        assertEquals(fields, absent.pull);
        Set<String> removed = set("bookmark:same", "note:same", "note:remove", "bookmark:unknown");
        CloudMerge untracked = new CloudMerge(empty, remote, obj(), fields, removed, false, null);
        assertEquals(0, untracked.patch.length());
        CloudMerge explicit = new CloudMerge(empty, remote, before, fields, removed, false, null);
        assertEquals(set("same"), ids(explicit.patch.getJSONArray("deletedBookmarks")));
        assertEquals(set("remove"), ids(explicit.patch.getJSONArray("deletedNotes")));
        assertEquals(fields, explicit.pull);
        ledger.apply(ledger.event(PHONE, "book", BOOK, explicit.patch));
        assertEquals(set("keep"), byId(remote.getJSONArray("bookmarks")).keySet());
        assertEquals(set("same"), byId(remote.getJSONArray("notes")).keySet());
        assertEquals("平板上改过", byId(remote.getJSONArray("notes")).get("same").getString("noteText"));
        CloudMerge stale = new CloudMerge(original, remote, before, fields, set(), false, null);
        assertEquals(0, stale.patch.length());
        assertEquals(fields, stale.pull);
    }

    @Test public void concurrentDeleteCannotEraseOfflineEditsInEitherReplayOrder() throws Exception {
        JSONObject original = book().put("notes", array(obj("syncId", "n", "noteText", "旧笔记")))
                .put("bookmarks", array(obj("syncId", "m", "summary", "旧书签")));
        JSONObject initial = first(original);
        CloudLedger branch = new CloudLedger(Collections.singletonList(initial));
        JSONObject edit = branch.event(PAD, "book", BOOK, obj(
                "notes", array(obj("syncId", "n", "noteText", "已修改")),
                "bookmarks", array(obj("syncId", "m", "summary", "已修改")))).put("id", "edit");
        JSONObject remove = branch.event(PHONE, "book", BOOK,
                obj("deletedNotes", array("n"), "deletedBookmarks", array("m")));
        assertEquals(digest(original.getJSONArray("notes").getJSONObject(0)),
                remove.getJSONObject("annotationBase").getJSONObject("notes").getString("n"));
        for (String order : Arrays.asList("after-a", "z-last")) {
            JSONObject deletion = copy(remove).put("id", order);
            CloudLedger replay = new CloudLedger(Arrays.asList(deletion, edit, initial, copy(deletion)));
            JSONObject result = replay.books.get(BOOK);
            assertEquals("已修改", byId(result.getJSONArray("notes")).get("n").getString("noteText"));
            assertEquals("已修改", byId(result.getJSONArray("bookmarks")).get("m").getString("summary"));
            assertTrue(ids(result.getJSONArray("deletedNotes")).isEmpty());
            assertTrue(ids(result.getJSONArray("deletedBookmarks")).isEmpty());
            replay.apply(replay.event(PHONE, "book", BOOK, obj("deletedNotes", array("n"))));
            assertEquals(0, result.getJSONArray("notes").length());
        }
        // Existing v2 events have no annotationBase and must continue to replay unchanged.
        JSONObject legacyDelete = event(3, "old-client", PHONE, "book", BOOK, obj("deletedNotes", array("n")));
        CloudLedger legacy = new CloudLedger(Arrays.asList(legacyDelete, initial));
        assertEquals(0, legacy.books.get(BOOK).getJSONArray("notes").length());
    }

    @Test public void offlineEditsToOneNoteKeepBothTextsAndStableIdsAcrossReplays() throws Exception {
        JSONObject initial = first(book().put("notes", array(obj("syncId", "n", "noteText", "原文"))));
        CloudLedger branch = new CloudLedger(Collections.singletonList(initial));
        JSONObject a = branch.event(PHONE, "book", BOOK, obj("notes",
                array(obj("syncId", "n", "noteText", "手机编辑")))).put("id", "a");
        JSONObject b = branch.event(PAD, "book", BOOK, obj("notes",
                array(obj("syncId", "n", "noteText", "平板编辑")))).put("id", "b");
        CloudLedger left = new CloudLedger(Arrays.asList(b, initial, a, copy(b)));
        CloudLedger right = new CloudLedger(Arrays.asList(initial, a, b));
        JSONArray versions = left.books.get(BOOK).getJSONArray("notes");
        assertEquals(2, versions.length());
        assertEquals(digest(versions), digest(right.books.get(BOOK).getJSONArray("notes")));
        Set<String> texts = new HashSet<>();
        for (JSONObject row : byId(versions).values()) texts.add(row.getString("noteText"));
        assertEquals(set("手机编辑", "平板编辑"), texts);
    }

    @Test public void previouslyUnsentLocalNoteEditsBecomeOneRecoverableCopy() throws Exception {
        JSONObject original = book().put("notes", array(obj("syncId", "n", "noteText", "原文")));
        JSONObject local = copy(original), remote = copy(original);
        local.getJSONArray("notes").getJSONObject(0).put("noteText", "本机");
        remote.getJSONArray("notes").getJSONObject(0).put("noteText", "云端");
        Set<String> fields = set("notes");
        JSONObject before = baseline(original, fields);
        before.getJSONObject("notes").remove("wireItems"); // Baseline saved by an older client.
        CloudMerge plan = new CloudMerge(local, remote, before, fields, set(), false, null);
        assertEquals(fields, plan.pull);
        JSONObject sibling = plan.patch.getJSONArray("notes").getJSONObject(0);
        assertNotEquals("n", sibling.getString("syncId"));
        assertEquals("本机", sibling.getString("noteText"));
        CloudLedger ledger = new CloudLedger(Collections.singletonList(first(remote)));
        ledger.apply(ledger.event(PHONE, "book", BOOK, plan.patch));
        JSONObject merged = ledger.books.get(BOOK);
        assertEquals("云端", byId(merged.getJSONArray("notes")).get("n").getString("noteText"));
        assertEquals(2, merged.getJSONArray("notes").length());
        CloudMerge retry = new CloudMerge(local, merged, before, fields, set(), false, null);
        assertEquals(0, retry.patch.length());
        assertEquals(fields, retry.pull);
        // An ordinary one-sided edit still updates the original note.
        CloudMerge single = new CloudMerge(local, original, before, fields, set(), false, null);
        assertEquals("n", single.patch.getJSONArray("notes").getJSONObject(0).getString("syncId"));
        assertTrue(single.pull.isEmpty());
    }

    @Test public void unselectedFieldsAreReadOnlyEvenWithLocalDeletionsAndConcurrentProgress() throws Exception {
        JSONObject first = book().put("notes", array(obj("syncId", "note-1")));
        Set<String> selected = set("category");
        JSONObject before = baseline(first, selected);
        assertEquals(1, before.length());
        assertTrue(before.has("category"));
        JSONObject local = copy(first).put("category", "我的分组").put("progress", position(4, 12, 1, 0))
                .put("notes", array()).put("pin", 92L);
        JSONObject remote = copy(first).put("content", obj("contentHash", "edition-B"))
                .put("progress", position(3, 45, 2, 0)).put("pin", 64L);
        String a = digest(local), b = digest(remote), base = digest(before);
        CloudMerge result = new CloudMerge(local, remote, before, selected, set("note:note-1"), true, true);
        assertEquals(1, result.patch.length());
        assertEquals("我的分组", result.patch.getString("category"));
        assertTrue(result.pull.isEmpty() && result.blocked.isEmpty());
        assertEquals(a, digest(local));
        assertEquals(b, digest(remote));
        assertEquals(base, digest(before));
        CloudMerge disabled = new CloudMerge(local, remote, before, set(), set("note:note-1"), true, true);
        assertEquals(0, disabled.patch.length());
        assertTrue(disabled.pull.isEmpty() && disabled.blocked.isEmpty());
    }

    @Test public void oneDeviceCannotEnableOrDisableAnotherDevicesPrivateOptions() throws Exception {
        CloudLedger ledger = new CloudLedger(Collections.emptyList());
        JSONObject on = obj("statistics", true, "profile", true, "newBooks", true, "font", true);
        JSONObject off = obj("statistics", false, "profile", false, "newBooks", false, "font", false);
        ledger.apply(ledger.event(PAD, "device", PAD, obj("name", "平板")));
        JSONObject pad = ledger.devices.get(PAD), options = pad.getJSONObject("options");
        ledger.apply(ledger.event(PHONE, "device", PAD, obj("options", on)));
        for (String key : set("profile", "statistics", "newBooks")) assertFalse(key, options.getBoolean(key));
        assertTrue(options.getBoolean("font"));
        ledger.apply(ledger.event(PAD, "device", PAD, obj("options", on)));
        ledger.apply(ledger.event(PHONE, "device", PAD, obj("options", off)));
        for (String key : set("profile", "statistics", "newBooks")) assertTrue(key, options.getBoolean(key));
        assertFalse(options.getBoolean("font"));
        ledger.apply(ledger.event(PHONE, "options", PAD, obj("id", BOOK, "options", copy(on).put("progress", false))));
        JSONObject overrides = pad.getJSONObject("overrides").getJSONObject(BOOK);
        for (String key : set("profile", "statistics", "newBooks")) assertFalse(key, overrides.has(key));
        assertFalse(CloudLedger.fields(pad, obj("id", BOOK)).contains("progress"));
        assertTrue(CloudLedger.fields(pad, obj("id", "book-2")).contains("progress"));
        assertTrue(options.getBoolean("progress"));
    }

    @Test public void archiveConsentIsSeparateFromNovelAndPublicComicSettings() throws Exception {
        CloudLedger ledger = new CloudLedger(Collections.emptyList());
        ledger.apply(ledger.event(PHONE, "device", PHONE, obj("name", "手机")));
        JSONObject device = ledger.devices.get(PHONE);
        JSONObject novel = obj("id", "novel"), comic = obj("id", "comic", "comic", true);
        JSONObject archive = obj("id", "zip", "comic", true, "archive", true);
        assertTrue(CloudLedger.fields(device, novel).contains("content"));
        assertTrue(CloudLedger.fields(device, comic).contains("content"));
        assertFalse(CloudLedger.fields(device, archive).contains("content"));
        assertTrue(CloudLedger.fields(device, archive).contains("progress"));
        ledger.apply(ledger.event(PHONE, "options", PHONE, obj("id", "zip", "options", obj("archives", true))));
        assertTrue(CloudLedger.fields(device, archive).contains("content"));
        assertFalse(CloudLedger.fields(device, copy(archive).put("id", "zip-2")).contains("content"));
        ledger.apply(ledger.event(PHONE, "options", PHONE, obj("id", "zip", "options", obj())));
        assertFalse(CloudLedger.fields(device, archive).contains("content"));
    }

    @Test public void trashNeedsTheCurrentDeletionIdAndRestoreDoesNotResubscribeDevices() throws Exception {
        CloudLedger log = new CloudLedger(Collections.singletonList(first(book())));
        JSONObject select = obj("ids", array(BOOK), "on", true);
        log.apply(log.event(PHONE, "select", PHONE, select));
        log.apply(log.event(PAD, "select", PAD, select));
        JSONObject trash = log.event(PAD, "trash", BOOK, obj("all", false));
        log.apply(trash);
        log.apply(log.event(PHONE, "book", BOOK, obj("category", "不应恢复")));
        log.apply(log.event(PHONE, "select", PHONE, select));
        log.apply(log.event(PHONE, "restore", BOOK, obj("trashId", "old-deletion")));
        assertTrue(log.tombs.containsKey(BOOK));
        log.apply(log.event(PHONE, "restore", BOOK, obj("trashId", trash.getString("id"))));
        assertFalse(log.tombs.containsKey(BOOK));
        assertEquals("默认", log.books.get(BOOK).getString("category"));
        for (String device : set(PHONE, PAD)) assertTrue(ids(log.devices.get(device).getJSONArray("ids")).isEmpty());
        log.apply(log.event(PAD, "book", BOOK, obj("category", "恢复后修改")));
        assertEquals("默认", log.revision("initial").getString("category"));
        assertEquals("恢复后修改", log.books.get(BOOK).getString("category"));
    }
}
