package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UsbPtpSessionProbeTest {

    private data class RecordedOp(val opCode: Short, val params: List<Int>)

    @Test
    fun `Sony SDIO probe exits Contents Transfer Mode before closing session`() {
        val calls = mutableListOf<RecordedOp>()
        val devInfo = buildDeviceInfoBytes(supportsSonySdio = true)
        val storageIds = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(0x0001_0001).array()
        val handles = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(100).array()

        runContentsProtocolProbe(
            ensureOpen = {},
            execute = { op, params, _ ->
                calls.add(RecordedOp(op, params.toList()))
                when (op) {
                    PtpConstants.OP_GET_DEVICE_INFO -> PtpResult(PtpConstants.RESP_OK, devInfo)
                    PtpConstants.OP_GET_STORAGE_IDS -> PtpResult(PtpConstants.RESP_OK, storageIds)
                    PtpConstants.OP_GET_OBJECT_HANDLES -> PtpResult(PtpConstants.RESP_OK, handles)
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }
            },
        )

        val enterIdx = calls.indexOfFirst {
            it.opCode == PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE && it.params == listOf(2, 1, 0)
        }
        val exitIdx = calls.indexOfFirst {
            it.opCode == PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE && it.params == listOf(2, 0, 1)
        }
        val closeIdx = calls.indexOfLast { it.opCode == PtpConstants.OP_CLOSE_SESSION }

        assertTrue("Expected 0x9212(2,1,0) to be sent", enterIdx >= 0)
        assertTrue("Expected 0x9212(2,0,1) to follow enter", exitIdx > enterIdx)
        assertTrue("Expected OP_CLOSE_SESSION to follow exit", closeIdx > exitIdx)
        assertEquals(calls.lastIndex, closeIdx)
    }

    @Test
    fun `Sony SDIO probe still exits Contents Transfer Mode and closes session when IOException occurs mid-probe`() {
        val calls = mutableListOf<RecordedOp>()
        val devInfo = buildDeviceInfoBytes(supportsSonySdio = true)
        val storageIds = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(0x0001_0001).array()
        val handles = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(100).array()

        runContentsProtocolProbe(
            ensureOpen = {},
            execute = { op, params, _ ->
                calls.add(RecordedOp(op, params.toList()))
                when (op) {
                    PtpConstants.OP_GET_DEVICE_INFO -> PtpResult(PtpConstants.RESP_OK, devInfo)
                    PtpConstants.OP_GET_STORAGE_IDS -> PtpResult(PtpConstants.RESP_OK, storageIds)
                    PtpConstants.OP_GET_OBJECT_HANDLES -> PtpResult(PtpConstants.RESP_OK, handles)
                    PtpConstants.OP_GET_THUMB -> throw IOException("USB bulk transfer failed")
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }
            },
        )

        val exitIdx = calls.indexOfFirst {
            it.opCode == PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE && it.params == listOf(2, 0, 1)
        }
        val closeIdx = calls.indexOfLast { it.opCode == PtpConstants.OP_CLOSE_SESSION }
        assertTrue("Expected 0x9212(2,0,1) in finally after IOException", exitIdx >= 0)
        assertTrue("Expected OP_CLOSE_SESSION after 0x9212(2,0,1)", closeIdx > exitIdx)
    }

    @Test
    fun `non-SDIO MTP probe skips 0x9212 and still closes session`() {
        val calls = mutableListOf<RecordedOp>()
        val devInfo = buildDeviceInfoBytes(supportsSonySdio = false)

        runContentsProtocolProbe(
            ensureOpen = {},
            execute = { op, params, _ ->
                calls.add(RecordedOp(op, params.toList()))
                when (op) {
                    PtpConstants.OP_GET_DEVICE_INFO -> PtpResult(PtpConstants.RESP_OK, devInfo)
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }
            },
        )

        assertFalse(
            "Did not expect 0x9212 for non-SDIO camera",
            calls.any { it.opCode == PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE },
        )
        assertEquals(PtpConstants.OP_CLOSE_SESSION, calls.last().opCode)
    }

    private fun buildDeviceInfoBytes(supportsSonySdio: Boolean): ByteArray {
        val ops = if (supportsSonySdio) {
            listOf(PtpConstants.OP_SONY_SDIO_CONNECT.toInt() and 0xFFFF)
        } else {
            emptyList()
        }
        val size = 2 + 4 + 2 + 1 + 2 + (4 + ops.size * 2) + 4 + 4 + 4 + 4 + 1 + 1 + 1
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(100) // stdVersion
            putInt(0) // vendorExtId
            putShort(100) // vendorExtVersion
            put(0) // vendorDesc
            putShort(0) // functionalMode
            putInt(ops.size)
            ops.forEach { putShort(it.toShort()) }
            putInt(0) // events
            putInt(0) // props
            putInt(0) // captureFormats
            putInt(0) // imageFormats
            put(0) // manufacturer
            put(0) // model
            put(0) // deviceVersion
        }.array()
    }
}
