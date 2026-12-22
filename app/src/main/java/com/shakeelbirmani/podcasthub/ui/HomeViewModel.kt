package com.shakeelbirmani.podcasthub.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.shakeelbirmani.podcasthub.data.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

// Apple genre IDs; 0 = overall chart
val categories = listOf(
    "Popular" to 0, "News" to 1489, "Comedy" to 1303, "Society & Culture" to 1324,
    "Religion & Spirituality" to 1314, "Education" to 1304, "Technology" to 1318, "Business" to 1321,
    "Health & Fitness" to 1512, "History" to 1487, "Science" to 1533, "True Crime" to 1488,
    "Sports" to 1545, "Arts" to 1301, "Fiction" to 1483, "Kids & Family" to 1305,
    "Leisure" to 1502, "Music" to 1310, "Government" to 1511, "TV & Film" to 1309
)

val countries = listOf(
    "pk" to "Pakistan", "us" to "United States", "gb" to "United Kingdom", "in" to "India",
    "ae" to "UAE", "sa" to "Saudi Arabia", "ca" to "Canada", "au" to "Australia"
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("discover", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val client = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private var chartJob: Job? = null
    private var searchJob: Job? = null

    var country by mutableStateOf(prefs.getString("country", "pk") ?: "pk")
        private set
    var genre by mutableIntStateOf(0)
        private set
    var chart by mutableStateOf<List<Podcast>>(emptyList())
        private set
    var chartLoading by mutableStateOf(false)
        private set
    var chartError by mutableStateOf<String?>(null)
        private set
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<List<Podcast>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    val recents = mutableStateListOf<String>().apply {
        addAll(prefs.getString("recents", "").orEmpty().split('\n').filter { it.isNotBlank() })
    }

    // Which sections show on the Discover page
    var showContinue by mutableStateOf(prefs.getBoolean("showContinue", true))
        private set
    var showNew by mutableStateOf(prefs.getBoolean("showNew", true))
        private set

    fun updateShowContinue(show: Boolean) {
        showContinue = show
        prefs.edit().putBoolean("showContinue", show).apply()
    }

    fun updateShowNew(show: Boolean) {
        showNew = show
        prefs.edit().putBoolean("showNew", show).apply()
    }

    // True while a pull-to-refresh or refresh button tap is running
    var refreshing by mutableStateOf(false)
        private set
    var lastUpdated by mutableLongStateOf(0L)
        private set

    init { loadChart() }

    /** Reloads the chart and checks your subscriptions for new episodes. */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            try {
                val subs = launch(Dispatchers.Default) {
                    try {
                        Store.refreshSubscriptionsSilently()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                loadChart(keepCurrent = true)
                chartJob?.join()
                subs.join()
            } finally {
                refreshing = false
            }
        }
    }

    fun chooseCountry(code: String) {
        country = code
        prefs.edit().putString("country", code).apply()
        loadChart()
        if (query.isNotBlank()) onQuery(query)
    }

    fun chooseGenre(id: Int) {
        genre = id
        loadChart()
    }

    private fun get(url: String): String =
        client.newCall(Request.Builder().url(url).build()).execute().use {
            check(it.isSuccessful) { "HTTP ${it.code}" }
            it.body!!.string()
        }

    private fun podcasts(json: String): List<Podcast> =
        gson.fromJson(json, SearchResponse::class.java).results
            .filter { !it.collectionName.isNullOrBlank() && !it.feedUrl.isNullOrBlank() }
            .distinctBy { it.collectionId }

    private fun fetchChart(cc: String, g: Int): List<Podcast> {
        val path = if (g == 0) "" else "/genre=$g"
        val feed = JsonParser.parseString(get("https://itunes.apple.com/$cc/rss/toppodcasts/limit=50$path/json"))
        val ids = feed.asJsonObject.getAsJsonObject("feed").getAsJsonArray("entry").map {
            it.asJsonObject.getAsJsonObject("id").getAsJsonObject("attributes").get("im:id").asLong
        }
        // The chart has no feed links, so look them up and keep the chart order
        val byId = podcasts(get("https://itunes.apple.com/lookup?entity=podcast&country=$cc&id=${ids.joinToString(",")}"))
            .associateBy { it.collectionId }
        return ids.mapNotNull { byId[it] }
    }

    // keepCurrent: a refresh keeps the list on screen instead of swapping to the saved copy first
    fun loadChart(keepCurrent: Boolean = false) {
        chartJob?.cancel()
        val cc = country
        val g = genre
        val key = "chart_${cc}_$g"
        if (!keepCurrent || chart.isEmpty()) {
            chart = try {
                gson.fromJson(prefs.getString(key, "[]"), Array<Podcast>::class.java).toList()
            } catch (_: Exception) {
                emptyList()
            }
        }
        chartError = null
        chartLoading = true
        chartJob = viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { fetchChart(cc, g) }
                check(fresh.isNotEmpty())
                chart = fresh
                lastUpdated = System.currentTimeMillis()
                prefs.edit().putString(key, gson.toJson(fresh)).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                chartError = if (chart.isEmpty()) "Couldn't load the chart." else "Offline. Showing the saved chart."
            }
            chartLoading = false
        }
    }

    fun onQuery(text: String, now: Boolean = false) {
        query = text
        searchJob?.cancel()
        results = emptyList()
        searchError = null
        val term = text.trim()
        searching = term.length >= 2
        if (!searching) return
        val cc = country
        searchJob = viewModelScope.launch {
            if (!now) delay(400)
            try {
                results = withContext(Dispatchers.IO) {
                    podcasts(get("https://itunes.apple.com/search?media=podcast&limit=50&country=$cc&term=${Uri.encode(term)}"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                searchError = "Search failed. Check your connection."
            }
            searching = false
        }
    }

    fun remember(term: String) {
        val t = term.trim()
        if (t.length < 2) return
        recents.remove(t)
        recents.add(0, t)
        while (recents.size > 8) recents.removeAt(recents.lastIndex)
        saveRecents()
    }

    fun forget(term: String) {
        recents.remove(term)
        saveRecents()
    }

    private fun saveRecents() = prefs.edit().putString("recents", recents.joinToString("\n")).apply()
}