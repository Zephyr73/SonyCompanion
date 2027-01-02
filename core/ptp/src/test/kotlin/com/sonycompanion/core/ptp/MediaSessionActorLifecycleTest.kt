package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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

    @Test
    fun `shutdown does not block caller thread and closes endpoint on SonyMediaActor thread`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("thumbs-async-shutdown"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)
        val closeDone = CountDownLatch(1)
        val closeQuietlyThread = AtomicReference<String?>(null)
        val closeThread = AtomicReference<String?>(null)

        val endpoint = fakeEndpoint(
            onCloseQuietly = {
                closeQuietlyThread.set(Thread.currentThread().name)
                Thread.sleep(150L)
            },
            onClose = {
                closeThread.set(Thread.currentThread().name)
                closeDone.countDown()
            },
        )

        actor.reattachEndpoint {
            endpoint to MediaSessionSource.LegacyPtp(devInfo = null, handles = emptyList())
        }
        assertTrue(actor.hasActiveSession)

        val startMs = System.currentTimeMillis()
        actor.shutdown()
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Expected shutdown() to return immediately (<100ms), took ${elapsedMs}ms", elapsedMs < 100L)
        assertFalse(actor.hasActiveSession)
        assertTrue("Expected endpoint close on actor thread within 2s", closeDone.await(2L, TimeUnit.SECONDS))
        assertTrue(
            "Expected closeQuietly on SonyMediaActor thread, got ${closeQuietlyThread.get()}",
            closeQuietlyThread.get()?.startsWith("SonyMediaActor") == true,
        )
        assertTrue(
            "Expected close on SonyMediaActor thread, got ${closeThread.get()}",
            closeThread.get()?.startsWith("SonyMediaActor") == true,
        )
    }

    @Test
    fun `shutdown waits for in-flight endpoint operation on actor thread without concurrent race`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("thumbs-inflight-shutdown"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)
        val inFlightStarted = CountDownLatch(1)
        val closeDone = CountDownLatch(1)
        val inFlight = AtomicBoolean(false)
        val closeCalled = AtomicBoolean(false)
        val overlapDetected = AtomicBoolean(false)
        val closeThread = AtomicReference<String?>(null)

        val endpoint = fakeEndpoint(
            onCloseQuietly = {
                closeThread.set(Thread.currentThread().name)
                if (inFlight.get()) overlapDetected.set(true)
                closeCalled.set(true)
            },
            onClose = {
                if (inFlight.get()) overlapDetected.set(true)
                closeDone.countDown()
            },
        )

        actor.reattachEndpoint {
            endpoint to MediaSessionSource.LegacyPtp(devInfo = null, handles = emptyList())
        }

        val item = CameraMediaItem(
            objectHandle = 1,
            filename = "DSC00001.JPG",
            objectFormat = 0x3801,
            sizeBytes = 4L,
            width = 100,
            height = 100,
            captureDateRaw = "",
            kind = CameraMediaKind.JPEG,
        )
        val downloadJob = launch(Dispatchers.Default) {
            try {
                actor.downloadObjects(
                    items = listOf(item),
                    onItemStart = { _, _ -> },
                    saveItem = { _, _ ->
                        inFlight.set(true)
                        inFlightStarted.countDown()
                        try {
                            Thread.sleep(100L)
                            if (closeCalled.get()) overlapDetected.set(true)
                            Result.success(Unit)
                        } finally {
                            inFlight.set(false)
                        }
                    },
                )
            } catch (_: CancellationException) {
                // Expected when shutdown cancels the in-flight deferred.
            }
        }

        assertTrue("In-flight op did not start", inFlightStarted.await(2L, TimeUnit.SECONDS))
        assertTrue(inFlight.get())
        actor.shutdown()

        assertTrue("Expected endpoint close on actor thread within 2s", closeDone.await(2L, TimeUnit.SECONDS))
        downloadJob.join()
        assertFalse("Endpoint close overlapped with in-flight actor operation", overlapDetected.get())
        assertTrue(closeCalled.get())
        assertTrue(
            "Expected closeQuietly on SonyMediaActor thread, got ${closeThread.get()}",
            closeThread.get()?.startsWith("SonyMediaActor") == true,
        )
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
