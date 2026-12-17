package com.linor.vn.getout.update;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppUpdaterTest {

    @Test
    public void parseVersionJsonReadsSha256AndForceUpdate() {
        String json = "{"
                + "\"versionCode\":35,"
                + "\"versionName\":\"2.0.0-Android4.4\","
                + "\"apkUrl\":\"https://github.com/u/r/releases/download/v2.0.0/app.apk\","
                + "\"changelog\":\"- Upgrade v2.0.0\","
                + "\"forceUpdate\":true,"
                + "\"sha256\":\"ABCDEF0123456789\""
                + "}";
        AppUpdater.UpdateInfo info = AppUpdater.parseVersionJson(json);
        assertNotNull(info);
        assertEquals(35, info.versionCode);
        assertEquals("2.0.0-Android4.4", info.versionName);
        assertTrue(info.forceUpdate);
        assertEquals("abcdef0123456789", info.sha256);
        assertTrue(info.isNewerThan(30, "1.7.1-Android4.4"));
        assertFalse(info.isNewerThan(35, "2.0.0-Android4.4"));

        // Verify UTF-8 BOM resilience
        AppUpdater.UpdateInfo bomInfo = AppUpdater.parseVersionJson("\uFEFF" + json);
        assertNotNull(bomInfo);
        assertEquals(35, bomInfo.versionCode);
    }

    @Test
    public void parseGitHubReleaseJsonFallsBackToSemVerComparison() {
        String json = "{"
                + "\"tag_name\":\"v2.1.0\","
                + "\"body\":\"Release notes\","
                + "\"assets\":[{\"name\":\"GetOutTV-v2.1.0.apk\",\"browser_download_url\":\"https://github.com/u/r/releases/download/v2.1.0/GetOutTV-v2.1.0.apk\"}]"
                + "}";
        AppUpdater.UpdateInfo info = AppUpdater.parseGitHubReleaseJson(json);
        assertNotNull(info);
        assertEquals("2.1.0", info.versionName);
        assertTrue(info.isNewerThan(35, "2.0.0-Android4.4"));
        assertFalse(info.isNewerThan(35, "2.1.0-Android4.4"));
        assertNull(AppUpdater.parseVersionJson("{\"versionCode\":0}"));
    }

    @Test
    public void computeFileSha256AndVerificationWorkCorrectly() throws Exception {
        File tmp = File.createTempFile("getout_sha_test", ".bin");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write("getout-tv-v2".getBytes(StandardCharsets.UTF_8));
        }
        try {
            String hash = AppUpdater.computeFileSha256(tmp);
            assertEquals(64, hash.length());
            assertTrue(AppUpdater.matchesExpectedSha256(hash, hash.toUpperCase()));
            assertFalse(AppUpdater.matchesExpectedSha256(hash, "0000000000000000000000000000000000000000000000000000000000000000"));
            assertTrue(AppUpdater.matchesExpectedSha256(hash, ""));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
