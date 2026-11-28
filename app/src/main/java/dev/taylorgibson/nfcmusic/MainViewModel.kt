package dev.taylorgibson.nfcmusic

import android.app.Application
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.taylorgibson.nfcmusic.data.AppSettings
import dev.taylorgibson.nfcmusic.data.SettingsStore
import dev.taylorgibson.nfcmusic.model.MusicLink
import dev.taylorgibson.nfcmusic.net.PositionInfo
import dev.taylorgibson.nfcmusic.net.QueueItem
import dev.taylorgibson.nfcmusic.net.SonosClient
import dev.taylorgibson.nfcmusic.net.SonosDevice
import dev.taylorgibson.nfcmusic.net.SonosDiscovery
import dev.taylorgibson.nfcmusic.net.UrlSafety
import dev.taylorgibson.nfcmusic.net.ZoneGroup
import dev.taylorgibson.nfcmusic.net.ZoneMember
import dev.taylorgibson.nfcmusic.playback.PlaybackCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { NOW_PLAYING, WRITE_TAG, SETTINGS }

/** A grouped member's transport URI: "x-rincon:RINCON_xxxxxxxxxxxx01400". */
private val GROUPED_MEMBER_URI = Regex("^x-rincon:(RINCON_[A-Za-z0-9]+)")

data class NowPlayingState(
    val position: PositionInfo? = null,
    val transportState: String = "STOPPED",
    // Optimistic default so the "offline" badge doesn't flash during app startup.
    val reachable: Boolean = true,
    /** When this snapshot was fetched; lets the UI extrapolate between polls. */
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    val isPlaying: Boolean get() = transportState == "PLAYING" || transportState == "TRANSITIONING"
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SettingsStore(app)

    val settings: StateFlow<AppSettings> = store.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    // ---- UI state ----------------------------------------------------------

    var currentScreen by mutableStateOf(Screen.NOW_PLAYING)

    var nowPlaying by mutableStateOf(NowPlayingState())
        private set

    var volume by mutableStateOf(25)
        private set

    var busyMessage by mutableStateOf<String?>(null)
        private set

    /** Transient status/error messages surfaced as a snackbar. */
    val statusMessages = MutableStateFlow<String?>(null)

    var speakers by mutableStateOf<List<SonosDevice>>(emptyList())
        private set

    var discovering by mutableStateOf(false)
        private set

    // Grouping state, all derived from the household topology: every group in the
    // Sonos system (however it was created), plus the main speaker's membership.
    var zoneGroups by mutableStateOf<List<ZoneGroup>>(emptyList())
        private set
    var groupUids by mutableStateOf<Set<String>>(emptySet())
        private set
    var invisibleUids by mutableStateOf<Set<String>>(emptySet())
        private set
    var groupWorking by mutableStateOf(false)
        private set

    /** Every listenable speaker in the household except the main one. */
    val otherZoneMembers: List<ZoneMember>
        get() = zoneGroups.flatMap { it.visibleMembers }
            .distinctBy { it.uid }
            .filter { it.uid != settings.value.speakerUid }
            .sortedBy { it.roomName }

    /** True when at least one other visible speaker is grouped with the main one. */
    val isGrouped: Boolean
        get() = groupUids.count { it !in invisibleUids } > 1

    /**
     * IP of the group coordinator when our speaker is a slaved member of someone
     * else's group (music started elsewhere, e.g. from the Sonos app); null when
     * our speaker is standalone or is itself the coordinator. Transport commands,
     * the queue, and now-playing metadata all live on the coordinator.
     */
    var coordinatorIp by mutableStateOf<String?>(null)
        private set

    /** The speaker to send playback commands to: the coordinator if we're slaved. */
    private fun controlClient(): SonosClient =
        SonosClient(coordinatorIp ?: settings.value.speakerIp)

    private fun ipForUid(uid: String): String? = zoneGroups
        .flatMap { it.members }
        .firstOrNull { it.uid == uid }
        ?.ip
        ?.takeIf { it.isNotBlank() }

    // Tag-writing state
    var writeArmed by mutableStateOf(false)
        private set
    var writeUri by mutableStateOf("")

    init {
        // Upgrade any credentials left in plaintext by a pre-encryption build.
        viewModelScope.launch {
            runCatching { store.migrateSecrets() }
        }
        pollNowPlaying()
    }

    // ---- Now-playing polling ------------------------------------------------

    private fun pollNowPlaying() {
        viewModelScope.launch {
            var consecutiveFailures = 0
            // Gate the slower lookups on elapsed time, not a loop counter — 0L means
            // "refresh on the first successful poll" (however long settings took to load).
            var lastSecondaryMs = 0L
            var lastRelocateMs = 0L
            while (isActive) {
                val s = settings.value
                if (s.hasSpeaker) {
                    val sonos = SonosClient(s.speakerIp)
                    try {
                        var position = sonos.getPositionInfo()
                        var state = sonos.getTransportState()

                        // If our speaker is a non-coordinator member of a group, its own
                        // transport carries no metadata — just "x-rincon:<coordinator>".
                        // Follow that to the coordinator so we show whatever is actually
                        // audible in this room, however it was started (e.g. Sonos app).
                        val coordUid = position?.trackUri
                            ?.let { GROUPED_MEMBER_URI.find(it)?.groupValues?.get(1) }
                        if (coordUid != null && coordUid != s.speakerUid) {
                            val snapshot = fetchFromCoordinator(sonos, coordUid, s.speakerUid)
                            if (snapshot != null) {
                                position = snapshot.position
                                state = snapshot.state
                                coordinatorIp = snapshot.ip
                            } else {
                                // Coordinator can't be located. A grouped member reports
                                // PLAYING no matter what the group is doing, so its own
                                // state is not evidence of music — show nothing rather
                                // than hold the screen awake on a false positive.
                                position = null
                                state = "STOPPED"
                                coordinatorIp = null
                                lastSecondaryMs = 0L  // re-read the topology next poll
                            }
                        } else {
                            coordinatorIp = null
                        }

                        consecutiveFailures = 0
                        nowPlaying = NowPlayingState(position, state, reachable = true)
                        // Volume/topology/play mode change less often; refresh every
                        // ~10s. Failures here are not a connectivity verdict — the
                        // primary fetch above just succeeded.
                        val now = System.currentTimeMillis()
                        if (now - lastSecondaryMs >= 10_000) {
                            try {
                                refreshGroupState(sonos, s.speakerUid)
                                syncSpeakerAddress(s)
                                // A slaved member controls its own volume; a coordinator
                                // (or standalone) controls the whole group.
                                volume = when {
                                    coordinatorIp != null -> sonos.getVolume()
                                    isGrouped -> sonos.getGroupVolume()
                                    else -> sonos.getVolume()
                                }
                                playMode = controlClient().getPlayMode()
                                lastSecondaryMs = now  // only on success, so a failure retries next poll
                            } catch (_: Exception) {
                                // keep last-known values until the next refresh
                            }
                        }
                    } catch (_: Exception) {
                        // Wi-Fi hiccups and speaker power-saving cause sporadic
                        // single-poll failures; only report offline when it persists.
                        consecutiveFailures++
                        if (consecutiveFailures >= 3) {
                            // Once the speaker is unreachable, the last state we saw is
                            // no longer evidence that music is playing. Drop it so the
                            // screen can sleep instead of staying lit on stale data.
                            nowPlaying = nowPlaying.copy(transportState = "STOPPED", reachable = false)
                            coordinatorIp = null
                        }
                        // The speaker's address is assigned by the router and can
                        // change (new lease, router/settings change). Find it again by
                        // its permanent id rather than polling a dead address forever.
                        val now = System.currentTimeMillis()
                        if (consecutiveFailures >= 2 && now - lastRelocateMs >= 30_000) {
                            lastRelocateMs = now
                            if (relocateSpeaker(s)) {
                                consecutiveFailures = 0
                                lastSecondaryMs = 0L
                                continue  // poll the new address right away
                            }
                        }
                    }
                }
                delay(2000)
            }
        }
    }

    private class CoordinatorSnapshot(val position: PositionInfo?, val state: String, val ip: String)

    /**
     * Reads now-playing from the group coordinator. Returns null when the
     * coordinator can't be located at all; throws when it is known but not
     * answering (a transient failure the caller counts like any other).
     */
    private suspend fun fetchFromCoordinator(
        member: SonosClient,
        coordUid: String,
        mainUid: String,
    ): CoordinatorSnapshot? {
        val cached = ipForUid(coordUid)
        var failure: Exception? = null
        if (cached != null) {
            try {
                val coordinator = SonosClient(cached)
                return CoordinatorSnapshot(
                    coordinator.getPositionInfo(), coordinator.getTransportState(), cached,
                )
            } catch (e: Exception) {
                failure = e  // the cached address may be out of date; re-read it below
            }
        }
        runCatching { refreshGroupState(member, mainUid) }
        val fresh = ipForUid(coordUid) ?: return null
        if (fresh == cached) throw failure ?: return null
        val coordinator = SonosClient(fresh)
        return CoordinatorSnapshot(
            coordinator.getPositionInfo(), coordinator.getTransportState(), fresh,
        )
    }

    /**
     * Keeps the saved address in step with the household topology, which lists
     * every speaker's current address by permanent id. Also catches the case
     * where the old address was handed to a different speaker.
     */
    private suspend fun syncSpeakerAddress(s: AppSettings) {
        val me = zoneGroups.flatMap { it.members }.firstOrNull { it.uid == s.speakerUid } ?: return
        if (me.ip.isNotBlank() && me.ip != s.speakerIp) {
            store.saveSpeaker(me.ip, s.speakerName, s.speakerUid)
        }
    }

    private var relocating = false

    /**
     * Looks for the main speaker at a new address: first by asking any other
     * speaker we already know, then by network discovery. Saves the new address
     * and returns true if it moved.
     */
    private suspend fun relocateSpeaker(s: AppSettings): Boolean {
        if (relocating || !s.hasSpeaker || s.speakerUid.isBlank()) return false
        relocating = true
        try {
            val peers = zoneGroups.flatMap { it.members }
                .map { it.ip }
                .filter { it.isNotBlank() && it != s.speakerIp }
                .distinct()
            for (peer in peers) {
                val me = runCatching { SonosClient(peer).getZoneGroups() }.getOrNull()
                    ?.flatMap { it.members }
                    ?.firstOrNull { it.uid == s.speakerUid }
                    ?: continue
                if (me.ip.isNotBlank() && me.ip != s.speakerIp) {
                    store.saveSpeaker(me.ip, s.speakerName, s.speakerUid)
                    return true
                }
                break  // a peer answered and still lists the old address; try discovery
            }
            val found = runCatching { SonosDiscovery.discover(getApplication()) }.getOrNull()
                ?.firstOrNull { it.uid == s.speakerUid }
            if (found != null && found.ip != s.speakerIp) {
                store.saveSpeaker(found.ip, s.speakerName, s.speakerUid)
                return true
            }
            return false
        } finally {
            relocating = false
        }
    }

    // ---- Tag scanning -------------------------------------------------------

    fun onTagScanned(uri: String) {
        val link = MusicLink.parse(uri)
        if (link == null) {
            postStatus("Tag link not recognized: $uri")
            return
        }
        viewModelScope.launch {
            busyMessage = "Loading tag…"
            try {
                val tag = try {
                    PlaybackCoordinator(settings.value).play(link)
                } catch (e: java.io.IOException) {
                    // Couldn't connect: if the speaker has moved to a new address,
                    // find it and try once more so the tap still works.
                    val unreachable = e is java.net.SocketException ||
                        e is java.net.SocketTimeoutException
                    if (!unreachable || !relocateSpeaker(settings.value)) throw e
                    PlaybackCoordinator(store.settings.first()).play(link)
                }
                currentScreen = Screen.NOW_PLAYING
                // A tap should present the full now-playing view; enable full screen
                // if it isn't already (never turns it off).
                if (!settings.value.fullScreen) store.setFullScreen(true)
                postStatus("Playing \"${tag.title}\" on ${settings.value.speakerName}")
            } catch (e: Exception) {
                postStatus(e.message ?: "Playback failed")
            } finally {
                busyMessage = null
            }
        }
    }

    // ---- Tag writing --------------------------------------------------------

    fun armWrite(armed: Boolean) {
        writeArmed = armed && MusicLink.parse(writeUri.trim()) != null
        if (armed && !writeArmed) {
            postStatus("Enter a valid Spotify or Plex link first")
        }
    }

    /** Called by the activity when a physical tag arrives while write mode is armed. */
    fun writeToTag(tag: Tag) {
        // Write the canonical compact form, not the raw pasted URL.
        val uri = when (val link = MusicLink.parse(writeUri.trim())) {
            is MusicLink.Streaming -> link.canonicalUri
            is MusicLink.Plex -> "plex://${link.ratingKey}"
            null -> {
                postStatus("Invalid link; nothing written")
                return
            }
        }
        viewModelScope.launch {
            busyMessage = "Writing tag…"
            try {
                withContext(Dispatchers.IO) {
                    val message = NdefMessage(NdefRecord.createUri(uri))
                    val ndef = Ndef.get(tag)
                    if (ndef != null) {
                        ndef.connect()
                        try {
                            if (!ndef.isWritable) error("Tag is read-only")
                            if (ndef.maxSize < message.toByteArray().size) error("Tag too small for this link")
                            ndef.writeNdefMessage(message)
                        } finally {
                            ndef.close()
                        }
                    } else {
                        val formatable = NdefFormatable.get(tag)
                            ?: error("Tag doesn't support NDEF")
                        formatable.connect()
                        try {
                            formatable.format(message)
                        } finally {
                            formatable.close()
                        }
                    }
                }
                writeArmed = false
                postStatus("Tag written ✓")
            } catch (e: Exception) {
                postStatus("Write failed: ${e.message}")
            } finally {
                busyMessage = null
            }
        }
    }

    // ---- Transport / volume controls -----------------------------------------

    fun togglePlayPause() = transportAction {
        if (nowPlaying.isPlaying) it.pause() else it.play()
    }

    fun nextTrack() = transportAction { it.next() }
    fun previousTrack() = transportAction { it.previous() }

    // ---- Repeat mode -----------------------------------------------------------

    var playMode by mutableStateOf("NORMAL")
        private set

    /** Cycles no repeat → repeat song → repeat album, preserving any shuffle. */
    fun cycleRepeat() {
        val next = when (playMode) {
            "NORMAL" -> "REPEAT_ONE"
            "REPEAT_ONE" -> "REPEAT_ALL"
            "REPEAT_ALL" -> "NORMAL"
            "SHUFFLE_NOREPEAT" -> "SHUFFLE_REPEAT_ONE"
            "SHUFFLE_REPEAT_ONE" -> "SHUFFLE"          // shuffle + repeat all
            "SHUFFLE" -> "SHUFFLE_NOREPEAT"
            else -> "NORMAL"
        }
        playMode = next  // optimistic; the poll corrects if the call fails
        val label = when (next) {
            "REPEAT_ONE", "SHUFFLE_REPEAT_ONE" -> "Repeat song"
            "REPEAT_ALL", "SHUFFLE" -> "Repeat album"
            else -> "Repeat off"
        }
        postStatus(label)
        transportAction(silent = true) { it.setPlayMode(next) }
    }

    // ---- Queue -----------------------------------------------------------------

    var queue by mutableStateOf<List<QueueItem>>(emptyList())
        private set
    var queueLoading by mutableStateOf(false)
        private set

    fun loadQueue() {
        val s = settings.value
        if (!s.hasSpeaker) return
        viewModelScope.launch {
            queueLoading = true
            try {
                // The queue belongs to the coordinator when we're a grouped member.
                queue = controlClient().getQueue()
            } catch (e: Exception) {
                postStatus("Couldn't load queue: ${e.message}")
            } finally {
                queueLoading = false
            }
        }
    }

    fun skipToQueueItem(number: Int) = transportAction {
        it.seekToTrack(number)
        it.play()
    }

    /** Scrub within the current track (non-silent so the bar snaps to the new spot). */
    fun seekTo(seconds: Int) = transportAction { it.seekToPosition(seconds) }

    fun changeVolume(v: Int) {
        volume = v
        val s = settings.value
        if (!s.hasSpeaker) return
        val slaved = coordinatorIp != null
        val grouped = isGrouped
        viewModelScope.launch {
            runCatching {
                // Volume always applies to our own speaker (this room) unless we're
                // the coordinator of a group, where it scales the whole group.
                val own = SonosClient(s.speakerIp)
                if (!slaved && grouped) own.setGroupVolume(v) else own.setVolume(v)
            }
        }
    }

    private fun transportAction(
        silent: Boolean = false,
        action: suspend (SonosClient) -> Unit,
    ) {
        val s = settings.value
        if (!s.hasSpeaker) {
            postStatus("No Sonos speaker selected")
            return
        }
        viewModelScope.launch {
            try {
                // Playback lives on the coordinator when our speaker is slaved;
                // a non-coordinator rejects transport commands.
                val sonos = controlClient()
                action(sonos)
                if (!silent) {
                    // Refresh state promptly after a control action.
                    val position = sonos.getPositionInfo()
                    val state = sonos.getTransportState()
                    nowPlaying = NowPlayingState(position, state, reachable = true)
                }
            } catch (e: Exception) {
                if (!silent) postStatus(e.message ?: "Sonos command failed")
            }
        }
    }

    // ---- Speaker grouping -------------------------------------------------------

    /** Called when the group dialog opens: refresh the household topology. */
    fun onGroupDialogOpened() {
        viewModelScope.launch {
            val s = settings.value
            if (s.hasSpeaker) {
                try {
                    refreshGroupState(SonosClient(s.speakerIp), s.speakerUid)
                } catch (_: Exception) {
                    // topology refresh is best-effort
                }
            }
        }
    }

    fun setSpeakerGrouped(member: ZoneMember, grouped: Boolean) {
        val s = settings.value
        if (!s.hasSpeaker || member.uid == s.speakerUid || member.ip.isBlank()) return
        viewModelScope.launch {
            groupWorking = true
            try {
                if (grouped) {
                    SonosClient(member.ip).joinGroup(s.speakerUid)
                } else {
                    SonosClient(member.ip).leaveGroup()
                }
                delay(400)  // topology takes a moment to settle
                refreshGroupState(SonosClient(s.speakerIp), s.speakerUid)
            } catch (e: Exception) {
                postStatus("Couldn't update ${member.roomName}: ${e.message}")
            } finally {
                groupWorking = false
            }
        }
    }

    fun groupAllSpeakers() {
        val s = settings.value
        if (!s.hasSpeaker) return
        viewModelScope.launch {
            groupWorking = true
            try {
                otherZoneMembers
                    .filter { it.uid !in groupUids && it.ip.isNotBlank() }
                    .forEach { SonosClient(it.ip).joinGroup(s.speakerUid) }
                delay(400)
                refreshGroupState(SonosClient(s.speakerIp), s.speakerUid)
            } catch (e: Exception) {
                postStatus("Couldn't group all speakers: ${e.message}")
            } finally {
                groupWorking = false
            }
        }
    }

    fun ungroupOtherSpeakers() {
        val s = settings.value
        if (!s.hasSpeaker) return
        viewModelScope.launch {
            groupWorking = true
            try {
                otherZoneMembers
                    .filter { it.uid in groupUids && it.ip.isNotBlank() }
                    .forEach { SonosClient(it.ip).leaveGroup() }
                delay(400)
                refreshGroupState(SonosClient(s.speakerIp), s.speakerUid)
            } catch (e: Exception) {
                postStatus("Couldn't ungroup: ${e.message}")
            } finally {
                groupWorking = false
            }
        }
    }

    /** Make an existing group the playback target by switching to its coordinator. */
    fun selectGroup(group: ZoneGroup) {
        val coordinator = group.members.find { it.uid == group.coordinatorUid } ?: return
        if (coordinator.ip.isBlank()) {
            postStatus("Can't reach ${coordinator.roomName}")
            return
        }
        viewModelScope.launch {
            store.saveSpeaker(coordinator.ip, coordinator.roomName, coordinator.uid)
            try {
                refreshGroupState(SonosClient(coordinator.ip), coordinator.uid)
            } catch (_: Exception) {
                // best-effort; the poll will catch up
            }
            postStatus("Playing to ${group.displayName}")
        }
    }

    private suspend fun refreshGroupState(sonos: SonosClient, mainUid: String) {
        val groups = sonos.getZoneGroups()
        zoneGroups = groups
        val mine = groups.find { mainUid in it.memberUids }
        groupUids = mine?.memberUids ?: setOf(mainUid)
        invisibleUids = groups.flatMap { it.invisibleUids }.toSet()
    }

    // ---- Settings / discovery -------------------------------------------------

    fun discoverSpeakers() {
        viewModelScope.launch {
            discovering = true
            try {
                speakers = SonosDiscovery.discover(getApplication())
                if (speakers.isEmpty()) {
                    postStatus("No Sonos speakers found — is the phone on the same Wi-Fi?")
                }
            } catch (e: Exception) {
                postStatus("Discovery failed: ${e.message}")
            } finally {
                discovering = false
            }
        }
    }

    fun selectSpeaker(device: SonosDevice) {
        viewModelScope.launch {
            store.saveSpeaker(device.ip, device.roomName, device.uid)
            postStatus("Speaker set to ${device.roomName}")
        }
    }

    fun toggleFullScreen() {
        viewModelScope.launch {
            store.setFullScreen(!settings.value.fullScreen)
        }
    }

    fun saveApiSettings(
        spotifyClientId: String,
        spotifyClientSecret: String,
        plexBaseUrl: String,
        plexToken: String,
    ) {
        // Never persist a config that would send the Plex token over cleartext http
        // to a non-local server (the token rides in the query string).
        if (plexBaseUrl.isNotBlank() && plexToken.isNotBlank() &&
            !UrlSafety.isCredentialTransportSafe(plexBaseUrl)
        ) {
            postStatus("Won't save: a remote Plex server must use https so your token isn't sent in the clear.")
            return
        }
        viewModelScope.launch {
            store.saveApiSettings(spotifyClientId, spotifyClientSecret, plexBaseUrl, plexToken)
            postStatus("Settings saved")
        }
    }

    fun postStatus(message: String) {
        statusMessages.value = message
    }

    fun clearStatus() {
        statusMessages.value = null
    }
}
