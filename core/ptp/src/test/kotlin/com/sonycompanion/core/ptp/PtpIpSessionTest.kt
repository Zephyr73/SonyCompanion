package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.SocketFactory
import kotlin.concurrent.thread

class PtpIpSessionTest {

    @Test
    fun `openRemoteEndpoint performs InitCommand InitEvent and forwards PKT_EVENT 0xC203`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val listenerAttached = CountDownLatch(1)
        val eventReceived = CountDownLatch(1)
        val receivedEventCode = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            server.use { srv ->
                val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                val cmdOut = cmdSock.getOutputStream()

                // 1. Read InitCommandRequest -> reply InitCommandAck (connNum = 42)
                readFullPacket(cmdIn)
                val ackCmd = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(16)
                    putInt(2) // PKT_INIT_COMMAND_ACK
                    putInt(42)
                    putInt(0)
                }.array()
                cmdOut.write(ackCmd)
                cmdOut.flush()

                // 2. Accept Event socket -> read InitEventRequest -> reply InitEventAck
                val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                val evtOut = evtSock.getOutputStream()
                readFullPacket(evtIn)
                val ackEvt = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(8)
                    putInt(4) // PKT_INIT_EVENT_ACK
                }.array()
                evtOut.write(ackEvt)
                evtOut.flush()

                // Push asynchronous PKT_EVENT (0xC203) once client registers its listener
                val evtPushThread = thread(isDaemon = true) {
                    if (listenerAttached.await(3, TimeUnit.SECONDS)) {
                        val evt = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).apply {
                            putInt(14)
                            putInt(8) // PKT_EVENT
                            putShort(PtpConstants.EVENT_SONY_PROPERTY_CHANGED.toShort())
                            putInt(1)
                        }.array()
                        runCatching {
                            evtOut.write(evt)
                            evtOut.flush()
                        }
                    }
                }

                // 3. Handle OpenSession, GetDeviceInfo, SDIO handshake (respond RESP_OK to each)
                try {
                    while (!cmdSock.isClosed) {
                        val (pktType, payload) = readFullPacket(cmdIn)
                        if (pktType == 6) {
                            val txId = ByteBuffer.wrap(payload, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            val resp = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).apply {
                                putInt(14)
                                putInt(7) // PKT_CMD_RESPONSE
                                putShort(PtpConstants.RESP_OK.toShort())
                                putInt(txId)
                            }.array()
                            cmdOut.write(resp)
                            cmdOut.flush()
                        }
                    }
                } catch (_: IOException) {
                } finally {
                    evtPushThread.join(500)
                    cmdSock.close()
                    evtSock.close()
                }
            }
        }

        val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = port)
        val (endpoint, caps) = session.openRemoteEndpoint(
            WifiPtpConfig(host = "127.0.0.1", useAccessAuthenSsh = false),
        )
        try {
            endpoint.setEventListener { code ->
                if (code == PtpConstants.EVENT_SONY_PROPERTY_CHANGED) {
                    receivedEventCode.set(code)
                    eventReceived.countDown()
                }
            }
            listenerAttached.countDown()
            assertTrue(caps.transportLabel.contains("127.0.0.1"))
            assertEquals(PtpIpTransportMode.DIRECT_PTPIP, session.lastTransportMode.value)
            assertTrue("Expected PKT_EVENT 0xC203 callback", eventReceived.await(3, TimeUnit.SECONDS))
            assertEquals(PtpConstants.EVENT_SONY_PROPERTY_CHANGED, receivedEventCode.get())
            session.clearLastTransportMode()
            assertNull(session.lastTransportMode.value)
        } finally {
            endpoint.close()
            serverThread.join(1_000)
        }
    }

    @Test
    fun `openRemoteEndpoint resets event socket soTimeout to 0 after handshake`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val createdSockets = java.util.Collections.synchronizedList(mutableListOf<Socket>())
        val trackingFactory = object : SocketFactory() {
            override fun createSocket(): Socket = Socket().also { createdSockets.add(it) }
            override fun createSocket(host: String, port: Int): Socket = Socket(host, port).also { createdSockets.add(it) }
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                Socket(host, port, localHost, localPort).also { createdSockets.add(it) }
            override fun createSocket(host: InetAddress, port: Int): Socket = Socket(host, port).also { createdSockets.add(it) }
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                Socket(address, port, localAddress, localPort).also { createdSockets.add(it) }
        }

        val serverThread = thread(isDaemon = true) {
            server.use { srv ->
                val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                val cmdOut = cmdSock.getOutputStream()
                readFullPacket(cmdIn)
                cmdOut.write(
                    ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(16)
                        putInt(2) // PKT_INIT_COMMAND_ACK
                        putInt(7)
                        putInt(0)
                    }.array(),
                )
                cmdOut.flush()

                val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                val evtOut = evtSock.getOutputStream()
                readFullPacket(evtIn)
                evtOut.write(
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(8)
                        putInt(4) // PKT_INIT_EVENT_ACK
                    }.array(),
                )
                evtOut.flush()

                try {
                    while (!cmdSock.isClosed) {
                        val (pktType, payload) = readFullPacket(cmdIn)
                        if (pktType == 6) {
                            val txId = ByteBuffer.wrap(payload, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            cmdOut.write(
                                ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).apply {
                                    putInt(14)
                                    putInt(7) // PKT_CMD_RESPONSE
                                    putShort(PtpConstants.RESP_OK.toShort())
                                    putInt(txId)
                                }.array(),
                            )
                            cmdOut.flush()
                        }
                    }
                } catch (_: IOException) {
                } finally {
                    cmdSock.close()
                    evtSock.close()
                }
            }
        }

        val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = port)
        val (endpoint, _) = session.openRemoteEndpoint(
            WifiPtpConfig(host = "127.0.0.1", useAccessAuthenSsh = false, socketFactory = trackingFactory),
        )
        try {
            val openSockets = createdSockets.filter { !it.isClosed }
            assertEquals("Expected cmd and evt sockets to remain open", 2, openSockets.size)
            val evtSocket = openSockets.last()
            assertEquals("Event socket soTimeout must be reset to 0 after InitEventAck", 0, evtSocket.soTimeout)
        } finally {
            endpoint.close()
            serverThread.join(1_000)
        }
    }

    @Test
    fun `abortActiveSession closes sockets opened by withRemoteTransport and turnOffCameraWifi`() {
        // 1. Verify withRemoteTransport registers activeConnection so abortActiveSession() closes it.
        run {
            val server = ServerSocket(0)
            val port = server.localPort
            val serverThread = thread(isDaemon = true) {
                server.use { srv ->
                    val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                    val cmdOut = cmdSock.getOutputStream()
                    readFullPacket(cmdIn)
                    cmdOut.write(
                        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                            putInt(16)
                            putInt(2) // PKT_INIT_COMMAND_ACK
                            putInt(11)
                            putInt(0)
                        }.array(),
                    )
                    cmdOut.flush()

                    val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                    val evtOut = evtSock.getOutputStream()
                    readFullPacket(evtIn)
                    evtOut.write(
                        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                            putInt(8)
                            putInt(4) // PKT_INIT_EVENT_ACK
                        }.array(),
                    )
                    evtOut.flush()

                    try {
                        while (!cmdSock.isClosed) {
                            val (pktType, payload) = readFullPacket(cmdIn)
                            if (pktType == 6) {
                                val txId = ByteBuffer.wrap(payload, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int
                                cmdOut.write(
                                    ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).apply {
                                        putInt(14)
                                        putInt(7) // PKT_CMD_RESPONSE
                                        putShort(PtpConstants.RESP_OK.toShort())
                                        putInt(txId)
                                    }.array(),
                                )
                                cmdOut.flush()
                            }
                        }
                    } catch (_: IOException) {
                    } finally {
                        cmdSock.close()
                        evtSock.close()
                    }
                }
            }

            val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = port)
            val result = kotlinx.coroutines.runBlocking {
                session.withRemoteTransport(WifiPtpConfig(host = "127.0.0.1")) { transport ->
                    session.abortActiveSession()
                    transport.openSdioSession()
                }
            }
            serverThread.join(1_000)
            assertTrue("Expected withRemoteTransport command to fail after abortActiveSession()", result.isFailure)
        }

        // 2. Verify turnOffCameraWifi registers activeConnection so abortActiveSession() unblocks it.
        run {
            val server = ServerSocket(0)
            val port = server.localPort
            val openSessionReceived = CountDownLatch(1)
            val serverThread = thread(isDaemon = true) {
                server.use { srv ->
                    val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                    val cmdOut = cmdSock.getOutputStream()
                    readFullPacket(cmdIn)
                    cmdOut.write(
                        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                            putInt(16)
                            putInt(2) // PKT_INIT_COMMAND_ACK
                            putInt(12)
                            putInt(0)
                        }.array(),
                    )
                    cmdOut.flush()

                    val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                    val evtOut = evtSock.getOutputStream()
                    readFullPacket(evtIn)
                    evtOut.write(
                        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                            putInt(8)
                            putInt(4) // PKT_INIT_EVENT_ACK
                        }.array(),
                    )
                    evtOut.flush()

                    try {
                        // Read OpenSession request and intentionally stall without replying until client aborts.
                        readFullPacket(cmdIn)
                        openSessionReceived.countDown()
                        // Wait until client closes the socket.
                        while (cmdIn.read() != -1) { /* drain */ }
                    } catch (_: IOException) {
                    } finally {
                        cmdSock.close()
                        evtSock.close()
                    }
                }
            }

            val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = port)
            val turnOffResult = AtomicReference<Result<Unit>?>(null)
            val finished = CountDownLatch(1)
            val callerThread = thread(isDaemon = true) {
                turnOffResult.set(
                    kotlinx.coroutines.runBlocking {
                        session.turnOffCameraWifi(WifiPtpConfig(host = "127.0.0.1"))
                    },
                )
                finished.countDown()
            }

            assertTrue("Expected OpenSession to reach mock server", openSessionReceived.await(3, TimeUnit.SECONDS))
            session.abortActiveSession()
            assertTrue("Expected turnOffCameraWifi to abort promptly", finished.await(3, TimeUnit.SECONDS))
            assertTrue("Expected aborted turnOffCameraWifi to fail", turnOffResult.get()?.isFailure == true)
            callerThread.join(1_000)
            serverThread.join(1_000)
        }
    }

    @Test
    fun `openRemoteEndpoint closes evtSocket when InitEvent read fails`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val createdSockets = java.util.Collections.synchronizedList(mutableListOf<Socket>())
        val trackingFactory = object : SocketFactory() {
            override fun createSocket(): Socket = Socket().also { createdSockets.add(it) }
            override fun createSocket(host: String, port: Int): Socket = Socket(host, port).also { createdSockets.add(it) }
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                Socket(host, port, localHost, localPort).also { createdSockets.add(it) }
            override fun createSocket(host: InetAddress, port: Int): Socket = Socket(host, port).also { createdSockets.add(it) }
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                Socket(address, port, localAddress, localPort).also { createdSockets.add(it) }
        }

        val serverThread = thread(isDaemon = true) {
            server.use { srv ->
                val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                val cmdOut = cmdSock.getOutputStream()
                readFullPacket(cmdIn)
                cmdOut.write(
                    ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(16)
                        putInt(2) // PKT_INIT_COMMAND_ACK
                        putInt(99)
                        putInt(0)
                    }.array(),
                )
                cmdOut.flush()

                // Accept event socket, read InitEventRequest, then drop connection without replying.
                val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                readFullPacket(evtIn)
                evtSock.close()
                cmdSock.close()
            }
        }

        val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = port)
        try {
            session.openRemoteEndpoint(
                WifiPtpConfig(host = "127.0.0.1", useAccessAuthenSsh = false, socketFactory = trackingFactory),
            )
            fail("Expected openRemoteEndpoint to fail when InitEventAck is dropped")
        } catch (_: Throwable) {
            // Expected
        } finally {
            serverThread.join(1_000)
        }

        assertTrue("Expected at least cmd and evt sockets to be created", createdSockets.size >= 2)
        assertTrue(
            "All created sockets (including evtSocket) must be closed on handshake failure",
            createdSockets.all { it.isClosed },
        )
    }

    @Test
    fun `first SSH connection pins host key and second connection with same key passes host verification`() {
        val knownHosts = createTempKnownHostsFile()
        try {
            val edKey = generateEd25519KeyPair()
            MockSshKexServer("ssh-ed25519", edKey).use { server ->
                val firstError = attemptSshConnect(server.port, knownHosts)
                assertFalse(
                    "First TOFU connection should not fail host-key check: ${firstError.message}",
                    firstError.message.orEmpty().contains("Camera SSH host key changed"),
                )
                assertEquals("Expected SSH_MSG_NEWKEYS on first TOFU connect", 1, server.newKeysCount.get())
                val pinned = knownHosts.readText()
                assertTrue("Expected host key to be pinned for 127.0.0.1, got: '$pinned'", pinned.contains("127.0.0.1"))
                assertTrue("Expected ssh-ed25519 key to be pinned, got: '$pinned'", pinned.contains("ssh-ed25519"))

                val secondError = attemptSshConnect(server.port, knownHosts)
                assertFalse(
                    "Second connection with same key should pass host-key check: ${secondError.message}",
                    secondError.message.orEmpty().contains("Camera SSH host key changed"),
                )
                assertEquals("Expected SSH_MSG_NEWKEYS on second connect with same key", 2, server.newKeysCount.get())
                assertEquals(pinned, knownHosts.readText())
            }
        } finally {
            knownHosts.delete()
        }
    }

    @Test
    fun `SSH connection rejects different host key of same algorithm and preserves knownHosts`() {
        val knownHosts = createTempKnownHostsFile()
        try {
            val pinnedKey = generateEd25519KeyPair()
            val changedKey = generateEd25519KeyPair()
            val pinnedContent = MockSshKexServer("ssh-ed25519", pinnedKey).use { server ->
                attemptSshConnect(server.port, knownHosts)
                assertEquals(1, server.newKeysCount.get())
                knownHosts.readText().also { assertTrue(it.contains("ssh-ed25519")) }
            }

            MockSshKexServer("ssh-ed25519", changedKey).use { server ->
                val err = attemptSshConnect(server.port, knownHosts)
                assertTrue(
                    "Expected 'Camera SSH host key changed' error, got: ${err.message}",
                    err.message.orEmpty().contains("Camera SSH host key changed"),
                )
                assertEquals("Client must NOT send SSH_MSG_NEWKEYS for changed key", 0, server.newKeysCount.get())
                assertEquals("knownHostsFile must remain unchanged", pinnedContent, knownHosts.readText())
            }
        } finally {
            knownHosts.delete()
        }
    }

    @Test
    fun `SSH connection rejects different host key of different algorithm and preserves knownHosts`() {
        val knownHosts = createTempKnownHostsFile()
        try {
            val pinnedEdKey = generateEd25519KeyPair()
            val rsaKey = generateRsaKeyPair()
            val pinnedContent = MockSshKexServer("ssh-ed25519", pinnedEdKey).use { server ->
                attemptSshConnect(server.port, knownHosts)
                assertEquals(1, server.newKeysCount.get())
                knownHosts.readText().also { assertTrue(it.contains("ssh-ed25519")) }
            }

            MockSshKexServer("rsa-sha2-256", rsaKey).use { server ->
                val err = attemptSshConnect(server.port, knownHosts)
                assertTrue(
                    "Expected 'Camera SSH host key changed' error, got: ${err.message}",
                    err.message.orEmpty().contains("Camera SSH host key changed"),
                )
                assertEquals("Client must NOT send SSH_MSG_NEWKEYS for different-algorithm key", 0, server.newKeysCount.get())
                assertEquals("knownHostsFile must remain unchanged", pinnedContent, knownHosts.readText())
            }
        } finally {
            knownHosts.delete()
        }
    }

    @Test
    fun `SSH connection authenticates via keyboard-interactive and records SSH_TUNNEL transport`() {
        val knownHosts = createTempKnownHostsFile()
        try {
            val edKey = generateEd25519KeyPair()
            MockSshKexServer(
                hostKeyAlgorithm = "ssh-ed25519",
                hostKeyPair = edKey,
                handleKeyboardInteractiveAuth = true,
                expectedPassword = "pw",
            ).use { server ->
                val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = 15740)
                val config = WifiPtpConfig(
                    host = "127.0.0.1",
                    useAccessAuthenSsh = true,
                    sshUsername = "sony",
                    sshPassword = "pw",
                    socketFactory = RedirectingSshSocketFactory(sshPort = server.port, refusedPort = 15740),
                    knownHostsFile = knownHosts,
                )
                val postAuthError = try {
                    val (endpoint, _) = session.openRemoteEndpoint(config)
                    endpoint.close()
                    null
                } catch (t: Throwable) {
                    t
                }
                assertFalse(
                    "keyboard-interactive auth should succeed, got: ${postAuthError?.message}",
                    postAuthError?.message.orEmpty().contains("Auth fail", ignoreCase = true),
                )
                assertEquals("pw", server.receivedKeyboardInteractivePassword.get())
                assertTrue("Expected mock SSH server to report auth success", server.authSucceeded.get())
                assertEquals("localhost", server.requestedForwardHost.get())
                assertEquals(15740, server.requestedForwardPort.get())
                assertEquals(PtpIpTransportMode.SSH_TUNNEL, session.lastTransportMode.value)
                val pinned = knownHosts.readText()
                assertTrue("Expected host key to be pinned for 127.0.0.1, got: '$pinned'", pinned.contains("127.0.0.1"))
                assertTrue("Expected ssh-ed25519 key to be pinned, got: '$pinned'", pinned.contains("ssh-ed25519"))
            }
        } finally {
            knownHosts.delete()
        }
    }

    @Test
    fun `SSH auth failure error message omits sshUsername`() {
        val knownHosts = createTempKnownHostsFile()
        try {
            val edKey = generateEd25519KeyPair()
            MockSshKexServer("ssh-ed25519", edKey).use { server ->
                val err = attemptSshConnect(server.port, knownHosts, sshUsername = "secret-alice")
                val msg = err.message.orEmpty()
                assertTrue("Expected SSH failure prefix, got: $msg", msg.startsWith("SSH Access Authen. failed at 127.0.0.1:"))
                assertFalse("Error message must not leak sshUsername: $msg", msg.contains("secret-alice"))
            }
        } finally {
            knownHosts.delete()
        }
    }

    private fun createTempKnownHostsFile(): File =
        File.createTempFile("sonycompanion-ssh-known-hosts-", ".tmp")

    private fun attemptSshConnect(
        sshPort: Int,
        knownHosts: File,
        sshUsername: String = "sony",
    ): Throwable {
        val session = PtpIpSession(DiagnosticsSink.NoOp, ptpPort = 15740)
        val config = WifiPtpConfig(
            host = "127.0.0.1",
            useAccessAuthenSsh = true,
            sshUsername = sshUsername,
            sshPassword = "pw",
            socketFactory = RedirectingSshSocketFactory(sshPort = sshPort, refusedPort = 15740),
            knownHostsFile = knownHosts,
        )
        return try {
            val (endpoint, _) = session.openRemoteEndpoint(config)
            endpoint.close()
            fail("Expected mock SSH server to terminate after KEX/NEWKEYS")
            error("unreachable")
        } catch (t: Throwable) {
            t
        }
    }

    private fun generateEd25519KeyPair(): KeyPair =
        KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    private fun generateRsaKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private class RedirectingSshSocketFactory(
        private val sshPort: Int,
        private val refusedPort: Int,
    ) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val target = endpoint as InetSocketAddress
                when (target.port) {
                    PtpConstants.SSH_ACCESS_AUTHEN_PORT ->
                        super.connect(InetSocketAddress("127.0.0.1", sshPort), timeout)
                    refusedPort -> throw ConnectException("Port $refusedPort refused by test")
                    else -> super.connect(endpoint, timeout)
                }
            }
        }

        override fun createSocket(host: String, port: Int): Socket = when (port) {
            PtpConstants.SSH_ACCESS_AUTHEN_PORT -> Socket("127.0.0.1", sshPort)
            refusedPort -> throw ConnectException("Port $refusedPort refused by test")
            else -> Socket(host, port)
        }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException("Unused in test")

        override fun createSocket(host: InetAddress, port: Int): Socket =
            throw UnsupportedOperationException("Unused in test")

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException("Unused in test")
    }

    /**
     * Minimal pure-JDK SSH-2.0 server implementing RFC 4253 / 5656 / 8332 / 8709 KEX just far
     * enough to exercise JSch's real `Session.checkHost()` and observe `SSH_MSG_NEWKEYS` (type 21).
     */
    private class MockSshKexServer(
        private val hostKeyAlgorithm: String,
        private val hostKeyPair: KeyPair,
        private val handleKeyboardInteractiveAuth: Boolean = false,
        private val expectedPassword: String = "pw",
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int = serverSocket.localPort
        val newKeysCount = AtomicInteger(0)
        val authSucceeded = AtomicBoolean(false)
        val receivedKeyboardInteractivePassword = AtomicReference<String?>(null)
        val requestedForwardHost = AtomicReference<String?>(null)
        val requestedForwardPort = AtomicInteger(-1)

        @Volatile
        private var closed = false

        private val acceptThread = thread(isDaemon = true, name = "mock-ssh-kex-$port") {
            while (!closed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                client.use { sock ->
                    runCatching { handleClient(sock) }
                }
            }
        }

        private fun handleClient(sock: Socket) {
            sock.soTimeout = 3_000
            val input = sock.getInputStream()
            val output = sock.getOutputStream()

            val serverBanner = "SSH-2.0-MockSonyCamera"
            output.write("$serverBanner\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()

            // Probe connections close immediately without sending an SSH banner.
            val clientBanner = readBannerLine(input) ?: return
            if (!clientBanner.startsWith("SSH-2.0-")) return

            var c2sSeq = 0
            var s2cSeq = 0

            val clientKexInit = readSshPacket(input) ?: return
            c2sSeq++
            if (clientKexInit.isEmpty() || clientKexInit[0].toInt() != SSH_MSG_KEXINIT) return

            val serverKexInit = buildServerKexInit(hostKeyAlgorithm)
            writeSshPacket(output, serverKexInit)
            s2cSeq++

            var ecdhInit: ByteArray? = null
            while (ecdhInit == null) {
                val pkt = readSshPacket(input) ?: return
                c2sSeq++
                val type = pkt.firstOrNull()?.toInt()?.and(0xFF) ?: return
                if (type == SSH_MSG_KEX_ECDH_INIT) {
                    ecdhInit = pkt
                }
            }

            val qClient = readSshString(ecdhInit, offset = 1).first
            val ecPair = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"))
            }.generateKeyPair()
            val ecPub = ecPair.public as ECPublicKey
            val qServer = encodeUncompressedEcPoint(ecPub)

            val agreement = KeyAgreement.getInstance("ECDH").apply {
                init(ecPair.private)
                doPhase(decodeUncompressedEcPoint(qClient, ecPub), true)
            }
            val sharedSecret = BigInteger(1, agreement.generateSecret())

            val hostKeyBlob = encodeHostKeyBlob(hostKeyAlgorithm, hostKeyPair)
            val exchangeHash = computeExchangeHash(
                clientBanner = clientBanner,
                serverBanner = serverBanner,
                clientKexInit = clientKexInit,
                serverKexInit = serverKexInit,
                hostKeyBlob = hostKeyBlob,
                qClient = qClient,
                qServer = qServer,
                sharedSecret = sharedSecret,
            )
            val sigBlob = signExchangeHash(hostKeyAlgorithm, hostKeyPair, exchangeHash)

            val reply = ByteArrayOutputStream().apply {
                write(SSH_MSG_KEX_ECDH_REPLY)
                writeSshString(this, hostKeyBlob)
                writeSshString(this, qServer)
                writeSshString(this, sigBlob)
            }.toByteArray()
            writeSshPacket(output, reply)
            s2cSeq++

            // Wait for client's SSH_MSG_NEWKEYS (21) or disconnect on host-key rejection.
            while (true) {
                val next = readSshPacket(input) ?: return
                c2sSeq++
                val type = next.firstOrNull()?.toInt()?.and(0xFF) ?: return
                if (type == SSH_MSG_NEWKEYS) {
                    newKeysCount.incrementAndGet()
                    break
                }
            }

            if (!handleKeyboardInteractiveAuth) return

            // Send server NEWKEYS before switching to AES-128-CTR + HMAC-SHA256 framing.
            writeSshPacket(output, byteArrayOf(SSH_MSG_NEWKEYS.toByte()))
            s2cSeq++

            val crypto = EncryptedSshChannel(
                input = input,
                output = output,
                sharedSecret = sharedSecret,
                exchangeHash = exchangeHash,
                c2sSeq = c2sSeq,
                s2cSeq = s2cSeq,
            )
            handleEncryptedKeyboardInteractiveAuth(crypto)
        }

        private fun handleEncryptedKeyboardInteractiveAuth(channel: EncryptedSshChannel) {
            while (true) {
                val pkt = channel.readPacket() ?: return
                val type = pkt.firstOrNull()?.toInt()?.and(0xFF) ?: return
                when (type) {
                    SSH_MSG_SERVICE_REQUEST -> {
                        val (serviceBytes, _) = readSshString(pkt, offset = 1)
                        val serviceName = String(serviceBytes, Charsets.US_ASCII)
                        if (serviceName == "ssh-userauth") {
                            val accept = ByteArrayOutputStream().apply {
                                write(SSH_MSG_SERVICE_ACCEPT)
                                writeSshString(this, serviceBytes)
                            }.toByteArray()
                            channel.writePacket(accept)
                        }
                    }
                    SSH_MSG_USERAUTH_REQUEST -> {
                        val (_, afterUser) = readSshString(pkt, offset = 1)
                        val (_, afterService) = readSshString(pkt, offset = afterUser)
                        val (methodBytes, _) = readSshString(pkt, offset = afterService)
                        val method = String(methodBytes, Charsets.US_ASCII)
                        if (method == "keyboard-interactive") {
                            val infoReq = ByteArrayOutputStream().apply {
                                write(SSH_MSG_USERAUTH_INFO_REQUEST)
                                writeSshString(this, ByteArray(0)) // name
                                writeSshString(this, ByteArray(0)) // instruction
                                writeSshString(this, ByteArray(0)) // language tag
                                writeInt(this, 1) // num-prompts
                                writeSshString(this, "Password: ".toByteArray(Charsets.US_ASCII))
                                write(0) // echo = false
                            }.toByteArray()
                            channel.writePacket(infoReq)
                        } else {
                            val fail = ByteArrayOutputStream().apply {
                                write(SSH_MSG_USERAUTH_FAILURE)
                                writeSshNameList(this, "keyboard-interactive")
                                write(0) // partial success = false
                            }.toByteArray()
                            channel.writePacket(fail)
                        }
                    }
                    SSH_MSG_USERAUTH_INFO_RESPONSE -> {
                        val numResponses = ByteBuffer.wrap(pkt, 1, 4).order(ByteOrder.BIG_ENDIAN).int
                        val response = if (numResponses >= 1) {
                            String(readSshString(pkt, offset = 5).first, Charsets.UTF_8)
                        } else {
                            null
                        }
                        receivedKeyboardInteractivePassword.set(response)
                        if (response == expectedPassword) {
                            channel.writePacket(byteArrayOf(SSH_MSG_USERAUTH_SUCCESS.toByte()))
                            authSucceeded.set(true)
                            // Wait for client's direct-tcpip SSH_MSG_CHANNEL_OPEN (90) to inspect forwarded target.
                            while (true) {
                                val next = channel.readPacket() ?: return
                                val nextType = next.firstOrNull()?.toInt()?.and(0xFF) ?: return
                                if (nextType == SSH_MSG_CHANNEL_OPEN) {
                                    val (chanTypeBytes, afterType) = readSshString(next, offset = 1)
                                    val chanType = String(chanTypeBytes, Charsets.US_ASCII)
                                    if (chanType == "direct-tcpip") {
                                        val (hostBytes, afterHost) = readSshString(next, offset = afterType + 12)
                                        val port = ByteBuffer.wrap(next, afterHost, 4).order(ByteOrder.BIG_ENDIAN).int
                                        requestedForwardHost.set(String(hostBytes, Charsets.US_ASCII))
                                        requestedForwardPort.set(port)
                                    }
                                    return
                                }
                            }
                        } else {
                            val fail = ByteArrayOutputStream().apply {
                                write(SSH_MSG_USERAUTH_FAILURE)
                                writeSshNameList(this, "keyboard-interactive")
                                write(0)
                            }.toByteArray()
                            channel.writePacket(fail)
                            return
                        }
                    }
                }
            }
        }

        private class EncryptedSshChannel(
            input: InputStream,
            private val output: OutputStream,
            sharedSecret: BigInteger,
            exchangeHash: ByteArray,
            private var c2sSeq: Int,
            private var s2cSeq: Int,
        ) {
            private val dis = DataInputStream(input)
            private val decCipher: Cipher
            private val encCipher: Cipher
            private val c2sMacKey: SecretKeySpec
            private val s2cMacKey: SecretKeySpec

            init {
                val kMpint = encodeMpintField(sharedSecret)
                fun derive(letter: Char): ByteArray =
                    MessageDigest.getInstance("SHA-256").apply {
                        update(kMpint)
                        update(exchangeHash)
                        update(letter.code.toByte())
                        update(exchangeHash) // session_id == H
                    }.digest()

                val c2sIv = derive('A').copyOf(16)
                val s2cIv = derive('B').copyOf(16)
                val c2sKey = derive('C').copyOf(16)
                val s2cKey = derive('D').copyOf(16)
                c2sMacKey = SecretKeySpec(derive('E'), "HmacSHA256")
                s2cMacKey = SecretKeySpec(derive('F'), "HmacSHA256")

                decCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(c2sKey, "AES"), IvParameterSpec(c2sIv))
                }
                encCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                    init(Cipher.ENCRYPT_MODE, SecretKeySpec(s2cKey, "AES"), IvParameterSpec(s2cIv))
                }
            }

            fun readPacket(): ByteArray? {
                val firstEnc = ByteArray(16)
                try {
                    dis.readFully(firstEnc)
                } catch (_: IOException) {
                    return null
                }
                val firstDec = decCipher.update(firstEnc) ?: return null
                val packetLen = ByteBuffer.wrap(firstDec, 0, 4).order(ByteOrder.BIG_ENDIAN).int
                if (packetLen < 2 || packetLen > 65_536) return null
                val totalLen = 4 + packetLen
                val remaining = totalLen - 16
                val restDec = if (remaining > 0) {
                    val restEnc = ByteArray(remaining)
                    dis.readFully(restEnc)
                    decCipher.update(restEnc) ?: return null
                } else {
                    ByteArray(0)
                }
                val unencrypted = firstDec + restDec
                val macBytes = ByteArray(32)
                dis.readFully(macBytes)
                val expectedMac = computeMac(c2sMacKey, c2sSeq++, unencrypted)
                if (!MessageDigest.isEqual(macBytes, expectedMac)) return null
                val padLen = unencrypted[4].toInt() and 0xFF
                val payloadLen = packetLen - 1 - padLen
                if (payloadLen < 0) return null
                return unencrypted.copyOfRange(5, 5 + payloadLen)
            }

            fun writePacket(payload: ByteArray) {
                val baseLen = 5 + payload.size
                var padLen = (16 - (baseLen % 16)) % 16
                if (padLen < 4) padLen += 16
                val packetLen = 1 + payload.size + padLen
                val unencrypted = ByteBuffer.allocate(4 + packetLen).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(packetLen)
                    put(padLen.toByte())
                    put(payload)
                    put(ByteArray(padLen))
                }.array()
                val mac = computeMac(s2cMacKey, s2cSeq++, unencrypted)
                val encrypted = encCipher.update(unencrypted) ?: ByteArray(0)
                output.write(encrypted)
                output.write(mac)
                output.flush()
            }

            private fun computeMac(key: SecretKeySpec, seq: Int, packet: ByteArray): ByteArray {
                val seqBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(seq).array()
                return Mac.getInstance("HmacSHA256").apply {
                    init(key)
                    update(seqBytes)
                    update(packet)
                }.doFinal()
            }

            private fun encodeMpintField(value: BigInteger): ByteArray {
                val out = ByteArrayOutputStream()
                if (value == BigInteger.ZERO) {
                    out.write(ByteArray(4))
                } else {
                    val bytes = value.toByteArray()
                    out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(bytes.size).array())
                    out.write(bytes)
                }
                return out.toByteArray()
            }
        }

        private fun readBannerLine(input: InputStream): String? {
            val buf = ByteArrayOutputStream()
            while (buf.size() < 256) {
                val b = input.read()
                if (b < 0) return null
                if (b == '\n'.code) {
                    return buf.toString(Charsets.US_ASCII.name()).trimEnd('\r')
                }
                buf.write(b)
            }
            return null
        }

        private fun readSshPacket(input: InputStream): ByteArray? {
            val dis = DataInputStream(input)
            val packetLen = try {
                dis.readInt()
            } catch (_: IOException) {
                return null
            }
            if (packetLen < 2 || packetLen > 65_536) return null
            val padLen = dis.readUnsignedByte()
            val payloadLen = packetLen - 1 - padLen
            if (payloadLen < 0) return null
            val payload = ByteArray(payloadLen)
            dis.readFully(payload)
            if (padLen > 0) dis.readFully(ByteArray(padLen))
            return payload
        }

        private fun writeSshPacket(output: OutputStream, payload: ByteArray) {
            val baseLen = 5 + payload.size
            var padLen = (8 - (baseLen % 8)) % 8
            if (padLen < 4) padLen += 8
            val packetLen = 1 + payload.size + padLen
            val dos = DataOutputStream(output)
            dos.writeInt(packetLen)
            dos.writeByte(padLen)
            dos.write(payload)
            dos.write(ByteArray(padLen))
            dos.flush()
        }

        private fun buildServerKexInit(hostKeyAlgo: String): ByteArray =
            ByteArrayOutputStream().apply {
                write(SSH_MSG_KEXINIT)
                write(ByteArray(16) { it.toByte() })
                writeSshNameList(this, "ecdh-sha2-nistp256")
                writeSshNameList(this, hostKeyAlgo)
                writeSshNameList(this, "aes128-ctr")
                writeSshNameList(this, "aes128-ctr")
                writeSshNameList(this, "hmac-sha2-256")
                writeSshNameList(this, "hmac-sha2-256")
                writeSshNameList(this, "none")
                writeSshNameList(this, "none")
                writeSshNameList(this, "")
                writeSshNameList(this, "")
                write(0) // first_kex_packet_follows = false
                writeInt(this, 0) // reserved
            }.toByteArray()

        private fun encodeHostKeyBlob(algo: String, keyPair: KeyPair): ByteArray =
            ByteArrayOutputStream().apply {
                when (algo) {
                    "ssh-ed25519" -> {
                        val spki = keyPair.public.encoded
                        val rawPub = spki.copyOfRange(spki.size - 32, spki.size)
                        writeSshString(this, "ssh-ed25519".toByteArray(Charsets.US_ASCII))
                        writeSshString(this, rawPub)
                    }
                    "rsa-sha2-256" -> {
                        val rsa = keyPair.public as RSAPublicKey
                        writeSshString(this, "ssh-rsa".toByteArray(Charsets.US_ASCII))
                        writeSshMpint(this, rsa.publicExponent)
                        writeSshMpint(this, rsa.modulus)
                    }
                    else -> error("Unsupported mock host key algorithm: $algo")
                }
            }.toByteArray()

        private fun signExchangeHash(algo: String, keyPair: KeyPair, exchangeHash: ByteArray): ByteArray {
            val sigBytes = when (algo) {
                "ssh-ed25519" -> Signature.getInstance("Ed25519").apply {
                    initSign(keyPair.private)
                    update(exchangeHash)
                }.sign()
                "rsa-sha2-256" -> Signature.getInstance("SHA256withRSA").apply {
                    initSign(keyPair.private)
                    update(exchangeHash)
                }.sign()
                else -> error("Unsupported mock signature algorithm: $algo")
            }
            return ByteArrayOutputStream().apply {
                writeSshString(this, algo.toByteArray(Charsets.US_ASCII))
                writeSshString(this, sigBytes)
            }.toByteArray()
        }

        private fun computeExchangeHash(
            clientBanner: String,
            serverBanner: String,
            clientKexInit: ByteArray,
            serverKexInit: ByteArray,
            hostKeyBlob: ByteArray,
            qClient: ByteArray,
            qServer: ByteArray,
            sharedSecret: BigInteger,
        ): ByteArray {
            val hashInput = ByteArrayOutputStream().apply {
                writeSshString(this, clientBanner.toByteArray(Charsets.US_ASCII))
                writeSshString(this, serverBanner.toByteArray(Charsets.US_ASCII))
                writeSshString(this, clientKexInit)
                writeSshString(this, serverKexInit)
                writeSshString(this, hostKeyBlob)
                writeSshString(this, qClient)
                writeSshString(this, qServer)
                writeSshMpint(this, sharedSecret)
            }.toByteArray()
            return MessageDigest.getInstance("SHA-256").digest(hashInput)
        }

        private fun encodeUncompressedEcPoint(pub: ECPublicKey): ByteArray {
            val x = toFixed32(pub.w.affineX)
            val y = toFixed32(pub.w.affineY)
            return byteArrayOf(0x04) + x + y
        }

        private fun decodeUncompressedEcPoint(encoded: ByteArray, reference: ECPublicKey): ECPublicKey {
            require(encoded.size == 65 && encoded[0].toInt() == 0x04) { "Unexpected EC point encoding" }
            val x = BigInteger(1, encoded.copyOfRange(1, 33))
            val y = BigInteger(1, encoded.copyOfRange(33, 65))
            val spec = ECPublicKeySpec(ECPoint(x, y), reference.params)
            return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
        }

        private fun toFixed32(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            return when {
                raw.size == 32 -> raw
                raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
                else -> ByteArray(32 - raw.size) + raw
            }
        }

        private fun readSshString(data: ByteArray, offset: Int): Pair<ByteArray, Int> {
            val len = ByteBuffer.wrap(data, offset, 4).order(ByteOrder.BIG_ENDIAN).int
            val start = offset + 4
            return data.copyOfRange(start, start + len) to (start + len)
        }

        private fun writeSshNameList(out: OutputStream, value: String) =
            writeSshString(out, value.toByteArray(Charsets.US_ASCII))

        private fun writeSshString(out: OutputStream, bytes: ByteArray) {
            writeInt(out, bytes.size)
            out.write(bytes)
        }

        private fun writeSshMpint(out: OutputStream, value: BigInteger) {
            if (value == BigInteger.ZERO) {
                writeInt(out, 0)
            } else {
                writeSshString(out, value.toByteArray())
            }
        }

        private fun writeInt(out: OutputStream, value: Int) {
            out.write((value ushr 24) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write(value and 0xFF)
        }

        override fun close() {
            closed = true
            runCatching { serverSocket.close() }
            acceptThread.join(1_000)
        }

        private companion object {
            const val SSH_MSG_SERVICE_REQUEST = 5
            const val SSH_MSG_SERVICE_ACCEPT = 6
            const val SSH_MSG_KEXINIT = 20
            const val SSH_MSG_NEWKEYS = 21
            const val SSH_MSG_KEX_ECDH_INIT = 30
            const val SSH_MSG_KEX_ECDH_REPLY = 31
            const val SSH_MSG_USERAUTH_REQUEST = 50
            const val SSH_MSG_USERAUTH_FAILURE = 51
            const val SSH_MSG_USERAUTH_SUCCESS = 52
            const val SSH_MSG_USERAUTH_INFO_REQUEST = 60
            const val SSH_MSG_USERAUTH_INFO_RESPONSE = 61
            const val SSH_MSG_CHANNEL_OPEN = 90
        }
    }

    private fun acceptNonProbeSocket(srv: ServerSocket): Pair<Socket, DataInputStream> {
        while (true) {
            val sock = srv.accept()
            val pb = PushbackInputStream(sock.getInputStream())
            val firstByte = pb.read()
            if (firstByte < 0) {
                sock.close()
                continue
            }
            pb.unread(firstByte)
            return sock to DataInputStream(pb)
        }
    }

    private fun readFullPacket(input: DataInputStream): Pair<Int, ByteArray> {
        val hdr = ByteArray(8)
        input.readFully(hdr)
        val buf = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val len = buf.int
        val type = buf.int
        val body = ByteArray(len - 8)
        if (body.isNotEmpty()) input.readFully(body)
        return type to body
    }
}
