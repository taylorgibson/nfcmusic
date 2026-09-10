package dev.taylorgibson.nfcmusic.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class AppSettings(
    val spotifyClientId: String = "",
    val spotifyClientSecret: String = "",
    val plexBaseUrl: String = "",
    val plexToken: String = "",
    val speakerIp: String = "",
    val speakerName: String = "",
    val speakerUid: String = "",
    val fullScreen: Boolean = false,
) {
    val hasSpeaker: Boolean get() = speakerIp.isNotBlank()
    val hasSpotifyCreds: Boolean get() = spotifyClientId.isNotBlank() && spotifyClientSecret.isNotBlank()
    val hasPlex: Boolean get() = plexBaseUrl.isNotBlank() && plexToken.isNotBlank()
}

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val SPOTIFY_CLIENT_ID = stringPreferencesKey("spotify_client_id")
        val SPOTIFY_CLIENT_SECRET = stringPreferencesKey("spotify_client_secret")
        val PLEX_BASE_URL = stringPreferencesKey("plex_base_url")
        val PLEX_TOKEN = stringPreferencesKey("plex_token")
        val SPEAKER_IP = stringPreferencesKey("speaker_ip")
        val SPEAKER_NAME = stringPreferencesKey("speaker_name")
        val SPEAKER_UID = stringPreferencesKey("speaker_uid")
        val FULL_SCREEN = booleanPreferencesKey("full_screen")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    private fun Preferences.toSettings() = AppSettings(
        // Credentials are encrypted at rest; an unreadable value (key invalidated)
        // decrypts to null and is surfaced as "not configured" so the user re-enters it.
        spotifyClientId = secret(this[Keys.SPOTIFY_CLIENT_ID]),
        spotifyClientSecret = secret(this[Keys.SPOTIFY_CLIENT_SECRET]),
        plexBaseUrl = this[Keys.PLEX_BASE_URL] ?: "",  // not a secret
        plexToken = secret(this[Keys.PLEX_TOKEN]),
        speakerIp = this[Keys.SPEAKER_IP] ?: "",
        speakerName = this[Keys.SPEAKER_NAME] ?: "",
        speakerUid = this[Keys.SPEAKER_UID] ?: "",
        fullScreen = this[Keys.FULL_SCREEN] ?: false,
    )

    private fun secret(stored: String?): String =
        stored?.let { SecretCipher.decrypt(it) } ?: ""

    suspend fun saveApiSettings(
        spotifyClientId: String,
        spotifyClientSecret: String,
        plexBaseUrl: String,
        plexToken: String,
    ) {
        context.dataStore.edit { p ->
            p[Keys.SPOTIFY_CLIENT_ID] = SecretCipher.encrypt(spotifyClientId.trim())
            p[Keys.SPOTIFY_CLIENT_SECRET] = SecretCipher.encrypt(spotifyClientSecret.trim())
            p[Keys.PLEX_BASE_URL] = plexBaseUrl.trim().removeSuffix("/")
            p[Keys.PLEX_TOKEN] = SecretCipher.encrypt(plexToken.trim())
        }
    }

    /**
     * Re-encrypts any credentials still stored as plaintext from a build that
     * predates encryption. Safe to call on every launch; it writes only when
     * something actually needs upgrading.
     */
    suspend fun migrateSecrets() {
        context.dataStore.edit { p ->
            listOf(Keys.SPOTIFY_CLIENT_ID, Keys.SPOTIFY_CLIENT_SECRET, Keys.PLEX_TOKEN)
                .forEach { key ->
                    val current = p[key]
                    if (!current.isNullOrEmpty() && !SecretCipher.isEncrypted(current)) {
                        p[key] = SecretCipher.encrypt(current)
                    }
                }
        }
    }

    suspend fun saveSpeaker(ip: String, name: String, uid: String) {
        context.dataStore.edit { p ->
            p[Keys.SPEAKER_IP] = ip
            p[Keys.SPEAKER_NAME] = name
            p[Keys.SPEAKER_UID] = uid
        }
    }

    suspend fun setFullScreen(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.FULL_SCREEN] = enabled }
    }
}
