package com.shakeelbirmani.podcasthub.data

import android.text.Html
import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class Chapter(
    val title: String,
    val startMs: Long
)

data class Episode(
    val guid: String = "",
    val title: String = "",
    val description: String = "",
    val audioUrl: String = "",
    val image: String? = null,
    val date: String = "",
    val publishedAtMs: Long = 0L,
    val duration: String = "",
    val podcastTitle: String = "",
    val podcastId: Long = 0L,
    val chapters: List<Chapter> = emptyList(),
    val feedUrl: String? = null,
    val sizeBytes: Long = 0L
)

data class ParsedFeed(
    val title: String = "",
    val author: String = "",
    val image: String? = null,
    val episodes: List<Episode> = emptyList(),
    val failed: Boolean = false,  // feed could not be downloaded
    val partial: Boolean = false, // feed was only partly readable
    val description: String = ""  // channel "about" text
)

object Rss {
    private const val TAG = "PodcastHubRss"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS) // total limit for one feed
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val datePatterns = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm Z",
        "EEE, d MMM yyyy HH:mm Z",
        "dd MMM yyyy HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd HH:mm:ss Z"
    )

    // SimpleDateFormat is not thread-safe, so every thread keeps its own copies
    private val formatters = object : ThreadLocal<List<SimpleDateFormat>>() {
        override fun initialValue(): List<SimpleDateFormat> =
            datePatterns.map { SimpleDateFormat(it, Locale.US) }
    }

    suspend fun load(feedUrl: String, podcastTitle: String, fallbackImage: String?, podcastId: Long = 0L): List<Episode> =
        loadFull(feedUrl, podcastTitle, fallbackImage, podcastId).episodes

    suspend fun loadFull(
        feedUrl: String,
        fallbackTitle: String = "",
        fallbackImage: String? = null,
        podcastId: Long = 0L
    ): ParsedFeed = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) PodcastHub/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext ParsedFeed(fallbackTitle, "", fallbackImage, failed = true)
                val stream = resp.body?.byteStream()
                    ?: return@withContext ParsedFeed(fallbackTitle, "", fallbackImage, failed = true)
                val feed = parse(stream, fallbackTitle, fallbackImage)
                // Every episode remembers which channel it came from
                feed.copy(episodes = feed.episodes.map {
                    it.copy(podcastId = podcastId, feedUrl = feedUrl)
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "Feed fetch failed for $feedUrl", e)
            ParsedFeed(fallbackTitle, "", fallbackImage, failed = true)
        }
    }

    fun makeCustomPodcast(feedUrl: String, parsed: ParsedFeed): Podcast {
        val cleanUrl = feedUrl.trim().lowercase()
        val id = -abs(cleanUrl.hashCode().toLong()).coerceAtLeast(1L)
        return Podcast(
            collectionId = id,
            collectionName = parsed.title.ifBlank { feedUrl },
            artistName = parsed.author.ifBlank { "Custom RSS Feed" },
            artworkUrl600 = parsed.image,
            feedUrl = feedUrl.trim(),
            primaryGenreName = "RSS"
        )
    }

    private fun parsePubDate(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L
        for (fmt in formatters.get() ?: emptyList()) {
            try {
                val parsed = fmt.parse(trimmed)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    // Same readable date for every feed, in the phone's language
    private fun displayDate(ms: Long, raw: String): String =
        if (ms > 0L) {
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))
        } else {
            raw.trim().take(16)
        }

    private fun niceDuration(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        if (t.all { it.isDigit() }) {
            val s = t.toLongOrNull() ?: return ""
            val h = s / 3600
            val m = (s % 3600) / 60
            return if (h > 0) "${h}h ${m}m" else "$m min"
        }
        return t
    }

    private fun parseTimestampMs(raw: String): Long {
        val parts = raw.trim().split(":").mapNotNull { it.substringBefore(".").toLongOrNull() }
        return when (parts.size) {
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            else -> 0L
        }
    }

    private fun extractChaptersFromText(plainText: String): List<Chapter> {
        val regex = Regex("""(?m)^\s*(?:\[?(\d{1,2}:\d{2}(?::\d{2})?)\]?)\s*[-\u2013\u2014:]?\s*(.{2,80})$""")
        val found = ArrayList<Chapter>()
        for (match in regex.findAll(plainText)) {
            val timeStr = match.groupValues[1]
            val title = match.groupValues[2].trim()
            val ms = parseTimestampMs(timeStr)
            if (title.isNotBlank()) {
                found.add(Chapter(title = title, startMs = ms))
            }
        }
        return found.distinctBy { it.startMs }.sortedBy { it.startMs }
    }

    private fun parse(stream: InputStream, fallbackTitle: String, fallbackImage: String?): ParsedFeed {
        val out = ArrayList<Episode>()
        var channelTitle = fallbackTitle
        var channelAuthor = ""
        var channelImage = fallbackImage
        var channelDesc = ""
        var inImage = false // inside the channel <image> block
        var partial = false
        try {
            val p = Xml.newPullParser()
            // Tolerate small XML errors such as &nbsp; or a stray &
            try {
                p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true)
            } catch (_: Exception) {
            }
            p.setInput(stream, null)
            var inItem = false
            var title = ""
            var desc = ""
            var url = ""
            var date = ""
            var dur = ""
            var guid = ""
            var img: String? = null
            var size = 0L
            val xmlChapters = ArrayList<Chapter>()

            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    val tagName = p.name ?: ""
                    when {
                        tagName == "item" -> {
                            inItem = true
                            title = ""; desc = ""; url = ""; date = ""; dur = ""; guid = ""; img = null; size = 0L
                            xmlChapters.clear()
                        }
                        tagName == "image" -> {
                            if (!inItem) inImage = true
                        }
                        tagName == "url" -> {
                            if (inImage && !inItem) {
                                try {
                                    val t = p.nextText().trim()
                                    if (channelImage.isNullOrBlank() && t.isNotBlank()) channelImage = t
                                } catch (_: Exception) {}
                            }
                        }
                        tagName == "title" -> {
                            try {
                                val t = p.nextText().trim()
                                if (inItem) title = t else if (!inImage && channelTitle.isBlank()) channelTitle = t
                            } catch (_: Exception) {}
                        }
                        tagName == "itunes:author" || tagName == "author" -> {
                            try {
                                val t = p.nextText().trim()
                                if (!inItem && channelAuthor.isBlank()) channelAuthor = t
                            } catch (_: Exception) {}
                        }
                        tagName == "description" || tagName == "itunes:summary" || tagName == "content:encoded" -> {
                            try {
                                val t = p.nextText()
                                if (inItem) {
                                    if (t.length > desc.length) desc = t
                                } else if (!inImage && t.length > channelDesc.length) {
                                    channelDesc = t
                                }
                            } catch (_: Exception) {}
                        }
                        tagName == "pubDate" -> {
                            try {
                                val t = p.nextText()
                                if (inItem) date = t.trim()
                            } catch (_: Exception) {}
                        }
                        tagName == "itunes:duration" -> {
                            try {
                                val t = p.nextText()
                                if (inItem) dur = t
                            } catch (_: Exception) {}
                        }
                        tagName == "guid" -> {
                            try {
                                val t = p.nextText()
                                if (inItem) guid = t.trim()
                            } catch (_: Exception) {}
                        }
                        tagName == "enclosure" -> {
                            if (inItem && url.isEmpty()) {
                                url = p.getAttributeValue(null, "url") ?: ""
                                size = p.getAttributeValue(null, "length")?.toLongOrNull() ?: 0L
                            }
                        }
                        tagName == "itunes:image" -> {
                            val h = p.getAttributeValue(null, "href")
                            if (!h.isNullOrBlank()) {
                                if (inItem) img = h else if (channelImage.isNullOrBlank()) channelImage = h
                            }
                        }
                        tagName.endsWith("chapter") -> {
                            if (inItem) {
                                val startAttr = p.getAttributeValue(null, "start") ?: ""
                                val titleAttr = p.getAttributeValue(null, "title") ?: ""
                                if (startAttr.isNotBlank() && titleAttr.isNotBlank()) {
                                    xmlChapters.add(Chapter(titleAttr.trim(), parseTimestampMs(startAttr)))
                                }
                            }
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG && p.name == "image") {
                    inImage = false
                } else if (ev == XmlPullParser.END_TAG && p.name == "item") {
                    inItem = false
                    if (url.isNotEmpty()) {
                        val plainFull = Html.fromHtml(desc, Html.FROM_HTML_MODE_COMPACT).toString().trim()
                        val chapters = if (xmlChapters.isNotEmpty()) {
                            xmlChapters.distinctBy { it.startMs }.sortedBy { it.startMs }
                        } else {
                            extractChaptersFromText(plainFull)
                        }
                        val resolvedTitle = channelTitle.ifBlank { fallbackTitle }
                        val pubMs = parsePubDate(date)
                        out.add(
                            Episode(
                                guid = guid.ifEmpty { url },
                                title = if ('&' in title) {
                                    Html.fromHtml(title, Html.FROM_HTML_MODE_COMPACT).toString().trim()
                                } else {
                                    title.trim()
                                },
                                description = plainFull, // Item 5: keep full show notes
                                audioUrl = url,
                                image = img ?: channelImage,
                                date = displayDate(pubMs, date),
                                publishedAtMs = pubMs,
                                duration = niceDuration(dur),
                                podcastTitle = resolvedTitle,
                                chapters = chapters,
                                sizeBytes = size
                            )
                        )
                    }
                }
                ev = p.next()
            }
        } catch (e: Exception) {
            partial = true
            Log.w(TAG, "Partial RSS parse due to XML issue: ${e.message}")
        }
        return ParsedFeed(
            title = channelTitle.ifBlank { fallbackTitle },
            author = channelAuthor,
            image = channelImage,
            episodes = out.distinctBy { it.audioUrl }.sortedByDescending { it.publishedAtMs }.take(1000), // Item 5: sort by date before take(300)
            partial = partial,
            description = Html.fromHtml(channelDesc, Html.FROM_HTML_MODE_COMPACT).toString().trim()
        )
    }
}