package com.iptv.lite.data

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Handles SharedPreferences persistence (M3U/M3U8 URL and last played channel)
 * and streaming playlist download/caching with zero extra HTTP library overhead.
 */
class PlaylistRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheFile = File(appContext.filesDir, CACHE_FILE_NAME)
    private val tempFile = File(appContext.filesDir, "$CACHE_FILE_NAME.tmp")

    var playlistUrl: String
        get() = prefs.getString(KEY_PLAYLIST_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PLAYLIST_URL, value.trim()).apply()

    var isDirectStreamPlaylist: Boolean
        get() = prefs.getBoolean(KEY_IS_DIRECT_STREAM, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_DIRECT_STREAM, value).apply()

    var lastChannelUrl: String
        get() = prefs.getString(KEY_LAST_CHANNEL_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL_URL, value).apply()

    var lastChannelName: String
        get() = prefs.getString(KEY_LAST_CHANNEL_NAME, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL_NAME, value).apply()

    fun saveLastChannel(channel: Channel) {
        prefs.edit()
            .putString(KEY_LAST_CHANNEL_URL, channel.url)
            .putString(KEY_LAST_CHANNEL_NAME, channel.name)
            .apply()
    }

    fun hasCachedPlaylist(): Boolean = cacheFile.exists() && cacheFile.length() > 0L

    fun loadCachedPlaylist(): M3uParser.ParseResult? {
        if (!hasCachedPlaylist()) return null
        val parsed = InputStreamReader(
            BufferedInputStream(FileInputStream(cacheFile), 8192),
            StandardCharsets.UTF_8
        ).use {
            M3uParser.parse(it)
        }
        if (isDirectStreamPlaylist && parsed.channels.size == 1) {
            val ch = parsed.channels[0]
            return M3uParser.ParseResult(
                channels = listOf(ch.copy(forceHls = true)),
                categories = parsed.categories,
                isDirectStream = true
            )
        }
        return parsed
    }

    @Throws(IOException::class)
    fun fetchAndSavePlaylist(rawUrl: String): M3uParser.ParseResult {
        val normalizedUrl = normalizeUrl(rawUrl)
        if (normalizedUrl.isEmpty()) {
            throw IOException("Playlist or stream URL is empty")
        }

        // Fast-path direct .m3u8 HLS URLs without treating segments as separate channels
        if (M3uParser.isDirectM3u8Url(normalizedUrl)) {
            writeDirectStreamCache(normalizedUrl)
            isDirectStreamPlaylist = true
            playlistUrl = normalizedUrl
            return M3uParser.createDirectStreamResult(normalizedUrl)
        }

        downloadToTempFile(normalizedUrl)

        val parsed = try {
            InputStreamReader(
                BufferedInputStream(FileInputStream(tempFile), 8192),
                StandardCharsets.UTF_8
            ).use { M3uParser.parse(it, sourceUrl = normalizedUrl) }
        } catch (e: Exception) {
            tempFile.delete()
            throw IOException("Failed to parse M3U playlist: ${e.message}", e)
        }

        if (parsed.isDirectStream) {
            tempFile.delete()
            writeDirectStreamCache(normalizedUrl)
            isDirectStreamPlaylist = true
            playlistUrl = normalizedUrl
            return parsed
        }

        if (parsed.channels.isEmpty()) {
            tempFile.delete()
            throw IOException("No valid channels found in M3U playlist")
        }

        if (cacheFile.exists()) {
            cacheFile.delete()
        }
        if (!tempFile.renameTo(cacheFile)) {
            tempFile.copyTo(cacheFile, overwrite = true)
            tempFile.delete()
        }

        isDirectStreamPlaylist = false
        playlistUrl = normalizedUrl
        return parsed
    }

    private fun writeDirectStreamCache(streamUrl: String) {
        val content = "#EXTM3U\n#EXTINF:-1 group-title=\"${M3uParser.CATEGORY_DEFAULT}\",${M3uParser.DIRECT_STREAM_NAME}\n$streamUrl\n"
        BufferedOutputStream(FileOutputStream(cacheFile, false), 1024).use { output ->
            output.write(content.toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }
    }

    private fun downloadToTempFile(startUrl: String) {
        var currentUrl = startUrl
        var redirects = 0
        var connection: HttpURLConnection? = null

        try {
            while (true) {
                val url = URL(currentUrl)
                val conn = (url.openConnection() as? HttpURLConnection)
                    ?: throw IOException("Unsupported URL protocol")
                connection = conn
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "*/*")

                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IOException("Redirect without Location header")
                    conn.disconnect()
                    connection = null
                    redirects++
                    if (redirects > MAX_REDIRECTS) {
                        throw IOException("Too many redirects")
                    }
                    currentUrl = URL(url, location).toExternalForm()
                    continue
                }

                if (code !in 200..299) {
                    throw IOException("HTTP $code ${conn.responseMessage.orEmpty()}".trim())
                }

                BufferedInputStream(conn.inputStream, 8192).use { input ->
                    BufferedOutputStream(FileOutputStream(tempFile, false), 8192).use { output ->
                        val buffer = ByteArray(8192)
                        var totalBytes = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalBytes += read
                            if (totalBytes > MAX_PLAYLIST_BYTES) {
                                throw IOException("Playlist exceeds 50 MB limit")
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                break
            }
        } catch (e: IOException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            throw IOException(e.message ?: "Download failed", e)
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        private const val PREFS_NAME = "iptv_lite_prefs"
        private const val KEY_PLAYLIST_URL = "playlist_url"
        private const val KEY_IS_DIRECT_STREAM = "is_direct_stream"
        private const val KEY_LAST_CHANNEL_URL = "last_channel_url"
        private const val KEY_LAST_CHANNEL_NAME = "last_channel_name"
        private const val CACHE_FILE_NAME = "playlist.m3u"

        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_PLAYLIST_BYTES = 50L * 1024L * 1024L
        private const val USER_AGENT = "IptvLiteTV/1.0"

        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.contains("://")) trimmed else "http://$trimmed"
        }
    }
}
