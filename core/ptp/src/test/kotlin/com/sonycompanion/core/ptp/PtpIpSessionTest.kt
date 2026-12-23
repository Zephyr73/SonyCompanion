package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.io.PushbackInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
