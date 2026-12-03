package com.obsidian.carlauncher.music

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

object Lyrics {
    data class Line(val timeMs: Int, val text: String)
    data class Result(val lines: List<Line>, val plain: String?)

    private const val CACHE_DIR = "lyrics"
    private const val TIMEOUT_MS = 15_000
    private const val USER_AGENT = "ObsidianCarLauncher/1.0"

    private val worker = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun cacheFile(context: Context, song: Music.LocalSong): File {
        val dir = File(context.filesDir, CACHE_DIR).apply { mkdirs() }
        val key = (song.title + "|" + song.artist).hashCode().toString(16)
        return File(dir, "$key.lrc")
    }

    fun isFetched(context: Context, song: Music.LocalSong): Boolean =
        cacheFile(context, song).exists()

    fun isNotFound(context: Context, song: Music.LocalSong): Boolean {
        val file = cacheFile(context, song)
        return file.exists() && file.readText() == NOT_FOUND
    }

    fun load(context: Context, song: Music.LocalSong): Result? = loadByTitleArtist(context, song.title, song.artist)

    fun loadByTitleArtist(context: Context, title: String, artist: String): Result? {
        val dir = File(context.filesDir, CACHE_DIR)
        val file = File(dir, "${(title + "|" + artist).hashCode().toString(16)}.lrc")
        if (!file.exists()) return null
        val raw = file.readText()
        if (raw == NOT_FOUND) return null
        val lines = parse(raw)
        return if (lines.isEmpty() && raw.isBlank()) null else Result(lines, raw.takeIf { lines.isEmpty() })
    }

    fun currentLine(lines: List<Line>, positionMs: Long): String? {
        if (lines.isEmpty()) return null
        var idx = 0
        if (positionMs >= lines.first().timeMs) {
            var left = 0
            var right = lines.size - 1
            while (left <= right) {
                val mid = (left + right) / 2
                if (lines[mid].timeMs <= positionMs) {
                    idx = mid
                    left = mid + 1
                } else {
                    right = mid - 1
                }
            }
        }
        return lines[idx].text
    }

    fun fetchBlocking(context: Context, song: Music.LocalSong): Pair<Result?, String?> {
        val file = cacheFile(context, song)
        val cleanTitle = cleanTitle(song.title)
        val cleanArtist = song.artist.trim()

        try {
            val url = "https://lrclib.net/api/get?artist_name=${enc(cleanArtist)}&track_name=${enc(cleanTitle)}"
            val (code, body) = httpGet(url)
            if (code == HttpURLConnection.HTTP_OK) {
                val json = JSONObject(body)
                val synced = json.optString("syncedLyrics", "").trim()
                val plain = json.optString("plainLyrics", "").trim().ifEmpty { null }
                if (synced.isNotEmpty()) {
                    file.writeText(synced)
                    return Pair(Result(parse(synced), plain), null)
                }
                if (!plain.isNullOrEmpty()) {
                    file.writeText(plain)
                    return Pair(Result(emptyList(), plain), null)
                }
                val instrumental = json.optBoolean("instrumental", false)
                file.writeText(NOT_FOUND)
                return Pair(null, if (instrumental) "Instrumental" else "No lyrics")
            }
        } catch (e: Exception) {
        }

        return try {
            val url = "https://lrclib.net/api/search?artist_name=${enc(cleanArtist)}&track_name=${enc(cleanTitle)}"
            val (code, body) = httpGet(url)
            if (code != HttpURLConnection.HTTP_OK) {
                if (code == 404) file.writeText(NOT_FOUND)
                return Pair(null, "HTTP $code")
            }
            val arr = JSONArray(body)
            if (arr.length() == 0) {
                file.writeText(NOT_FOUND)
                return Pair(null, "Not found")
            }
            var bestSynced: JSONObject? = null
            var bestPlain: JSONObject? = null
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (bestSynced == null && o.optString("syncedLyrics", "").isNotBlank()) bestSynced = o
                if (bestPlain == null && o.optString("plainLyrics", "").isNotBlank()) bestPlain = o
            }
            val chosen = bestSynced ?: bestPlain
            if (chosen == null) {
                file.writeText(NOT_FOUND)
                return Pair(null, "No lyrics")
            }
            val synced = chosen.optString("syncedLyrics", "").trim()
            val plain = chosen.optString("plainLyrics", "").trim().ifEmpty { null }
            if (synced.isNotEmpty()) {
                file.writeText(synced)
                Pair(Result(parse(synced), plain), null)
            } else if (!plain.isNullOrEmpty()) {
                file.writeText(plain)
                Pair(Result(emptyList(), plain), null)
            } else {
                file.writeText(NOT_FOUND)
                Pair(null, "No lyrics")
            }
        } catch (e: Exception) {
            Pair(null, e.message ?: e.javaClass.simpleName)
        }
    }

    fun download(context: Context, song: Music.LocalSong, onResult: (Result?, String?) -> Unit) {
        val appContext = context.applicationContext
        worker.execute {
            val (result, err) = fetchBlocking(appContext, song)
            main.post { onResult(result, err) }
        }
    }

    fun parse(lrc: String): List<Line> {
        val offsetMs = Regex("""\[offset:([+-]?\d+)\]""").find(lrc)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val lines = mutableListOf<Line>()
        val regex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{2,3}))?\](.*)""")
        for (raw in lrc.lineSequence()) {
            val match = regex.find(raw.trim()) ?: continue
            val min = match.groupValues[1].toIntOrNull() ?: continue
            val sec = match.groupValues[2].toIntOrNull() ?: continue
            val frac = match.groupValues[3]
            val ms = if (frac.length == 3) frac.toInt() else frac.padEnd(3, '0').toIntOrNull() ?: 0
            val time = (min * 60 + sec) * 1000 + ms + offsetMs
            val text = match.groupValues[4].trim()
            if (text.isNotEmpty()) lines.add(Line(time, text))
        }
        lines.sortBy { it.timeMs }
        return lines
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        val code = connection.responseCode
        val body = try { connection.inputStream.bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
        connection.disconnect()
        return Pair(code, body)
    }

    private fun cleanTitle(title: String): String {
        var t = title
        val suffixes = listOf("(Official Video)", "(Official Music Video)", "(Music Video)", "(Lyrics)", "(Audio)", "(Official Audio)", "(Visualizer)", "(HD)", "(4K)", "(Remix)", "(Live)")
        for (s in suffixes) t = t.replace(s, "", ignoreCase = true)
        return t.trim()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private const val NOT_FOUND = "__NOT_FOUND__"
}
