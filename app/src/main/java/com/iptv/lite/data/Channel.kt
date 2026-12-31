package com.iptv.lite.data

/**
 * Lightweight, text-only channel model optimized for minimal RAM on low-memory Android TV devices.
 * Logos, thumbnails, and EPG metadata are intentionally excluded.
 */
data class Channel(
    val name: String,
    val url: String,
    val group: String,
    val forceHls: Boolean = false
)
