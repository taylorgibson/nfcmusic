package dev.taylorgibson.nfcmusic.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.taylorgibson.nfcmusic.MainViewModel
import dev.taylorgibson.nfcmusic.Screen
import kotlinx.coroutines.delay

/** Idle time with no playback before the screen blacks out. */
private const val SCREEN_IDLE_TIMEOUT_MS = 60_000L

@Composable
fun App(viewModel: MainViewModel, nfcAvailable: Boolean) {
    NfcMusicTheme {
        val snackbarHostState = remember { SnackbarHostState() }
        val status by viewModel.statusMessages.collectAsState()
        val settings by viewModel.settings.collectAsState()

        // Immersive full-screen: hide the status/navigation bars, but let a swipe
        // from the edge reveal them transiently. Reactive to the saved preference.
        val view = LocalView.current
        LaunchedEffect(settings.fullScreen) {
            val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
            val controller = WindowInsetsControllerCompat(window, view)
            if (settings.fullScreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        // ---- Screen management --------------------------------------------------
        // The app owns the screen while in the foreground (no system lock screen),
        // and blacks itself out after 60s of no playback. This makes "off" a state
        // we control so a tap — or an NFC scan — wakes instantly.
        DisposableEffect(Unit) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }

        // "Active" = playing, loading a tag, or on a screen the user is interacting
        // with. Idle only accrues on the Now Playing screen with nothing playing.
        val active = viewModel.nowPlaying.isPlaying ||
            viewModel.busyMessage != null ||
            viewModel.currentScreen != Screen.NOW_PLAYING

        var dimmed by remember { mutableStateOf(false) }
        var wakeToken by remember { mutableIntStateOf(0) }

        LaunchedEffect(active, wakeToken) {
            if (active) {
                dimmed = false
            } else {
                dimmed = false
                delay(SCREEN_IDLE_TIMEOUT_MS)
                dimmed = true
            }
        }

        // Drop the panel brightness to zero while blacked out (true black on the
        // OLED panels), and restore system-controlled brightness when awake.
        LaunchedEffect(dimmed) {
            val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
            window.attributes = window.attributes.apply {
                screenBrightness = if (dimmed) 0f
                else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }

        LaunchedEffect(status) {
            status?.let {
                snackbarHostState.showSnackbar(it)
                viewModel.clearStatus()
            }
        }

        LaunchedEffect(nfcAvailable) {
            if (!nfcAvailable) {
                snackbarHostState.showSnackbar("NFC is not available on this device")
            }
        }

        // System back returns to Now Playing from the secondary screens.
        BackHandler(enabled = viewModel.currentScreen != Screen.NOW_PLAYING) {
            viewModel.currentScreen = Screen.NOW_PLAYING
        }

        Box(Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { padding ->
                val modifier = Modifier.padding(padding)
                when (viewModel.currentScreen) {
                    Screen.NOW_PLAYING -> NowPlayingScreen(viewModel, modifier)
                    Screen.WRITE_TAG -> WriteTagScreen(viewModel, modifier)
                    Screen.SETTINGS -> SettingsScreen(viewModel, modifier)
                }
            }

            // Black-out overlay: fades to black when idle, fades away quickly on
            // wake. A tap anywhere wakes the screen and restarts the idle countdown.
            val overlayAlpha by animateFloatAsState(
                targetValue = if (dimmed) 1f else 0f,
                animationSpec = tween(if (dimmed) 1500 else 200),
                label = "screen-dim",
            )
            if (overlayAlpha > 0.01f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .alpha(overlayAlpha)
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectTapGestures { wakeToken++ }
                        },
                )
            }
        }
    }
}
