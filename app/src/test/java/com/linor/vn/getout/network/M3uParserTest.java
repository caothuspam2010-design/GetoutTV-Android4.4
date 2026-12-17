package com.linor.vn.getout.network;

import com.linor.vn.getout.model.Channel;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class M3uParserTest {

    @Test
    public void parseExtractsGroupLogoHeadersAndFiltersDeadChannels() {
        String m3u = "#EXTM3U\n"
                + "#EXTINF:-1 group-title=\"Xôi Lạc Z TV\" tvg-logo=\"https://img.example.com/ars.png\",🟢 20:00 17/12 Arsenal vs Chelsea\n"
                + "#EXTVLCOPT:http-user-agent=CustomAgent/2.0\n"
                + "#EXTVLCOPT:http-referrer=https://ref.example.com/watch\n"
                + "https://cdn.example.com/live/match1.m3u8\n"
                + "#EXTINF:-1 group-title=\"TV\",BTV6\n"
                + "https://dead.example.com/btv6.m3u8\n"
                + "#EXTINF:-1 group-title=\"Cola TV\",🟡 22:00 17/12 Real vs Barca\n"
                + "http://cdn2.example.com/live/match2.flv\n";

        List<Channel> channels = M3uParser.parse(m3u);
        assertEquals(2, channels.size());

        Channel first = channels.get(0);
        assertEquals("Xôi Lạc Z TV", first.getGroup());
        assertEquals("https://img.example.com/ars.png", first.getLogoUrl());
        assertEquals("CustomAgent/2.0", first.getUserAgent());
        assertEquals("https://ref.example.com/watch", first.getReferer());
        assertEquals("https://cdn.example.com/live/match1.m3u8", first.getStreamUrl());

        Channel second = channels.get(1);
        assertEquals("Cola TV", second.getGroup());
        assertEquals("", second.getReferer());
        assertEquals("http://cdn2.example.com/live/match2.flv", second.getStreamUrl());
    }

    @Test
    public void parseHandlesNullAndEmptyGracefully() {
        assertTrue(M3uParser.parse(null).isEmpty());
        assertTrue(M3uParser.parse("   ").isEmpty());
    }
}
