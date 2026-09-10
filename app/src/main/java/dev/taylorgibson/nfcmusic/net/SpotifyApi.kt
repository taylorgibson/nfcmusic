package dev.taylorgibson.nfcmusic.net

import android.util.Base64
import dev.taylorgibson.nfcmusic.model.MusicLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Minimal Spotify Web API client using the client-credentials flow.
 * Only used to fetch display metadata (names + cover art) for scanned tags;
 * playback itself goes through Sonos.
 */
class SpotifyApi(
    private val clientId: String,
    private val clientSecret: String,
) {
    private var token: String? = null
    private var tokenExpiresAt: Long = 0

    private suspend fun accessToken(): String = withContext(Dispatchers.IO) {
        val cached = token
        if (cached != null && System.currentTimeMillis() < tokenExpiresAt - 60_000) {
            return@withContext cached
        }
        val basic = Base64.encodeToString(
            "$clientId:$clientSecret".toByteArray(), Base64.NO_WRAP
        )
        val request = Request.Builder()
            .url("https://accounts.spotify.com/api/token")
            .header("Authorization", "Basic $basic")
            .post(FormBody.Builder().add("grant_type", "client_credentials").build())
            .build()
        Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw IOException("Spotify auth failed (HTTP ${response.code}) — check client ID/secret")
            }
            val json = JSONObject(body)
            val newToken = json.getString("access_token")
            token = newToken
            tokenExpiresAt = System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000
            newToken
        }
    }

    suspend fun fetchInfo(type: MusicLink.MediaType, id: String): StreamItemInfo =
        withContext(Dispatchers.IO) {
        val path = when (type) {
            MusicLink.MediaType.ALBUM -> "albums/$id"
            MusicLink.MediaType.PLAYLIST -> "playlists/$id?fields=name,images,owner(display_name)"
            MusicLink.MediaType.TRACK -> "tracks/$id"
        }
        val request = Request.Builder()
            .url("https://api.spotify.com/v1/$path")
            .header("Authorization", "Bearer ${accessToken()}")
            .build()
        Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw IOException("Spotify lookup failed (HTTP ${response.code})")
            }
            val json = JSONObject(body)
            when (type) {
                MusicLink.MediaType.ALBUM -> StreamItemInfo(
                    name = json.getString("name"),
                    byline = joinArtists(json),
                    imageUrl = firstImage(json),
                )
                MusicLink.MediaType.PLAYLIST -> StreamItemInfo(
                    name = json.getString("name"),
                    byline = json.optJSONObject("owner")?.optString("display_name")
                        ?.takeIf { it.isNotBlank() }?.let { "Playlist · $it" } ?: "Playlist",
                    imageUrl = firstImage(json),
                )
                MusicLink.MediaType.TRACK -> StreamItemInfo(
                    name = json.getString("name"),
                    byline = joinArtists(json),
                    imageUrl = json.optJSONObject("album")?.let { firstImage(it) },
                )
            }
        }
    }

    private fun joinArtists(json: JSONObject): String {
        val artists = json.optJSONArray("artists") ?: return ""
        return (0 until artists.length())
            .mapNotNull { artists.optJSONObject(it)?.optString("name") }
            .filter { it.isNotBlank() }
            .joinToString(", ")
    }

    private fun firstImage(json: JSONObject): String? =
        json.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
}
