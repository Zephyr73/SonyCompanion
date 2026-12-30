package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import javax.net.SocketFactory

/**
 * Discovers Sony cameras on Wi-Fi Direct (`192.168.122.1`), SSDP (`ScalarWebAPI`),
 * and active local Wi-Fi/hotspot `/24` subnets on PTP/IP or SSH Access Authentication ports.
 */
internal object PtpIpDiscovery {

    suspend fun discoverCameraHost(
        ptpPort: Int,
        socketFactory: SocketFactory? = null,
        timeoutMs: Int = 2_000,
        diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): String? = withContext(dispatchers.io) {
        val t0 = System.currentTimeMillis()
        val directPorts = probePtpPorts(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, ptpPort, socketFactory, timeoutMs = 450)
        if (directPorts.isNotEmpty()) {
            diagnosticsSink.record(
                DiagChannel.PTP_IP,
                DiagSeverity.INFO,
                "Discovery",
                "Direct AP 192.168.122.1 ports=$directPorts (${System.currentTimeMillis() - t0}ms)",
            )
            return@withContext PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        }

        val ssdpHost = probeSsdp(timeoutMs = minOf(timeoutMs, 1_500))
        if (ssdpHost != null && probePtpPorts(ssdpHost, ptpPort, socketFactory, timeoutMs = 500).isNotEmpty()) {
            diagnosticsSink.record(
                DiagChannel.PTP_IP,
                DiagSeverity.INFO,
                "Discovery",
                "SSDP hit $ssdpHost (${System.currentTimeMillis() - t0}ms)",
            )
            return@withContext ssdpHost
        }

        val prefixes = localWifiSubnetPrefixes()
        for (prefix in prefixes) {
            val found = scanSubnetForCamera(prefix, ptpPort, socketFactory, dispatchers)
            if (found != null) {
                diagnosticsSink.record(
                    DiagChannel.PTP_IP,
                    DiagSeverity.INFO,
                    "Discovery",
                    "Subnet sweep found $found (${System.currentTimeMillis() - t0}ms)",
                )
                return@withContext found
            }
        }
        diagnosticsSink.record(
            DiagChannel.PTP_IP,
            DiagSeverity.WARN,
            "Discovery",
            "No camera host found (${System.currentTimeMillis() - t0}ms)",
        )
        null
    }

    fun isLikelySonyHost(
        host: String,
        ptpPort: Int,
        socketFactory: SocketFactory?,
        timeoutMs: Int,
    ): Boolean {
        if (isTcpPortOpen(host, ptpPort, socketFactory, timeoutMs)) return true
        if (!isTcpPortOpen(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT, socketFactory, timeoutMs)) return false

        // Ignore Linux/Windows OpenSSH servers on a home LAN when scanning for Sony Access Authen. SSH.
        val banner = readSshBanner(host, socketFactory, timeoutMs)
        return !banner.isNullOrEmpty() &&
            !banner.contains("OpenSSH", ignoreCase = true) &&
            !banner.contains("dropbear", ignoreCase = true)
    }

    fun probePtpPorts(
        host: String,
        ptpPort: Int,
        socketFactory: SocketFactory?,
        timeoutMs: Int,
    ): Set<Int> {
        val open = LinkedHashSet<Int>()
        if (isTcpPortOpen(host, ptpPort, socketFactory, timeoutMs)) {
            open.add(ptpPort)
        }
        if (isTcpPortOpen(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT, socketFactory, timeoutMs)) {
            open.add(PtpConstants.SSH_ACCESS_AUTHEN_PORT)
        }
        return open
    }

    fun isTcpPortOpen(
        host: String,
        port: Int,
        socketFactory: SocketFactory?,
        timeoutMs: Int,
    ): Boolean = runCatching {
        val factory = socketFactory ?: SocketFactory.getDefault()
        factory.createSocket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    private fun probeSsdp(timeoutMs: Int): String? {
        val searchTargets = listOf(
            "urn:schemas-sony-com:service:ScalarWebAPI:1",
            "upnp:rootdevice",
        )
        for (st in searchTargets) {
            val hit = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = timeoutMs
                    val query = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: $st\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    val dest = InetAddress.getByName("239.255.255.250")
                    socket.send(DatagramPacket(query, query.size, dest, 1900))
                    val buf = ByteArray(2048)
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                    if (st.contains("ScalarWebAPI") ||
                        text.contains("Sony", ignoreCase = true) ||
                        text.contains("ScalarWebAPI", ignoreCase = true)
                    ) {
                        packet.address.hostAddress
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (hit != null) return hit
        }
        return null
    }

    private suspend fun scanSubnetForCamera(
        subnetPrefix: String,
        ptpPort: Int,
        socketFactory: SocketFactory?,
        dispatchers: AppDispatchers,
    ): String? = channelFlow {
        val semaphore = Semaphore(48)
        coroutineScope {
            for (hostOctet in 1..254) {
                launch(dispatchers.io) {
                    semaphore.withPermit {
                        val candidate = "$subnetPrefix.$hostOctet"
                        if (isLikelySonyHost(candidate, ptpPort, socketFactory, timeoutMs = 260)) {
                            trySend(candidate)
                        }
                    }
                }
            }
        }
    }.firstOrNull()

    private fun readSshBanner(host: String, socketFactory: SocketFactory?, timeoutMs: Int): String? = runCatching {
        val factory = socketFactory ?: SocketFactory.getDefault()
        factory.createSocket().use { socket ->
            socket.connect(InetSocketAddress(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT), timeoutMs)
            socket.soTimeout = timeoutMs
            val buf = ByteArray(96)
            val n = socket.getInputStream().read(buf)
            if (n > 0) String(buf, 0, n, Charsets.US_ASCII).trim().ifEmpty { null } else null
        }
    }.getOrNull()

    private fun localWifiSubnetPrefixes(): List<String> {
        val prefixes = LinkedHashSet<String>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }
            .getOrNull()
            ?.toList()
            ?.sortedBy { interfacePriority(it.name) }
            ?: return emptyList()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback || iface.isPointToPoint || isVirtualOrCellular(iface.name)) {
                continue
            }
            for (addr in iface.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    val parts = host.split('.')
                    if (parts.size == 4) {
                        prefixes.add("${parts[0]}.${parts[1]}.${parts[2]}")
                    }
                }
            }
        }
        return prefixes.toList()
    }

    private fun interfacePriority(ifaceName: String): Int {
        val lower = ifaceName.lowercase()
        return when {
            lower.startsWith("ap") || lower.startsWith("swlan") -> 0
            lower.startsWith("wlan") -> 1
            else -> 2
        }
    }

    private fun isVirtualOrCellular(ifaceName: String): Boolean {
        val name = ifaceName.lowercase()
        return name.startsWith("tun") || name.startsWith("tap") || name.startsWith("wg") ||
            name.startsWith("tailscale") || name.startsWith("rmnet") || name.startsWith("ccmni")
    }
}
