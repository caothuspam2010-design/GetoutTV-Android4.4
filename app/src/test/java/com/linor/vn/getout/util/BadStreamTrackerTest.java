package com.linor.vn.getout.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BadStreamTrackerTest {

    @Test
    public void tracksFailuresWithTtlExpiryAndSuccessReset() {
        final long[] fakeNow = new long[]{1_000L};
        BadStreamTracker tracker = new BadStreamTracker(5_000L, new BadStreamTracker.Clock() {
            @Override
            public long nowMillis() {
                return fakeNow[0];
            }
        });

        String url = "https://cdn.example.com/broken.m3u8";
        assertFalse(tracker.isRecentlyFailed(url));

        tracker.markFailed(url);
        assertTrue(tracker.isRecentlyFailed(url));
        assertEquals(1, tracker.size());

        // Advance past TTL -> automatically expires
        fakeNow[0] = 6_500L;
        assertFalse(tracker.isRecentlyFailed(url));
        assertEquals(0, tracker.size());

        // Mark failed then recovered
        tracker.markFailed(url);
        assertTrue(tracker.isRecentlyFailed(url));
        tracker.markSucceeded(url);
        assertFalse(tracker.isRecentlyFailed(url));
    }
}
