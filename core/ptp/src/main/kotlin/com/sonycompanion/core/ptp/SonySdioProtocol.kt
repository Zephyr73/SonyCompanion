package com.sonycompanion.core.ptp

import java.io.ByteArrayOutputStream

/**
 * Shared Sony SDIO handshake, legacy media fallback, and Creative Look transport helpers
 * used identically across Wi-Fi PTP/IP and USB Host PTP sessions.
 */
internal object SonySdioProtocol {

    fun negotiateHandshake(
        execute: (opCode: Short, params: IntArray, expectDataOut: Boolean) -> PtpResult,
    ): Int {
        runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), false) }
        runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), false) }
        val v3Resp = runCatching {
            execute(PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V3), false)
        }.getOrNull()
        val version = if (v3Resp?.responseCode == PtpConstants.RESP_OK) {
            PtpConstants.SDIO_PROTOCOL_V3
        } else {
            val v2Resp = runCatching {
                execute(PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V2), false)
            }.getOrNull()
            if (v2Resp?.responseCode == PtpConstants.RESP_OK) PtpConstants.SDIO_PROTOCOL_V2 else PtpConstants.SDIO_PROTOCOL_V3
        }
        runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), false) }
        return version
    }

    fun openSdioHandshake(
        execute: (opCode: Short, params: IntArray, expectDataOut: Boolean) -> PtpResult,
        swallowErrors: Boolean = true,
    ) {
        val steps = arrayOf(
            PtpConstants.OP_SONY_SDIO_CONNECT to intArrayOf(1, 0, 0),
            PtpConstants.OP_SONY_SDIO_CONNECT to intArrayOf(2, 0, 0),
            PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO to intArrayOf(PtpConstants.SDIO_PROTOCOL_V3),
            PtpConstants.OP_SONY_SDIO_CONNECT to intArrayOf(3, 0, 0),
        )
        for ((op, params) in steps) {
            if (swallowErrors) {
                runCatching { execute(op, params, false) }
            } else {
                execute(op, params, false)
            }
        }
    }

    fun prepareLegacyMediaMode(
        execute: (opCode: Short, params: IntArray, expectDataOut: Boolean) -> PtpResult,
    ): String {
        val c1 = runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), false) }
            .getOrNull()?.responseCode ?: -1
        val c2 = runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), false) }
            .getOrNull()?.responseCode ?: -1
        val ext = runCatching { execute(PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V3), false) }
            .getOrNull()?.responseCode ?: -1
        val c3 = runCatching { execute(PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), false) }
            .getOrNull()?.responseCode ?: -1
        val ct2 = runCatching {
            execute(PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 1, 0), false)
        }.getOrNull()?.responseCode ?: -1
        val ct1 = if (ct2 != PtpConstants.RESP_OK) {
            runCatching {
                execute(PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(1, 1, 0), false)
            }.getOrNull()?.responseCode ?: -1
        } else {
            -1
        }
        return "SDIO(0x%04X,0x%04X,ext=0x%04X,0x%04X) 0x9212=(0x%04X/0x%04X)".format(c1, c2, ext, c3, ct2, ct1)
    }

    fun createRemoteTransport(
        transportName: String,
        ensureSessionOpen: () -> Unit,
        execute: (opCode: Short, params: IntArray, expectDataOut: Boolean) -> PtpResult,
        sendCommandWithData: (opCode: Short, params: IntArray, payload: ByteArray) -> Int,
    ): SonyRemoteTransport = object : SonyRemoteTransport {
        override fun openSdioSession() {
            ensureSessionOpen()
            openSdioHandshake(execute, swallowErrors = false)
        }

        override fun fetchAllExtProps(): List<SonyExtPropDesc> {
            val raw = execute(PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO, intArrayOf(), false).data
                ?: error("GetAllExtDevicePropInfo returned empty payload over $transportName")
            return SonyExtPropParser.parseAll(raw)
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            val payload = SonyExtPropParser.encodeValue(dataType, value)
            return sendCommandWithData(PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A, intArrayOf(propCode), payload)
        }

        override fun closeSessionQuietly() {
            runCatching { execute(PtpConstants.OP_CLOSE_SESSION, intArrayOf(), false) }
        }
    }
}

/**
 * [ByteArrayOutputStream] allowing pre-sizing once the PTP container payload size is known,
 * avoiding 12+ intermediate array doubling copies on 30fps Live View frames.
 */
internal class PreSizedByteArrayOutputStream(
    initialCapacity: Int = 4096,
) : ByteArrayOutputStream(initialCapacity) {
    fun ensureCapacity(expectedBytes: Int) {
        if (expectedBytes > buf.size && expectedBytes <= MAX_PREALLOC_BYTES) {
            buf = buf.copyOf(expectedBytes)
        }
    }

    fun toExactByteArray(): ByteArray {
        return if (count == buf.size) buf else toByteArray()
    }

    companion object {
        private const val MAX_PREALLOC_BYTES = 8 * 1024 * 1024
    }
}
