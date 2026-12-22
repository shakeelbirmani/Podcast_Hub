package com.shakeelbirmani.podcasthub.data

import com.shakeelbirmani.podcasthub.R
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.NotificationCompat
import android.app.PendingIntent
import android.app.NotificationManager
import android.app.NotificationChannel
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class EpisodeCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            Store.init(applicationContext)
            // Note what was already known, then wait for the refresh to finish
            val shows = Store.subs.toList()
            val before = shows.associate { it.collectionId to Store.cachedEpisodes(it.collectionId).orEmpty() }
            Store.runAutoCleanup()
            Store.refreshSubscriptionsSilently()
            if (Store.notifyNewEpisodes) {
                for (show in shows) {
                    val old = before[show.collectionId].orEmpty()
                    if (old.isEmpty()) continue
                    val known = old.mapTo(HashSet()) { it.audioUrl }
                    val newest = old.maxOf { it.publishedAtMs }
                    val fresh = Store.cachedEpisodes(show.collectionId).orEmpty()
                        .filter { it.audioUrl !in known && it.publishedAtMs > newest }
                    if (fresh.isNotEmpty()) notifyNew(show, fresh)
                }
            }
            Result.success()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun notifyNew(show: Podcast, fresh: List<Episode>) {
        val ctx = applicationContext
        val manager = NotificationManagerCompat.from(ctx)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel("new_episodes", "New episodes", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            PendingIntent.getActivity(ctx, 200, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val text = if (fresh.size == 1) fresh.first().title else "${fresh.size} new episodes"
        val notification = NotificationCompat.Builder(ctx, "new_episodes")
            .setSmallIcon(R.drawable.ic_stat_podcast)
            .setContentTitle(show.collectionName ?: "Podcast")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(show.collectionId.hashCode(), notification)
        } catch (_: SecurityException) {
        }
    }
}

class EpisodeCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        Store.init(appCtx)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_CHECK_EPISODES -> {
                schedulePeriodic(appCtx)
            }
        }
    }

    companion object {
        const val ACTION_CHECK_EPISODES = "com.shakeelbirmani.podcasthub.ACTION_CHECK_EPISODES"
        private const val UNIQUE_WORK_NAME = "podcasthub_episode_check"

        fun schedulePeriodic(context: Context) {
            val appCtx = context.applicationContext
            Store.init(appCtx)
            val hours = Store.refreshHours
            if (hours <= 0) {
                WorkManager.getInstance(appCtx).cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<EpisodeCheckWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}