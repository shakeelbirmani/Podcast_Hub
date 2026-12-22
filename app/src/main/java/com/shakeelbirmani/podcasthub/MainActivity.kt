package com.shakeelbirmani.podcasthub

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import com.shakeelbirmani.podcasthub.ui.ConfirmRemoveDialog
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.shakeelbirmani.podcasthub.data.EpisodeCheckReceiver
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.AppRoot
import com.shakeelbirmani.podcasthub.ui.theme.PodcastHubTheme

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_OPEN_PLAYER = "com.shakeelbirmani.podcasthub.OPEN_PLAYER"

        // AppRoot watches this and opens the full player
        var openPlayerRequest by mutableStateOf(false)

        fun openPlayerIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    // Called when the app is already open
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_OPEN_PLAYER) openPlayerRequest = true
    }

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Same instance AppRoot gets from viewModel(); used to pause UI polling when hidden
    private val pvm: PlayerViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        Store.retryAutoDownloads()
        pvm.setUiVisible(true)
    }

    override fun onStop() {
        pvm.setUiVisible(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        // Skip on rotation and when reopened from Recents
        if (savedInstanceState == null && intent?.action == ACTION_OPEN_PLAYER &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        ) {
            openPlayerRequest = true
        }
        EpisodeCheckReceiver.schedulePeriodic(this)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            PodcastHubTheme {
                AppRoot()
                ConfirmRemoveDialog()
            }
        }
    }
}