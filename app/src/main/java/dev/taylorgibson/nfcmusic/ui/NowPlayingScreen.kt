package dev.taylorgibson.nfcmusic.ui

import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dev.taylorgibson.nfcmusic.MainViewModel
import dev.taylorgibson.nfcmusic.R
import dev.taylorgibson.nfcmusic.NowPlayingState
import dev.taylorgibson.nfcmusic.Screen
import dev.taylorgibson.nfcmusic.net.PositionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun NowPlayingScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Tint the background with a color pulled from the album art. The gradient runs
    // from the color (lightly darkened, up top) to a much darker shade of the SAME
    // color at the bottom — so the whole screen stays tinted while keeping the lower
    // controls readable.
    val fallback = MaterialTheme.colorScheme.background
    val accent = rememberAlbumAccent(viewModel.nowPlaying.position?.albumArtUri, fallback)
    val backgroundBrush = Brush.verticalGradient(
        listOf(
            lerp(accent, Color.Black, 0.12f),
            lerp(accent, Color.Black, 0.70f),
        ),
    )

    Box(
        modifier
            .fillMaxSize()
            .background(backgroundBrush),
    ) {
        if (isLandscape) {
            NowPlayingLandscape(viewModel, Modifier)
        } else {
            NowPlayingPortrait(viewModel, Modifier)
        }
    }
}

/**
 * Extracts a vivid representative color from the album art (via Palette) and
 * animates transitions between tracks. The caller shades it into a gradient, so
 * this returns the color close to its natural saturation. Falls back to
 * [fallback] when there is no art or extraction fails.
 */
@Composable
private fun rememberAlbumAccent(artUrl: String?, fallback: Color): Color {
    val context = LocalContext.current
    var target by remember { mutableStateOf(fallback) }

    LaunchedEffect(artUrl, fallback) {
        if (artUrl == null) {
            target = fallback
            return@LaunchedEffect
        }
        target = withContext(Dispatchers.IO) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(artUrl)
                    .allowHardware(false)  // Palette needs to read pixels
                    .size(200)             // downscale; plenty for color analysis
                    .build()
                val bitmap = (context.imageLoader.execute(request) as? SuccessResult)
                    ?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
                    ?: return@withContext fallback
                val palette = Palette.from(bitmap).generate()
                // Use the most-populous color on the cover (its actual overall tone),
                // not the most-saturated — vibrant tends to grab small bright accents.
                val swatch = palette.dominantSwatch
                    ?: palette.swatches.maxByOrNull { it.population }
                    ?: palette.mutedSwatch
                    ?: return@withContext fallback

                // Normalize in HSL so even muted, vintage covers yield a clearly
                // colored wash. But if the cover is essentially achromatic (the White
                // Album, greyscale covers), there's no real hue to boost — forcing
                // saturation would invent a random color (red), so use a neutral grey.
                val hsl = swatch.hsl
                val achromatic = hsl[1] < 0.12f || hsl[2] > 0.90f || hsl[2] < 0.08f
                if (achromatic) {
                    hsl[1] = 0f
                    hsl[2] = hsl[2].coerceIn(0.26f, 0.42f)
                }
                // Colored covers: use the dominant swatch's actual saturation and
                // lightness. (Boost/pin disabled to stay true to the cover color.)
                // hsl[1] = (hsl[1] * 1.6f).coerceIn(0.5f, 1f)
                // hsl[2] = hsl[2].coerceIn(0.38f, 0.52f)
                Color(ColorUtils.HSLToColor(hsl))
            } catch (_: Exception) {
                fallback
            }
        }
    }

    val animated by animateColorAsState(
        targetValue = target,
        animationSpec = tween(900),
        label = "album-accent",
    )
    return animated
}

// ---- Portrait: art on top, controls stacked below --------------------------

@Composable
private fun NowPlayingPortrait(viewModel: MainViewModel, modifier: Modifier) {
    val position = viewModel.nowPlaying.position

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MenuRow(viewModel)

        AlbumArt(
            viewModel,
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        )
        Spacer(Modifier.height(20.dp))

        TrackInfo(position)
        Spacer(Modifier.height(16.dp))

        ProgressSection(viewModel.nowPlaying, viewModel::seekTo)
        Spacer(Modifier.height(8.dp))

        TransportControls(viewModel)
        Spacer(Modifier.height(8.dp))

        VolumeRow(viewModel)
        Spacer(Modifier.height(8.dp))

        SpeakerChip(viewModel)
        Spacer(Modifier.height(12.dp))
    }
}

// ---- Landscape: art fills the height on the left, controls on the right ----

@Composable
private fun NowPlayingLandscape(viewModel: MainViewModel, modifier: Modifier) {
    val position = viewModel.nowPlaying.position

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(
            viewModel,
            Modifier
                .fillMaxHeight()
                .aspectRatio(1f),
        )

        Spacer(Modifier.width(20.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(end = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MenuRow(viewModel)

            TrackInfo(position)
            Spacer(Modifier.height(12.dp))

            ProgressSection(viewModel.nowPlaying, viewModel::seekTo)
            Spacer(Modifier.height(4.dp))

            TransportControls(viewModel)
            Spacer(Modifier.height(4.dp))

            VolumeRow(viewModel)
            Spacer(Modifier.height(4.dp))

            SpeakerChip(viewModel)
        }
    }
}

// ---- Shared pieces ----------------------------------------------------------

@Composable
private fun MenuRow(viewModel: MainViewModel) {
    Box(Modifier.fillMaxWidth()) {
        viewModel.nowPlaying.position?.source?.let { source ->
            SourceIcon(source, Modifier.align(Alignment.Center))
        }
        Box(Modifier.align(Alignment.CenterEnd)) {
            OverflowMenu(viewModel)
        }
    }
}

/** Small brand-colored glyph identifying where the audio comes from. */
@Composable
private fun SourceIcon(source: String, modifier: Modifier = Modifier) {
    val drawable = when (source) {
        "Spotify" -> R.drawable.ic_source_spotify
        "Tidal" -> R.drawable.ic_source_tidal
        "Deezer" -> R.drawable.ic_source_deezer
        "Apple Music" -> R.drawable.ic_source_apple_music
        "Plex" -> R.drawable.ic_source_plex
        else -> null
    }
    if (drawable != null) {
        // Image (not Icon) so the drawable's own brand colors are preserved.
        Image(
            painter = painterResource(drawable),
            contentDescription = source,
            modifier = modifier.size(22.dp),
        )
    } else {
        // Radio / generic stream / unknown: a neutral tinted glyph.
        Icon(
            imageVector = if (source == "Radio") Icons.Filled.Radio else Icons.Filled.GraphicEq,
            contentDescription = source,
            modifier = modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SpeakerChip(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    var showGroupDialog by remember { mutableStateOf(false) }

    val extraCount = viewModel.groupUids.count {
        it != settings.speakerUid && it !in viewModel.invisibleUids
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AssistChip(
            onClick = {
                if (settings.hasSpeaker) {
                    viewModel.onGroupDialogOpened()
                    showGroupDialog = true
                }
            },
            leadingIcon = { Icon(Icons.Filled.Speaker, null, Modifier.size(18.dp)) },
            label = {
                Text(
                    when {
                        !settings.hasSpeaker -> "No speaker selected"
                        extraCount > 0 -> "${settings.speakerName} +$extraCount"
                        else -> settings.speakerName
                    }
                )
            },
        )
        if (settings.hasSpeaker && !viewModel.nowPlaying.reachable) {
            Text(
                "offline",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    if (showGroupDialog) {
        GroupDialog(viewModel, onDismiss = { showGroupDialog = false })
    }
}

@Composable
private fun GroupDialog(viewModel: MainViewModel, onDismiss: () -> Unit) {
    val settings by viewModel.settings.collectAsState()
    val others = viewModel.otherZoneMembers
    val allGrouped = others.isNotEmpty() && others.all { it.uid in viewModel.groupUids }
    val existingGroups = viewModel.zoneGroups.filter { it.visibleMembers.size > 1 }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        title = { Text("Speakers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // 1. Build a group around the main speaker.
                Text(
                    "In this group",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )

                // Main speaker: always in the group, not uncheckable.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(checked = true, onCheckedChange = null, enabled = false)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${settings.speakerName} (main)",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }

                if (others.isEmpty()) {
                    Text(
                        "No other speakers found.",
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                others.forEach { member ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = member.uid in viewModel.groupUids,
                            onCheckedChange = { checked ->
                                viewModel.setSpeakerGrouped(member, checked)
                            },
                            enabled = !viewModel.groupWorking,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(member.roomName, style = MaterialTheme.typography.bodyLarge)
                    }
                }

                // 2. Existing groups in the household (created here or in the Sonos app).
                if (existingGroups.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        "Groups",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    existingGroups.forEach { group ->
                        val isTarget = settings.speakerUid in group.memberUids
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !viewModel.groupWorking) {
                                    viewModel.selectGroup(group)
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Filled.Speaker,
                                null,
                                Modifier.size(20.dp),
                                tint = if (isTarget) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                group.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isTarget) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                // 3. Whole-house shortcut, always last.
                if (others.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = allGrouped,
                            onCheckedChange = { checked ->
                                if (checked) viewModel.groupAllSpeakers()
                                else viewModel.ungroupOtherSpeakers()
                            },
                            enabled = !viewModel.groupWorking,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "All speakers",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (viewModel.groupWorking) {
                            Spacer(Modifier.weight(1f))
                            CircularProgressIndicator(Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun OverflowMenu(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, "More options")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(if (settings.fullScreen) "Exit full screen" else "Full screen") },
                leadingIcon = {
                    Icon(
                        if (settings.fullScreen) Icons.Filled.FullscreenExit
                        else Icons.Filled.Fullscreen,
                        null,
                    )
                },
                onClick = {
                    expanded = false
                    viewModel.toggleFullScreen()
                },
            )
            DropdownMenuItem(
                text = { Text("Write tag") },
                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = {
                    expanded = false
                    viewModel.currentScreen = Screen.WRITE_TAG
                },
            )
            DropdownMenuItem(
                text = { Text("Settings") },
                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                onClick = {
                    expanded = false
                    viewModel.currentScreen = Screen.SETTINGS
                },
            )
        }
    }
}

@Composable
private fun AlbumArt(viewModel: MainViewModel, modifier: Modifier) {
    val position = viewModel.nowPlaying.position
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val art = position?.albumArtUri
        if (art != null) {
            AsyncImage(
                model = art,
                contentDescription = "Album art",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Filled.Album,
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        viewModel.busyMessage?.let { message ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
                    .padding(24.dp),
            ) {
                CircularProgressIndicator()
                Text(message, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun TrackInfo(position: PositionInfo?) {
    if (position != null && position.title.isNotBlank()) {
        Text(
            position.title,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (position.artist.isNotBlank() || position.album.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(position.artist, position.album)
                    .filter { it.isNotBlank() }
                    .joinToString(" — "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Text(
            "Nothing playing",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.Nfc, null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Tap a tag to start the music",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressSection(nowPlaying: NowPlayingState, onSeek: (Int) -> Unit) {
    val position = nowPlaying.position ?: return

    // The speaker is only polled every 2s; tick locally so the bar moves smoothly.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val playing by rememberUpdatedState(nowPlaying.isPlaying)
    LaunchedEffect(Unit) {
        while (true) {
            if (playing) nowMs = System.currentTimeMillis()
            delay(500)
        }
    }
    val elapsed = if (nowPlaying.isPlaying) {
        position.positionSec + ((nowMs - nowPlaying.fetchedAtMs) / 1000).toInt()
    } else {
        position.positionSec
    }

    if (position.durationSec > 0) {
        val shown = elapsed.coerceIn(0, position.durationSec)
        var dragging by remember { mutableStateOf(false) }
        var dragValue by remember { mutableFloatStateOf(0f) }
        // While the user drags, follow the thumb; otherwise track live playback.
        val sliderValue = if (dragging) dragValue else shown.toFloat()

        // Thin at rest, thicker (with a visible thumb) while pressed/dragging.
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val dragged by interaction.collectIsDraggedAsState()
        val active = dragging || pressed || dragged
        val trackHeight by animateDpAsState(
            if (active) 10.dp else 4.dp, tween(150), label = "scrubber-track",
        )
        val thumbDiameter by animateDpAsState(
            if (active) 18.dp else 0.dp, tween(150), label = "scrubber-thumb",
        )
        val activeColor = MaterialTheme.colorScheme.primary
        val inactiveColor = MaterialTheme.colorScheme.surfaceVariant

        Column(Modifier.fillMaxWidth()) {
            Slider(
                value = sliderValue,
                onValueChange = {
                    dragging = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    dragging = false
                    onSeek(dragValue.toInt())
                },
                valueRange = 0f..position.durationSec.toFloat(),
                interactionSource = interaction,
                // Constant, comfortably tall touch band so the thin bar is easy to grab.
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
                thumb = {
                    Box(
                        Modifier
                            .size(thumbDiameter)
                            .clip(CircleShape)
                            .background(activeColor),
                    )
                },
                track = { state ->
                    val fraction = (state.value / position.durationSec).coerceIn(0f, 1f)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(trackHeight)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(inactiveColor),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(trackHeight)
                                .clip(RoundedCornerShape(percent = 50))
                                .background(activeColor),
                        )
                    }
                },
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    formatTime(sliderValue.toInt()),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(formatTime(position.durationSec), style = MaterialTheme.typography.labelMedium)
            }
        }
    } else {
        // Duration unknown (radio streams, or queue items without one): elapsed only.
        Text(
            formatTime(elapsed.coerceAtLeast(0)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TransportControls(viewModel: MainViewModel) {
    var showQueue by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        val repeatOne = viewModel.playMode.contains("REPEAT_ONE")
        val repeatAll = viewModel.playMode == "REPEAT_ALL" || viewModel.playMode == "SHUFFLE"
        IconButton(onClick = viewModel::cycleRepeat) {
            Icon(
                if (repeatOne) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                when {
                    repeatOne -> "Repeat song"
                    repeatAll -> "Repeat album"
                    else -> "No repeat"
                },
                Modifier.size(28.dp),
                tint = if (repeatOne || repeatAll) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        }
        IconButton(onClick = viewModel::previousTrack) {
            Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(40.dp))
        }
        FilledIconButton(
            onClick = viewModel::togglePlayPause,
            modifier = Modifier.size(64.dp),
        ) {
            Icon(
                if (viewModel.nowPlaying.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                if (viewModel.nowPlaying.isPlaying) "Pause" else "Play",
                Modifier.size(36.dp),
            )
        }
        IconButton(onClick = viewModel::nextTrack) {
            Icon(Icons.Filled.SkipNext, "Next", Modifier.size(40.dp))
        }
        IconButton(onClick = {
            viewModel.loadQueue()
            showQueue = true
        }) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue", Modifier.size(32.dp))
        }
    }

    if (showQueue) {
        QueueDialog(viewModel, onDismiss = { showQueue = false })
    }
}

@Composable
private fun QueueDialog(viewModel: MainViewModel, onDismiss: () -> Unit) {
    val currentTrack = viewModel.nowPlaying.position?.trackNumber ?: 0
    val listState = rememberLazyListState()

    // Jump to the playing track once the queue arrives.
    LaunchedEffect(viewModel.queue.isNotEmpty()) {
        if (currentTrack > 1 && viewModel.queue.isNotEmpty()) {
            listState.scrollToItem((currentTrack - 1).coerceAtMost(viewModel.queue.size - 1))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        title = { Text("Queue") },
        text = {
            if (viewModel.queueLoading && viewModel.queue.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text("Loading queue…")
                }
            } else if (viewModel.queue.isEmpty()) {
                Text("The queue is empty.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.heightIn(max = 420.dp),
                ) {
                    items(viewModel.queue, key = { it.number }) { item ->
                        val isCurrent = item.number == currentTrack
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.skipToQueueItem(item.number)
                                    onDismiss()
                                }
                                .background(
                                    if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            if (item.albumArtUri != null) {
                                AsyncImage(
                                    model = item.albumArtUri,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(6.dp)),
                                )
                            } else {
                                Text(
                                    item.number.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(40.dp).wrapContentSize(),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.artist.isNotBlank()) {
                                    Text(
                                        item.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isCurrent) {
                                Icon(
                                    Icons.Filled.MusicNote,
                                    contentDescription = "Now playing",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun VolumeRow(viewModel: MainViewModel) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(Icons.AutoMirrored.Filled.VolumeDown, null, Modifier.size(20.dp))
        var sliderValue by remember(viewModel.volume) {
            mutableFloatStateOf(viewModel.volume.toFloat())
        }
        Slider(
            value = sliderValue,
            onValueChange = { sliderValue = it },
            onValueChangeFinished = {
                viewModel.changeVolume(sliderValue.toInt())
            },
            valueRange = 0f..100f,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(20.dp))
    }
}

private fun formatTime(totalSeconds: Int): String {
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
