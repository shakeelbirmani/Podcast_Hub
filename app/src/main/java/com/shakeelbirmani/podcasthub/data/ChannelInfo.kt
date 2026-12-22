package com.shakeelbirmani.podcasthub.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Remembers, per channel, the description and the newest episode you have seen */
object ChannelInfo {
    // Bumped on every change so screens redraw
    private var version by mutableIntStateOf(0)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("channel_info", Context.MODE_PRIVATE)

    fun description(context: Context, id: Long): String? = prefs(context).getString("desc_$id", null)

    fun saveDescription(context: Context, id: Long, text: String) {
        prefs(context).edit().putString("desc_$id", text).apply()
    }

    fun hasNew(context: Context, id: Long, newest: Long): Boolean {
        version // read so that changes are noticed
        val seen = prefs(context).getLong("seen_$id", -1L)
        return seen >= 0L && newest > seen
    }

    // First time we meet a channel: what is already there doesn't count as new
    fun startTracking(context: Context, id: Long, newest: Long) {
        if (newest > 0L && !prefs(context).contains("seen_$id")) markSeen(context, id, newest)
    }

    fun markSeen(context: Context, id: Long, newest: Long) {
        val p = prefs(context)
        if (newest <= p.getLong("seen_$id", -1L)) return
        p.edit().putLong("seen_$id", newest).apply()
        version++
    }
}