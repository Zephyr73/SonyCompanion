package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.AppDispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory
import kotlin.concurrent.thread

class PtpIpDiscoveryTest {

    @Test
    fun `isTcpPortOpen returns true for listening socket and false for closed port`() {
        val server = ServerSocket(0)
        val openPort = server.localPort
        val acceptThread = thread(isDaemon = true) {
            runCatching { server.accept().close() }
        }
        try {
            assertTrue(PtpIpDiscovery.isTcpPortOpen("127.0.0.1", openPort, socketFactory = null, timeoutMs = 500))
        } finally {
            server.close()
            acceptThread.join(500)
        }

        assertFalse(PtpIpDiscovery.isTcpPortOpen("127.0.0.1", openPort, socketFactory = null, timeoutMs = 250))
    }

    @Test
    fun `isLikelySonyHost accepts open PTP port and rejects OpenSSH banner`() {
        val ptpServer = ServerSocket(0)
        val openPort = ptpServer.localPort
        val ptpAcceptThread = thread(isDaemon = true) {
            runCatching {
                repeat(2) {
                    ptpServer.accept().close()
                }
            }
        }
        try {
            assertTrue(
                PtpIpDiscovery.isLikelySonyHost(
                    host = "127.0.0.1",
                    ptpPort = openPort,
                    socketFactory = null,
                    timeoutMs = 500,
                ),
            )
            assertEquals(
                setOf(openPort),
                PtpIpDiscovery.probePtpPorts(
                    host = "127.0.0.1",
                    ptpPort = openPort,
                    socketFactory = null,
                    timeoutMs = 500,
                ).intersect(setOf(openPort)),
            )
        } finally {
            ptpServer.close()
            ptpAcceptThread.join(500)
        }

        // Simulate port 22 OpenSSH server when PTP port is closed -> must NOT misidentify as Sony camera.
        val openSshMock = ServerSocket(0)
        val sshMockPort = openSshMock.localPort
        val sshThread = thread(isDaemon = true) {
            runCatching {
                repeat(2) {
                    openSshMock.accept().use { sock ->
                        sock.getOutputStream().write("SSH-2.0-OpenSSH_9.6\r\n".toByteArray())
                        sock.getOutputStream().flush()
                    }
                }
            }
        }
        val redirectingFactory = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) {
                    val inet = endpoint as InetSocketAddress
                    val mappedPort = when (inet.port) {
                        PtpConstants.SSH_ACCESS_AUTHEN_PORT -> sshMockPort
                        else -> inet.port
                    }
                    super.connect(InetSocketAddress("127.0.0.1", mappedPort), timeout)
                }
            }

            override fun createSocket(host: String, port: Int): Socket = error("Unused")
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = error("Unused")
            override fun createSocket(host: InetAddress, port: Int): Socket = error("Unused")
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = error("Unused")
        }
        try {
            assertFalse(
                PtpIpDiscovery.isLikelySonyHost(
                    host = "127.0.0.1",
                    ptpPort = openPort,
                    socketFactory = redirectingFactory,
                    timeoutMs = 500,
                ),
            )
        } finally {
            openSshMock.close()
            sshThread.join(500)
        }
    }

    @Test
    fun `isLikelySonyHost rejects SSH port that closes immediately on EOF`() {
        val closedPtpPort = ServerSocket(0).use { it.localPort }
        val eofSshMock = ServerSocket(0)
        val eofSshPort = eofSshMock.localPort
        val eofThread = thread(isDaemon = true) {
            runCatching {
                repeat(2) {
                    eofSshMock.accept().close()
                }
            }
        }
        val redirectingFactory = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) {
                    val inet = endpoint as InetSocketAddress
                    val mappedPort = when (inet.port) {
                        PtpConstants.SSH_ACCESS_AUTHEN_PORT -> eofSshPort
                        else -> inet.port
                    }
                    super.connect(InetSocketAddress("127.0.0.1", mappedPort), timeout)
                }
            }

            override fun createSocket(host: String, port: Int): Socket = error("Unused")
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = error("Unused")
            override fun createSocket(host: InetAddress, port: Int): Socket = error("Unused")
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = error("Unused")
        }
        try {
            assertFalse(
                PtpIpDiscovery.isLikelySonyHost(
                    host = "127.0.0.1",
                    ptpPort = closedPtpPort,
                    socketFactory = redirectingFactory,
                    timeoutMs = 500,
                ),
            )
        } finally {
            eofSshMock.close()
            eofThread.join(500)
        }
    }

    @Test
    fun `discoverCameraHost resolves mapped direct camera IP and returns null when offline`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val testDispatchers = AppDispatchers(io = dispatcher, default = dispatcher, main = dispatcher)

        val directServer = ServerSocket(0)
        val ptpTestPort = directServer.localPort
        val acceptThread = thread(isDaemon = true) {
            runCatching { directServer.accept().close() }
        }
        val onlineFactory = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) {
                    val inet = endpoint as InetSocketAddress
                    if (inet.hostString == PtpConstants.DEFAULT_CAMERA_DIRECT_IP && inet.port == ptpTestPort) {
                        super.connect(InetSocketAddress("127.0.0.1", ptpTestPort), timeout)
                    } else {
                        throw IOException("Refused in test")
                    }
                }
            }

            override fun createSocket(host: String, port: Int): Socket = error("Unused")
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = error("Unused")
            override fun createSocket(host: InetAddress, port: Int): Socket = error("Unused")
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = error("Unused")
        }
        try {
            val found = PtpIpDiscovery.discoverCameraHost(
                ptpPort = ptpTestPort,
                socketFactory = onlineFactory,
                timeoutMs = 300,
                dispatchers = testDispatchers,
            )
            assertEquals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, found)
        } finally {
            directServer.close()
            acceptThread.join(500)
        }

        val offlineFactory = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) {
                    throw IOException("Offline in test")
                }
            }

            override fun createSocket(host: String, port: Int): Socket = error("Unused")
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = error("Unused")
            override fun createSocket(host: InetAddress, port: Int): Socket = error("Unused")
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = error("Unused")
        }
        val missing = PtpIpDiscovery.discoverCameraHost(
            ptpPort = ptpTestPort,
            socketFactory = offlineFactory,
            timeoutMs = 100,
            dispatchers = testDispatchers,
        )
        assertNull(missing)
    }
}
