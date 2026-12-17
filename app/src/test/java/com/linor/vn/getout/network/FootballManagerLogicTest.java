package com.linor.vn.getout.network;

import com.linor.vn.getout.model.MatchItem;

import org.junit.Test;

import java.util.Calendar;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FootballManagerLogicTest {

    @Test
    public void rankStreamUrlPrioritizesCleanHlsAndDemotesFlvAndLoopback() {
        int hlsClean = FootballManager.rankStreamUrl("https://cdn.example.com/a/index.m3u8", "Server 1 (HLS)");
        int hlsGeo = FootballManager.rankStreamUrl("https://cdn.example.com/a/index.m3u8", "Server 2 (HLS • GEO)");
        int flv = FootballManager.rankStreamUrl("https://cdn.example.com/a/live.flv", "Server 3 (FLV)");
        int loopback = FootballManager.rankStreamUrl("http://pull1.digitalcdn.net/live/1.m3u8", "Server 4 (HLS)");

        assertTrue(hlsClean < hlsGeo);
        assertTrue(hlsGeo < flv);
        assertTrue(flv < loopback);
        assertEquals(4, loopback);
    }

    @Test
    public void detectSportTypeClassifiesCommonSportsCorrectly() {
        assertEquals(MatchItem.SPORT_FOOTBALL, FootballManager.detectSportType("🟢 20:00 17/12 ⚽ Arsenal vs Chelsea", "Xôi Lạc Z TV"));
        assertEquals(MatchItem.SPORT_BASKETBALL, FootballManager.detectSportType("🟢 08:00 17/12 🏀 Lakers vs Celtics NBA", "S8 TV"));
        assertEquals(MatchItem.SPORT_VOLLEYBALL, FootballManager.detectSportType("🟢 14:00 17/12 🏐 Nữ Hà Nội vs Hưng Yên", "Cola TV"));
        assertEquals(MatchItem.SPORT_ESPORTS, FootballManager.detectSportType("🟢 16:00 17/12 🎮 T1 vs GenG eSports", "Xôi Lạc Z TV"));
    }

    @Test
    public void parseMatchStartMillisHandlesYearRolloverAcrossNewYear() {
        Calendar dec29 = Calendar.getInstance();
        dec29.set(2026, Calendar.DECEMBER, 29, 20, 0, 0);
        long nowMs = dec29.getTimeInMillis();

        long jan2Ms = FootballManager.parseMatchStartMillis("02:00 02/01", nowMs);
        Calendar parsed = Calendar.getInstance();
        parsed.setTimeInMillis(jan2Ms);
        assertEquals(2027, parsed.get(Calendar.YEAR));
        assertEquals(Calendar.JANUARY, parsed.get(Calendar.MONTH));
    }

    @Test
    public void isStaleLiveDemotesMatchesOlderThanThreeDays() {
        long nowMs = 1_800_000_000_000L;
        long twoHoursAgo = nowMs - (2L * 3600L * 1000L);
        long fiveDaysAgo = nowMs - (5L * 24L * 3600L * 1000L);

        assertFalse(FootballManager.isStaleLive(twoHoursAgo, nowMs));
        assertTrue(FootballManager.isStaleLive(fiveDaysAgo, nowMs));
        assertFalse(FootballManager.isStaleLive(0L, nowMs));
    }

    @Test
    public void parseSourcesJsonExtractsValidSourcesAndIgnoresInvalidUrls() {
        String json = "{\"version\":1,\"sources\":["
                + "{\"label\":\"srcA\",\"urls\":[\"https://a.example.com/1.m3u\",\"ftp://bad.example.com/x\"]},"
                + "{\"label\":\"empty\",\"urls\":[]}"
                + "]}";
        List<FootballManager.PlaylistSourceConfig> sources = FootballManager.parseSourcesJson(json);
        assertEquals(1, sources.size());
        assertEquals("srcA", sources.get(0).label);
        assertEquals(1, sources.get(0).urls.size());
        assertEquals("https://a.example.com/1.m3u", sources.get(0).urls.get(0));
    }
}
