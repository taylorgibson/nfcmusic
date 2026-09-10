package dev.taylorgibson.nfcmusic.playback

import dev.taylorgibson.nfcmusic.data.AppSettings
import dev.taylorgibson.nfcmusic.model.MusicLink
import dev.taylorgibson.nfcmusic.net.MetadataResolver
import dev.taylorgibson.nfcmusic.net.PlexApi
import dev.taylorgibson.nfcmusic.net.PlexTrack
import dev.taylorgibson.nfcmusic.net.ShareLinks
import dev.taylorgibson.nfcmusic.net.SonosClient
import dev.taylorgibson.nfcmusic.net.SonosException
import dev.taylorgibson.nfcmusic.net.xmlEscape
import java.io.IOException

/** What was loaded from a tag, for the "scanned" card in the UI. */
data class LoadedTag(
    val title: String,
    val byline: String,
    val artUrl: String?,
    val source: String,  // "Spotify" or "Plex"
)

/**
 * Turns a parsed [MusicLink] into actual Sonos playback:
 * clears the queue, enqueues the content, and starts playing.
 */
class PlaybackCoordinator(private val settings: AppSettings) {

    /** Cap on Plex tracks enqueued per tag; each track is one SOAP call. */
    private val maxPlexTracks = 150

    suspend fun play(link: MusicLink): LoadedTag {
        if (!settings.hasSpeaker) {
            throw IOException("No Sonos speaker selected — pick one in Settings")
        }
        val sonos = SonosClient(settings.speakerIp)
        ensureCoordinator(sonos)
        return when (link) {
            is MusicLink.Streaming -> playStreaming(sonos, link)
            is MusicLink.Plex -> playPlex(sonos, link)
        }
    }

    /**
     * The main speaker must be its group's coordinator to own a queue. If it is
     * currently grouped *under* another speaker, detach it first; speakers that
     * were grouped under it stay attached and play along.
     */
    private suspend fun ensureCoordinator(sonos: SonosClient) {
        try {
            val group = sonos.getZoneGroups().find { settings.speakerUid in it.memberUids }
            if (group != null && group.coordinatorUid != settings.speakerUid) {
                sonos.leaveGroup()
            }
        } catch (_: Exception) {
            // Best-effort; if topology can't be read, playback will surface any real error.
        }
    }

    private suspend fun playStreaming(sonos: SonosClient, link: MusicLink.Streaming): LoadedTag {
        // Metadata lookup is cosmetic; play even if it fails.
        val info = MetadataResolver.resolve(link, settings)
        val displayTitle = info?.name ?: link.type.segment.replaceFirstChar { it.uppercase() }

        runCatching { sonos.stop() }
        sonos.removeAllTracksFromQueue()

        // Some services have more than one possible Sonos account token
        // (notably Spotify vs "Spotify US"); try each until one is accepted.
        var lastError: SonosException? = null
        for (serviceNumber in ShareLinks.serviceNumbers(link.service)) {
            val payload = ShareLinks.payload(link, displayTitle, serviceNumber)
            try {
                sonos.addURIToQueue(payload.enqueueUri, payload.metadata)
                lastError = null
                break
            } catch (e: SonosException) {
                lastError = e
            }
        }
        lastError?.let {
            throw IOException(
                "${link.service.label} was rejected by the Sonos — is " +
                    "${link.service.label} linked to your Sonos system? (${it.message})"
            )
        }

        sonos.playQueue(settings.speakerUid, trackNumber = 1)

        return LoadedTag(
            title = info?.name ?: displayTitle,
            byline = info?.byline ?: "${link.service.label} ${link.type.segment}",
            artUrl = info?.imageUrl,
            source = link.service.label,
        )
    }

    private suspend fun playPlex(sonos: SonosClient, link: MusicLink.Plex): LoadedTag {
        if (!settings.hasPlex) {
            throw IOException("Plex server not configured — add URL and token in Settings")
        }
        val plex = PlexApi(settings.plexBaseUrl, settings.plexToken)
        val item = plex.fetchItem(link.ratingKey)
        if (item.tracks.isEmpty()) {
            throw IOException("\"${item.title}\" has no playable tracks")
        }
        val tracks = item.tracks.take(maxPlexTracks)

        runCatching { sonos.stop() }
        sonos.removeAllTracksFromQueue()

        // Enqueue the first track and start playback immediately so music
        // begins fast, then top up the rest of the queue.
        sonos.addURIToQueue(tracks.first().streamUrl, trackDidl(tracks.first()))
        sonos.playQueue(settings.speakerUid, trackNumber = 1)
        for (track in tracks.drop(1)) {
            sonos.addURIToQueue(track.streamUrl, trackDidl(track))
        }

        return LoadedTag(
            title = item.title,
            byline = item.byline,
            artUrl = item.artUrl,
            source = "Plex",
        )
    }

    private fun trackDidl(track: PlexTrack): String = buildString {
        append("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
        append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" ")
        append("xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">")
        append("<item id=\"-1\" parentID=\"-1\" restricted=\"true\">")
        append("<dc:title>${xmlEscape(track.title)}</dc:title>")
        append("<dc:creator>${xmlEscape(track.artist)}</dc:creator>")
        append("<upnp:album>${xmlEscape(track.album)}</upnp:album>")
        track.artUrl?.let {
            append("<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>")
        }
        append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
        // Sonos reports TrackDuration for HTTP streams from this attribute; without
        // it the now-playing UI has no track length to show.
        val duration = if (track.durationMs > 0) " duration=\"${sonosDuration(track.durationMs)}\"" else ""
        append("<res protocolInfo=\"http-get:*:${track.mimeType}:*\"$duration>${xmlEscape(track.streamUrl)}</res>")
        append("</item></DIDL-Lite>")
    }

    private fun sonosDuration(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }
}
