package com.example.carassistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.sdk.android.auth.AccountsQueryParameters.CLIENT_ID
import com.spotify.sdk.android.auth.AccountsQueryParameters.REDIRECT_URI
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Enhanced Spotify Remote Manager with song search functionality
 */
class SpotifyRemoteManager(
    private val context: Context,
    private val clientId: String,
    private val redirectUri: String
) {
    private var spotifyAppRemote: SpotifyAppRemote? = null
    private var connectionListener: ((SpotifyAppRemote) -> Unit)? = null
    private var errorListener: ((Throwable) -> Unit)? = null
    private val REQUEST_CODE = 1337
    private var accessToken: String? = null
    private var onConnected: (() -> Unit)? = null
    private var onError: ((Throwable) -> Unit)? = null

    // NEW: HTTP client for Spotify Web API calls
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val TAG = "SpotifyRemoteManager"
        private const val SPOTIFY_API_BASE = "https://api.spotify.com/v1"
    }

    /** Start Spotify login flow */
    fun login(onConnected: () -> Unit, onError: (Throwable) -> Unit) {
        this.onConnected = onConnected
        this.onError = onError

        val request = AuthorizationRequest.Builder(
            clientId,
            AuthorizationResponse.Type.TOKEN,
            redirectUri
        )
            .setScopes(arrayOf("streaming"))
            .build()

        AuthorizationClient.openLoginActivity(context as Activity?, REQUEST_CODE, request)
        Log.d(TAG, "Login started")
    }

    /** Handle Spotify login result from MainActivity */
    fun handleActivityResult(requestCode: Int, resultCode: Int, intent: Intent?) {
        if (requestCode != REQUEST_CODE) return

        val response = AuthorizationClient.getResponse(resultCode, intent)
        when (response.type) {
            AuthorizationResponse.Type.TOKEN -> {
                accessToken = response.accessToken
                Log.d(TAG, "Access Token obtained: ${accessToken?.take(10)}...")

                accessToken?.let {
                    connect(it, onConnected, onError ?: {})
                } ?: run {
                    Log.e(TAG, "Access token is null — possible redirect URI mismatch")
                    onError?.invoke(Exception("Access token is null"))
                }
            }
            AuthorizationResponse.Type.ERROR -> {
                Log.e(TAG, "Auth Error: ${response.error}")
                onError?.invoke(Exception(response.error))
            }
            else -> Log.d(TAG, "Login canceled or unknown response")
        }
    }

    private fun connect(
        accessToken: String,
        onConnected: (() -> Unit)?,
        onError: (Throwable) -> Unit
    ) {
        val connectionParams = ConnectionParams.Builder(clientId)
            .setRedirectUri(redirectUri)
            .showAuthView(true)
            .build()

        SpotifyAppRemote.connect(context, connectionParams, object : Connector.ConnectionListener {
            override fun onConnected(remote: SpotifyAppRemote) {
                spotifyAppRemote = remote
                Log.d(TAG, "Connected successfully!")
                onConnected?.invoke()
            }

            override fun onFailure(throwable: Throwable) {
                Log.e(TAG, "Failed to connect", throwable)

                if (throwable is com.spotify.android.appremote.api.error.UserNotAuthorizedException) {
                    Log.e(TAG, "User not authorized. Make sure user completed Spotify auth flow and approved your app.")
                }

                onError(throwable)
            }
        })
    }

    // ========== EXISTING PLAYBACK CONTROLS ==========

    fun disconnect() {
        spotifyAppRemote?.let {
            SpotifyAppRemote.disconnect(it)
        }
        spotifyAppRemote = null
    }

    fun playTrack(uri: String) {
        Log.d(TAG, "Playing track: $uri")
        spotifyAppRemote?.playerApi?.play(uri)
            ?.setResultCallback {
                Log.d(TAG, "Track started successfully")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to play track", error)
            }
    }

    fun pause() {
        spotifyAppRemote?.playerApi?.pause()
            ?.setResultCallback {
                Log.d(TAG, "Playback paused")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to pause", error)
            }
    }

    fun resume() {
        spotifyAppRemote?.playerApi?.resume()
            ?.setResultCallback {
                Log.d(TAG, "Playback resumed")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to resume", error)
            }
    }

    fun skipNext() {
        spotifyAppRemote?.playerApi?.skipNext()
            ?.setResultCallback {
                Log.d(TAG, "Skipped to next track")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to skip next", error)
            }
    }

    fun skipPrevious() {
        spotifyAppRemote?.playerApi?.skipPrevious()
            ?.setResultCallback {
                Log.d(TAG, "Skipped to previous track")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to skip previous", error)
            }
    }

    fun seekTo(positionMs: Long) {
        spotifyAppRemote?.playerApi?.seekTo(positionMs)
            ?.setResultCallback {
                Log.d(TAG, "Seeked to position: ${positionMs}ms")
            }
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to seek", error)
            }
    }

    fun getPlayerState(callback: (com.spotify.protocol.types.PlayerState) -> Unit) {
        spotifyAppRemote?.playerApi?.playerState
            ?.setResultCallback(callback)
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to get player state", error)
            }
    }

    fun subscribeToPlayerState(callback: (com.spotify.protocol.types.PlayerState) -> Unit) {
        spotifyAppRemote?.playerApi
            ?.subscribeToPlayerState()
            ?.setEventCallback(callback)
            ?.setErrorCallback { error ->
                Log.e(TAG, "Failed to subscribe to player state", error)
            }
    }

    fun isConnected(): Boolean {
        return spotifyAppRemote != null
    }

    // ========== NEW: SONG SEARCH FUNCTIONALITY ==========

    /**
     * Search for songs by name and optionally artist
     */
    suspend fun searchSong(
        songName: String,
        artistName: String? = null,
        limit: Int = 10
    ): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        val token = accessToken
        if (token == null) {
            Log.e(TAG, "No access token available for search")
            return@withContext emptyList<SpotifyTrack>()
        }

        try {
            // Build search query
            val query = if (artistName != null) {
                "track:\"$songName\" artist:\"$artistName\""
            } else {
                songName
            }

            val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
            val url = "$SPOTIFY_API_BASE/search?q=$encodedQuery&type=track&limit=$limit"

            Log.d(TAG, "Searching: $url")

            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $token")
                .build()

            val response = httpClient.newCall(request).execute()

            if (response.isSuccessful) {
                val responseBody = response.body?.string()
                if (responseBody != null) {
                    val results = parseSearchResults(responseBody)
                    Log.d(TAG, "Found ${results.size} tracks for '$songName'")
                    return@withContext results
                }
            } else {
                Log.e(TAG, "Search request failed: ${response.code} - ${response.body?.string()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching for song", e)
        }

        return@withContext emptyList<SpotifyTrack>()
    }

    private fun parseSearchResults(responseBody: String): List<SpotifyTrack> {
        return try {
            val json = JSONObject(responseBody)
            val tracks = json.getJSONObject("tracks")
            val items = tracks.getJSONArray("items")

            val results = mutableListOf<SpotifyTrack>()

            for (i in 0 until items.length()) {
                val track = items.getJSONObject(i)
                val artists = track.getJSONArray("artists")
                val artistNames = mutableListOf<String>()

                for (j in 0 until artists.length()) {
                    artistNames.add(artists.getJSONObject(j).getString("name"))
                }

                results.add(
                    SpotifyTrack(
                        uri = track.getString("uri"),
                        id = track.getString("id"),
                        name = track.getString("name"),
                        artists = artistNames,
                        album = track.getJSONObject("album").getString("name"),
                        durationMs = track.getInt("duration_ms"),
                        popularity = track.getInt("popularity"),
                        previewUrl = track.optString("preview_url", null)
                    )
                )
            }

            results
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing search results", e)
            emptyList()
        }
    }

    /**
     * Search for a song and play the best match
     */
    suspend fun playTrackByName(
        songName: String,
        artistName: String? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        try {
            Log.d(TAG, "Searching for song: '$songName' by ${artistName ?: "any artist"}")
            val searchResults = searchSong(songName, artistName, 5)

            if (searchResults.isEmpty()) {
                withContext(Dispatchers.Main) {
                    onResult(false, "Sorry, I couldn't find '$songName'")
                }
                return
            }

            // Play the first (most relevant) result
            val bestMatch = searchResults.first()
            Log.d(TAG, "Best match: ${bestMatch.name} by ${bestMatch.artists.joinToString(", ")}")

            withContext(Dispatchers.Main) {
                playTrack(bestMatch.uri)
                val message = "Playing ${bestMatch.name} by ${bestMatch.artists.joinToString(", ")}"
                onResult(true, message)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in playTrackByName", e)
            withContext(Dispatchers.Main) {
                onResult(false, "Sorry, there was an error searching for the song")
            }
        }
    }

    /**
     * Get multiple search options for a song
     */
    suspend fun getSongOptions(
        songName: String,
        artistName: String? = null,
        limit: Int = 5
    ): List<SpotifyTrack> {
        return searchSong(songName, artistName, limit)
    }

    /**
     * Play a song by searching with fuzzy matching
     */
    suspend fun playTrackFuzzy(
        query: String,
        onResult: (Boolean, String) -> Unit
    ) {
        // Simple fuzzy search - try different interpretations
        val cleanQuery = query.lowercase().trim()

        // Try exact search first
        var results = searchSong(cleanQuery, null, 3)

        // If no results, try removing common words
        if (results.isEmpty()) {
            val cleanedQuery = cleanQuery
                .replace("play ", "")
                .replace("put on ", "")
                .replace("start ", "")
                .replace("the ", "")
                .trim()

            if (cleanedQuery.isNotEmpty()) {
                results = searchSong(cleanedQuery, null, 3)
            }
        }

        if (results.isNotEmpty()) {
            val bestMatch = results.first()
            withContext(Dispatchers.Main) {
                playTrack(bestMatch.uri)
                onResult(true, "Playing ${bestMatch.name} by ${bestMatch.artists.joinToString(", ")}")
            }
        } else {
            withContext(Dispatchers.Main) {
                onResult(false, "Sorry, I couldn't find any songs matching '$query'")
            }
        }
    }
}

/**
 * Data class representing a Spotify track
 */
data class SpotifyTrack(
    val uri: String,
    val id: String,
    val name: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Int,
    val popularity: Int,
    val previewUrl: String?
) {
    fun getDisplayName(): String {
        return "$name by ${artists.joinToString(", ")}"
    }

    fun getArtistNames(): String {
        return artists.joinToString(", ")
    }

    fun getDurationString(): String {
        val minutes = durationMs / 60000
        val seconds = (durationMs % 60000) / 1000
        return String.format("%d:%02d", minutes, seconds)
    }
}