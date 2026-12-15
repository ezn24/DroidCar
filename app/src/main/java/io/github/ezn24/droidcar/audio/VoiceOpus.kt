package io.github.ezn24.droidcar.audio

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Raw Opus access units, mono 48 kHz. One codec per RTP direction, owned by that worker. */
internal class VoiceOpus(
    private val encode: Boolean,
) : AutoCloseable {
    private val codec = if (encode) MediaCodec.createEncoderByType("audio/opus") else MediaCodec.createDecoderByType("audio/opus")
    private val info = MediaCodec.BufferInfo()
    private var pts = 0L

    init {
        try {
            val format = MediaFormat.createAudioFormat("audio/opus", 48000, 1)
            if (encode) {
                format.setInteger(MediaFormat.KEY_BIT_RATE, 32000)
            } else {
                val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                head
                    .put("OpusHead".toByteArray())
                    .put(1)
                    .put(1)
                    .putShort(0)
                    .putInt(48000)
                    .putShort(0)
                    .put(0)
                head.rewind()
                format.setByteBuffer("csd-0", head)
                format.setByteBuffer("csd-1", ByteBuffer.allocate(8))
                format.setByteBuffer("csd-2", ByteBuffer.allocate(8))
            }
            codec.configure(format, null, null, if (encode) MediaCodec.CONFIGURE_FLAG_ENCODE else 0)
            codec.start()
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    fun process(bytes: ByteArray): ByteArray? {
        val index = codec.dequeueInputBuffer(5000)
        if (index >= 0) {
            val buffer = checkNotNull(codec.getInputBuffer(index))
            buffer.clear()
            if (encode) {
                // Call and assistant mixers produce network-order s16. MediaCodec accepts native s16.
                for (i in bytes.indices step 2) buffer.put(bytes[i + 1]).put(bytes[i])
            } else {
                buffer.put(bytes)
            }
            codec.queueInputBuffer(index, 0, bytes.size, pts, 0)
            pts += 20000L
        }
        repeat(4) {
            val out = codec.dequeueOutputBuffer(info, 4000)
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) return null
            if (out >= 0) {
                try {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val payload = ByteArray(info.size)
                        checkNotNull(codec.getOutputBuffer(out)).get(payload)
                        return payload
                    }
                } finally {
                    codec.releaseOutputBuffer(out, false)
                }
            }
        }
        return null
    }

    override fun close() {
        runCatching { codec.release() }
    }
}
