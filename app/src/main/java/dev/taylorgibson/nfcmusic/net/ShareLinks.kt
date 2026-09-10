package dev.taylorgibson.nfcmusic.net

import dev.taylorgibson.nfcmusic.model.MusicLink

/**
 * Builds the Sonos "share link" enqueue URIs and DIDL-Lite metadata for
 * streaming services, mirroring SoCo's sharelink.py exactly.
 *
 * This works for any service already linked to the Sonos household. The
 * service numbers are Sonos music-service tokens (service id * 256 + 7):
 * Spotify 2311 (or 3079 for "Spotify US" households), Tidal 44551,
 * Deezer 519, Apple Music 52231.
 */
object ShareLinks {

    data class Payload(val enqueueUri: String, val metadata: String)

    /**
     * Candidate service tokens, in the order to try them. Spotify households
     * use one of two tokens depending on region/account vintage, so playback
     * retries with the second if the first is rejected.
     */
    fun serviceNumbers(service: MusicLink.Service): List<Int> = when (service) {
        MusicLink.Service.SPOTIFY -> listOf(2311, 3079)
        MusicLink.Service.TIDAL -> listOf(44551)
        MusicLink.Service.DEEZER -> listOf(519)
        MusicLink.Service.APPLE_MUSIC -> listOf(52231)
    }

    fun payload(link: MusicLink.Streaming, title: String, serviceNumber: Int): Payload {
        val encoded = encode(link)
        val magic = magicFor(link)
        return Payload(
            enqueueUri = magic.prefix + encoded,
            metadata = didl(
                itemId = magic.key + encoded,
                title = title,
                upnpClass = magic.upnpClass,
                serviceNumber = serviceNumber,
            ),
        )
    }

    private data class Magic(val prefix: String, val key: String, val upnpClass: String)

    private fun magicFor(link: MusicLink.Streaming): Magic = when (link.type) {
        MusicLink.MediaType.ALBUM -> Magic(
            prefix = "x-rincon-cpcontainer:1004206c",
            key = "00040000",
            upnpClass = "object.container.album.musicAlbum",
        )
        MusicLink.MediaType.PLAYLIST -> Magic(
            prefix = "x-rincon-cpcontainer:1006206c",
            key = "1006206c",
            upnpClass = "object.container.playlistContainer",
        )
        MusicLink.MediaType.TRACK -> Magic(
            prefix = "",
            // Apple Music "songs" use a different key than other services' tracks.
            key = if (link.service == MusicLink.Service.APPLE_MUSIC) "10032020" else "00032020",
            upnpClass = "object.item.audioItem.musicTrack",
        )
    }

    /** Per-service ID encoding, matching SoCo's ShareClass.encode() rules. */
    private fun encode(link: MusicLink.Streaming): String {
        val segment = MusicLink.segmentFor(link)
        return when (link.service) {
            // spotify:album:x -> spotify%3aalbum%3ax
            MusicLink.Service.SPOTIFY -> "spotify%3a$segment%3a${link.id}"
            // tidal:album:x -> album%2fx
            MusicLink.Service.TIDAL -> "$segment%2f${link.id}"
            // deezer:album:x -> album-x
            MusicLink.Service.DEEZER -> "$segment-${link.id}"
            // apple song:x -> song%3ax
            MusicLink.Service.APPLE_MUSIC -> "$segment%3a${link.id}"
        }
    }

    private fun didl(itemId: String, title: String, upnpClass: String, serviceNumber: Int): String =
        buildString {
            append("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" ")
            append("xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" ")
            append("xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">")
            append("<item id=\"${xmlEscape(itemId)}\" parentID=\"-1\" restricted=\"true\">")
            append("<dc:title>${xmlEscape(title)}</dc:title>")
            append("<upnp:class>$upnpClass</upnp:class>")
            append("<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">")
            append("SA_RINCON${serviceNumber}_X_#Svc$serviceNumber-0-Token")
            append("</desc></item></DIDL-Lite>")
        }
}
