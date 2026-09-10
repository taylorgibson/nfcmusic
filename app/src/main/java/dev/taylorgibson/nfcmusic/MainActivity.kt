package dev.taylorgibson.nfcmusic

import android.app.PendingIntent
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import dev.taylorgibson.nfcmusic.ui.App

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        setContent {
            App(viewModel, nfcAvailable = nfcAdapter != null)
        }

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Route all tags to us while in the foreground (needed for writing and
        // so scans don't bounce out to other apps).
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_MUTABLE,
        )
        nfcAdapter?.enableForegroundDispatch(this, pendingIntent, null, null)
    }

    override fun onPause() {
        super.onPause()
        nfcAdapter?.disableForegroundDispatch(this)
    }

    private fun handleIntent(intent: Intent) {
        val nfcActions = setOf(
            NfcAdapter.ACTION_NDEF_DISCOVERED,
            NfcAdapter.ACTION_TECH_DISCOVERED,
            NfcAdapter.ACTION_TAG_DISCOVERED,
        )
        if (intent.action !in nfcActions) return

        val tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java)

        if (viewModel.writeArmed && tag != null) {
            viewModel.writeToTag(tag)
            return
        }

        val uri = readFirstUri(intent, tag)
        if (uri != null) {
            viewModel.onTagScanned(uri)
        } else {
            viewModel.postStatus("Tag has no readable link — write one from the Write Tag screen")
        }
    }

    private fun readFirstUri(intent: Intent, tag: Tag?): String? {
        val fromExtras = IntentCompat.getParcelableArrayExtra(
            intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java
        )
            ?.filterIsInstance<NdefMessage>()
            ?.firstNotNullOfOrNull { message ->
                message.records.firstNotNullOfOrNull { it.toUri()?.toString() }
            }
        if (fromExtras != null) return fromExtras

        return tag?.let { Ndef.get(it) }?.cachedNdefMessage?.records
            ?.firstNotNullOfOrNull { it.toUri()?.toString() }
    }
}
