package com.iptv.lite.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class M3uParserTest {

    @Test
    fun parsesStandardM3uAndIgnoresLogos() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="bbc" tvg-logo="http://img.example.com/bbc.png" group-title="News",BBC News
            https://stream.example.com/bbc/index.m3u8
            #EXTINF:-1 tvg-logo="http://img.example.com/espn.png" group-title="Sports",ESPN HD
            http://stream.example.com/espn.ts
        """.trimIndent()

        val result = M3uParser.parse(StringReader(m3u))
        assertEquals(2, result.channels.size)
        assertEquals(listOf("All", "News", "Sports"), result.categories)

        assertEquals("BBC News", result.channels[0].name)
        assertEquals("https://stream.example.com/bbc/index.m3u8", result.channels[0].url)
        assertEquals("News", result.channels[0].group)

        assertEquals("ESPN HD", result.channels[1].name)
        assertEquals("http://stream.example.com/espn.ts", result.channels[1].url)
        assertEquals("Sports", result.channels[1].group)
    }

    @Test
    fun handlesQuotedCommasUtf8BomExtGrpAndVlcOpts() {
        val m3u = "\uFEFF#EXTM3U\r\n" +
            "#EXTINF:-1 group-title=\"Movies, Action\" tvg-name=\"Die Hard, 1988\",Die Hard\r\n" +
            "#EXTVLCOPT:http-user-agent=CustomAgent\r\n" +
            "http://vod.example.com/diehard.m3u8\r\n" +
            "#EXTINF:-1,Documentary One\r\n" +
            "#EXTGRP:Docs\r\n" +
            "https://vod.example.com/doc1.mpd\r\n" +
            "#EXTINF:-1,No Group Channel\r\n" +
            "http://live.example.com/nogroup\r\n"

        val result = M3uParser.parse(StringReader(m3u))
        assertEquals(3, result.channels.size)
        assertEquals(listOf("All", "Movies, Action", "Docs", "General"), result.categories)

        assertEquals("Die Hard", result.channels[0].name)
        assertEquals("Movies, Action", result.channels[0].group)

        assertEquals("Documentary One", result.channels[1].name)
        assertEquals("Docs", result.channels[1].group)

        assertEquals("No Group Channel", result.channels[2].name)
        assertEquals("General", result.channels[2].group)
    }

    @Test
    fun poolsCategoryStringsAndSkipsHtmlErrors() {
        val m3u = """
            <!DOCTYPE html>
            <html><body>404 Not Found</body></html>
            #EXTM3U
            #EXTINF:-1 group-title="Kids",Kids One
            http://example.com/k1.m3u8
            #EXTINF:-1 group-title="Kids",Kids Two
            http://example.com/k2.m3u8
        """.trimIndent()

        val result = M3uParser.parse(StringReader(m3u))
        assertEquals(2, result.channels.size)
        assertSame(result.channels[0].group, result.channels[1].group)
    }

    @Test
    fun handlesBareUrlsWithoutExtInf() {
        val m3u = """
            http://example.com/live/ch1.m3u8
            https://example.com/live/ch2.ts
        """.trimIndent()

        val result = M3uParser.parse(StringReader(m3u))
        assertEquals(2, result.channels.size)
        assertTrue(result.channels[0].name.isNotEmpty())
        assertEquals("General", result.channels[0].group)
    }
}
