package dev.taylorgibson.nfcmusic.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class SonosDevice(
    val ip: String,
    val roomName: String,
    val uid: String,       // RINCON_xxxxxxxxxxxx01400
    val model: String,
)

/**
 * Discovers Sonos players on the local network via SSDP (UPnP multicast search).
 */
object SonosDiscovery {

    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val SEARCH_TARGET = "urn:schemas-upnp-org:device:ZonePlayer:1"

    suspend fun discover(context: Context, timeoutMs: Int = 3500): List<SonosDevice> =
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("nfcmusic-ssdp").apply {
                setReferenceCounted(false)
                acquire()
            }
            try {
                val locations = ssdpSearch(timeoutMs)
                locations.mapNotNull { fetchDevice(it) }
                    .distinctBy { it.uid }
                    .sortedBy { it.roomName }
            } finally {
                lock.release()
            }
        }

    private fun ssdpSearch(timeoutMs: Int): Set<String> {
        val request = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: $SEARCH_TARGET\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)

        val locations = mutableSetOf<String>()
        DatagramSocket().use { socket ->
            socket.soTimeout = 800
            val group = InetAddress.getByName(SSDP_ADDR)
            // Send the search a few times; UDP multicast is lossy.
            repeat(3) {
                socket.send(DatagramPacket(request, request.size, group, SSDP_PORT))
            }
            val buf = ByteArray(2048)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val response = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                    if (!response.contains("Sonos", ignoreCase = true)) continue
                    Regex("(?im)^LOCATION:\\s*(\\S+)").find(response)
                        ?.groupValues?.get(1)?.let { locations.add(it) }
                } catch (_: SocketTimeoutException) {
                    // keep waiting until the deadline
                }
            }
        }
        return locations
    }

    private fun fetchDevice(location: String): SonosDevice? {
        return try {
            val body = Http.client.newCall(Request.Builder().url(location).build())
                .execute().use { it.body?.string() } ?: return null

            val ip = Regex("https?://([^:/]+)").find(location)?.groupValues?.get(1) ?: return null
            val room = firstTag(body, "roomName") ?: "Unknown room"
            val udn = firstTag(body, "UDN") ?: return null
            val model = firstTag(body, "modelName") ?: "Sonos"
            SonosDevice(
                ip = ip,
                roomName = room,
                uid = udn.removePrefix("uuid:"),
                model = model,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun firstTag(xml: String, tag: String): String? =
        Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.let { xmlUnescape(it).trim() }
}
