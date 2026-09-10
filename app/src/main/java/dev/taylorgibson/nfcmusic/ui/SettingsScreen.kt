package dev.taylorgibson.nfcmusic.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.taylorgibson.nfcmusic.MainViewModel
import dev.taylorgibson.nfcmusic.Screen

@Composable
fun SettingsScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val settings by viewModel.settings.collectAsState()

    var spotifyId by rememberSaveable(settings.spotifyClientId) {
        mutableStateOf(settings.spotifyClientId)
    }
    var spotifySecret by rememberSaveable(settings.spotifyClientSecret) {
        mutableStateOf(settings.spotifyClientSecret)
    }
    var plexUrl by rememberSaveable(settings.plexBaseUrl) {
        mutableStateOf(settings.plexBaseUrl)
    }
    var plexToken by rememberSaveable(settings.plexToken) {
        mutableStateOf(settings.plexToken)
    }

    // Kick off a discovery scan the first time settings opens with no speaker chosen.
    LaunchedEffect(Unit) {
        if (viewModel.speakers.isEmpty() && !viewModel.discovering) {
            viewModel.discoverSpeakers()
        }
    }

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
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }

        Text("Sonos speaker", style = MaterialTheme.typography.titleLarge)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 8.dp)) {
                if (viewModel.discovering) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp))
                        Text("Searching for Sonos speakers…")
                    }
                } else if (viewModel.speakers.isEmpty()) {
                    Text(
                        "No speakers found yet.",
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                viewModel.speakers.forEachIndexed { index, device ->
                    if (index > 0) HorizontalDivider()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.selectSpeaker(device) }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(
                            selected = settings.speakerUid == device.uid,
                            onClick = { viewModel.selectSpeaker(device) },
                        )
                        Icon(Icons.Filled.Speaker, null, Modifier.size(20.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.roomName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${device.model} · ${device.ip}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = viewModel::discoverSpeakers,
            enabled = !viewModel.discovering,
        ) {
            Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Scan again")
        }

        Spacer(Modifier.height(8.dp))
        Text("Spotify API", style = MaterialTheme.typography.titleLarge)
        Text(
            "From developer.spotify.com → your app. Used only to show names and " +
                "cover art for scanned tags; playback works without it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = spotifyId,
            onValueChange = { spotifyId = it },
            label = { Text("Client ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = spotifySecret,
            onValueChange = { spotifySecret = it },
            label = { Text("Client secret") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(8.dp))
        Text("Plex server", style = MaterialTheme.typography.titleLarge)
        Text(
            "Local address of your Plex Media Server, e.g. http://192.168.1.50:32400. " +
                "The Sonos speakers must be able to reach this address too.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = plexUrl,
            onValueChange = { plexUrl = it },
            label = { Text("Server URL") },
            placeholder = { Text("http://192.168.1.50:32400") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = plexToken,
            onValueChange = { plexToken = it },
            label = { Text("X-Plex-Token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                viewModel.saveApiSettings(spotifyId, spotifySecret, plexUrl, plexToken)
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save settings")
        }

        Spacer(Modifier.height(12.dp))
    }
}
