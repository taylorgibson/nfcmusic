package dev.taylorgibson.nfcmusic.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class SonosException(message: String) : IOException(message)

data class ZoneMember(
    val uid: String,
    val roomName: String,
    val ip: String,
    /** Bonded/hidden players (subs, surrounds, stereo-pair slaves). */
    val invisible: Boolean,
)

data class ZoneGroup(
    val coordinatorUid: String,
    val members: List<ZoneMember>,
) {
    val memberUids: Set<String> get() = members.map { it.uid }.toSet()
    val invisibleUids: Set<String> get() = members.filter { it.invisible }.map { it.uid }.toSet()

    /** Listenable rooms, coordinator first. */
    val visibleMembers: List<ZoneMember>
        get() = members.filter { !it.invisible }
            .sortedByDescending { it.uid == coordinatorUid }

    val displayName: String
        get() = visibleMembers.joinToString(" + ") { it.roomName }
}

data class QueueItem(
    /** 1-based position in the queue, usable with Seek TRACK_NR. */
    val number: Int,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtUri: String?,
)

data class PositionInfo(
    val trackNumber: Int,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtUri: String?,
    val positionSec: Int,
    val durationSec: Int,
    val trackUri: String?,
) {
    /** Human-readable music source derived from the playing track's URI. */
    val source: String?
        get() {
            val uri = trackUri ?: return null
            if (uri.startsWith("x-sonos-spotify")) return "Spotify"
            if (uri.contains("X-Plex-Token") || uri.contains(":32400/")) return "Plex"
            // Sonos music-service id embedded in streaming URIs.
            when (Regex("[?&]sid=(\\d+)").find(uri)?.groupValues?.get(1)) {
                "9", "12" -> return "Spotify"
                "174" -> return "Tidal"
                "2" -> return "Deezer"
                "204" -> return "Apple Music"
            }
            return when {
                uri.startsWith("x-rincon-mp3radio") -> "Radio"
                uri.startsWith("http") -> "Stream"
                else -> null
            }
        }
}

/**
 * Controls a single Sonos player over local UPnP/SOAP (port 1400).
 */
class SonosClient(private val ip: String) {

    private val avTransport = Service(
        "/MediaRenderer/AVTransport/Control",
        "urn:schemas-upnp-org:service:AVTransport:1",
    )
    private val renderingControl = Service(
        "/MediaRenderer/RenderingControl/Control",
        "urn:schemas-upnp-org:service:RenderingControl:1",
    )
    private val groupRenderingControl = Service(
        "/MediaRenderer/GroupRenderingControl/Control",
        "urn:schemas-upnp-org:service:GroupRenderingControl:1",
    )
    private val zoneGroupTopology = Service(
        "/ZoneGroupTopology/Control",
        "urn:schemas-upnp-org:service:ZoneGroupTopology:1",
    )
    private val contentDirectory = Service(
        "/MediaServer/ContentDirectory/Control",
        "urn:schemas-upnp-org:service:ContentDirectory:1",
    )

    private data class Service(val path: String, val urn: String)

    // ---- Transport -------------------------------------------------------

    suspend fun setAVTransportURI(uri: String, metadata: String = "") {
        soap(avTransport, "SetAVTransportURI", listOf(
            "InstanceID" to "0",
            "CurrentURI" to uri,
            "CurrentURIMetaData" to metadata,
        ))
    }

    suspend fun play() = soapUnit(avTransport, "Play", listOf("InstanceID" to "0", "Speed" to "1"))
    suspend fun pause() = soapUnit(avTransport, "Pause", listOf("InstanceID" to "0"))
    suspend fun stop() = soapUnit(avTransport, "Stop", listOf("InstanceID" to "0"))
    suspend fun next() = soapUnit(avTransport, "Next", listOf("InstanceID" to "0"))
    suspend fun previous() = soapUnit(avTransport, "Previous", listOf("InstanceID" to "0"))

    /** NORMAL, REPEAT_ONE, REPEAT_ALL, or the SHUFFLE_* variants. */
    suspend fun getPlayMode(): String {
        val response = soap(avTransport, "GetTransportSettings", listOf("InstanceID" to "0"))
        return extractTag(response, "PlayMode") ?: "NORMAL"
    }

    suspend fun setPlayMode(mode: String) {
        soap(avTransport, "SetPlayMode", listOf(
            "InstanceID" to "0",
            "NewPlayMode" to mode,
        ))
    }

    suspend fun seekToTrack(trackNumber: Int) {
        soap(avTransport, "Seek", listOf(
            "InstanceID" to "0",
            "Unit" to "TRACK_NR",
            "Target" to trackNumber.toString(),
        ))
    }

    /** Seek within the current track to [seconds] from its start. */
    suspend fun seekToPosition(seconds: Int) {
        soap(avTransport, "Seek", listOf(
            "InstanceID" to "0",
            "Unit" to "REL_TIME",
            "Target" to formatHms(seconds.coerceAtLeast(0)),
        ))
    }

    // ---- Queue -----------------------------------------------------------

    suspend fun removeAllTracksFromQueue() =
        soapUnit(avTransport, "RemoveAllTracksFromQueue", listOf("InstanceID" to "0"))

    /** Returns the queue position (1-based) the item landed at. */
    suspend fun addURIToQueue(uri: String, metadata: String): Int {
        val response = soap(avTransport, "AddURIToQueue", listOf(
            "InstanceID" to "0",
            "EnqueuedURI" to uri,
            "EnqueuedURIMetaData" to metadata,
            "DesiredFirstTrackNumberEnqueued" to "0",
            "EnqueueAsNext" to "0",
        ))
        return extractTag(response, "FirstTrackNumberEnqueued")?.toIntOrNull() ?: 1
    }

    /** Point the player at its own queue and start playing from [trackNumber]. */
    suspend fun playQueue(playerUid: String, trackNumber: Int = 1) {
        setAVTransportURI("x-rincon-queue:$playerUid#0")
        try {
            seekToTrack(trackNumber)
        } catch (_: Exception) {
            // Seek can fail transiently while the queue is still materializing; play anyway.
        }
        play()
    }

    /** The player's current queue, in play order. */
    suspend fun getQueue(maxItems: Int = 500): List<QueueItem> {
        val response = soap(contentDirectory, "Browse", listOf(
            "ObjectID" to "Q:0",
            "BrowseFlag" to "BrowseDirectChildren",
            "Filter" to "dc:title,dc:creator,upnp:album,upnp:albumArtURI",
            "StartingIndex" to "0",
            "RequestedCount" to maxItems.toString(),
            "SortCriteria" to "",
        ))
        val didl = extractTag(response, "Result")?.let { xmlUnescape(it) } ?: return emptyList()
        return Regex("<item[^>]*>((?s).*?)</item>").findAll(didl)
            .mapIndexed { index, match ->
                val item = match.groupValues[1]
                val artRaw = didlValue(item, "upnp:albumArtURI")
                QueueItem(
                    number = index + 1,
                    title = didlValue(item, "dc:title") ?: "",
                    artist = didlValue(item, "dc:creator") ?: "",
                    album = didlValue(item, "upnp:album") ?: "",
                    albumArtUri = artRaw?.let { if (it.startsWith("/")) "http://$ip:1400$it" else it },
                )
            }
            .toList()
    }

    // ---- Grouping --------------------------------------------------------

    /** Make this player start mirroring [coordinatorUid]'s group. */
    suspend fun joinGroup(coordinatorUid: String) {
        setAVTransportURI("x-rincon:$coordinatorUid")
    }

    /** Detach this player from whatever group it is in. */
    suspend fun leaveGroup() =
        soapUnit(avTransport, "BecomeCoordinatorOfStandaloneGroup", listOf("InstanceID" to "0"))

    /** Current household topology; any player can answer for the whole system. */
    suspend fun getZoneGroups(): List<ZoneGroup> {
        val response = soap(zoneGroupTopology, "GetZoneGroupState", emptyList())
        val state = extractTag(response, "ZoneGroupState")?.let { xmlUnescape(it) }
            ?: return emptyList()
        return Regex("<ZoneGroup Coordinator=\"([^\"]+)\"[^>]*>((?s).*?)</ZoneGroup>")
            .findAll(state)
            .map { group ->
                val members = Regex("<(ZoneGroupMember|Satellite)\\s+([^>]*?)/?>")
                    .findAll(group.groupValues[2])
                    .mapNotNull { member ->
                        val tag = member.groupValues[1]
                        val attrs = member.groupValues[2]
                        fun attr(name: String) =
                            Regex("$name=\"([^\"]*)\"").find(attrs)?.groupValues?.get(1)
                        val uuid = attr("UUID") ?: return@mapNotNull null
                        ZoneMember(
                            uid = uuid,
                            roomName = attr("ZoneName")?.let { xmlUnescape(it) } ?: "Unknown",
                            ip = attr("Location")
                                ?.let { Regex("https?://([^:/]+)").find(it)?.groupValues?.get(1) }
                                ?: "",
                            // Satellites (surrounds etc.) are never directly addressable.
                            invisible = tag == "Satellite" || attr("Invisible") == "1",
                        )
                    }
                    .toList()
                ZoneGroup(group.groupValues[1], members)
            }
            .toList()
    }

    // ---- Status ----------------------------------------------------------

    /** One of PLAYING, PAUSED_PLAYBACK, STOPPED, TRANSITIONING. */
    suspend fun getTransportState(): String {
        val response = soap(avTransport, "GetTransportInfo", listOf("InstanceID" to "0"))
        return extractTag(response, "CurrentTransportState") ?: "STOPPED"
    }

    suspend fun getPositionInfo(): PositionInfo? {
        val response = soap(avTransport, "GetPositionInfo", listOf("InstanceID" to "0"))
        val trackUri = extractTag(response, "TrackURI")?.let { xmlUnescape(it).trim() }
            ?.takeIf { it.isNotBlank() && it != "NOT_IMPLEMENTED" }

        val metadataRaw = extractTag(response, "TrackMetaData")
        if (metadataRaw.isNullOrBlank() || metadataRaw == "NOT_IMPLEMENTED") {
            // A grouped (slaved) member reports no metadata — only an
            // "x-rincon:<coordinator>" URI. Keep that so callers can follow it to
            // the coordinator; null would discard the only useful field.
            return trackUri?.let {
                PositionInfo(
                    trackNumber = 0,
                    title = "",
                    artist = "",
                    album = "",
                    albumArtUri = null,
                    positionSec = 0,
                    durationSec = 0,
                    trackUri = it,
                )
            }
        }
        val didl = xmlUnescape(metadataRaw)

        val artRaw = didlValue(didl, "upnp:albumArtURI")
        val art = artRaw?.let { if (it.startsWith("/")) "http://$ip:1400$it" else it }

        return PositionInfo(
            trackNumber = extractTag(response, "Track")?.toIntOrNull() ?: 0,
            title = didlValue(didl, "dc:title") ?: "",
            artist = didlValue(didl, "dc:creator") ?: "",
            album = didlValue(didl, "upnp:album") ?: "",
            albumArtUri = art,
            positionSec = parseHms(extractTag(response, "RelTime")),
            durationSec = parseHms(extractTag(response, "TrackDuration")),
            trackUri = trackUri,
        )
    }

    // ---- Volume ----------------------------------------------------------

    suspend fun getVolume(): Int {
        val response = soap(renderingControl, "GetVolume", listOf(
            "InstanceID" to "0", "Channel" to "Master",
        ))
        return extractTag(response, "CurrentVolume")?.toIntOrNull() ?: 0
    }

    suspend fun setVolume(volume: Int) {
        soap(renderingControl, "SetVolume", listOf(
            "InstanceID" to "0",
            "Channel" to "Master",
            "DesiredVolume" to volume.coerceIn(0, 100).toString(),
        ))
    }

    /** Group-wide volume; only valid on a group's coordinator. */
    suspend fun getGroupVolume(): Int {
        val response = soap(groupRenderingControl, "GetGroupVolume", listOf("InstanceID" to "0"))
        return extractTag(response, "CurrentVolume")?.toIntOrNull() ?: 0
    }

    suspend fun setGroupVolume(volume: Int) {
        soap(groupRenderingControl, "SetGroupVolume", listOf(
            "InstanceID" to "0",
            "DesiredVolume" to volume.coerceIn(0, 100).toString(),
        ))
    }

    // ---- SOAP plumbing ----------------------------------------------------

    private suspend fun soapUnit(service: Service, action: String, args: List<Pair<String, String>>) {
        soap(service, action, args)
    }

    private suspend fun soap(
        service: Service,
        action: String,
        args: List<Pair<String, String>>,
    ): String = withContext(Dispatchers.IO) {
        val argsXml = args.joinToString("") { (name, value) ->
            "<$name>${xmlEscape(value)}</$name>"
        }
        val envelope = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:$action xmlns:u="${service.urn}">$argsXml</u:$action>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val request = Request.Builder()
            .url("http://$ip:1400${service.path}")
            .header("SOAPACTION", "\"${service.urn}#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()

        Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                val code = Regex("<errorCode>(\\d+)</errorCode>").find(body)?.groupValues?.get(1)
                throw SonosException(
                    "Sonos rejected $action" + (code?.let { " (UPnP error $it)" } ?: " (HTTP ${response.code})")
                )
            }
            body
        }
    }

    /** Extracts the text content of the first <tag>...</tag> in a SOAP response. */
    private fun extractTag(xml: String, tag: String): String? =
        Regex("<$tag(?:\\s[^>]*)?>((?s).*?)</$tag>").find(xml)?.groupValues?.get(1)

    /** Extracts a value from already-unescaped DIDL-Lite metadata. */
    private fun didlValue(didl: String, tag: String): String? =
        extractTag(didl, tag)?.let { xmlUnescape(it).trim() }?.takeIf { it.isNotBlank() }

    private fun parseHms(value: String?): Int {
        if (value.isNullOrBlank() || value == "NOT_IMPLEMENTED") return 0
        val parts = value.split(":").mapNotNull { it.toDoubleOrNull() }
        if (parts.isEmpty()) return 0
        return parts.reversed()
            .mapIndexed { i, v -> v * intArrayOf(1, 60, 3600).getOrElse(i) { 0 } }
            .sum().toInt()
    }

    private fun formatHms(seconds: Int): String =
        "%d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
}
