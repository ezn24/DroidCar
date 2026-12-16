package io.github.ezn24.droidcar.audio

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport

/**
 * Sends captured audio at the pace of the audio itself instead of as fast as it arrives (Android Auto and the other
 * non-CarPlay protocols).
 *
 * Field evidence (2026-12-14, Deepal S07, 48 kHz stereo, 20 ms frames):
 * ```
 * media sent 52, 23 acks, window 24, in flight 0,  dropped 105, refused by the window 105
 * media sent 50, 22 acks, window 24, in flight 28, dropped 340, refused by the window 340
 * ```
 * The Shizuku capture pipe hands frames over in blocks, so ~50 frames landed at once. The car's ack window is 24
 * messages and it answers about once a second, so every block overran the window and `AudioChannel.sendPcm` threw the
 * surplus away: roughly 6.8 s of audio lost in the first 22 s, audible as the sound cutting in and out. Pacing the
 * frames out one per [frameMs] keeps at most a couple in flight, so nothing is refused.
 *
 * While the car's ack window has no room, [start] polls [canSend] without side effects instead of calling [send]
 * repeatedly (which would inflate drops and prematurely flip `ackless = true`). When a frame still cannot go out
 * before [MAX_WAIT_MS], [onWindowFull] is invoked once for that frame.
 */
class AudioFramePacer(
    /** Frame duration of the audio being sent; the pacing interval. */
    private val frameMs: Int = FRAME_MS,
    private val log: (String) -> Unit,
    private val capacity: Int = CAPACITY,
    private val clockNanos: () -> Long = System::nanoTime,
    private val parkNanos: (Long) -> Unit = { ns -> LockSupport.parkNanos(ns) },
) {
    companion object {
        /** 32 frames = 640 ms of buffer: absorbs one 64 KB pipe / AudioRecord burst without exceeding 1 s. */
        const val CAPACITY = 32

        const val FRAME_MS = 20

        /** Room for the car's own buffering before a waiting frame counts as late. */
        const val MAX_WAIT_MS = 120L

        /** Poll interval while the window is full; small enough not to add audible delay. */
        const val RETRY_MS = 2L

        /** Window for measuring REMOTE_SUBMIX capture clock drift (same 10 s / +/-3% rule as AudioSender). */
        const val TICK_CALIB_WINDOW_NS = 10_000_000_000L

        const val TICK_ADJUST_PERCENT_MAX = 3

        /**
         * Frames to send on catching up after a stall: never more than this (a long stall skips audio instead of
         * bursting, which the car would refuse anyway). Pure, pinned by a unit test.
         */
        fun catchUpFrames(
            behindMs: Long,
            frameMs: Int,
            maxBurst: Int = 3,
        ): Int {
            if (behindMs <= 0 || frameMs <= 0) return 0
            return (behindMs / frameMs).toInt().coerceIn(0, maxBurst)
        }
    }

    private val queue = ArrayBlockingQueue<ByteArray>(capacity)
    private val submittedFrames = AtomicLong(0)

    @Volatile private var running = false

    @Volatile private var thread: Thread? = null

    private var threadFrameMs: Int = frameMs

    /** Frames the car's ack window refused for longer than [MAX_WAIT_MS]. */
    @Volatile private var droppedLate = 0L

    /** Frames lost because the queue was full (a capture block longer than the buffer). */
    @Volatile private var droppedOverflow = 0L

    /** Frames skipped to catch up after the pacer itself fell behind wall time. */
    @Volatile private var skippedCatchUp = 0L

    val droppedByWindow: Long get() = droppedLate
    val droppedByOverflow: Long get() = droppedOverflow
    val skipped: Long get() = skippedCatchUp

    /** Frames waiting to go out; steady state is 0..3. */
    val pending: Int get() = queue.size

    /**
     * Starts the sender. [canSend] is checked without side effects while waiting up to [MAX_WAIT_MS]; when room is
     * available [send] runs once. If room never opens within [MAX_WAIT_MS], [onWindowFull] runs once and the frame is
     * dropped so audio stays in real time.
     */
    @Synchronized
    fun start(
        frameMs: Int = this.frameMs,
        canSend: () -> Boolean = { true },
        onWindowFull: () -> Unit = {},
        send: (ByteArray) -> Boolean,
    ): Boolean {
        if (running) return true
        threadFrameMs = frameMs.coerceIn(5, 100)
        running = true
        droppedLate = 0
        droppedOverflow = 0
        skippedCatchUp = 0
        submittedFrames.set(0)
        thread =
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val nominalTickNs = threadFrameMs * 1_000_000L
                var effectiveTickNs = nominalTickNs
                var nextSendAt = clockNanos()
                var calibStartNs = nextSendAt
                var calibFed = submittedFrames.get()
                while (running) {
                    var frame = queue.poll()
                    if (frame == null) {
                        val polled =
                            try {
                                queue.poll(200, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                return@Thread
                            }
                        if (polled == null) continue
                        frame = polled
                        // Resync after any silence/idle gap so new audio is not treated as late or skipped.
                        nextSendAt = clockNanos()
                        calibStartNs = nextSendAt
                        calibFed = submittedFrames.get()
                    } else {
                        val now = clockNanos()
                        if (now < nextSendAt) {
                            while (running) {
                                val rem = nextSendAt - clockNanos()
                                if (rem <= 0L) break
                                parkNanos(rem)
                                if (Thread.interrupted()) return@Thread
                            }
                            if (!running) break
                        } else {
                            // Behind wall time: keep at most a small burst, skip only frames actually in the queue.
                            val behindMs = (now - nextSendAt) / 1_000_000L
                            val behindFrames = (behindMs / threadFrameMs).toInt()
                            val burst = catchUpFrames(behindMs, threadFrameMs)
                            if (behindFrames > burst) {
                                val wantSkip = behindFrames - burst
                                var dropped = 0
                                while (dropped < wantSkip) {
                                    val newer = queue.poll() ?: break
                                    frame = newer
                                    dropped++
                                }
                                if (dropped > 0) skippedCatchUp += dropped
                                nextSendAt = now - (burst - 1).coerceAtLeast(0) * effectiveTickNs
                            }
                        }
                    }

                    var waitedMs = 0L
                    while (running && !canSend() && waitedMs < MAX_WAIT_MS) {
                        parkNanos(RETRY_MS * 1_000_000L)
                        if (Thread.interrupted()) return@Thread
                        waitedMs += RETRY_MS
                    }
                    if (!running) break

                    if (canSend()) {
                        val sent = send(frame)
                        if (sent) {
                            nextSendAt += effectiveTickNs
                        } else {
                            val total = ++droppedLate
                            if (total == 1L || total % 50L == 0L) {
                                log("AUDIO: the car's window was full for ${waitedMs}ms, dropped a frame (total $total)")
                            }
                            nextSendAt = clockNanos() + effectiveTickNs
                        }
                    } else {
                        val total = ++droppedLate
                        onWindowFull()
                        if (total == 1L || total % 50L == 0L) {
                            log("AUDIO: the car's window was full for ${waitedMs}ms, dropped a frame (total $total)")
                        }
                        nextSendAt = clockNanos() + effectiveTickNs
                    }

                    val after = clockNanos()
                    if (calibStartNs > 0L && after - calibStartNs >= TICK_CALIB_WINDOW_NS) {
                        val fedNow = submittedFrames.get()
                        val fed = fedNow - calibFed
                        if (fed > 0L) {
                            val lo = nominalTickNs * (100L - TICK_ADJUST_PERCENT_MAX) / 100L
                            val hi = nominalTickNs * (100L + TICK_ADJUST_PERCENT_MAX) / 100L
                            effectiveTickNs = ((after - calibStartNs) / fed).coerceIn(lo, hi)
                        }
                        calibStartNs = after
                        calibFed = fedNow
                    }
                }
            }, "audio-pacer").apply {
                isDaemon = true
                start()
            }
        return true
    }

    /** Hands a captured frame over. Never blocks: a full queue loses its oldest frame (the newest is the one to keep). */
    fun submit(frame: ByteArray) {
        if (!running) return
        submittedFrames.incrementAndGet()
        if (!queue.offer(frame)) {
            queue.poll()
            queue.offer(frame)
            val total = ++droppedOverflow
            if (total == 1L || total % 50L == 0L) {
                log("AUDIO: the pacer queue overflowed ($capacity frames), dropped the oldest (total $total)")
            }
        }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        queue.clear()
        val t = thread
        thread = null
        if (t != null) {
            LockSupport.unpark(t)
            t.interrupt()
        }
    }
}
