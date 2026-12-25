package io.github.ezn24.droidcar.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H.264 Surface encoder for the non-CarPlay protocols (CarLife, ICCOA). Their head-unit decoders are built for the
 * vendors' phone apps: Baseline profile, Annex B start codes, SPS/PPS as codec config, a key frame every second
 * (FT uses the same shape). [constantBitrate] asks for CBR when the encoder has it (ICCOA's RTP pacing).
 */
class ProjectionEncoder(
    private val width: Int,
    private val height: Int,
    @Volatile private var fps: Int,
    private val bitrate: Int,
    private val log: (String) -> Unit,
    private val onConfig: (ByteArray) -> Unit,
    private val onFrame: (ByteArray, key: Boolean, ptsUs: Long) -> Unit,
    private val constantBitrate: Boolean = false,
    private val frameHeadroom: Int = 0,
    private val pendingVideo: () -> Int = { 0 },
) {
    private var codec: MediaCodec? = null
    private val running = AtomicBoolean(false)

    fun start(): Surface? {
        val format =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_LATENCY, 1)
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                if (constantBitrate) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                // Static pictures produce no frames; repeat the last one so the car keeps decoding (heartbeats cover the rest)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / 5)
            }
        val c =
            runCatching { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrElse {
                log("PROJECTION: no H.264 encoder: ${it.message}")
                return null
            }
        val surface =
            try {
                runCatching { c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }.getOrElse {
                    log("PROJECTION: retrying without low-latency hints: ${it.message}")
                    c.reset()
                    format.removeKey(MediaFormat.KEY_PRIORITY)
                    format.removeKey(MediaFormat.KEY_LATENCY)
                    runCatching { c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }.getOrElse {
                        log("PROJECTION: retrying without explicit Baseline profile: ${it.message}")
                        c.reset()
                        format.removeKey(MediaFormat.KEY_PROFILE)
                        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    }
                }
                c.createInputSurface().also { c.start() }
            } catch (t: Throwable) {
                log("PROJECTION: encoder start failed: ${t.message}")
                runCatching { c.release() }
                return null
            }
        codec = c
        running.set(true)
        log("PROJECTION: encoder ${width}x$height@$fps ${bitrate / 1000} kbps (${c.name})")
        Thread({ drain(c) }, "carlife-encoder").apply {
            isDaemon = true
            start()
        }
        return surface
    }

    fun requestKeyFrame() {
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    fun setFrameRate(next: Int) {
        fps = next
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaFormat.KEY_FRAME_RATE, next) }) }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        val flow = ProjectionFlow(bitrate, log = log)
        try {
            while (running.get()) {
                val index = c.dequeueOutputBuffer(info, 100_000)
                if (index < 0) {
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) flow.waiting { requestKeyFrame() }
                    continue
                }
                // A slow transport must not hold a hardware encoder buffer while sending.
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                val offset = if (config) 0 else frameHeadroom
                val bytes =
                    try {
                        val buf = c.getOutputBuffer(index) ?: continue
                        if (info.size <= 0) continue
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        ByteArray(offset + info.size).also { buf.get(it, offset, info.size) }
                    } finally {
                        c.releaseOutputBuffer(index, false)
                    }
                if (config) {
                    onConfig(bytes)
                } else {
                    val started = android.os.SystemClock.uptimeMillis()
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    onFrame(bytes, key, info.presentationTimeUs)
                    flow.sent(c, started, pendingVideo(), key)
                }
            }
        } catch (t: Throwable) {
            if (running.get()) log("PROJECTION: encoder drain ended: ${t.message}")
        }
    }

    companion object {
        /** Baidu's CarLife phone-app bitrates per stream width; head-unit decoders are tuned for them. */
        fun carLifeBitrateFor(streamWidth: Int): Int =
            when {
                streamWidth <= 768 -> 1_150_000
                streamWidth <= 848 -> 1_280_000
                streamWidth <= 1024 -> 1_920_000
                streamWidth <= 1280 -> 2_560_000
                else -> 3_840_000
            }
    }
}
