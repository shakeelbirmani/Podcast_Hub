package com.shakeelbirmani.podcasthub.data

import com.shakeelbirmani.podcasthub.R
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.NotificationCompat
import android.app.PendingIntent
import android.app.NotificationManager
import android.app.NotificationChannel
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import android.util.Xml
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.shakeelbirmani.podcasthub.player.PlayerHolder
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.util.concurrent.ConcurrentHashMap

data class ShowOverride(
    val speed: Float = 0f,          // 0f = use global speed
    val skipIntroSeconds: Int = -1, // -1 = use global
    val skipOutroSeconds: Int = -1  // -1 = use global
)

data class HistoryEntry(
    val episode: Episode,
    val timestampMs: Long,
    val completed: Boolean
)

data class BackupPayload(
    val version: Int = 2,
    val subscriptions: List<Podcast> = emptyList(),
    val autoDownloadChannels: Map<Long, Boolean> = emptyMap(),
    val playedUrls: Map<String, Boolean> = emptyMap(),
    val positions: Map<String, Long> = emptyMap(),
    val showOverrides: Map<Long, ShowOverride> = emptyMap(),
    val lastEpisode: Episode? = null,
    val history: List<HistoryEntry> = emptyList(),
    val queue: List<Episode> = emptyList(),
    val settings: Map<String, String> = emptyMap()
)

@SuppressLint("StaticFieldLeak")
object Store {
    private const val TAG = "PodcastHub"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val gson = Gson()
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    val subs = mutableStateListOf<Podcast>()
    val downloaded = mutableStateListOf<Episode>()
    val progress = mutableStateMapOf<String, Float>()
    val byteProgress = mutableStateMapOf<String, Pair<Long, Long>>()
    val downloadErrors = mutableStateMapOf<String, String>()
    val activeEpisodes = mutableStateListOf<Episode>()
    val unplayedCounts = mutableStateMapOf<Long, Int>()
    val history = mutableStateListOf<HistoryEntry>()
    val showOverrides = mutableStateMapOf<Long, ShowOverride>()
    val positions = mutableStateMapOf<String, Long>()

    private val queue = ArrayDeque<Episode>()
    private val cancelled = HashSet<String>()
    private val pausedUrls = HashSet<String>()
    private val locations = ConcurrentHashMap<String, String>()
    private val playedTimestamps = ConcurrentHashMap<String, Long>()
    private val feedCache = ConcurrentHashMap<Long, List<Episode>>()
    private val episodeIndex = ConcurrentHashMap<String, Episode>()
    private val podcastMap = ConcurrentHashMap<String, Podcast>()

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.launch { block() }
        }
    }

    private fun normalizeArtworkUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ->
                "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
            else -> trimmed
        }
    }

    private fun resolveArtworkUrl(vararg candidates: String?): String? {
        for (candidate in candidates) {
            val normalized = normalizeArtworkUrl(candidate)
            if (!normalized.isNullOrBlank()) return normalized
        }
        return null
    }

    private fun readStringProperty(target: Any?, vararg names: String): String? {
        if (target == null) return null
        val clazz = target.javaClass
        for (name in names) {
            try {
                val getterName = "get" + name.replaceFirstChar { it.uppercase() }
                val method = clazz.methods.firstOrNull {
                    it.name == getterName && it.parameterCount == 0
                }
                val value = method?.invoke(target) as? String
                if (!value.isNullOrBlank()) return value
            } catch (_: Exception) {
            }
            try {
                val field = clazz.declaredFields.firstOrNull { it.name == name }?.apply {
                    isAccessible = true
                }
                val value = field?.get(target) as? String
                if (!value.isNullOrBlank()) return value
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun extractFeedArtwork(parsed: Any?): String? = readStringProperty(
        parsed,
        "artworkUrl",
        "artworkUrl600",
        "imageUrl",
        "artwork",
        "image"
    )

    private fun extractEpisodeArtwork(episode: Episode): String? = readStringProperty(
        episode,
        "artworkUrl",
        "artworkUrl600",
        "imageUrl",
        "podcastArtworkUrl",
        "artwork",
        "image"
    )

    fun registerPodcast(p: Podcast) {
        val normalizedArt = normalizeArtworkUrl(p.artworkUrl600)
        val pod = if (normalizedArt != null && normalizedArt != p.artworkUrl600) {
            p.copy(artworkUrl600 = normalizedArt)
        } else {
            p
        }
        // Keyed by id only: a name key let two different shows with the same name overwrite each other
        if (pod.collectionId != 0L) {
            podcastMap[pod.collectionId.toString()] = pod
        }
    }

    fun findEpisode(audioUrl: String): Episode? = episodeIndex[audioUrl]

    // Used to restore an open channel page after the screen is rotated
    fun podcastById(id: Long): Podcast? =
        subs.firstOrNull { it.collectionId == id }
            ?: podcastMap[id.toString()]
            ?: knownPodcasts().firstOrNull { it.collectionId == id }

    // Finds the channel of an episode: by ID, then feed link, then name
    fun findPodcast(e: Episode): Podcast? {
        val known = (subs.toList() + podcastMap.values).distinctBy { it.collectionId }
        val byId = if (e.podcastId != 0L) known.firstOrNull { it.collectionId == e.podcastId } else null
        val byUrl = e.feedUrl?.let { url -> known.firstOrNull { it.feedUrl == url } }
        // Name is the last resort: only when not blank and it matches exactly one show
        val byName = if (e.podcastTitle.isBlank()) null
        else known.filter { it.collectionName.equals(e.podcastTitle, ignoreCase = true) }.singleOrNull()
        listOfNotNull(byId, byUrl, byName)
            .firstOrNull { !it.feedUrl.isNullOrBlank() }
            ?.let { return it }

        val url = e.feedUrl
        if (url.isNullOrBlank()) return null
        return Podcast(
            collectionId = if (e.podcastId != 0L) e.podcastId
            else -kotlin.math.abs(url.lowercase().hashCode().toLong()).coerceAtLeast(1L),
            collectionName = e.podcastTitle,
            artistName = "Podcast",
            artworkUrl600 = normalizeArtworkUrl(e.image),
            feedUrl = url
        )
    }

    // Exact name match only, so a different show isn't picked
    private suspend fun searchByName(name: String?): Podcast? {
        if (name.isNullOrBlank()) return null
        return Api.searchPodcasts(name).getOrNull()
            ?.firstOrNull { it.collectionName.equals(name, ignoreCase = true) }
    }

    suspend fun findFeedUrl(name: String?): String? = searchByName(name)?.feedUrl

    suspend fun resolvePodcast(e: Episode): Podcast? =
        findPodcast(e) ?: searchByName(e.podcastTitle)?.also { rememberPodcast(it) }

    private fun knownPodcasts(): List<Podcast> = try {
        gson.fromJson(prefs.getString("knownPods", "[]"), Array<Podcast>::class.java).toList()
    } catch (_: Exception) {
        emptyList()
    }

    // Keeps the last 200 opened channels, subscribed or not
    fun rememberPodcast(p: Podcast) {
        if (p.feedUrl.isNullOrBlank()) return
        registerPodcast(p)
        val others = knownPodcasts().filterNot { it.collectionId == p.collectionId }
        prefs.edit().putString("knownPods", gson.toJson((listOf(p) + others).take(200))).apply()
    }

    // Gives favourites that have no feed link a working one
    suspend fun repairSubscriptions() = withContext(Dispatchers.Main) {
        var changed = false
        for (old in subs.filter { it.feedUrl.isNullOrBlank() }) {
            val match = searchByName(old.collectionName) ?: continue
            val index = subs.indexOfFirst { it.collectionId == old.collectionId }
            if (index < 0) continue
            val duplicate = subs.any {
                it.collectionId == match.collectionId && it.collectionId != old.collectionId
            }
            if (duplicate) subs.removeAt(index) else subs[index] = match
            autoDownloadChannels.remove(old.collectionId)?.let { autoDownloadChannels[match.collectionId] = it }
            showOverrides.remove(old.collectionId)?.let { showOverrides[match.collectionId] = it }
            registerPodcast(match)
            changed = true
        }
        if (changed) {
            prefs.edit()
                .putString("subs", gson.toJson(subs.toList()))
                .putString("autoDlChannels", gson.toJson(autoDownloadChannels.toMap()))
                .putString("showOverrides", gson.toJson(showOverrides.toMap()))
                .apply()
        }
    }

    fun updatePodcastArtworkIfMissing(
        collectionId: Long,
        vararg candidates: String?
    ) {
        val cleanUrl = resolveArtworkUrl(*candidates) ?: return
        runOnMain {
            val idx = subs.indexOfFirst { it.collectionId == collectionId }
            if (idx >= 0 && subs[idx].artworkUrl600.isNullOrBlank()) {
                val updated = subs[idx].copy(artworkUrl600 = cleanUrl)
                subs[idx] = updated
                registerPodcast(updated)
                prefs.edit().putString("subs", gson.toJson(subs.toList())).apply()
            } else if (idx < 0) {
                podcastMap[collectionId.toString()]?.let { cachedPod ->
                    if (cachedPod.artworkUrl600.isNullOrBlank()) {
                        registerPodcast(cachedPod.copy(artworkUrl600 = cleanUrl))
                    }
                }
            }
        }
    }

    var isRefreshingSubs by mutableStateOf(false)
        private set
    // Changes after each refresh so open screens can reload
    var feedVersion by mutableIntStateOf(0)
        private set

    var themeMode by mutableIntStateOf(0)
        private set
    var accent by mutableIntStateOf(0)
        private set
    var startPage by mutableIntStateOf(0)
        private set
    var lastTab by mutableIntStateOf(0)
        private set
    var downloadFolder by mutableStateOf("")
        private set

    /** 0 = Off, 1 = Immediately, 2 = After 24 hours */
    var autoDeleteMode by mutableIntStateOf(1)
        private set
    var skipSilence by mutableStateOf(false)
        private set
    var volumeBoost by mutableStateOf(false)
        private set
    var autoDownloadEnabled by mutableStateOf(false)
        private set
    var autoDownloadCount by mutableIntStateOf(3)
        private set
    var earbudButtonMode by mutableIntStateOf(0)
        private set
    var wifiOnlyDownloads by mutableStateOf(false)
        private set
    var skipIntroSeconds by mutableIntStateOf(0)
        private set
    var skipOutroSeconds by mutableIntStateOf(0)
        private set
    var continuousPlayback by mutableStateOf(true)
        private set
    var shakeToResetSleep by mutableStateOf(true)
        private set
    var globalSpeed by mutableFloatStateOf(1f)
        private set
    var lastEpisode by mutableStateOf<Episode?>(null)
        private set
    val autoDownloadChannels = mutableStateMapOf<Long, Boolean>()
    val playedUrls = mutableStateMapOf<String, Boolean>()
    val paused = mutableStateMapOf<String, Boolean>()

    @Volatile
    var inFlightUrl: String? = null

    private fun posKey(url: String): String = "pos_${Integer.toHexString(url.hashCode())}_${url.length}"

    @JvmName("applyThemeMode")
    fun setThemeMode(v: Int) {
        themeMode = v
        prefs.edit().putInt("theme", v).apply()
    }

    @JvmName("applyAccent")
    fun setAccent(v: Int) {
        accent = v
        prefs.edit().putInt("accent", v).apply()
    }

    @JvmName("applyStartPage")
    fun setStartPage(v: Int) {
        startPage = v
        prefs.edit().putInt("start", v).apply()
    }

    @JvmName("applyLastTab")
    fun setLastTab(v: Int) {
        lastTab = v
        prefs.edit().putInt("lastTab", v).apply()
    }

    @JvmName("applyDownloadFolder")
    fun setDownloadFolder(v: String) {
        downloadFolder = v
        prefs.edit().putString("dlFolder", v).apply()
    }

    fun changeAutoDeleteMode(v: Int) {
        autoDeleteMode = v
        prefs.edit().putInt("autoDeleteMode", v).putBoolean("autoDeletePlayed", v > 0).apply()
        runAutoCleanup()
    }

    fun changeSkipSilence(v: Boolean) {
        skipSilence = v
        prefs.edit().putBoolean("skipSilence", v).apply()
    }

    var refreshHours by mutableIntStateOf(6) // 0 = off
        private set
    var notifyNewEpisodes by mutableStateOf(true)
        private set

    var showNavLabels by mutableStateOf(true)
        private set

    fun changeShowNavLabels(v: Boolean) {
        showNavLabels = v
        prefs.edit().putBoolean("navLabels", v).apply()
    }

    fun changeRefreshHours(v: Int) {
        refreshHours = v
        prefs.edit().putInt("refreshHours", v).apply()
    }

    fun changeNotifyNewEpisodes(v: Boolean) {
        notifyNewEpisodes = v
        prefs.edit().putBoolean("notifyNew", v).apply()
    }

    // Keeps the big preferences file small: very long show notes are trimmed in saved copies
    private fun slim(e: Episode): Episode =
        if (e.description.length > 3000) e.copy(description = e.description.take(3000)) else e

    fun saveQueue(list: List<Episode>) {
        prefs.edit().putString("queue", gson.toJson(list.map { slim(it) })).apply()
    }

    fun loadQueue(): List<Episode> = try {
        gson.fromJson(prefs.getString("queue", "[]"), Array<Episode>::class.java).toList()
    } catch (_: Exception) {
        emptyList()
    }

    fun changeVolumeBoost(v: Boolean) {
        volumeBoost = v
        prefs.edit().putBoolean("volumeBoost", v).apply()
    }

    fun changeAutoDownloadEnabled(v: Boolean) {
        autoDownloadEnabled = v
        prefs.edit().putBoolean("autoDlEnabled", v).apply()
    }

    fun changeAutoDownloadCount(v: Int) {
        autoDownloadCount = v
        prefs.edit().putInt("autoDlCount", v).apply()
    }

    fun changeEarbudButtonMode(v: Int) {
        earbudButtonMode = v
        prefs.edit().putInt("earbudMode", v).apply()
    }

    fun changeWifiOnlyDownloads(v: Boolean) {
        wifiOnlyDownloads = v
        prefs.edit().putBoolean("wifiOnlyDl", v).apply()
        EpisodeCheckReceiver.schedulePeriodic(app)
    }

    fun changeSkipIntroSeconds(v: Int) {
        skipIntroSeconds = v
        prefs.edit().putInt("skipIntro", v).apply()
    }

    fun changeSkipOutroSeconds(v: Int) {
        skipOutroSeconds = v
        prefs.edit().putInt("skipOutro", v).apply()
    }

    fun changeContinuousPlayback(v: Boolean) {
        continuousPlayback = v
        prefs.edit().putBoolean("continuousPlayback", v).apply()
    }

    fun changeShakeToResetSleep(v: Boolean) {
        shakeToResetSleep = v
        prefs.edit().putBoolean("shakeSleep", v).apply()
    }

    fun changeGlobalSpeed(v: Float) {
        globalSpeed = v
        prefs.edit().putFloat("globalSpeed", v).apply()
    }

    fun getShowOverride(collectionId: Long): ShowOverride =
        showOverrides[collectionId] ?: ShowOverride()

    fun setShowOverride(collectionId: Long, override: ShowOverride) {
        runOnMain {
            if (override.speed == 0f && override.skipIntroSeconds < 0 && override.skipOutroSeconds < 0) {
                showOverrides.remove(collectionId)
            } else {
                showOverrides[collectionId] = override
            }
            prefs.edit().putString("showOverrides", gson.toJson(showOverrides.toMap())).apply()
            refreshSpeed()
        }
    }

    fun findPodcastIdForEpisode(e: Episode): Long? {
        if (e.podcastId != 0L && showOverrides.containsKey(e.podcastId)) return e.podcastId
        if (e.podcastId != 0L && subs.any { it.collectionId == e.podcastId }) return e.podcastId
        return subs.firstOrNull {
            !it.collectionName.isNullOrBlank() &&
                    it.collectionName.equals(e.podcastTitle, ignoreCase = true)
        }?.collectionId
    }

    fun effectiveSkipIntroSeconds(e: Episode): Int {
        val id = findPodcastIdForEpisode(e) ?: return skipIntroSeconds
        val ov = showOverrides[id]?.skipIntroSeconds ?: -1
        return if (ov >= 0) ov else skipIntroSeconds
    }

    fun effectiveSkipOutroSeconds(e: Episode): Int {
        val id = findPodcastIdForEpisode(e) ?: return skipOutroSeconds
        val ov = showOverrides[id]?.skipOutroSeconds ?: -1
        return if (ov >= 0) ov else skipOutroSeconds
    }

    fun effectiveSpeedForEpisode(e: Episode): Float {
        val id = findPodcastIdForEpisode(e) ?: return globalSpeed
        val ov = showOverrides[id]?.speed ?: 0f
        return if (ov > 0f) ov else globalSpeed
    }

    fun saveLastEpisode(e: Episode) {
        episodeIndex[e.audioUrl] = e
        lastEpisode = e
        prefs.edit().putString("lastEp", gson.toJson(e)).apply()
    }

    fun recordHistory(e: Episode, completed: Boolean) {
        episodeIndex[e.audioUrl] = e
        runOnMain {
            history.removeAll { it.episode.audioUrl == e.audioUrl }
            history.add(0, HistoryEntry(e, System.currentTimeMillis(), completed))
            if (history.size > 100) {
                history.removeAt(history.lastIndex)
            }
            prefs.edit().putString("history", gson.toJson(history.map { it.copy(episode = slim(it.episode)) })).apply()
        }
    }

    fun clearHistory() {
        runOnMain {
            history.clear()
            prefs.edit().remove("history").apply()
        }
    }

    fun inProgressEpisodes(): List<Pair<Episode, Long>> {
        val allKnown = LinkedHashMap<String, Episode>()
        for (h in history) allKnown[h.episode.audioUrl] = h.episode
        for (d in downloaded) allKnown[d.audioUrl] = d
        for (list in feedCache.values) {
            for (ep in list) allKnown[ep.audioUrl] = ep
        }
        allKnown.putAll(episodeIndex)
        lastEpisode?.let { allKnown[it.audioUrl] = it }

        val out = ArrayList<Pair<Episode, Long>>()
        for ((url, ep) in allKnown) {
            if (isPlayed(ep)) continue
            val pos = getPos(url)
            if (pos > 5_000L) {
                out.add(ep to pos)
            }
        }
        return out
    }

    fun isPlayed(e: Episode): Boolean = playedUrls[e.audioUrl] == true

    private fun persistPlayedUrls() {
        prefs.edit()
            .putString("playedUrls", gson.toJson(playedUrls.toMap()))
            .putString("playedTimestamps", gson.toJson(playedTimestamps.toMap()))
            .apply()
    }

    fun setPlayed(e: Episode, played: Boolean) {
        episodeIndex[e.audioUrl] = e
        runOnMain {
            if (played) {
                playedUrls[e.audioUrl] = true
                playedTimestamps[e.audioUrl] = System.currentTimeMillis()
                setPos(e.audioUrl, 0L)
                recordHistory(e, completed = true)
                if (autoDeleteMode == 1 && isDownloaded(e)) {
                    delete(e, silent = true)
                }
            } else {
                playedUrls.remove(e.audioUrl)
                playedTimestamps.remove(e.audioUrl)
            }
            persistPlayedUrls()
            recomputeAllUnplayedCounts()
        }
    }

    fun runAutoCleanup() {
        if (autoDeleteMode == 0) return
        runOnMain {
            val now = System.currentTimeMillis()
            val toRemove = downloaded.filter { ep ->
                if (!isPlayed(ep)) return@filter false
                when (autoDeleteMode) {
                    1 -> true
                    2 -> {
                        val playedAt = playedTimestamps[ep.audioUrl] ?: 0L
                        playedAt > 0L && (now - playedAt) >= DAY_MS
                    }
                    else -> false
                }
            }
            for (ep in toRemove) {
                delete(ep, silent = true)
            }
        }
    }

    fun markAllEpisodesPlayed(collectionId: Long, episodes: List<Episode>) {
        runOnMain {
            val now = System.currentTimeMillis()
            for (ep in episodes) {
                episodeIndex[ep.audioUrl] = ep
                playedUrls[ep.audioUrl] = true
                playedTimestamps[ep.audioUrl] = now
                setPos(ep.audioUrl, 0L)
                if (autoDeleteMode == 1 && isDownloaded(ep)) {
                    delete(ep, silent = true)
                }
            }
            persistPlayedUrls()
            feedCache[collectionId] = episodes
            unplayedCounts[collectionId] = 0
            recomputeAllUnplayedCounts()
        }
    }

    fun clearAllEpisodesPlayed(collectionId: Long, episodes: List<Episode>) {
        runOnMain {
            for (ep in episodes) {
                playedUrls.remove(ep.audioUrl)
                playedTimestamps.remove(ep.audioUrl)
            }
            persistPlayedUrls()
            feedCache[collectionId] = episodes
            unplayedCounts[collectionId] = episodes.size
            recomputeAllUnplayedCounts()
        }
    }

    fun recomputeUnplayedCount(collectionId: Long) {
        val list = feedCache[collectionId]
            ?: readFeedFromDisk(collectionId)?.also { feedCache[collectionId] = it }
        val count = list?.count { !isPlayed(it) } ?: 0
        runOnMain {
            unplayedCounts[collectionId] = count
        }
    }

    fun recomputeAllUnplayedCounts() {
        val ids = (subs.map { it.collectionId } + feedCache.keys + unplayedCounts.keys).distinct()
        for (id in ids) {
            recomputeUnplayedCount(id)
        }
    }

    fun unplayedCount(collectionId: Long): Int = unplayedCounts[collectionId] ?: 0

    fun exportBackupJson(): String {
        val positions = HashMap<String, Long>()
        for ((k, v) in prefs.all) {
            if ((k.startsWith("p_") || k.startsWith("pos_")) && v is Long && v > 0L) {
                positions[k] = v
            }
        }
        val payload = BackupPayload(
            version = 2,
            subscriptions = subs.toList(),
            autoDownloadChannels = autoDownloadChannels.toMap(),
            playedUrls = playedUrls.toMap(),
            positions = positions,
            showOverrides = showOverrides.toMap(),
            lastEpisode = lastEpisode,
            history = history.toList(),
            queue = loadQueue(),
            settings = exportSettings()
        )
        return gson.toJson(payload)
    }

    fun restoreBackupJson(jsonText: String): Boolean {
        return try {
            val payload = gson.fromJson(jsonText, BackupPayload::class.java) ?: return false
            val validSubs = payload.subscriptions.filter {
                !it.collectionName.isNullOrBlank() || !it.feedUrl.isNullOrBlank()
            }.map { pod ->
                val cleanArt = normalizeArtworkUrl(pod.artworkUrl600)
                if (cleanArt != null && cleanArt != pod.artworkUrl600) {
                    pod.copy(artworkUrl600 = cleanArt)
                } else {
                    pod
                }
            }
            val validLastEp = payload.lastEpisode?.takeIf { it.audioUrl.isNotBlank() }
            if (validSubs.isEmpty() && payload.playedUrls.isEmpty() && payload.positions.isEmpty() && validLastEp == null) {
                return false
            }

            validLastEp?.let { episodeIndex[it.audioUrl] = it }

            runOnMain {
                subs.clear()
                subs.addAll(validSubs)
                subs.forEach { registerPodcast(it) }
                prefs.edit().putString("subs", gson.toJson(subs.toList())).apply()

                autoDownloadChannels.clear()
                autoDownloadChannels.putAll(payload.autoDownloadChannels)
                prefs.edit().putString("autoDlChannels", gson.toJson(autoDownloadChannels.toMap())).apply()

                playedUrls.clear()
                playedUrls.putAll(payload.playedUrls)
                persistPlayedUrls()

                showOverrides.clear()
                showOverrides.putAll(payload.showOverrides)
                prefs.edit().putString("showOverrides", gson.toJson(showOverrides.toMap())).apply()

                positions.clear()
                val editor = prefs.edit()
                for ((keyOrUrl, ms) in payload.positions) {
                    if (ms < 0L) continue
                    if (keyOrUrl.startsWith("pos_") || keyOrUrl.startsWith("p_")) {
                        editor.putLong(keyOrUrl, ms)
                        positions[keyOrUrl] = ms
                    } else {
                        val pk = posKey(keyOrUrl)
                        editor.putLong(pk, ms)
                        positions[keyOrUrl] = ms
                        positions[pk] = ms
                    }
                }
                validLastEp?.let {
                    lastEpisode = it
                    editor.putString("lastEp", gson.toJson(it))
                }
                editor.apply()

                for ((k, v) in prefs.all) {
                    if ((k.startsWith("p_") || k.startsWith("pos_")) && v is Long && v > 0L) {
                        positions[k] = v
                    }
                }

                restoreExtras(payload)

                recomputeAllUnplayedCounts()
                io.launch { repairSubscriptions() }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Backup restore failed", e)
            false
        }
    }

    fun exportOpmlXml(): String {
        val writer = StringWriter()
        val serializer = Xml.newSerializer()
        serializer.setOutput(writer)
        serializer.startDocument("UTF-8", true)
        serializer.startTag("", "opml")
        serializer.attribute("", "version", "2.0")
        serializer.startTag("", "head")
        serializer.startTag("", "title")
        serializer.text("Podcast Hub Subscriptions")
        serializer.endTag("", "title")
        serializer.endTag("", "head")
        serializer.startTag("", "body")
        for (pod in subs) {
            val feed = pod.feedUrl ?: continue
            serializer.startTag("", "outline")
            serializer.attribute("", "type", "rss")
            serializer.attribute("", "text", pod.collectionName ?: "Podcast")
            serializer.attribute("", "title", pod.collectionName ?: "Podcast")
            serializer.attribute("", "xmlUrl", feed)
            pod.artworkUrl600?.takeIf { it.isNotBlank() }?.let { art ->
                serializer.attribute("", "imageHref", art)
            }
            serializer.endTag("", "outline")
        }
        serializer.endTag("", "body")
        serializer.endTag("", "opml")
        serializer.endDocument()
        return writer.toString()
    }

    suspend fun importOpmlXml(xmlText: String): Int = withContext(Dispatchers.IO) {
        data class OpmlEntry(
            val xmlUrl: String,
            val title: String?,
            val imageHref: String?
        )

        val entries = LinkedHashMap<String, OpmlEntry>()
        try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xmlText))
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && parser.name.equals("outline", ignoreCase = true)) {
                    val rawFeedUrl = parser.getAttributeValue(null, "xmlUrl")
                        ?: parser.getAttributeValue(null, "xmlurl")
                        ?: parser.getAttributeValue(null, "url")
                    val rawTitle = parser.getAttributeValue(null, "title")
                        ?: parser.getAttributeValue(null, "text")
                    val imageHref = parser.getAttributeValue(null, "imageHref")
                        ?: parser.getAttributeValue(null, "imagehref")
                        ?: parser.getAttributeValue(null, "artworkUrl")
                    if (!rawFeedUrl.isNullOrBlank()) {
                        val cleanUrl = rawFeedUrl.trim()
                        entries.putIfAbsent(
                            cleanUrl,
                            OpmlEntry(
                                xmlUrl = cleanUrl,
                                title = rawTitle?.trim()?.takeIf { it.isNotEmpty() },
                                imageHref = normalizeArtworkUrl(imageHref)
                            )
                        )
                    }
                }
                ev = parser.next()
            }
        } catch (e: Exception) {
            Log.e(TAG, "OPML parse failed", e)
            return@withContext 0
        }

        val existingSnapshot = withContext(Dispatchers.Main) { subs.toList() }
        val semaphore = Semaphore(4)

        val results = entries.map { (url, opmlEntry) ->
            async {
                ensureActive()
                val existingSub = existingSnapshot.firstOrNull { it.feedUrl.equals(url, ignoreCase = true) }
                if (existingSub != null) {
                    withContext(Dispatchers.Main) {
                        updatePodcastArtworkIfMissing(existingSub.collectionId, opmlEntry.imageHref)
                    }
                    return@async 0
                }

                val parsed = semaphore.withPermit {
                    ensureActive()
                    try {
                        Rss.loadFull(url)
                    } catch (e: Exception) {
                        Log.e(TAG, "Rss.loadFull failed during OPML import for $url", e)
                        null
                    }
                }

                val parsedArt = extractFeedArtwork(parsed)
                val firstEpArt = parsed?.episodes?.firstOrNull()?.let { extractEpisodeArtwork(it) }
                val fallbackArt = resolveArtworkUrl(opmlEntry.imageHref, parsedArt, firstEpArt)

                val pod = if (parsed != null && (parsed.episodes.isNotEmpty() || parsed.title.isNotBlank())) {
                    val basePod = Rss.makeCustomPodcast(url, parsed)
                    val resolvedTitle = basePod.collectionName?.takeIf { it.isNotBlank() }
                        ?: opmlEntry.title
                        ?: url
                    basePod.copy(
                        collectionName = resolvedTitle,
                        feedUrl = basePod.feedUrl?.takeIf { it.isNotBlank() } ?: url,
                        artworkUrl600 = resolveArtworkUrl(basePod.artworkUrl600, fallbackArt)
                    )
                } else {
                    val fallbackId = -kotlin.math.abs(url.lowercase().hashCode().toLong()).coerceAtLeast(1L)
                    Podcast(
                        collectionId = fallbackId,
                        collectionName = opmlEntry.title ?: url,
                        artistName = "Podcast",
                        artworkUrl600 = fallbackArt,
                        feedUrl = url,
                        primaryGenreName = "Podcast"
                    )
                }

                var added = 0
                withContext(Dispatchers.Main) {
                    if (!isSub(pod)) {
                        toggleSub(pod)
                        updatePodcastArtworkIfMissing(
                            pod.collectionId,
                            pod.artworkUrl600,
                            opmlEntry.imageHref,
                            parsedArt,
                            firstEpArt
                        )
                        if (parsed != null && parsed.episodes.isNotEmpty()) {
                            cacheEpisodes(pod.collectionId, parsed.episodes)
                        }
                        added = 1
                    }
                }
                added
            }
        }

        results.awaitAll().sum()
    }

    private fun autoDownloadSkipped(): Set<String> =
        prefs.getStringSet("autoDlSkipped", emptySet()).orEmpty()

    private fun setAutoDownloadSkipped(url: String, skip: Boolean) {
        val set = autoDownloadSkipped().toMutableSet()
        val changed = if (skip) set.add(url) else set.remove(url)
        if (changed) prefs.edit().putStringSet("autoDlSkipped", set).apply()
    }

    private fun triggerAutoDownload(collectionId: Long, episodes: List<Episode>) {
        if (!autoDownloadEnabled || autoDownloadChannels[collectionId] != true) return
        val unplayed = episodes.filter { !isPlayed(it) }
        val toDownload = if (unplayed.any { it.publishedAtMs > 0L }) {
            unplayed.sortedByDescending { it.publishedAtMs }.take(autoDownloadCount.coerceAtLeast(1))
        } else {
            unplayed.take(autoDownloadCount.coerceAtLeast(1))
        }
        val skipped = autoDownloadSkipped()
        for (ep in toDownload) {
            if (ep.audioUrl !in skipped &&
                !isDownloaded(ep) &&
                !progress.containsKey(ep.audioUrl) &&
                !downloadErrors.containsKey(ep.audioUrl) &&
                !isPaused(ep)
            ) {
                download(ep, userInitiated = false)
            }
        }
    }

    data class RefreshResult(val newEpisodes: Int, val failed: Int)

    // If a feed was only partly readable, keep the older episodes too
    fun withOldIfPartial(id: Long, parsed: ParsedFeed): List<Episode> =
        if (parsed.partial && parsed.episodes.isNotEmpty()) {
            (parsed.episodes + cachedEpisodes(id).orEmpty())
                .distinctBy { it.audioUrl }
                .sortedByDescending { it.publishedAtMs }
        } else {
            parsed.episodes
        }

    suspend fun refreshSubscriptionsSilently(): RefreshResult = withContext(Dispatchers.IO) {
        repairSubscriptions()
        val targets = withContext(Dispatchers.Main) { subs.toList() }
            .filter { !it.feedUrl.isNullOrBlank() }
        val limit = Semaphore(4) // 4 feeds at a time
        val results = targets.map { pod ->
            async { limit.withPermit { refreshOne(pod) } }
        }.awaitAll()
        withContext(Dispatchers.Main) { feedVersion++ }
        RefreshResult(results.filterNotNull().sum(), results.count { it == null })
    }

    // Returns the number of new episodes, or null if the show failed
    private suspend fun refreshOne(pod: Podcast): Int? {
        return try {
            val parsed = Rss.loadFull(pod.feedUrl.orEmpty(), pod.collectionName ?: "", pod.artworkUrl600, pod.collectionId)
            if (parsed.episodes.isEmpty()) {
                return if (parsed.failed || parsed.partial) null else 0
            }
            val old = cachedEpisodes(pod.collectionId).orEmpty()
            val fresh = withOldIfPartial(pod.collectionId, parsed)
            val known = old.mapTo(HashSet()) { it.audioUrl }
            val newest = old.maxOfOrNull { it.publishedAtMs }
            val newCount = if (newest == null) 0
            else fresh.count { it.audioUrl !in known && it.publishedAtMs > newest }

            feedCache[pod.collectionId] = fresh
            for (ep in fresh) episodeIndex[ep.audioUrl] = ep
            writeFeed(pod.collectionId, fresh)
            val parsedArt = extractFeedArtwork(parsed)
            val firstEpArt = extractEpisodeArtwork(fresh.first())
            withContext(Dispatchers.Main) {
                unplayedCounts[pod.collectionId] = fresh.count { !isPlayed(it) }
                updatePodcastArtworkIfMissing(pod.collectionId, pod.artworkUrl600, parsedArt, firstEpArt)
                triggerAutoDownload(pod.collectionId, fresh)
            }
            newCount
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh ${pod.collectionName}", e)
            null
        }
    }

    fun refreshAllSubscriptions() {
        if (isRefreshingSubs) return
        if (subs.isEmpty()) {
            toast("No subscribed podcasts to refresh")
            return
        }
        isRefreshingSubs = true
        io.launch {
            try {
                runAutoCleanup()
                val result = refreshSubscriptionsSilently()
                val found = if (result.newEpisodes == 0) "No new episodes"
                else "${result.newEpisodes} new episode(s)"
                toast(
                    if (result.failed == 0) found
                    else "$found, ${result.failed} show(s) failed"
                )
            } finally {
                main.launch { isRefreshingSubs = false }
            }
        }
    }

    fun toggleChannelAutoDownload(collectionId: Long, enabled: Boolean) {
        autoDownloadChannels[collectionId] = enabled
        val json = gson.toJson(autoDownloadChannels.toMap())
        prefs.edit().putString("autoDlChannels", json).apply()
    }

    fun downloadLatestEpisodes(episodeList: List<Episode>, count: Int) {
        val safeCount = count.coerceIn(1, 10)
        val targets = episodeList.sortedByDescending { it.publishedAtMs }.take(safeCount)
        var started = 0
        for (ep in targets) {
            if (!isDownloaded(ep) && !progress.containsKey(ep.audioUrl)) {
                download(ep)
                started++
            }
        }
        toast(
            if (started > 0) "Queued $started episode${if (started > 1) "s" else ""} for download"
            else "Latest $safeCount episode${if (safeCount > 1) "s" else ""} already downloaded or queued"
        )
    }

    fun pause(e: Episode) {
        synchronized(lock) {
            pausedUrls.add(e.audioUrl)
        }
        runOnMain { paused[e.audioUrl] = true }
    }

    fun resumeState(e: Episode) {
        episodeIndex[e.audioUrl] = e
        synchronized(lock) {
            pausedUrls.remove(e.audioUrl)
            cancelled.remove(e.audioUrl)
            if (inFlightUrl != e.audioUrl && queue.none { it.audioUrl == e.audioUrl } && !isDownloaded(e)) {
                queue.addFirst(e)
            }
        }
        runOnMain {
            paused.remove(e.audioUrl)
            downloadErrors.remove(e.audioUrl)
            if (!progress.containsKey(e.audioUrl)) {
                progress[e.audioUrl] = -1f
            }
            if (activeEpisodes.none { it.audioUrl == e.audioUrl }) {
                activeEpisodes.add(e)
            }
        }
    }

    fun resume(e: Episode) {
        resumeState(e)
        runOnMain {
            try {
                val intent = Intent(app, DownloadService::class.java).apply {
                    action = DownloadService.ACTION_RESUME
                    putExtra("url", e.audioUrl)
                }
                ContextCompat.startForegroundService(app, intent)
            } catch (_: Exception) {
            }
        }
    }

    fun isPaused(e: Episode): Boolean = synchronized(lock) { pausedUrls.contains(e.audioUrl) }

    fun hasQueuedDownloads(): Boolean = synchronized(lock) {
        queue.isNotEmpty()
    }

    val folderLabel: String
        get() {
            if (downloadFolder.isEmpty()) return "App storage (default)"
            return try {
                val id = DocumentsContract.getTreeDocumentId(Uri.parse(downloadFolder))
                id.substringAfter(":").ifEmpty { "Storage root" }
            } catch (_: Exception) {
                "Custom folder"
            }
        }

    fun toast(msg: String) {
        runOnMain {
            Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun init(ctx: Context) {
        synchronized(lock) {
            if (::prefs.isInitialized) return
            app = ctx.applicationContext
            prefs = app.getSharedPreferences("hub", Context.MODE_PRIVATE)

            loadSettings()

            try {
                prefs.getString("playedUrls", null)?.let { json ->
                    val mapType = TypeToken.getParameterized(
                        Map::class.java,
                        String::class.java,
                        java.lang.Boolean::class.java
                    ).type
                    val map: Map<String, Boolean> = gson.fromJson(json, mapType)
                    playedUrls.putAll(map)
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("playedTimestamps", null)?.let { json ->
                    val mapType = TypeToken.getParameterized(
                        Map::class.java,
                        String::class.java,
                        java.lang.Long::class.java
                    ).type
                    val map: Map<String, Long> = gson.fromJson(json, mapType)
                    playedTimestamps.putAll(map)
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("lastEp", null)?.let {
                    lastEpisode = gson.fromJson(it, Episode::class.java)
                    lastEpisode?.let { ep -> episodeIndex[ep.audioUrl] = ep }
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("showOverrides", null)?.let { json ->
                    val mapType = TypeToken.getParameterized(
                        Map::class.java,
                        java.lang.Long::class.java,
                        ShowOverride::class.java
                    ).type
                    val map: Map<Long, ShowOverride> = gson.fromJson(json, mapType)
                    showOverrides.putAll(map)
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("history", null)?.let { json ->
                    val arr = gson.fromJson(json, Array<HistoryEntry>::class.java)
                    history.addAll(arr)
                    for (h in arr) episodeIndex[h.episode.audioUrl] = h.episode
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("autoDlChannels", null)?.let { json ->
                    val mapType = TypeToken.getParameterized(
                        Map::class.java,
                        java.lang.Long::class.java,
                        java.lang.Boolean::class.java
                    ).type
                    val map: Map<Long, Boolean> = gson.fromJson(json, mapType)
                    autoDownloadChannels.putAll(map)
                }
            } catch (_: Exception) {
            }

            knownPodcasts().forEach { registerPodcast(it) }

            try {
                prefs.getString("subs", null)?.let {
                    val loaded = gson.fromJson(it, Array<Podcast>::class.java).map { pod ->
                        val cleanArt = normalizeArtworkUrl(pod.artworkUrl600)
                        if (cleanArt != null && cleanArt != pod.artworkUrl600) {
                            pod.copy(artworkUrl600 = cleanArt)
                        } else {
                            pod
                        }
                    }
                    subs.addAll(loaded)
                    subs.forEach { registerPodcast(it) }
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("locations", null)?.let { json ->
                    val mapType = TypeToken.getParameterized(
                        Map::class.java,
                        String::class.java,
                        String::class.java
                    ).type
                    val map: Map<String, String> = gson.fromJson(json, mapType)
                    locations.putAll(map)
                }
            } catch (_: Exception) {
            }

            try {
                prefs.getString("downloads", null)?.let { json ->
                    val valid = gson.fromJson(json, Array<Episode>::class.java).filter { existsLocally(it) }
                    downloaded.addAll(valid)
                    for (ep in valid) episodeIndex[ep.audioUrl] = ep
                }
                saveLocations()
            } catch (_: Exception) {
            }

            restorePending()
            runAutoCleanup()
            // Reading every feed file from disk must not block the main thread at startup
            io.launch { recomputeAllUnplayedCounts() }
            io.launch { repairSubscriptions() }
        }
    }

    fun isSub(p: Podcast) = subs.any { it.collectionId == p.collectionId }

    fun toggleSub(p: Podcast) {
        runOnMain {
            val existing = subs.firstOrNull { it.collectionId == p.collectionId }
            if (existing != null) subs.remove(existing) else {
                val cleanArt = normalizeArtworkUrl(p.artworkUrl600)
                val pod = if (cleanArt != null && cleanArt != p.artworkUrl600) {
                    p.copy(artworkUrl600 = cleanArt)
                } else {
                    p
                }
                subs.add(pod)
                registerPodcast(pod)
            }
            prefs.edit().putString("subs", gson.toJson(subs.toList())).apply()
            recomputeUnplayedCount(p.collectionId)
        }
    }

    fun setDuration(url: String, ms: Long) {
        val key = "dur_" + posKey(url)
        if (prefs.getLong(key, 0L) == ms) return
        prefs.edit().putLong(key, ms).apply()
    }

    // Length measured by the player, else the one listed in the feed
    fun durationMs(e: Episode): Long {
        val saved = prefs.getLong("dur_" + posKey(e.audioUrl), 0L)
        if (saved > 0L) return saved
        val text = e.duration.trim()
        if (text.isEmpty()) return 0L
        if (text.contains(':')) {
            return text.split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: 0L) } * 1000L
        }
        val seconds = text.toLongOrNull()
        if (seconds != null) {
            return seconds * 1000L
        }
        val hours = Regex("(\\d+)\\s*h").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val minutes = Regex("(\\d+)\\s*m").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val secs = Regex("(\\d+)\\s*s").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return (hours * 3600 + minutes * 60 + secs) * 1000L
    }

    private fun notifyDownloaded(e: Episode) {
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel("download_done", "Completed downloads", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            PendingIntent.getActivity(app, 201, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(app, "download_done")
            .setSmallIcon(R.drawable.ic_stat_podcast)
            .setContentTitle("Download complete")
            .setContentText(e.title)
            .setSubText(e.podcastTitle)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(e.audioUrl, 2, notification)
        } catch (_: SecurityException) {
        }
    }

    fun getPos(url: String): Long {
        positions[url]?.let { if (it >= 0L) return it }
        val pk = posKey(url)
        positions[pk]?.let { if (it >= 0L) return it }
        val hashed = prefs.getLong(pk, -1L)
        if (hashed >= 0L) {
            positions[url] = hashed
            return hashed
        }
        val pUrl = prefs.getLong("p_$url", 0L)
        if (pUrl > 0L) {
            positions[url] = pUrl
            return pUrl
        }
        return 0L
    }

    fun setPos(url: String, ms: Long) {
        val pk = posKey(url)
        val unchanged = positions[pk] == ms
        runOnMain {
            positions[url] = ms
            positions[pk] = ms
        }
        // Skip the disk write when nothing changed (SharedPreferences rewrites the whole file)
        if (!unchanged) prefs.edit().putLong(pk, ms).apply()
    }

    private fun feedFile(id: Long) = File(app.filesDir, "feed_$id.json")
    private fun loadSettings() {
        themeMode = prefs.getInt("theme", 0)
        refreshHours = prefs.getInt("refreshHours", 6)
        showNavLabels = prefs.getBoolean("navLabels", true)
        notifyNewEpisodes = prefs.getBoolean("notifyNew", true)
        accent = prefs.getInt("accent", 0)
        startPage = prefs.getInt("start", 0)
        lastTab = prefs.getInt("lastTab", 0)
        downloadFolder = prefs.getString("dlFolder", "") ?: ""
        autoDeleteMode = if (prefs.contains("autoDeleteMode")) {
            prefs.getInt("autoDeleteMode", 1)
        } else {
            if (prefs.getBoolean("autoDeletePlayed", true)) 1 else 0
        }
        skipSilence = prefs.getBoolean("skipSilence", false)
        volumeBoost = prefs.getBoolean("volumeBoost", false)
        autoDownloadEnabled = prefs.getBoolean("autoDlEnabled", false)
        autoDownloadCount = prefs.getInt("autoDlCount", 3)
        earbudButtonMode = prefs.getInt("earbudMode", 0)
        wifiOnlyDownloads = prefs.getBoolean("wifiOnlyDl", false)
        skipIntroSeconds = prefs.getInt("skipIntro", 0)
        skipOutroSeconds = prefs.getInt("skipOutro", 0)
        continuousPlayback = prefs.getBoolean("continuousPlayback", true)
        shakeToResetSleep = prefs.getBoolean("shakeSleep", true)
        globalSpeed = prefs.getFloat("globalSpeed", 1f)
    }

    private val settingKeys = listOf("theme", "accent", "start", "refreshHours", "navLabels", "notifyNew",
        "autoDeleteMode", "skipSilence", "volumeBoost", "autoDlEnabled", "autoDlCount", "earbudMode",
        "wifiOnlyDl", "skipIntro", "skipOutro", "continuousPlayback", "shakeSleep", "globalSpeed")

    private fun exportSettings(): Map<String, String> {
        val all = prefs.all
        val out = HashMap<String, String>()
        for (k in settingKeys) when (val v = all[k]) {
            is Int -> out[k] = "i:$v"
            is Boolean -> out[k] = "b:$v"
            is Float -> out[k] = "f:$v"
        }
        return out
    }

    private fun restoreExtras(p: BackupPayload) {
        val ed = prefs.edit()
        for ((k, raw) in p.settings) {
            if (k !in settingKeys) continue
            val v = raw.drop(2)
            when (raw.take(2)) {
                "i:" -> v.toIntOrNull()?.let { ed.putInt(k, it) }
                "b:" -> ed.putBoolean(k, v == "true")
                "f:" -> v.toFloatOrNull()?.let { ed.putFloat(k, it) }
            }
        }
        ed.apply()
        loadSettings()
        if (p.history.isNotEmpty()) {
            history.clear()
            history.addAll(p.history)
            prefs.edit().putString("history", gson.toJson(history.toList())).apply()
        }
        if (p.queue.isNotEmpty()) saveQueue(p.queue)
        EpisodeCheckReceiver.schedulePeriodic(app)
    }

    fun refreshSpeed() {
        val p = PlayerHolder.peek() ?: return
        val ep = p.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: return
        p.setPlaybackSpeed(effectiveSpeedForEpisode(ep))
    }

    // A deleted file must not stay in the player's playlist
    private fun refreshPlayerItem(e: Episode) {
        val p = PlayerHolder.peek() ?: return
        for (i in 0 until p.mediaItemCount) {
            if (p.getMediaItemAt(i).mediaId != e.audioUrl) continue
            val isCurrent = i == p.currentMediaItemIndex
            val pos = p.currentPosition
            if (isCurrent) p.pause()
            p.replaceMediaItem(i, PlayerHolder.buildMediaItem(e))
            if (isCurrent) p.seekTo(i, if (isPlayed(e)) 0L else pos)
        }
    }

    // Android blocks background starts, so retry auto-downloads when the app opens
    fun retryAutoDownloads() {
        io.launch {
            for (pod in subs.toList()) {
                val list = cachedEpisodes(pod.collectionId) ?: continue
                main.launch { triggerAutoDownload(pod.collectionId, list) }
            }
        }
    }


    private val feedWriteLock = Any()

    // Write to a temporary file first, so a half-written file never replaces a good one
    private fun writeFeed(id: Long, list: List<Episode>) {
        synchronized(feedWriteLock) {
            try {
                val target = feedFile(id)
                val temp = File(target.path + ".tmp")
                temp.writeText(gson.toJson(list))
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save episodes for $id", e)
            }
        }
    }

    private fun readFeedFromDisk(id: Long): List<Episode>? {
        return try {
            val f = feedFile(id)
            if (!f.exists()) null
            else {
                val url = podcastMap[id.toString()]?.feedUrl
                gson.fromJson(f.readText(), Array<Episode>::class.java)
                    .map { it.copy(podcastId = id, feedUrl = it.feedUrl ?: url) }
                    .also { list -> for (ep in list) episodeIndex[ep.audioUrl] = ep }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun memCached(id: Long): List<Episode>? = feedCache[id]

    fun cachedEpisodes(id: Long): List<Episode>? {
        feedCache[id]?.let { return it }
        return readFeedFromDisk(id)?.also {
            feedCache[id] = it
            unplayedCounts[id] = it.count { ep -> !isPlayed(ep) }
        }
    }

    fun cacheEpisodes(id: Long, list: List<Episode>) {
        feedCache[id] = list
        for (ep in list) episodeIndex[ep.audioUrl] = ep
        updatePodcastArtworkIfMissing(id, list.firstOrNull()?.let { extractEpisodeArtwork(it) })
        io.launch { writeFeed(id, list) }
        runOnMain {
            unplayedCounts[id] = list.count { !isPlayed(it) }
            triggerAutoDownload(id, list)
        }
    }

    fun dir(): File {
        val d = app.getExternalFilesDir("episodes") ?: File(app.filesDir, "episodes")
        d.mkdirs()
        return d
    }

    fun fileSizeBytes(e: Episode): Long {
        var loc = locations[e.audioUrl]
        if (loc.isNullOrEmpty()) {
            val dest = File(dir(), fileName(e))
            if (dest.exists() && dest.length() > 0L) {
                loc = Uri.fromFile(dest).toString()
                locations[e.audioUrl] = loc
                saveLocations()
            }
        }
        val localFile = File(dir(), fileName(e))
        if (localFile.exists() && localFile.length() > 0L) {
            return localFile.length()
        }
        if (loc.isNullOrEmpty()) return 0L
        return try {
            val u = Uri.parse(loc)
            if (u.scheme == "file") {
                File(u.path ?: "").takeIf { it.exists() }?.length()
                    ?: localFile.takeIf { it.exists() }?.length()
                    ?: 0L
            } else {
                var size = 0L
                try {
                    app.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (idx >= 0) size = cursor.getLong(idx)
                        }
                    }
                } catch (_: Exception) {}
                if (size <= 0L) {
                    size = app.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length }?.coerceAtLeast(0L) ?: 0L
                }
                size.takeIf { it > 0L } ?: localFile.takeIf { it.exists() }?.length() ?: 0L
            }
        } catch (_: Exception) {
            localFile.takeIf { it.exists() }?.length() ?: 0L
        }
    }

    private fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(60).ifEmpty { "episode" }

    private fun extFor(e: Episode): String {
        val seg = Uri.parse(e.audioUrl).lastPathSegment?.lowercase() ?: ""
        return when {
            seg.endsWith(".m4a") -> "m4a"
            seg.endsWith(".aac") -> "aac"
            seg.endsWith(".ogg") || seg.endsWith(".opus") -> "ogg"
            seg.endsWith(".wav") -> "wav"
            else -> "mp3"
        }
    }

    private fun mimeFor(ext: String) = when (ext) {
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }

    private fun fileName(e: Episode) =
        safeName(e.title) + "_" + Integer.toHexString(e.audioUrl.hashCode()) + "." + extFor(e)

    fun tempFile(e: Episode) = File(dir(), fileName(e) + ".part")

    private fun uriExists(u: Uri): Boolean = try {
        if (u.scheme == "file") File(u.path ?: "").exists()
        else app.contentResolver.openAssetFileDescriptor(u, "r")?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun existsLocally(e: Episode): Boolean {
        var loc = locations[e.audioUrl]
        if (loc == null) {
            val legacy = File(dir(), Integer.toHexString(e.audioUrl.hashCode()) + ".mp3")
            if (legacy.exists()) {
                loc = Uri.fromFile(legacy).toString()
                locations[e.audioUrl] = loc
                return true
            }
            val standardFile = File(dir(), fileName(e))
            if (standardFile.exists() && standardFile.length() > 0L) {
                loc = Uri.fromFile(standardFile).toString()
                locations[e.audioUrl] = loc
                return true
            }
            return false
        }
        return uriExists(Uri.parse(loc))
    }

    fun localUri(e: Episode): Uri? {
        val loc = locations[e.audioUrl] ?: return null
        val u = Uri.parse(loc)
        return if (uriExists(u)) u else null
    }

    fun isDownloaded(e: Episode) = downloaded.any { it.audioUrl == e.audioUrl }

    private fun savePending() {
        prefs.edit().putString("pending", gson.toJson(activeEpisodes.toList())).apply()
    }

    // Downloads cut off by the app closing come back as paused
    private fun restorePending() {
        try {
            val json = prefs.getString("pending", null) ?: return
            for (ep in gson.fromJson(json, Array<Episode>::class.java)) {
                if (isDownloaded(ep)) continue
                episodeIndex[ep.audioUrl] = ep
                synchronized(lock) { pausedUrls.add(ep.audioUrl) }
                paused[ep.audioUrl] = true
                progress[ep.audioUrl] = -1f
                activeEpisodes.add(ep)
            }
        } catch (_: Exception) {
        }
    }

    private fun saveDownloads() {
        prefs.edit().putString("downloads", gson.toJson(downloaded.toList())).apply()
    }

    private fun saveLocations() {
        prefs.edit().putString("locations", gson.toJson(locations.toMap())).apply()
    }

    // Episode waiting for the user to confirm removal
    var confirmRemove by mutableStateOf<Episode?>(null)

    // Finished downloads go straight away; anything unfinished asks first
    fun requestRemove(e: Episode) {
        if (isDownloaded(e) && isPlayed(e)) delete(e) else confirmRemove = e
    }

    fun delete(e: Episode, silent: Boolean = false) {
        runOnMain {
            val player = PlayerHolder.peek()
            if (player != null && player.currentMediaItem?.mediaId == e.audioUrl && player.isPlaying) {
                if (!silent) toast("Pause playback to delete this download")
                return@runOnMain
            } else {
                locations[e.audioUrl]?.let { loc ->
                    try {
                        val u = Uri.parse(loc)
                        if (u.scheme == "file") File(u.path ?: "").delete()
                        else DocumentsContract.deleteDocument(app.contentResolver, u)
                    } catch (ex: Exception) {
                        Log.e(TAG, "Delete failed", ex)
                    }
                }
            }
            locations.remove(e.audioUrl)
            saveLocations()
            downloaded.removeAll { it.audioUrl == e.audioUrl }
            saveDownloads()
            setAutoDownloadSkipped(e.audioUrl, true)
            refreshPlayerItem(e)
        }
    }

    fun download(e: Episode, userInitiated: Boolean = true) {
        episodeIndex[e.audioUrl] = e
        setAutoDownloadSkipped(e.audioUrl, false)
        synchronized(lock) {
            if (isDownloaded(e) || inFlightUrl == e.audioUrl || queue.any { it.audioUrl == e.audioUrl }) return
            cancelled.remove(e.audioUrl)
            pausedUrls.remove(e.audioUrl)
            queue.addLast(e)
        }
        runOnMain {
            paused.remove(e.audioUrl)
            downloadErrors.remove(e.audioUrl)
            progress[e.audioUrl] = -1f
            byteProgress[e.audioUrl] = 0L to -1L
            if (activeEpisodes.none { it.audioUrl == e.audioUrl }) {
                activeEpisodes.add(e)
            }
            savePending()
            try {
                ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
            } catch (ex: Exception) {
                Log.e(TAG, "Couldn't start DownloadService", ex)
                // Never leave a zombie entry in the queue
                synchronized(lock) { queue.removeAll { it.audioUrl == e.audioUrl } }
                if (userInitiated) {
                    fail(e, "Couldn't start the download service")
                } else {
                    // Background auto-download was blocked by Android: drop it quietly, retry on next refresh
                    progress.remove(e.audioUrl)
                    byteProgress.remove(e.audioUrl)
                    activeEpisodes.removeAll { it.audioUrl == e.audioUrl }
                    savePending()
                }
            }
        }
    }

    fun cancel(e: Episode) {
        synchronized(lock) {
            cancelled.add(e.audioUrl)
            pausedUrls.remove(e.audioUrl)
            queue.removeAll { it.audioUrl == e.audioUrl }
        }
        runOnMain {
            paused.remove(e.audioUrl)
            downloadErrors.remove(e.audioUrl)
            progress.remove(e.audioUrl)
            byteProgress.remove(e.audioUrl)
            activeEpisodes.removeAll { it.audioUrl == e.audioUrl }
            savePending()
        }
    }

    fun nextQueued(): Episode? = synchronized(lock) { queue.removeFirstOrNull() }

    fun isCancelled(e: Episode): Boolean = synchronized(lock) { cancelled.contains(e.audioUrl) }

    fun setProgress(e: Episode, p: Float) {
        runOnMain {
            if (progress.containsKey(e.audioUrl)) progress[e.audioUrl] = p
        }
    }

    fun setByteProgress(e: Episode, doneBytes: Long, totalBytes: Long) {
        runOnMain {
            if (progress.containsKey(e.audioUrl)) {
                byteProgress[e.audioUrl] = doneBytes to totalBytes
            }
        }
    }

    private fun copyToFolder(e: Episode, tmp: File): Uri? {
        val tree = Uri.parse(downloadFolder)
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree)
        )
        val doc = DocumentsContract.createDocument(
            app.contentResolver, parent, mimeFor(extFor(e)), fileName(e)
        ) ?: return null
        val out = app.contentResolver.openOutputStream(doc) ?: return null
        out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        return doc
    }

    fun complete(e: Episode, tmp: File) {
        var loc: Uri? = null
        var fellBack = false

        if (downloadFolder.isNotEmpty()) {
            loc = try {
                copyToFolder(e, tmp)
            } catch (ex: Exception) {
                Log.e(TAG, "Copy to chosen folder failed", ex)
                null
            }
            if (loc == null) fellBack = true
        }
        if (loc == null) {
            val dest = File(dir(), fileName(e))
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) tmp.copyTo(dest, overwrite = true)
            loc = Uri.fromFile(dest)
        }
        tmp.delete()

        val finalLoc = loc.toString()
        synchronized(lock) {
            pausedUrls.remove(e.audioUrl)
            cancelled.remove(e.audioUrl)
        }
        runOnMain {
            locations[e.audioUrl] = finalLoc
            saveLocations()
            if (downloaded.none { it.audioUrl == e.audioUrl }) downloaded.add(e)
            saveDownloads()
            paused.remove(e.audioUrl)
            downloadErrors.remove(e.audioUrl)
            progress.remove(e.audioUrl)
            byteProgress.remove(e.audioUrl)
            activeEpisodes.removeAll { it.audioUrl == e.audioUrl }
            savePending()
            notifyDownloaded(e)
            toast(
                if (fellBack) "Downloaded. Couldn't use the chosen folder, so it was saved in app storage."
                else "Downloaded: ${e.title}"
            )
        }
    }

    fun fail(e: Episode, msg: String) {
        episodeIndex[e.audioUrl] = e
        runOnMain {
            downloadErrors[e.audioUrl] = msg
            progress.remove(e.audioUrl)
            byteProgress.remove(e.audioUrl)
            activeEpisodes.removeAll { it.audioUrl == e.audioUrl }
            savePending()
            toast("Download failed: $msg")
        }
    }
}