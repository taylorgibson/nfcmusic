package dev.taylorgibson.nfcmusic.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.taylorgibson.nfcmusic.MainViewModel
import dev.taylorgibson.nfcmusic.Screen
import dev.taylorgibson.nfcmusic.model.MusicLink

@Composable
fun WriteTagScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val parsed = MusicLink.parse(viewModel.writeUri.trim())

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = { viewModel.currentScreen = Screen.NOW_PLAYING }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
            Text("Write a music tag", style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            "Paste a share link from Spotify, Tidal, Deezer, or Apple Music " +
                "(Share → Copy link in each app), or a Plex item — " +
                "plex://<ratingKey> or the item's Plex URL. " +
                "Then arm writing and hold a blank NFC tag to the back of the phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = viewModel.writeUri,
            onValueChange = {
                viewModel.writeUri = it
                if (viewModel.writeArmed) viewModel.armWrite(false)
            },
            label = { Text("Music link") },
            placeholder = { Text("https://open.spotify.com/album/…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                IconButton(onClick = {
                    clipboard.getText()?.text?.let { viewModel.writeUri = it.trim() }
                }) {
                    Icon(Icons.Filled.ContentPaste, "Paste")
                }
            },
            isError = viewModel.writeUri.isNotBlank() && parsed == null,
            supportingText = {
                when {
                    viewModel.writeUri.isBlank() -> {}
                    parsed == null -> Text("Not a recognized music link")
                    parsed is MusicLink.Streaming ->
                        Text(
                            "${parsed.service.label} ${parsed.type.segment} · " +
                                "will be written as ${parsed.canonicalUri}"
                        )
                    parsed is MusicLink.Plex ->
                        Text("Plex item · will be written as plex://${parsed.ratingKey}")
                }
            },
        )

        if (!viewModel.writeArmed) {
            Button(
                onClick = { viewModel.armWrite(true) },
                enabled = parsed != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Arm tag writing")
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val pulse by rememberInfiniteTransition(label = "nfc-pulse").animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            tween(700), RepeatMode.Reverse,
                        ),
                        label = "nfc-pulse-alpha",
                    )
                    Icon(
                        Icons.Filled.Nfc,
                        contentDescription = null,
                        modifier = Modifier
                            .size(64.dp)
                            .alpha(pulse),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Hold a tag to the back of the phone…",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    OutlinedButton(onClick = { viewModel.armWrite(false) }) {
                        Text("Cancel")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Finding a Plex ratingKey", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Open the album in Plex Web and look at the URL — the number after " +
                        "\"metadata%2F\" (or /library/metadata/) is the ratingKey. " +
                        "You can paste that whole URL here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Nfc, null,
                Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "NTAG213/215/216 stickers work well. On most phones the NFC antenna is " +
                    "near the top-center of the back.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
