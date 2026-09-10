package dev.taylorgibson.nfcmusic.net

import dev.taylorgibson.nfcmusic.data.AppSettings
import dev.taylorgibson.nfcmusic.model.MusicLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

data class StreamItemInfo(
    val name: String,
    val byline: String,
    val imageUrl: String?,
)

/**
 * Best-effort display metadata (name, byline, cover art) for a streaming link.
 * Playback never depends on this — every failure returns null and the UI shows
 * a generic card instead. Sources:
 *  - Spotify: Web API (needs the user's client credentials)
 *  - Deezer: public API, no auth
 *  - Apple Music: iTunes Lookup API, no auth (playlists unsupported)
 *  - Tidal: oEmbed endpoint, no auth
 */
object MetadataResolver {

    suspend fun resolve(link: MusicLink.Streaming, settings: AppSettings): StreamItemInfo? =
        withContext(Dispatchers.IO) {
            try {
                when (link.service) {
                    MusicLink.Service.SPOTIFY ->
                        if (settings.hasSpotifyCreds) {
                            SpotifyApi(settings.spotifyClientId, settings.spotifyClientSecret)
                                .fetchInfo(link.type, link.id)
                        } else null
                    MusicLink.Service.DEEZER -> deezer(link)
                    MusicLink.Service.APPLE_MUSIC -> appleMusic(link)
                    MusicLink.Service.TIDAL -> tidalOEmbed(link)
                }
            } catch (_: Exception) {
                null
            }
        }

    // ---- Deezer (https://api.deezer.com, no auth) ---------------------------

    private fun deezer(link: MusicLink.Streaming): StreamItemInfo? {
        val json = getJson("https://api.deezer.com/${link.type.segment}/${link.id}")
        return when (link.type) {
            MusicLink.MediaType.ALBUM -> StreamItemInfo(
                name = json.optString("title"),
                byline = json.optJSONObject("artist")?.optString("name") ?: "",
                imageUrl = json.optString("cover_xl").takeIf { it.isNotBlank() },
            )
            MusicLink.MediaType.PLAYLIST -> StreamItemInfo(
                name = json.optString("title"),
                byline = json.optJSONObject("creator")?.optString("name")
                    ?.takeIf { it.isNotBlank() }?.let { "Playlist · $it" } ?: "Playlist",
                imageUrl = json.optString("picture_xl").takeIf { it.isNotBlank() },
            )
            MusicLink.MediaType.TRACK -> StreamItemInfo(
                name = json.optString("title"),
                byline = json.optJSONObject("artist")?.optString("name") ?: "",
                imageUrl = json.optJSONObject("album")?.optString("cover_xl")
                    ?.takeIf { it.isNotBlank() },
            )
        }
    }

    // ---- Apple Music (iTunes Lookup API, no auth) ----------------------------

    private fun appleMusic(link: MusicLink.Streaming): StreamItemInfo? {
        // The lookup API has no playlist support.
        if (link.type == MusicLink.MediaType.PLAYLIST) return null

        val json = getJson("https://itunes.apple.com/lookup?id=${link.id}")
        val result = json.optJSONArray("results")?.optJSONObject(0) ?: return null
        val art = result.optString("artworkUrl100")
            .takeIf { it.isNotBlank() }
            ?.replace("100x100", "600x600")
        return when (link.type) {
            MusicLink.MediaType.ALBUM -> StreamItemInfo(
                name = result.optString("collectionName"),
                byline = result.optString("artistName"),
                imageUrl = art,
            )
            else -> StreamItemInfo(
                name = result.optString("trackName"),
                byline = result.optString("artistName"),
                imageUrl = art,
            )
        }
    }

    // ---- Tidal (oEmbed, no auth) ----------------------------------------------

    private fun tidalOEmbed(link: MusicLink.Streaming): StreamItemInfo? {
        val target = URLEncoder.encode(
            "https://tidal.com/browse/${link.type.segment}/${link.id}", "UTF-8"
        )
        val json = getJson("https://oembed.tidal.com/?url=$target")
        val title = json.optString("title").takeIf { it.isNotBlank() } ?: return null
        return StreamItemInfo(
            name = title,
            byline = json.optString("author_name"),
            imageUrl = json.optString("thumbnail_url").takeIf { it.isNotBlank() },
        )
    }

    // ---- shared -----------------------------------------------------------------

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
            JSONObject(body)
        }
    }
}
