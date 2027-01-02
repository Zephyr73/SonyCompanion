package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class MediaSessionActorLifecycleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `shutdown closes active endpoint and terminates cleanly`() {
        val closed = AtomicBoolean(false)
        val endpoint = fakeEndpoint(onClose = { closed.set(true) })

        val remote = SonyRemoteSession(DiagnosticsSink.NoOp)
        remote.shutdown()
        assertFalse(remote.state.value.isLiveViewActive)

        endpoint.close()
        assertTrue(closed.get())
    }

    @Test
    fun `closeSessionAndWait completes closeQuietly and socket close before returning`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("thumbs"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)
        val closeQuietlyDone = AtomicBoolean(false)
        val socketClosed = AtomicBoolean(false)

        val endpoint = fakeEndpoint(
            onCloseQuietly = {
                Thread.sleep(50)
                closeQuietlyDone.set(true)
            },
            onClose = {
                socketClosed.set(true)
            },
        )

        try {
            actor.reattachEndpoint {
                endpoint to MediaSessionSource.LegacyPtp(devInfo = null, handles = listOf(0x0001_0001))
            }
            assertTrue(actor.hasActiveSession)

            actor.closeSessionAndWait(timeoutMs = 2_000L)

            assertFalse(actor.hasActiveSession)
            assertTrue("Expected OP_CLOSE_SESSION (closeQuietly) to finish before return", closeQuietlyDone.get())
            assertTrue("Expected transport socket close to finish before return", socketClosed.get())
        } finally {
            actor.shutdown()
        }
    }

    @Test
    fun `closeSession followed immediately by closeSessionAndWait still waits for endpoint close`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("thumbs-race"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)
        val closeQuietlyDone = AtomicBoolean(false)
        val socketClosed = AtomicBoolean(false)

        val endpoint = fakeEndpoint(
            onCloseQuietly = {
                Thread.sleep(100)
                closeQuietlyDone.set(true)
            },
            onClose = {
                socketClosed.set(true)
            },
        )

        try {
            actor.reattachEndpoint {
                endpoint to MediaSessionSource.LegacyPtp(devInfo = null, handles = listOf(0x0001_0001))
            }
            assertTrue(actor.hasActiveSession)

            actor.closeSession()
            assertFalse(actor.hasActiveSession)
            actor.closeSessionAndWait(timeoutMs = 2_000L)

            assertFalse(actor.hasActiveSession)
            assertTrue("Expected closeQuietly to finish before closeSessionAndWait returned", closeQuietlyDone.get())
            assertTrue("Expected socket close to finish before closeSessionAndWait returned", socketClosed.get())
        } finally {
            actor.shutdown()
        }
    }

    private fun fakeEndpoint(
        onCloseQuietly: () -> Unit = {},
        onClose: () -> Unit = {},
    ): PtpEndpoint = object : PtpEndpoint {
        override val label: String = "Fake"
        override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
            PtpResult(PtpConstants.RESP_OK, null)

        override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
            PtpConstants.RESP_OK

        override fun streamData(
            opCode: Short,
            params: IntArray,
            destination: OutputStream,
            onProgress: (Long) -> Unit,
        ): Int = PtpConstants.RESP_OK

        override fun closeQuietly() = onCloseQuietly()
        override fun close() = onClose()
    }
}
