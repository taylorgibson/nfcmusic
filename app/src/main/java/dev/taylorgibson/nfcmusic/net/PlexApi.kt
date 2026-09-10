package dev.taylorgibson.nfcmusic.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

data class PlexTrack(
    val title: String,
    val artist: String,
    val album: String,
    val streamUrl: String,
    val artUrl: String?,
    val mimeType: String,
    val durationMs: Long,
)

data class PlexItem(
    val title: String,
    val byline: String,
    val artUrl: String?,
    val tracks: List<PlexTrack>,
)

/**
 * Minimal Plex Media Server client. Resolves a library ratingKey (album,
 * playlist, artist, or track) into a display card plus a list of directly
 * streamable track URLs that a Sonos player can fetch over the LAN.
 */
class PlexApi(
    baseUrl: String,
    private val token: String,
) {
    private val base = baseUrl.removeSuffix("/")

    suspend fun fetchItem(ratingKey: String): PlexItem = withContext(Dispatchers.IO) {
        val meta = firstMetadata(get("/library/metadata/$ratingKey"))
            ?: throw IOException("Plex item $ratingKey not found")

        when (val type = meta.optString("type")) {
            "album" -> {
                val tracks = trackList(get("/library/metadata/$ratingKey/children"))
                PlexItem(
                    title = meta.optString("title"),
                    byline = meta.optString("parentTitle"),  // artist
                    artUrl = artUrl(meta),
                    tracks = tracks,
                )
            }
            "playlist" -> {
                val tracks = trackList(get("/playlists/$ratingKey/items"))
                PlexItem(
                    title = meta.optString("title"),
                    byline = "Playlist · ${meta.optInt("leafCount", tracks.size)} tracks",
                    artUrl = artUrl(meta, key = "composite"),
                    tracks = tracks,
                )
            }
            "artist" -> {
                val tracks = trackList(get("/library/metadata/$ratingKey/allLeaves"))
                PlexItem(
                    title = meta.optString("title"),
                    byline = "All tracks",
                    artUrl = artUrl(meta),
                    tracks = tracks,
                )
            }
            "track" -> {
                val track = parseTrack(meta)
                    ?: throw IOException("Plex track $ratingKey has no playable media")
                PlexItem(
                    title = track.title,
                    byline = track.artist,
                    artUrl = track.artUrl,
                    tracks = listOf(track),
                )
            }
            else -> throw IOException("Plex item type \"$type\" is not playable audio")
        }
    }

    // ---- internals ---------------------------------------------------------

    private fun get(path: String): JSONObject {
        val sep = if (path.contains("?")) "&" else "?"
        val request = Request.Builder()
            .url("$base$path${sep}X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}")
            .header("Accept", "application/json")
            .build()
        return Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw IOException("Plex request failed (HTTP ${response.code}) — check server URL/token")
            }
            JSONObject(body)
        }
    }

    private fun firstMetadata(json: JSONObject): JSONObject? =
        json.optJSONObject("MediaContainer")
            ?.optJSONArray("Metadata")
            ?.optJSONObject(0)

    private fun trackList(json: JSONObject): List<PlexTrack> {
        val items = json.optJSONObject("MediaContainer")?.optJSONArray("Metadata")
            ?: return emptyList()
        return (0 until items.length())
            .mapNotNull { items.optJSONObject(it) }
            .filter { it.optString("type") == "track" }
            .mapNotNull { parseTrack(it) }
    }

    private fun parseTrack(meta: JSONObject): PlexTrack? {
        val part = meta.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)
            ?: return null
        val partKey = part.optString("key").takeIf { it.isNotBlank() } ?: return null
        val container = part.optString("container").lowercase()

        return PlexTrack(
            title = meta.optString("title"),
            artist = meta.optString("grandparentTitle").ifBlank { meta.optString("originalTitle") },
            album = meta.optString("parentTitle"),
            streamUrl = "$base$partKey?X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}",
            artUrl = artUrl(meta),
            mimeType = mimeFor(container),
            durationMs = meta.optLong("duration", 0),
        )
    }

    private fun artUrl(meta: JSONObject, key: String = "thumb"): String? {
        val thumb = meta.optString(key).ifBlank { meta.optString("thumb") }
            .ifBlank { meta.optString("parentThumb") }
            .ifBlank { meta.optString("grandparentThumb") }
        if (thumb.isBlank()) return null
        return "$base$thumb?X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}"
    }

    private fun mimeFor(container: String): String = when (container) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a", "mp4", "aac", "alac" -> "audio/mp4"
        "ogg", "oga" -> "audio/ogg"
        "wav" -> "audio/wav"
        "aiff", "aif" -> "audio/aiff"
        else -> "audio/mpeg"
    }
}
