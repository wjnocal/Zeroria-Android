package com.wjnocal.novelreader;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppUpdateCheckerTest {
    @Test public void parsesCleanAndTomatoAssets() throws Exception {
        String json = "{\"tag_name\":\"v4.120\","
                + "\"html_url\":\"https://github.com/wjnocal/Zeroria-Android/releases/tag/v4.120\","
                + "\"body\":\"修复阅读问题\",\"assets\":["
                + "{\"name\":\"zeroria.apk\",\"browser_download_url\":\"https://github.com/wjnocal/Zeroria-Android/releases/download/v4.120/zeroria.apk\"},"
                + "{\"name\":\"zeroria_tomato.apk\",\"browser_download_url\":\"https://github.com/wjnocal/Zeroria-Android/releases/download/v4.120/zeroria_tomato.apk\"}]}";
        AppUpdateChecker.ReleaseInfo clean = AppUpdateChecker.parseRelease(json, false);
        AppUpdateChecker.ReleaseInfo tomato = AppUpdateChecker.parseRelease(json, true);
        assertEquals("4.120", clean.versionName);
        assertTrue(clean.downloadUrl.endsWith("/zeroria.apk"));
        assertTrue(tomato.downloadUrl.endsWith("/zeroria_tomato.apk"));
        assertEquals("修复阅读问题", clean.notes);
    }

    @Test public void comparesDottedVersionsNumerically() {
        assertTrue(AppUpdateChecker.compareVersions("4.120", "4.110") > 0);
        assertTrue(AppUpdateChecker.compareVersions("5.0", "4.999") > 0);
        assertEquals(0, AppUpdateChecker.compareVersions("v4.120", "4.120.0"));
        assertFalse(AppUpdateChecker.compareVersions("4.110", "4.120") > 0);
    }

    @Test public void rejectsUntrustedDownloadAsset() throws Exception {
        String json = "{\"tag_name\":\"v4.120\",\"assets\":["
                + "{\"name\":\"zeroria.apk\",\"browser_download_url\":\"https://example.com/zeroria.apk\"}]}";
        AppUpdateChecker.ReleaseInfo info = AppUpdateChecker.parseRelease(json, false);
        assertEquals("", info.downloadUrl);
    }
}
