package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SonyRemoteSessionTest {

    @Test
    fun `0xC203 event triggers immediate 0x9209 property refresh and touch focus falls back from 0xD2E4`() = runBlocking {
        val extPropCalls = AtomicInteger(0)
        val controlBCodes = mutableListOf<Int>()
        var isoValue = 400L
        var eventCb: ((Int) -> Unit)? = null

        val jpegFrame = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())

        fun buildPropsPayload(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(0).array())
            // Focus Mode = AF-S (0x0002)
            out.write(
                ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_FOCUS_MODE.toShort())
                    putShort(SonyExtPropParser.DTC_UINT16.toShort())
                    put(1); put(1)
                    putShort(0x0002); putShort(0x0002)
                    put(0)
                }.array(),
            )
            // ISO = isoValue
            out.write(
                ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_ISO.toShort())
                    putShort(SonyExtPropParser.DTC_UINT32.toShort())
                    put(1); put(1)
                    putInt(100); putInt(isoValue.toInt())
                    put(0)
                }.array(),
            )
            return out.toByteArray()
        }

        val fakeEndpoint = object : PtpEndpoint {
            override val label: String = "FakeRemote"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                return when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> {
                        extPropCalls.incrementAndGet()
                        PtpResult(PtpConstants.RESP_OK, buildPropsPayload())
                    }
                    PtpConstants.OP_GET_OBJECT -> PtpResult(PtpConstants.RESP_OK, jpegFrame)
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int {
                if (opCode == PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B && params.isNotEmpty()) {
                    val code = params[0]
                    controlBCodes.add(code)
                    if (code == PtpConstants.CTRL_SONY_REMOTE_TOUCH) {
                        return PtpConstants.RESP_OPERATION_NOT_SUPPORTED
                    }
                }
                return PtpConstants.RESP_OK
            }

            override fun streamData(
                opCode: Short,
                params: IntArray,
                destination: OutputStream,
                onProgress: (Long) -> Unit,
            ): Int = PtpConstants.RESP_OK

            override fun setEventListener(listener: ((Int) -> Unit)?) {
                eventCb = listener
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(DiagnosticsSink.NoOp)
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "Test", cameraModel = "ILCE-6700")
            val res = remote.connect { fakeEndpoint to caps }
            assertTrue(res.isSuccess)
            val initialCalls = extPropCalls.get()

            // Simulate camera dial turn -> 0xC203 event
            isoValue = 1600L
            eventCb?.invoke(PtpConstants.EVENT_SONY_PROPERTY_CHANGED)
            val deadline = System.currentTimeMillis() + 1_500L
            while (System.currentTimeMillis() < deadline &&
                remote.state.value.extProps[PtpConstants.DPC_SONY_ISO]?.currentValue != 1600L
            ) {
                Thread.sleep(20)
            }
            assertEquals(1600L, remote.state.value.extProps[PtpConstants.DPC_SONY_ISO]?.currentValue)
            assertTrue(extPropCalls.get() > initialCalls)

            // Verify Touch AF falls back from 0xD2E4 to 0xD2DC and triggers S1 half-press
            val touchRes = remote.sendTouchFocus(0.5f, 0.5f)
            assertTrue(touchRes.isSuccess)
            assertEquals(PtpConstants.RESP_OK, touchRes.getOrNull())
            assertTrue(PtpConstants.CTRL_SONY_REMOTE_TOUCH in controlBCodes)
            assertTrue(PtpConstants.CTRL_SONY_TOUCH_FOCUS in controlBCodes)
            assertTrue(PtpConstants.CTRL_SONY_S1_SHUTTER in controlBCodes)
            assertNotNull(remote.state.value.capabilities)
        } finally {
            remote.shutdown()
        }
    }

    @Test
    fun `transient 0x200F 0x2019 and empty 0x2001 frames during long exposure or bulb do not drop stream and resume cleanly`() =
        runBlocking {
            val jpegFrame = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
            val frameCalls = AtomicInteger(0)
            val pausedLogged = AtomicBoolean(false)
            val resumedLogged = AtomicBoolean(false)
            val closed = AtomicBoolean(false)

            val sink = DiagnosticsSink { channel, severity, tag, message ->
                if (channel == DiagChannel.LIVE && severity == DiagSeverity.INFO && tag == "Stream") {
                    if (message.contains("paused")) pausedLogged.set(true)
                    if (message.contains("resumed")) resumedLogged.set(true)
                }
            }

            val fakeEndpoint = object : PtpEndpoint {
                override val label: String = "FakeLongExposure"
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                    return when (opCode) {
                        PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                        PtpConstants.OP_GET_OBJECT -> {
                            val n = frameCalls.incrementAndGet()
                            when {
                                n <= 2 -> PtpResult(PtpConstants.RESP_OK, jpegFrame)
                                n <= 12 -> PtpResult(PtpConstants.RESP_ACCESS_DENIED, null)
                                n <= 20 -> PtpResult(PtpConstants.RESP_DEVICE_BUSY, null)
                                n <= 25 -> PtpResult(PtpConstants.RESP_OK, byteArrayOf(0, 0, 0, 0))
                                else -> PtpResult(PtpConstants.RESP_OK, jpegFrame)
                            }
                        }
                        else -> PtpResult(PtpConstants.RESP_OK, null)
                    }
                }

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
                override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                    PtpConstants.RESP_OK
                override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
                override fun closeQuietly() { closed.set(true) }
                override fun close() { closed.set(true) }
            }

            val remote = SonyRemoteSession(
                diagnosticsSink = sink,
                retryDelayMs = 2L,
                transientBackoffMs = 4L,
                transientNoticeDelayMs = 15L,
                streamPropSyncMs = 50L,
            )
            try {
                val caps = SonyRemoteCapabilities(transportLabel = "Wi-Fi (192.168.122.1)", cameraModel = "ILCE-6700")
                assertTrue(remote.connect { fakeEndpoint to caps }.isSuccess)
                assertTrue(remote.startLiveView().isSuccess)

                val deadline = System.currentTimeMillis() + 3_000L
                while (System.currentTimeMillis() < deadline &&
                    (frameCalls.get() < 28 || !resumedLogged.get())
                ) {
                    Thread.sleep(15L)
                }

                assertEquals(SonyRemoteStatus.STREAMING, remote.state.value.status)
                assertTrue(remote.state.value.isLiveViewActive)
                assertFalse("Endpoint must not close on transient long-exposure responses", closed.get())
                assertTrue("Expected pause notice after transient busy window", pausedLogged.get())
                assertTrue("Expected resume notice once JPEG frames returned", resumedLogged.get())
                assertEquals("Live View active (ILCE-6700)", remote.state.value.statusMessage)
                assertTrue((remote.liveViewFrames.value?.sequenceNumber ?: 0L) >= 3L)
            } finally {
                remote.shutdown()
            }
        }

    @Test
    fun `non-transient 0x2003 Session Not Open tears down stream after consecutive errors`() = runBlocking {
        val frameCalls = AtomicInteger(0)
        val fakeEndpoint = object : PtpEndpoint {
            override val label: String = "FakeSessionNotOpen"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                    PtpConstants.OP_GET_OBJECT -> {
                        frameCalls.incrementAndGet()
                        PtpResult(PtpConstants.RESP_SESSION_NOT_OPEN, null)
                    }
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(diagnosticsSink = DiagnosticsSink.NoOp, retryDelayMs = 2L)
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "Test", cameraModel = "ILCE-6700")
            assertTrue(remote.connect { fakeEndpoint to caps }.isSuccess)
            assertTrue(remote.startLiveView().isSuccess)

            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && remote.state.value.status != SonyRemoteStatus.ERROR) {
                Thread.sleep(10L)
            }
            assertEquals(SonyRemoteStatus.ERROR, remote.state.value.status)
            assertEquals(15, frameCalls.get())
            assertTrue(remote.state.value.lastError.orEmpty().contains("0x2003"))
        } finally {
            remote.shutdown()
        }
    }

    @Test
    fun `SocketTimeoutException and EOFException fail fast on first attempt without sending second command`() = runBlocking {
        for (err in listOf<IOException>(SocketTimeoutException("Read timed out"), EOFException())) {
            val frameCalls = AtomicInteger(0)
            val logs = CopyOnWriteArrayList<String>()
            val sink = DiagnosticsSink { _, _, _, msg -> logs.add(msg) }
            val fakeEndpoint = object : PtpEndpoint {
                override val label: String = "FakeDrop"
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                    when (opCode) {
                        PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                        PtpConstants.OP_GET_OBJECT -> {
                            frameCalls.incrementAndGet()
                            throw err
                        }
                        else -> PtpResult(PtpConstants.RESP_OK, null)
                    }

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
                override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                    PtpConstants.RESP_OK
                override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
                override fun closeQuietly() = Unit
                override fun close() = Unit
            }

            val remote = SonyRemoteSession(diagnosticsSink = sink, retryDelayMs = 2L)
            try {
                val caps = SonyRemoteCapabilities(transportLabel = "Wi-Fi", cameraModel = "ILCE-6700")
                assertTrue(remote.connect { fakeEndpoint to caps }.isSuccess)
                assertTrue(remote.startLiveView().isSuccess)

                val deadline = System.currentTimeMillis() + 2_000L
                while (System.currentTimeMillis() < deadline && remote.state.value.status != SonyRemoteStatus.ERROR) {
                    Thread.sleep(10L)
                }
                assertEquals(SonyRemoteStatus.ERROR, remote.state.value.status)
                assertEquals("Must fail fast on ${err.javaClass.simpleName}", 1, frameCalls.get())
                assertTrue(
                    "Exception class name must appear in error: ${remote.state.value.lastError}",
                    remote.state.value.lastError.orEmpty().contains(err.javaClass.simpleName),
                )
                assertTrue(logs.any { it.contains(err.javaClass.simpleName) })
            } finally {
                remote.shutdown()
            }
        }
    }

    @Test
    fun `USB IOException during GetObject or periodic 0x9209 prop sync tears down stream promptly`() = runBlocking {
        val failPropSync = AtomicBoolean(false)
        val frameCalls = AtomicInteger(0)
        val propCalls = AtomicInteger(0)
        val propErr = AtomicReference<IOException?>(null)

        val fakeEndpoint = object : PtpEndpoint {
            override val label: String = "USB(ILCE-6700)"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> {
                        val n = propCalls.incrementAndGet()
                        if (failPropSync.get() && n >= 2) {
                            throw propErr.get()!!
                        }
                        PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                    }
                    PtpConstants.OP_GET_OBJECT -> {
                        frameCalls.incrementAndGet()
                        if (failPropSync.get()) {
                            PtpResult(PtpConstants.RESP_ACCESS_DENIED, null)
                        } else {
                            throw IOException("USB bulk IN header short read (-1)")
                        }
                    }
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        // Case 1: USB bulk IOException on GetObject tears down in 2 attempts
        val usbRemote = SonyRemoteSession(diagnosticsSink = DiagnosticsSink.NoOp, retryDelayMs = 2L)
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "USB (ILCE-6700)", cameraModel = "ILCE-6700")
            assertTrue(usbRemote.connect { fakeEndpoint to caps }.isSuccess)
            assertTrue(usbRemote.startLiveView().isSuccess)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && usbRemote.state.value.status != SonyRemoteStatus.ERROR) {
                Thread.sleep(10L)
            }
            assertEquals(SonyRemoteStatus.ERROR, usbRemote.state.value.status)
            assertEquals(2, frameCalls.get())
            assertTrue(usbRemote.state.value.lastError.orEmpty().contains("USB bulk IN"))
        } finally {
            usbRemote.shutdown()
        }

        // Case 2: Periodic 0x9209 EOFException while paused on 0x200F tears down immediately without calling GetObject again
        failPropSync.set(true)
        propCalls.set(0)
        frameCalls.set(0)
        propErr.set(EOFException("socket closed"))
        val propRemote = SonyRemoteSession(
            diagnosticsSink = DiagnosticsSink.NoOp,
            retryDelayMs = 2L,
            transientBackoffMs = 4L,
            streamPropSyncMs = 20L,
        )
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "Wi-Fi", cameraModel = "ILCE-6700")
            assertTrue(propRemote.connect { fakeEndpoint to caps }.isSuccess)
            assertTrue(propRemote.startLiveView().isSuccess)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && propRemote.state.value.status != SonyRemoteStatus.ERROR) {
                Thread.sleep(10L)
            }
            assertEquals(SonyRemoteStatus.ERROR, propRemote.state.value.status)
            assertTrue(propRemote.state.value.lastError.orEmpty().contains("EOFException"))
        } finally {
            propRemote.shutdown()
        }
    }
}
