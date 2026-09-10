package dev.taylorgibson.nfcmusic.model

/**
 * A music reference read from (or written to) an NFC tag.
 *
 * Supported forms:
 *  - Canonical URIs: spotify:album:<id>, tidal:playlist:<id>, deezer:album:<id>,
 *    apple:song:<id> (any of album/playlist/track/song per service)
 *  - Share links: open.spotify.com, tidal.com / listen.tidal.com,
 *    deezer.com, music.apple.com
 *  - Plex: plex://<ratingKey> or any URL containing /library/metadata/<ratingKey>
 */
sealed class MusicLink {

    enum class Service(val label: String) {
        SPOTIFY("Spotify"),
        TIDAL("Tidal"),
        DEEZER("Deezer"),
        APPLE_MUSIC("Apple Music"),
    }

    enum class MediaType(val segment: String) {
        ALBUM("album"), PLAYLIST("playlist"), TRACK("track");
    }

    data class Streaming(
        val service: Service,
        val type: MediaType,
        val id: String,
    ) : MusicLink() {
        /** Compact form written onto tags, e.g. "tidal:album:123". */
        val canonicalUri: String
            get() = "${schemeFor(service)}:${segmentFor(this)}:$id"
    }

    data class Plex(val ratingKey: String) : MusicLink()

    companion object {

        fun schemeFor(service: Service): String = when (service) {
            Service.SPOTIFY -> "spotify"
            Service.TIDAL -> "tidal"
            Service.DEEZER -> "deezer"
            Service.APPLE_MUSIC -> "apple"
        }

        /** Apple Music calls its tracks "songs" and Sonos cares about the difference. */
        fun segmentFor(link: Streaming): String =
            if (link.service == Service.APPLE_MUSIC && link.type == MediaType.TRACK) "song"
            else link.type.segment

        fun parse(raw: String): MusicLink? {
            val text = raw.trim()

            // Canonical URIs (what this app writes to tags):
            // spotify:album:x / tidal:track:x / deezer:playlist:x / apple:song:x
            Regex("^(spotify|tidal|deezer|apple):(album|playlist|track|song):([A-Za-z0-9._-]+)$")
                .find(text)?.let { m ->
                    val service = when (m.groupValues[1]) {
                        "spotify" -> Service.SPOTIFY
                        "tidal" -> Service.TIDAL
                        "deezer" -> Service.DEEZER
                        else -> Service.APPLE_MUSIC
                    }
                    return Streaming(service, mediaType(m.groupValues[2]), m.groupValues[3])
                }

            // Spotify share links: https://open.spotify.com/[intl-xx/]album/<id>?si=...
            Regex("^https?://open\\.spotify\\.com/(?:intl-[a-z]{2}/)?(album|playlist|track)/([A-Za-z0-9]+)")
                .find(text)?.let { m ->
                    return Streaming(Service.SPOTIFY, mediaType(m.groupValues[1]), m.groupValues[2])
                }

            // Tidal: https://tidal.com/browse/album/123, https://listen.tidal.com/playlist/<uuid>
            Regex("^https?://(?:listen\\.|www\\.)?tidal\\.com/(?:browse/)?(album|playlist|track)/([A-Za-z0-9-]+)")
                .find(text)?.let { m ->
                    return Streaming(Service.TIDAL, mediaType(m.groupValues[1]), m.groupValues[2])
                }

            // Deezer: https://www.deezer.com/en/album/123 (locale segment optional)
            Regex("^https?://(?:www\\.)?deezer\\.com/(?:[a-z]{2}/)?(album|playlist|track)/(\\d+)")
                .find(text)?.let { m ->
                    return Streaming(Service.DEEZER, mediaType(m.groupValues[1]), m.groupValues[2])
                }

            // Apple Music. Order matters: a song link is an album link plus ?i=<songId>.
            Regex("^https?://music\\.apple\\.com/\\w+/album/[^/]+/\\d+\\?i=(\\d+)")
                .find(text)?.let { m ->
                    return Streaming(Service.APPLE_MUSIC, MediaType.TRACK, m.groupValues[1])
                }
            Regex("^https?://music\\.apple\\.com/\\w+/song/(?:[^/]+/)?(\\d+)")
                .find(text)?.let { m ->
                    return Streaming(Service.APPLE_MUSIC, MediaType.TRACK, m.groupValues[1])
                }
            Regex("^https?://music\\.apple\\.com/\\w+/album/[^/]+/(\\d+)")
                .find(text)?.let { m ->
                    return Streaming(Service.APPLE_MUSIC, MediaType.ALBUM, m.groupValues[1])
                }
            Regex("^https?://music\\.apple\\.com/\\w+/playlist/[^/]+/(pl\\.[A-Za-z0-9-]+)")
                .find(text)?.let { m ->
                    return Streaming(Service.APPLE_MUSIC, MediaType.PLAYLIST, m.groupValues[1])
                }

            // Plex
            Regex("^plex://(\\d+)$").find(text)?.let { m ->
                return Plex(m.groupValues[1])
            }
            Regex("/library/metadata/(\\d+)").find(text)?.let { m ->
                return Plex(m.groupValues[1])
            }
            Regex("library%2Fmetadata%2F(\\d+)").find(text)?.let { m ->
                return Plex(m.groupValues[1])
            }

            return null
        }

        private fun mediaType(segment: String): MediaType = when (segment) {
            "album" -> MediaType.ALBUM
            "playlist" -> MediaType.PLAYLIST
            else -> MediaType.TRACK  // "track" and "song"
        }
    }
}
