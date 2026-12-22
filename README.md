# Podcast Hub

A podcast player for Android, built with Kotlin and Jetpack Compose. Discover shows, follow your favourites and listen online or offline.

## Features

- **Discover:** search shows or hosts, browse top charts by country, or add any RSS feed
- **Library:** subscriptions, continue listening, new episodes and downloads
- **Player:** Up Next queue, chapters, sleep timer (with shake to extend), custom speed
- **Listening tools:** skip silence, volume boost, skip intro and outro, continuous playback
- **Offline:** downloads, auto-download for chosen shows, Wi-Fi only option, auto-delete played episodes
- **Updates:** background refresh and new episode notifications
- **Widgets:** play/pause and a larger player widget
- **Backup:** JSON backup and restore, OPML import and export

## Download

Get the APK from the [latest release](https://github.com/shakeelbirmani/Podcast_Hub/releases/latest). Requires Android 8.0 (API 26) or later.

## Build from source

You need Android Studio, JDK 17 and Android SDK 35.

```bash
git clone https://github.com/shakeelbirmani/Podcast_Hub.git
cd Podcast_Hub
./gradlew assembleDebug
```

On Windows, use `gradlew.bat assembleDebug`.

## Built with

Jetpack Compose (Material 3), Media3 ExoPlayer, WorkManager, Retrofit, OkHttp, Gson and Coil.

## Note

Show search and charts use Apple's public iTunes endpoints. This app is not affiliated with Apple. Podcasts and artwork belong to their respective owners.

## Author

Shakeel Ahmed Birmani
