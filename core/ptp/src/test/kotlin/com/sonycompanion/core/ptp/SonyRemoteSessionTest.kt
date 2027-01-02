package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    private fun buildExtPropsPayload(
        focusModeCode: Int? = PtpConstants.DPC_FOCUS_MODE,
        focusModeVal: Int = 0x0002,
        focusIndVal: Int? = 1,
        remainingShots: Int? = 717,
    ): ByteArray {
        val entries = mutableListOf<ByteArray>()
        if (focusModeCode != null) {
            entries.add(
                ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(focusModeCode.toShort())
                    putShort(SonyExtPropParser.DTC_UINT16.toShort())
                    put(1); put(1)
                    putShort(focusModeVal.toShort()); putShort(focusModeVal.toShort())
                    put(0)
                }.array(),
            )
        }
        if (focusIndVal != null) {
            entries.add(
                ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_FOCUS_INDICATION.toShort())
                    putShort(SonyExtPropParser.DTC_UINT8.toShort())
                    put(0); put(1)
                    put(focusIndVal.toByte()); put(focusIndVal.toByte())
                    put(0)
                }.array(),
            )
        }
        if (remainingShots != null) {
            entries.add(
                ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_REMAINING_SHOTS.toShort())
                    putShort(SonyExtPropParser.DTC_UINT32.toShort())
                    put(0); put(2)
                    putInt(remainingShots); putInt(remainingShots)
                    put(0)
                }.array(),
            )
        }
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(entries.size).putInt(0).array())
        entries.forEach { out.write(it) }
        return out.toByteArray()
    }

    @Test
    fun `triggerShutter waits for slow AF-S 0xD213 lock and surfaces AF_NOT_LOCKED when focus fails without capture`() = runBlocking {
        val controlEvents = CopyOnWriteArrayList<Pair<Int, Int>>()
        val propPollsWhileS1 = AtomicInteger(0)
        val s1Down = AtomicBoolean(false)
        var lockOnPoll = 5
        var failFocus = false
        var releasePriorityDecrement = false
        var remaining = 717

        val endpoint = object : PtpEndpoint {
            override val label: String = "FakeAfShutter"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode != PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) return PtpResult(PtpConstants.RESP_OK, null)
                val ind = if (!s1Down.get()) {
                    1
                } else {
                    val p = propPollsWhileS1.incrementAndGet()
                    when {
                        failFocus -> if (p >= 2) 3 else 1
                        p >= lockOnPoll -> 2
                        else -> 1
                    }
                }
                return PtpResult(PtpConstants.RESP_OK, buildExtPropsPayload(focusIndVal = ind, remainingShots = remaining))
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int {
                if (opCode == PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B && params.isNotEmpty() && payload.size >= 2) {
                    val code = params[0]
                    val btn = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                    controlEvents.add(code to btn)
                    if (code == PtpConstants.CTRL_SONY_S1_SHUTTER) {
                        s1Down.set(btn == PtpConstants.CTRL_BUTTON_DOWN)
                    }
                    if (code == PtpConstants.CTRL_SONY_S2_SHUTTER && btn == PtpConstants.CTRL_BUTTON_DOWN && releasePriorityDecrement) {
                        remaining -= 1
                    }
                }
                return PtpConstants.RESP_OK
            }

            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(
            diagnosticsSink = DiagnosticsSink.NoOp,
            afMaxWaitMs = 500L,
            afInitialSettleMs = 2L,
            afPollIntervalMs = 2L,
            shutterPulseMs = 2L,
            afPostCheckDelayMs = 2L,
        )
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "Wi-Fi", cameraModel = "ILCE-6700")
            assertTrue(remote.connect { endpoint to caps }.isSuccess)

            // 1. Slow AF-S lock on 5th poll -> S2 fires AFTER lock -> CAPTURED
            val slowLock = remote.triggerShutter().getOrThrow()
            assertEquals(SonyShutterOutcome.CAPTURED, slowLock.outcome)
            assertEquals(true, slowLock.focusLocked)
            assertTrue(propPollsWhileS1.get() >= 5)
            assertEquals(
                listOf(
                    PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_DOWN,
                    PtpConstants.CTRL_SONY_S2_SHUTTER to PtpConstants.CTRL_BUTTON_DOWN,
                    PtpConstants.CTRL_SONY_S2_SHUTTER to PtpConstants.CTRL_BUTTON_UP,
                    PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_UP,
                ),
                controlEvents.toList(),
            )

            // 2. AF explicitly fails (0xD213=3) and 0xD249 unchanged -> AF_NOT_LOCKED (non-silent!)
            controlEvents.clear()
            propPollsWhileS1.set(0)
            failFocus = true
            val failedAf = remote.triggerShutter().getOrThrow()
            assertEquals(SonyShutterOutcome.AF_NOT_LOCKED, failedAf.outcome)
            assertEquals(false, failedAf.focusLocked)
            assertEquals(PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_UP, controlEvents.last())

            // 3. Release-Priority: AF fails (0xD213=3) BUT camera still fires (0xD249 decrements) -> CAPTURED
            controlEvents.clear()
            propPollsWhileS1.set(0)
            releasePriorityDecrement = true
            val releasePriority = remote.triggerShutter().getOrThrow()
            assertEquals(SonyShutterOutcome.CAPTURED, releasePriority.outcome)
            assertEquals(false, releasePriority.focusLocked)
        } finally {
            remote.shutdown()
        }
    }

    @Test
    fun `MF on 0x500A and 0xD21B skips AF polling and missing 0xD213 falls back cleanly`() = runBlocking {
        for (case in listOf(
            Triple(PtpConstants.DPC_FOCUS_MODE as Int?, 0x0001, 1 as Int?),
            Triple(PtpConstants.DPC_SONY_FOCUS_MODE as Int?, 0x0001, 1 as Int?),
            Triple(PtpConstants.DPC_FOCUS_MODE as Int?, 0x0002, null as Int?),
        )) {
            val s1Down = AtomicBoolean(false)
            val pollsDuringS1 = AtomicInteger(0)
            val endpoint = object : PtpEndpoint {
                override val label: String = "FakeMfFallback"
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                    if (opCode != PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) return PtpResult(PtpConstants.RESP_OK, null)
                    if (s1Down.get()) pollsDuringS1.incrementAndGet()
                    return PtpResult(
                        PtpConstants.RESP_OK,
                        buildExtPropsPayload(focusModeCode = case.first, focusModeVal = case.second, focusIndVal = case.third),
                    )
                }

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int {
                    if (opCode == PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B && params.firstOrNull() == PtpConstants.CTRL_SONY_S1_SHUTTER) {
                        val btn = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                        s1Down.set(btn == PtpConstants.CTRL_BUTTON_DOWN)
                    }
                    return PtpConstants.RESP_OK
                }

                override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                    PtpConstants.RESP_OK
                override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
                override fun closeQuietly() = Unit
                override fun close() = Unit
            }

            val remote = SonyRemoteSession(
                diagnosticsSink = DiagnosticsSink.NoOp,
                afMaxWaitMs = 200L,
                afInitialSettleMs = 2L,
                afPollIntervalMs = 2L,
                shutterPulseMs = 2L,
                afPostCheckDelayMs = 2L,
            )
            try {
                assertTrue(remote.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)
                val res = remote.triggerShutter(halfPressMs = 40L).getOrThrow()
                assertEquals(SonyShutterOutcome.CAPTURED, res.outcome)
                assertEquals(null, res.focusLocked)
                assertEquals("Should skip 0xD213 polling for case $case", 0, pollsDuringS1.get())
            } finally {
                remote.shutdown()
            }
        }
    }

    @Test
    fun `separate S1 half-press toggle holds focus for direct S2 shutter and releases S1 on disconnect or record`() = runBlocking {
        val controlEvents = CopyOnWriteArrayList<Pair<Int, Int>>()
        val s1Down = AtomicBoolean(false)

        val endpoint = object : PtpEndpoint {
            override val label: String = "FakeHalfPress"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode != PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) return PtpResult(PtpConstants.RESP_OK, null)
                return PtpResult(PtpConstants.RESP_OK, buildExtPropsPayload(focusIndVal = if (s1Down.get()) 2 else 1))
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int {
                if (opCode == PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B && params.isNotEmpty() && payload.size >= 2) {
                    val code = params[0]
                    val btn = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                    controlEvents.add(code to btn)
                    if (code == PtpConstants.CTRL_SONY_S1_SHUTTER) {
                        s1Down.set(btn == PtpConstants.CTRL_BUTTON_DOWN)
                    }
                }
                return PtpConstants.RESP_OK
            }

            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(
            diagnosticsSink = DiagnosticsSink.NoOp,
            afMaxWaitMs = 300L,
            afInitialSettleMs = 2L,
            afPollIntervalMs = 2L,
            shutterPulseMs = 2L,
            afPostCheckDelayMs = 2L,
        )
        try {
            assertTrue(remote.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)

            // 1. Toggle half-press ON -> locks focus and keeps S1 held
            val hpOn = remote.toggleHalfPressFocus().getOrThrow()
            assertTrue(hpOn.isHeld)
            assertEquals(true, hpOn.focusLocked)
            assertTrue(remote.state.value.isHalfPressActive)
            assertEquals(true, remote.state.value.halfPressFocusLocked)
            assertTrue(s1Down.get())

            // 2. Shutter fires S2 directly without re-sending S1 DOWN, then releases S2 UP + S1 UP
            controlEvents.clear()
            val shot = remote.triggerShutter().getOrThrow()
            assertEquals(SonyShutterOutcome.CAPTURED, shot.outcome)
            assertFalse(remote.state.value.isHalfPressActive)
            assertFalse(s1Down.get())
            assertEquals(
                listOf(
                    PtpConstants.CTRL_SONY_S2_SHUTTER to PtpConstants.CTRL_BUTTON_DOWN,
                    PtpConstants.CTRL_SONY_S2_SHUTTER to PtpConstants.CTRL_BUTTON_UP,
                    PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_UP,
                ),
                controlEvents.toList(),
            )

            // 3. Half-press ON followed by toggleMovieRecording releases S1 UP before REC
            assertTrue(remote.toggleHalfPressFocus().getOrThrow().isHeld)
            controlEvents.clear()
            assertEquals(PtpConstants.RESP_OK, remote.toggleMovieRecording().getOrThrow())
            assertFalse(remote.state.value.isHalfPressActive)
            assertEquals(PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_UP, controlEvents.first())

            // 4. Half-press ON followed by disconnect releases S1 UP cleanly
            assertTrue(remote.toggleHalfPressFocus().getOrThrow().isHeld)
            controlEvents.clear()
            remote.disconnect()
            assertFalse(remote.state.value.isHalfPressActive)
            assertTrue(controlEvents.contains(PtpConstants.CTRL_SONY_S1_SHUTTER to PtpConstants.CTRL_BUTTON_UP))
        } finally {
            remote.shutdown()
        }
    }

    @Test
    fun `streaming periodic 0x9209 sync updates changed exposure properties without 0xC203 events`() = runBlocking {
        val jpegFrame = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
        var shutterRaw = 0x0001_0028 // 1/40
        var apertureRaw = 280 // F2.8

        fun propsBytes(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(0).array())
            out.write(
                ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_F_NUMBER.toShort())
                    putShort(SonyExtPropParser.DTC_UINT16.toShort())
                    put(1); put(2) // DisplayOnly
                    putShort(apertureRaw.toShort()); putShort(apertureRaw.toShort())
                    put(0)
                }.array(),
            )
            out.write(
                ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_SHUTTER_SPEED.toShort())
                    putShort(SonyExtPropParser.DTC_UINT32.toShort())
                    put(1); put(2) // DisplayOnly
                    putInt(shutterRaw); putInt(shutterRaw)
                    put(0)
                }.array(),
            )
            return out.toByteArray()
        }

        val endpoint = object : PtpEndpoint {
            override val label: String = "FakeMetering"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, propsBytes())
                    PtpConstants.OP_GET_OBJECT -> PtpResult(PtpConstants.RESP_OK, jpegFrame)
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(diagnosticsSink = DiagnosticsSink.NoOp, streamPropSyncMs = 30L)
        try {
            assertTrue(remote.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)
            assertTrue(remote.startLiveView().isSuccess)
            assertEquals(280L, remote.state.value.extProps[PtpConstants.DPC_F_NUMBER]?.currentValue)

            // Lighting changes without firing 0xC203 -> periodic streaming poll picks up F5.6 & 1/125
            apertureRaw = 560
            shutterRaw = 0x0001_007D
            val deadline = System.currentTimeMillis() + 1_500L
            while (System.currentTimeMillis() < deadline &&
                remote.state.value.extProps[PtpConstants.DPC_F_NUMBER]?.currentValue != 560L
            ) {
                Thread.sleep(15L)
            }
            assertEquals(560L, remote.state.value.extProps[PtpConstants.DPC_F_NUMBER]?.currentValue)
            assertEquals(0x0001_007DL, remote.state.value.extProps[PtpConstants.DPC_SONY_SHUTTER_SPEED]?.currentValue)
        } finally {
            remote.shutdown()
        }
    }

    @Test
    fun `cancelling coroutine awaiting disconnect does not run past disconnect and still closes endpoint`() = runBlocking {
        val closeStarted = CountDownLatch(1)
        val releaseClose = CountDownLatch(1)
        val endpointClosed = AtomicBoolean(false)
        val ranPastDisconnect = AtomicBoolean(false)

        val endpoint = object : PtpEndpoint {
            override val label: String = "SlowDisconnect"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                if (opCode == PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) {
                    PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                } else {
                    PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                PtpConstants.RESP_OK

            override fun streamData(
                opCode: Short,
                params: IntArray,
                destination: OutputStream,
                onProgress: (Long) -> Unit,
            ): Int = PtpConstants.RESP_OK

            override fun closeQuietly() {
                closeStarted.countDown()
                releaseClose.await(5, TimeUnit.SECONDS)
            }

            override fun close() {
                endpointClosed.set(true)
            }
        }

        val remote = SonyRemoteSession(DiagnosticsSink.NoOp)
        try {
            assertTrue(remote.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)

            val job = launch(Dispatchers.Default) {
                remote.disconnect()
                ranPastDisconnect.set(true)
            }
            assertTrue("closeQuietly did not start", closeStarted.await(5, TimeUnit.SECONDS))
            job.cancel()
            releaseClose.countDown()
            job.join()

            assertFalse("Cancelled coroutine must not run past disconnect()", ranPastDisconnect.get())
            assertTrue("Expected cancelled job", job.isCancelled)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && !endpointClosed.get()) {
                Thread.sleep(10L)
            }
            assertTrue("Expected endpoint close to still complete on actor thread", endpointClosed.get())
            assertEquals(SonyRemoteStatus.DISCONNECTED, remote.state.value.status)
        } finally {
            releaseClose.countDown()
            remote.shutdown()
        }
    }

    @Test
    fun `cancelling coroutine awaiting refreshProperties rethrows CancellationException`() = runBlocking {
        val opStarted = CountDownLatch(1)
        val releaseOp = CountDownLatch(1)
        val blockRefresh = AtomicBoolean(false)
        val returnedResult = AtomicBoolean(false)
        val caughtCancellation = AtomicBoolean(false)

        val endpoint = object : PtpEndpoint {
            override val label: String = "SlowRefresh"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode == PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) {
                    if (blockRefresh.get()) {
                        opStarted.countDown()
                        releaseOp.await(5, TimeUnit.SECONDS)
                    }
                    return PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                }
                return PtpResult(PtpConstants.RESP_OK, null)
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                PtpConstants.RESP_OK

            override fun streamData(
                opCode: Short,
                params: IntArray,
                destination: OutputStream,
                onProgress: (Long) -> Unit,
            ): Int = PtpConstants.RESP_OK

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val remote = SonyRemoteSession(DiagnosticsSink.NoOp)
        try {
            assertTrue(remote.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)
            blockRefresh.set(true)

            val job = launch(Dispatchers.Default) {
                try {
                    remote.refreshProperties()
                    returnedResult.set(true)
                } catch (e: CancellationException) {
                    caughtCancellation.set(true)
                    throw e
                }
            }
            assertTrue("refreshProperties did not reach endpoint", opStarted.await(5, TimeUnit.SECONDS))
            job.cancel()
            releaseOp.countDown()
            job.join()

            assertFalse("refreshProperties must not return Result.failure(CancellationException)", returnedResult.get())
            assertTrue("Expected CancellationException to be rethrown", caughtCancellation.get())
            assertTrue(job.isCancelled)
        } finally {
            releaseOp.countDown()
            remote.shutdown()
        }
    }
}
