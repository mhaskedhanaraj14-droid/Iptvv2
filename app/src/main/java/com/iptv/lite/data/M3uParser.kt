package com.iptv.lite.data

import java.io.BufferedReader
import java.io.Reader

/**
 * Zero-regex, streaming M3U/M3U8 parser designed for low-RAM Android TV devices.
 * Reads line-by-line without loading the full playlist string into memory,
 * skips unused attributes like tvg-logo, interns repeated category names,
 * and distinguishes multi-channel M3U playlists from direct HLS (.m3u8) manifests.
 */
object M3uParser {

    const val CATEGORY_ALL = "All"
    const val CATEGORY_DEFAULT = "General"
    const val DIRECT_STREAM_NAME = "Direct Stream"

    data class ParseResult(
        val channels: List<Channel>,
        val categories: List<String>,
        val isDirectStream: Boolean = false
    )

    fun isDirectM3u8Url(rawUrl: String): Boolean {
        val pathPart = rawUrl.trim()
            .substringBefore('?')
            .substringBefore('#')
            .trimEnd('/')
        return pathPart.endsWith(".m3u8", ignoreCase = true)
    }

    fun createDirectStreamResult(streamUrl: String): ParseResult {
        val channel = Channel(
            name = DIRECT_STREAM_NAME,
            url = streamUrl,
            group = CATEGORY_DEFAULT,
            forceHls = true
        )
        return ParseResult(
            channels = listOf(channel),
            categories = listOf(CATEGORY_ALL, CATEGORY_DEFAULT),
            isDirectStream = true
        )
    }

    fun parse(reader: Reader, sourceUrl: String? = null): ParseResult {
        val buffered = reader as? BufferedReader ?: BufferedReader(reader, 8192)
        val channels = ArrayList<Channel>(128)
        val categorySet = LinkedHashSet<String>()
        categorySet.add(CATEGORY_ALL)

        // Pool group strings so thousands of channels sharing a group share one String instance
        val groupPool = HashMap<String, String>(32)

        var pendingName: String? = null
        var pendingGroup: String? = null
        var isFirstLine = true
        var channelCounter = 0
        var sawHlsMasterTag = false
        var sawHlsTargetDuration = false
        var sawNamedChannelExtInf = false

        buffered.forEachLine { rawLine ->
            var line = rawLine.trim()
            if (isFirstLine) {
                isFirstLine = false
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1).trim()
                }
            }

            if (line.isEmpty()) return@forEachLine

            if (line.startsWith("#")) {
                when {
                    line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) -> {
                        sawHlsMasterTag = true
                    }
                    line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) -> {
                        sawHlsTargetDuration = true
                    }
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        val info = parseExtInf(line)
                        pendingName = info.first
                        pendingGroup = info.second
                        if (!info.first.isNullOrEmpty()) {
                            sawNamedChannelExtInf = true
                        }
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                        if (pendingGroup.isNullOrEmpty()) {
                            val grp = line.substring(8).trim()
                            if (grp.isNotEmpty()) {
                                pendingGroup = grp
                            }
                        }
                    }
                }
                return@forEachLine
            }

            // If we already know this response is a direct HLS manifest without channel entries,
            // no need to allocate Channel objects for individual TS segments or variant streams.
            if ((sawHlsMasterTag || sawHlsTargetDuration) && !sawNamedChannelExtInf) {
                return@forEachLine
            }

            // Skip obvious HTML error responses rather than treating tags as stream URLs
            if (line.startsWith("<")) {
                pendingName = null
                pendingGroup = null
                return@forEachLine
            }

            if (!isLikelyStreamUrl(line)) {
                return@forEachLine
            }

            channelCounter++
            val rawGroup = pendingGroup?.takeIf { it.isNotBlank() } ?: CATEGORY_DEFAULT
            val pooledGroup = groupPool.getOrPut(rawGroup) { rawGroup }
            categorySet.add(pooledGroup)

            val displayName = pendingName?.takeIf { it.isNotBlank() }
                ?: fallbackNameFromUrl(line, channelCounter)

            channels.add(
                Channel(
                    name = displayName,
                    url = line,
                    group = pooledGroup
                )
            )

            pendingName = null
            pendingGroup = null
        }

        if ((sawHlsMasterTag || sawHlsTargetDuration) && !sawNamedChannelExtInf) {
            return if (!sourceUrl.isNullOrBlank()) {
                createDirectStreamResult(sourceUrl)
            } else {
                ParseResult(
                    channels = emptyList(),
                    categories = listOf(CATEGORY_ALL),
                    isDirectStream = true
                )
            }
        }

        return ParseResult(
            channels = channels,
            categories = ArrayList(categorySet),
            isDirectStream = false
        )
    }

    /**
     * Parses an #EXTINF line without regex allocation.
     * Finds the last comma outside of quotes to separate attributes from the channel name,
     * and extracts group-title="..." or group-title='...'.
     */
    private fun parseExtInf(line: String): Pair<String?, String?> {
        var inDoubleQuotes = false
        var inSingleQuotes = false
        var splitCommaIndex = -1

        for (i in line.indices) {
            when (val ch = line[i]) {
                '"' -> if (!inSingleQuotes) inDoubleQuotes = !inDoubleQuotes
                '\'' -> if (!inDoubleQuotes) inSingleQuotes = !inSingleQuotes
                ',' -> if (!inDoubleQuotes && !inSingleQuotes) {
                    splitCommaIndex = i
                }
            }
        }

        val attrPart = if (splitCommaIndex >= 0) line.substring(0, splitCommaIndex) else line
        val namePart = if (splitCommaIndex >= 0 && splitCommaIndex + 1 < line.length) {
            line.substring(splitCommaIndex + 1).trim()
        } else {
            null
        }

        val group = extractAttribute(attrPart, "group-title")
        return Pair(namePart?.takeIf { it.isNotEmpty() }, group)
    }

    private fun extractAttribute(source: String, attributeName: String): String? {
        var searchFrom = 0
        val targetLen = attributeName.length

        while (searchFrom < source.length) {
            val idx = source.indexOf(attributeName, startIndex = searchFrom, ignoreCase = true)
            if (idx < 0) return null

            // Ensure word boundary before attribute name
            val validStart = idx == 0 || source[idx - 1].isWhitespace() || source[idx - 1] == ','
            val afterIdx = idx + targetLen

            if (validStart && afterIdx < source.length) {
                var pos = afterIdx
                while (pos < source.length && source[pos].isWhitespace()) pos++
                if (pos < source.length && source[pos] == '=') {
                    pos++
                    while (pos < source.length && source[pos].isWhitespace()) pos++
                    if (pos >= source.length) return null

                    val quote = source[pos]
                    if (quote == '"' || quote == '\'') {
                        val endQuote = source.indexOf(quote, startIndex = pos + 1)
                        if (endQuote > pos) {
                            return source.substring(pos + 1, endQuote).trim()
                                .takeIf { it.isNotEmpty() }
                        }
                        return null
                    } else {
                        var endPos = pos
                        while (endPos < source.length && !source[endPos].isWhitespace()) {
                            endPos++
                        }
                        return source.substring(pos, endPos).trim()
                            .takeIf { it.isNotEmpty() }
                    }
                }
            }
            searchFrom = idx + targetLen
        }
        return null
    }

    private fun isLikelyStreamUrl(line: String): Boolean {
        val schemeEnd = line.indexOf("://")
        if (schemeEnd > 0) {
            val scheme = line.substring(0, schemeEnd).lowercase()
            return scheme == "http" ||
                scheme == "https" ||
                scheme == "rtmp" ||
                scheme == "rtmps" ||
                scheme == "rtsp" ||
                scheme == "udp" ||
                scheme == "rtp" ||
                scheme == "mms" ||
                scheme == "mmsh"
        }
        return false
    }

    private fun fallbackNameFromUrl(url: String, index: Int): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val lastSegment = clean.substringAfterLast('/', "").trim()
        return if (lastSegment.isNotEmpty()) lastSegment else "Channel $index"
    }
}
