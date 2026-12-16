package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Pins the pacer's policy and behavior: pacing capture bursts into the car's ack window without side-effect retry
 * storms, silence-gap catch-up drops, or queue corruption.
 */
class AudioFramePacerTest {
    @Test
    fun aStallIsSkippedInsteadOfBurstingTheWholeBacklog() {
        // Behind by 1 s at 20 ms frames = 50 frames of backlog, but only a small burst is worth sending.
        assertEquals(3, AudioFramePacer.catchUpFrames(1_000, 20))
        // Nothing behind: no burst.
        assertEquals(0, AudioFramePacer.catchUpFrames(0, 20))
        assertEquals(0, AudioFramePacer.catchUpFrames(-50, 20))
        // Just a frame late: one frame, not a burst.
        assertEquals(1, AudioFramePacer.catchUpFrames(20, 20))
    }

    @Test
    fun theCatchUpBurstStaysWellInsideTheAckWindow() {
        // The car's window was 24 messages; a burst must never approach it or it is refused again.
        val worstCase = AudioFramePacer.catchUpFrames(60_000, 5)
        assertTrue("catch-up must stay a small burst, was $worstCase", worstCase <= 4)
    }

    @Test
    fun theQueueIsWorthMoreThanOneCaptureBlock() {
        // A Shizuku capture block measured ~50 frames; the queue keeps buffering well under a second.
        assertTrue(AudioFramePacer.CAPACITY >= 20)
        assertTrue("buffer must stay well under a second", AudioFramePacer.CAPACITY * AudioFramePacer.FRAME_MS < 1000)
    }

    @Test
    fun aFrameWaitsAboutOneCarBufferButNoLonger() {
        // Long enough for the car's own buffering (~100 ms), short enough that late audio is dropped rather than played.
        assertTrue(AudioFramePacer.MAX_WAIT_MS in 50L..250L)
    }

    @Test
    fun waitingForRoomDoesNotCallSendAndCallsOnWindowFullOncePerTimedOutFrame() {
        val fakeNowNs = AtomicLong(0L)
        val sendCalls = AtomicInteger(0)
        val windowFullCalls = AtomicInteger(0)
        val done = CountDownLatch(1)
        val pacer =
            AudioFramePacer(
                frameMs = 20,
                log = {},
                clockNanos = { fakeNowNs.get() },
                parkNanos = { ns -> fakeNowNs.addAndGet(ns) },
            )
        pacer.start(
            canSend = { false },
            onWindowFull = {
                windowFullCalls.incrementAndGet()
                done.countDown()
            },
        ) {
            sendCalls.incrementAndGet()
            true
        }
        try {
            pacer.submit(ByteArray(3840) { 1 })
            assertTrue("timed out waiting for window-full callback", done.await(2, TimeUnit.SECONDS))
            assertEquals("send must not be spammed while canSend is false", 0, sendCalls.get())
            assertEquals("onWindowFull must run exactly once per dropped frame", 1, windowFullCalls.get())
            assertEquals(1L, pacer.droppedByWindow)
        } finally {
            pacer.stop()
        }
    }

    @Test
    fun roomOpeningMidWaitSendsFrameOnceWithoutDropping() {
        val fakeNowNs = AtomicLong(0L)
        val roomChecks = AtomicInteger(0)
        val sentFrames = CopyOnWriteArrayList<ByteArray>()
        val windowFullCalls = AtomicInteger(0)
        val sentLatch = CountDownLatch(1)
        val pacer =
            AudioFramePacer(
                frameMs = 20,
                log = {},
                clockNanos = { fakeNowNs.get() },
                parkNanos = { ns -> fakeNowNs.addAndGet(ns) },
            )
        pacer.start(
            canSend = { roomChecks.incrementAndGet() >= 5 },
            onWindowFull = { windowFullCalls.incrementAndGet() },
        ) { frame ->
            sentFrames += frame
            sentLatch.countDown()
            true
        }
        try {
            pacer.submit(ByteArray(3840) { 7 })
            assertTrue("frame should send once room opens", sentLatch.await(2, TimeUnit.SECONDS))
            assertEquals(1, sentFrames.size)
            assertEquals(0, windowFullCalls.get())
            assertEquals(0L, pacer.droppedByWindow)
        } finally {
            pacer.stop()
        }
    }

    @Test
    fun silenceGapAfterEmptyQueueResyncsInsteadOfDroppingNewAudio() {
        val fakeNowNs = AtomicLong(0L)
        val sentIds = CopyOnWriteArrayList<Int>()
        val firstSent = CountDownLatch(1)
        val allSent = CountDownLatch(4)
        val pacer =
            AudioFramePacer(
                frameMs = 20,
                log = {},
                clockNanos = { fakeNowNs.get() },
                parkNanos = { ns -> fakeNowNs.addAndGet(ns) },
            )
        pacer.start { frame ->
            sentIds += frame[0].toInt()
            firstSent.countDown()
            allSent.countDown()
            true
        }
        try {
            pacer.submit(byteArrayOf(1))
            assertTrue(firstSent.await(2, TimeUnit.SECONDS))
            // Let the pacer enter queue.poll(200ms) on empty queue, then simulate a 150 ms silence gap.
            Thread.sleep(30)
            fakeNowNs.addAndGet(150_000_000L)
            pacer.submit(byteArrayOf(2))
            pacer.submit(byteArrayOf(3))
            pacer.submit(byteArrayOf(4))
            assertTrue("all post-silence frames should send", allSent.await(2, TimeUnit.SECONDS))
            assertEquals(listOf(1, 2, 3, 4), sentIds.toList())
            assertEquals("silence gap must not count as skipped catch-up", 0L, pacer.skipped)
        } finally {
            pacer.stop()
        }
    }

    @Test
    fun queueOverflowDropsOldestFrameAndKeepsNewest() {
        val fakeNowNs = AtomicLong(0L)
        val gateEntered = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val sentIds = CopyOnWriteArrayList<Int>()
        val allSent = CountDownLatch(4)
        val pacer =
            AudioFramePacer(
                frameMs = 20,
                log = {},
                capacity = 3,
                clockNanos = { fakeNowNs.get() },
                parkNanos = { ns -> fakeNowNs.addAndGet(ns) },
            )
        pacer.start { frame ->
            // Hold the first frame outside the queue until the producer has filled all three slots.
            if (frame[0].toInt() == 1) {
                gateEntered.countDown()
                releaseGate.await()
            }
            sentIds += frame[0].toInt()
            allSent.countDown()
            true
        }
        try {
            pacer.submit(byteArrayOf(1))
            assertTrue(gateEntered.await(2, TimeUnit.SECONDS))
            pacer.submit(byteArrayOf(2))
            pacer.submit(byteArrayOf(3))
            pacer.submit(byteArrayOf(4))
            pacer.submit(byteArrayOf(5)) // capacity 3 overflows -> drops 2
            releaseGate.countDown()
            assertTrue(allSent.await(2, TimeUnit.SECONDS))
            assertEquals(listOf(1, 3, 4, 5), sentIds.toList())
            assertEquals(1L, pacer.droppedByOverflow)
        } finally {
            releaseGate.countDown()
            pacer.stop()
        }
    }

    @Test
    fun constructorFrameMsIsUsedWhenStartOmitsFrameMs() {
        val fakeNowNs = AtomicLong(0L)
        val parkedNs = CopyOnWriteArrayList<Long>()
        val sentLatch = CountDownLatch(2)
        val pacer =
            AudioFramePacer(
                frameMs = 40,
                log = {},
                clockNanos = { fakeNowNs.get() },
                parkNanos = { ns ->
                    parkedNs += ns
                    fakeNowNs.addAndGet(ns)
                },
            )
        pacer.start {
            sentLatch.countDown()
            true
        }
        try {
            pacer.submit(byteArrayOf(1))
            pacer.submit(byteArrayOf(2))
            assertTrue(sentLatch.await(2, TimeUnit.SECONDS))
            assertTrue("expected a 40 ms park, got $parkedNs", parkedNs.any { it in 35_000_000L..40_000_000L })
        } finally {
            pacer.stop()
        }
    }

    @Test
    fun rejectedSendIsCountedOnceWithoutReportingASecondWindowTimeout() {
        val now = AtomicLong(1L)
        val pacer = AudioFramePacer(log = {}, clockNanos = now::get, parkNanos = { now.addAndGet(it) })
        val timeouts = AtomicInteger()
        val received = CopyOnWriteArrayList<Int>()
        val done = CountDownLatch(1)
        try {
            pacer.start(onWindowFull = { timeouts.incrementAndGet() }) { frame ->
                received.add(frame[0].toInt())
                if (frame[0].toInt() == 2) done.countDown()
                frame[0].toInt() == 2
            }
            pacer.submit(byteArrayOf(1))
            pacer.submit(byteArrayOf(2))
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(1, 2), received.toList())
            assertEquals(1L, pacer.droppedByWindow)
            assertEquals(0, timeouts.get())
        } finally {
            pacer.stop()
        }
    }
}
