package com.wjnocal.novelreader.online;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class SourceRuleValidatorDeviceTest {
    private static JSONArray bundled() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (InputStream in = target.getAssets().open("online_sources.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return new JSONArray(out.toString(StandardCharsets.UTF_8.name()));
        }
    }

    @Test public void androidAcceptsAllBundledRules() throws Exception {
        JSONArray array = bundled();
        assertEquals(32, array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject rule = array.getJSONObject(i);
            String id = rule.getString("id");
            try {
                SourceRuleValidator.validate(rule, id);
            } catch (IOException e) {
                throw new AssertionError("Bundled rule failed on Android: " + id, e);
            }
        }
    }

    @Test public void invalidRuleCannotReplaceBuiltInRule() throws Exception {
        JSONArray array = bundled();
        for (int i = 0; i < array.length(); i++) {
            JSONObject rule = array.getJSONObject(i);
            if (!"d8zw".equals(rule.getString("id"))) continue;
            for (String selector : new String[]{"#main@js:alert(1)", "main[", "//main["}) {
                rule.getJSONObject("chapter").put("content", selector);
                assertThrows(IOException.class, () -> SourceRuleValidator.validate(rule, "d8zw"));
            }
            rule.getJSONObject("chapter").put("content", "article");
            rule.getJSONObject("search").put("url", "https://localhost/?q=%s");
            assertThrows(IOException.class, () -> SourceRuleValidator.validate(rule, "d8zw"));
            return;
        }
        fail("Missing test source");
    }
}
