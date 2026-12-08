package com.example.m3utv

import java.net.HttpURLConnection
import java.net.URL

data class Channel(
    val name: String,
    val url: String,
    val group: String,
    val logo: String?
)

object M3u {

    private val attrRegex = Regex("""([\w-]+)="([^"]*)"""")

    /** Descarga el texto de la lista desde una URL http(s). */
    fun download(listUrl: String): String {
        val conn = (URL(listUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "M3UTV/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Error HTTP ${conn.responseCode}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Parsea el formato #EXTINF / URL. */
    fun parse(text: String): List<Channel> {
        val result = mutableListOf<Channel>()
        var name: String? = null
        var group = "Sin grupo"
        var logo: String? = null

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = attrRegex.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    group = attrs["group-title"]?.takeIf { it.isNotBlank() } ?: "Sin grupo"
                    logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                    name = line.substringAfterLast(",", "").trim()
                        .ifBlank { attrs["tvg-name"] ?: "Canal" }
                }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> {
                    if (name != null) {
                        result += Channel(name, line, group, logo)
                        name = null
                        group = "Sin grupo"
                        logo = null
                    }
                }
            }
        }
        return result
    }
}
