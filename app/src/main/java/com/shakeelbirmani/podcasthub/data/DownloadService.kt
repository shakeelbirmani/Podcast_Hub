package com.shakeelbirmani.podcasthub.data

import com.shakeelbirmani.podcasthub.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

private class Cancelled : Exception()

private class Paused : Exception()

private class Fatal(msg: String) : Exception(msg)

class DownloadService : Service() {

    companion object {
        private const val TAG = "PodcastHub"
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 42
        private const val MAX_TRIES = 8
        private const val UA = "Mozilla/5.0 (Linux; Android 14) PodcastHub/1.0"
        const val ACTION_PAUSE = "com.shakeelbirmani.podcasthub.ACTION_PAUSE"
        const val ACTION_RESUME = "com.shakeelbirmani.podcasthub.ACTION_RESUME"
        const val ACTION_CANCEL = "com.shakeelbirmani.podcasthub.ACTION_CANCEL"

        private val client = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        fun formatMb(bytes: Long): String {
            val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.1f MB", mb)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serviceLock = Any()
    private var drainJob: Job? = null
    private var wake: PowerManager.WakeLock? = null

    @Volatile
    private var stopped = false

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeCallUrl: String? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(applicationContext)
        val channel = NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "podcasthub:download")
        wake?.setReferenceCounted(false)

        registerNetworkMonitor()
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (stopped) return
                    if (isNetworkAllowed() && Store.hasQueuedDownloads()) {
                        try {
                            ContextCompat.startForegroundService(
                                applicationContext,
                                Intent(applicationContext, DownloadService::class.java)
                            )
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to wake DownloadService on network available", e)
                        }
                    }
                }
            }
            cm.registerNetworkCallback(req, callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Network monitor registration failed", e)
        }
    }

    private fun isNetworkAllowed(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!hasInternet) return false
        return if (Store.wifiOnlyDownloads) {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } else {
            true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.init(applicationContext)
        stopped = false

        try {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotif("Preparing download\u2026", "", -1, Store.activeEpisodes.firstOrNull()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start foreground download service", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val action = intent?.action
        val url = intent?.getStringExtra("url")
        if (action != null && url != null) {
            val ep = Store.activeEpisodes.firstOrNull { it.audioUrl == url } ?: Store.findEpisode(url)
            if (ep != null) {
                when (action) {
                    ACTION_PAUSE -> {
                        Store.pause(ep)
                        if (activeCallUrl == url) activeCall?.cancel()
                        showStatus(ep.title, "Paused", -1, ep)
                    }
                    ACTION_RESUME -> {
                        Store.resumeState(ep)
                        showStatus(ep.title, "Resuming\u2026", -1, ep)
                    }
                    ACTION_CANCEL -> {
                        Store.cancel(ep)
                        if (activeCallUrl == url) activeCall?.cancel()
                        Store.tempFile(ep).delete()
                    }
                }
            }
        }

        if (Store.activeEpisodes.isEmpty() && !Store.hasQueuedDownloads()) {
            cancelNotif()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        synchronized(serviceLock) {
            if (drainJob?.isActive != true) {
                drainJob = scope.launch {
                    try {
                        drain()
                    } finally {
                        if (!stopped && !Store.hasQueuedDownloads()) {
                            cancelNotif()
                            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(TAG, "DownloadService timed out for fgsType $fgsType")
        stopped = true
        activeCall?.cancel()
        cancelNotif()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopped = true
        activeCall?.cancel()
        cancelNotif()
        try {
            networkCallback?.let {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {
        }
        try {
            if (wake?.isHeld == true) wake?.release()
        } catch (_: Exception) {
        }
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun drain() {
        try {
            wake?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: Exception) {
        }
        try {
            while (!stopped) {
                val ep = Store.nextQueued() ?: break
                if (Store.isCancelled(ep)) continue
                if (Store.isPaused(ep)) continue
                runOne(ep)
            }
        } finally {
            try {
                if (wake?.isHeld == true) wake?.release()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun runOne(ep: Episode) {
        Store.inFlightUrl = ep.audioUrl
        try {
            val tmp = Store.tempFile(ep)
            var ok = false
            var lastError = "Unknown error"
            var keepPartial = true
            var attempt = 0
            var lastLabel = ""
            var lastNotifTime = 0L

            while (attempt < MAX_TRIES && !stopped) {
                if (Store.isCancelled(ep)) {
                    tmp.delete()
                    return
                }
                if (Store.isPaused(ep)) {
                    showStatus(ep.title, "Paused", -1, ep)
                    return
                }
                if (!isNetworkAllowed()) {
                    // Wait here (pause and cancel still work) instead of failing
                    val waiting = if (Store.wifiOnlyDownloads) "Waiting for Wi-Fi" else "Waiting for internet"
                    showStatus(ep.title, waiting, -1, ep)
                    delay(3000L)
                    continue
                }
                try {
                    fetch(ep, tmp) { done, total, pct ->
                        if (Store.isDownloaded(ep) || Store.inFlightUrl != ep.audioUrl) return@fetch
                        val now = System.currentTimeMillis()
                        val isDone = total > 0L && done >= total
                        if (isDone || now - lastNotifTime >= 500L) {
                            lastNotifTime = now
                            val shownPct = if (isDone) 100 else pct
                            val shownDone = if (isDone && total > 0L) total else done
                            val sizeText = if (total > 0L) {
                                "${formatMb(shownDone)} / ${formatMb(total)} ($shownPct%)"
                            } else {
                                "${formatMb(done)} downloaded"
                            }
                            if (sizeText != lastLabel) {
                                lastLabel = sizeText
                                showStatus(ep.title, sizeText, if (total > 0L) shownPct else -1, ep)
                            }
                        }
                    }
                    ok = true
                    break
                } catch (_: Paused) {
                    showStatus(ep.title, "Paused", -1, ep)
                    return
                } catch (_: Cancelled) {
                    if (Store.isCancelled(ep)) tmp.delete()
                    return
                } catch (e: Fatal) {
                    lastError = e.message ?: "Server error"
                    keepPartial = false
                    break
                } catch (e: IOException) {
                    // Pausing or cancelling aborts the request; that is not a connection error
                    if (Store.isPaused(ep) || Store.isCancelled(ep)) continue
                    val msg = e.message ?: "Network error"
                    Log.e(TAG, "Download attempt ${attempt + 1} failed: $msg")
                    if (msg.contains("ENOSPC") || msg.contains("No space left")) {
                        lastError = "Not enough storage space"
                        keepPartial = false
                        break
                    }
                    lastError = msg
                    attempt++
                    if (attempt < MAX_TRIES) {
                        showStatus(ep.title, "Connection lost, retrying ($attempt/$MAX_TRIES)\u2026", -1, ep)
                        delay(minOf(2000L * attempt, 10_000L))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Download crashed", e)
                    lastError = e.message ?: "Unexpected error"
                    keepPartial = false
                    break
                }
            }

            if (stopped) return

            if (ok) {
                try {
                    Store.complete(ep, tmp)
                    cancelNotif()
                    if (!Store.hasQueuedDownloads()) {
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Saving failed", e)
                    Store.fail(ep, "Couldn't save the file (${e.message})")
                    cancelNotif()
                }
            } else {
                if (!keepPartial) tmp.delete()
                val hint = if (keepPartial) ". Tap retry to resume." else ""
                Store.fail(ep, lastError + hint)
                if (!Store.hasQueuedDownloads()) {
                    cancelNotif()
                }
            }
        } finally {
            Store.inFlightUrl = null
        }
    }

    private suspend fun fetch(ep: Episode, tmp: File, onProgress: (Long, Long, Int) -> Unit) {
        val have = if (tmp.exists()) tmp.length() else 0L

        val rb = Request.Builder()
            .url(ep.audioUrl)
            .header("User-Agent", UA)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
        if (have > 0) rb.header("Range", "bytes=$have-")

        val call = client.newCall(rb.build())
        activeCall = call
        activeCallUrl = ep.audioUrl

        try {
            call.execute().use { resp ->
                if (resp.code == 416 && have > 0) {
                    val contentRange = resp.header("Content-Range")
                    val expectedTotal = contentRange?.substringAfterLast("/")?.toLongOrNull() ?: -1L
                    if (expectedTotal > 0L && have == expectedTotal) {
                        onProgress(have, expectedTotal, 100)
                        return
                    } else {
                        tmp.delete()
                        throw IOException("Range unsatisfiable (HTTP 416), restarting download")
                    }
                }

                if (!resp.isSuccessful) {
                    val c = resp.code
                    if (c in 400..499 && c != 408 && c != 429) {
                        throw Fatal("The server refused the download (HTTP $c)")
                    }
                    throw IOException("Server error HTTP $c")
                }

                val type = resp.header("Content-Type")?.lowercase() ?: ""
                if (type.startsWith("text/html")) {
                    throw Fatal("That link isn't an audio file")
                }

                val body = resp.body ?: throw IOException("Empty response")
                val resumed = resp.code == 206 && have > 0
                val start = if (resumed) have else 0L
                val len = body.contentLength()
                val total = if (len > 0) start + len else -1L
                var done = start
                Store.setByteProgress(ep, done, total)

                var lastUiMs = 0L
                FileOutputStream(tmp, resumed).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (stopped || Store.isCancelled(ep)) throw Cancelled()
                            if (Store.isPaused(ep)) throw Paused()

                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val isComplete = total > 0 && done >= total
                            val p = if (total > 0) {
                                if (isComplete) 1f else (done.toFloat() / total).coerceIn(0f, 0.99f)
                            } else -1f
                            val nowUi = System.currentTimeMillis()
                            if (isComplete || nowUi - lastUiMs >= 300L) {
                                lastUiMs = nowUi
                                Store.setProgress(ep, p)
                                Store.setByteProgress(ep, done, total)
                            }
                            val pct = if (total > 0) {
                                if (isComplete) 100 else ((done * 100L) / total).toInt().coerceIn(0, 99)
                            } else -1
                            onProgress(done, total, pct)
                        }
                    }
                }

                if (total > 0 && done < total) {
                    throw IOException("Connection interrupted at ${(done * 100L / total).toInt()}%")
                }
                if (total > 0) {
                    onProgress(total, total, 100)
                }
            }
        } finally {
            if (activeCall === call) {
                activeCall = null
                activeCallUrl = null
            }
        }
    }

    private fun cancelNotif() {
        try {
            getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        } catch (_: Exception) {
        }
    }

    private fun showStatus(title: String, text: String, pct: Int, currentEp: Episode? = null) {
        if (currentEp == null) return
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotif(title, text, pct, currentEp))
    }

    private fun buildNotif(title: String, text: String, pct: Int, currentEp: Episode? = null): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_podcast)
            .setContentTitle(if (title.isEmpty()) "Downloading podcast" else title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(currentEp != null)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (pct in 0..100) b.setProgress(100, pct, false) else b.setProgress(0, 0, currentEp != null)

        if (currentEp != null) {
            val isPaused = Store.isPaused(currentEp)
            val pauseIntent = Intent(this, DownloadService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
                putExtra("url", currentEp.audioUrl)
            }
            val pausePi = PendingIntent.getService(
                this, 2, pauseIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(
                if (isPaused) R.drawable.ic_widget_play else R.drawable.ic_widget_pause,
                if (isPaused) "Resume" else "Pause",
                pausePi
            )

            val cancelIntent = Intent(this, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra("url", currentEp.audioUrl)
            }
            val cancelPi = PendingIntent.getService(
                this, 3, cancelIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPi
            )
        }

        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch != null) {
            b.setContentIntent(
                PendingIntent.getActivity(
                    this, 1, launch,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        return b.build()
    }
}