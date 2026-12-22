package com.shakeelbirmani.podcasthub.data

import kotlin.coroutines.cancellation.CancellationException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

data class Podcast(
    val collectionId: Long = 0,
    val collectionName: String? = null,
    val artistName: String? = null,
    val artworkUrl600: String? = null,
    val feedUrl: String? = null,
    val primaryGenreName: String? = null,
    val autoDownloadCount: Int = 0
)

data class SearchResponse(val results: List<Podcast> = emptyList())

interface ItunesApi {
    @GET("search")
    suspend fun search(
        @Query("term") term: String,
        @Query("media") media: String = "podcast",
        @Query("entity") entity: String = "podcast",
        @Query("explicit") explicit: String = "Yes",
        @Query("limit") limit: Int = 50
    ): SearchResponse
}

object Api {
    private val retrofit = Retrofit.Builder()
        .baseUrl("https://itunes.apple.com/")
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val itunes: ItunesApi = retrofit.create(ItunesApi::class.java)

    suspend fun searchPodcasts(term: String): Result<List<Podcast>> =
        try {
            Result.success(itunes.search(term).results.filter {
                !it.collectionName.isNullOrBlank() &&
                        !it.artworkUrl600.isNullOrBlank() &&
                        !it.feedUrl.isNullOrBlank()
            }.distinctBy { it.collectionId })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
}
