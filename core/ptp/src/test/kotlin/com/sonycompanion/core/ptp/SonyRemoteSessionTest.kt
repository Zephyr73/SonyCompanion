package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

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
}
