package com.seeeye.glasses.vision

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import com.meta.wearable.dat.camera.types.VideoFrame
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Holds the most recent uncompressed video frame from the DAT stream and
 * converts it to JPEG on demand.
 *
 * Wire it into your existing stream collection:
 *
 * ```
 * stream.videoStream.collect { frame ->
 *     frameGrabber.onFrame(frame)   // add this line
 *     handleVideoFrame(frame)       // your existing preview path
 * }
 * ```
 *
 * Then `grabJpeg()` from anywhere (button handler, periodic check) to get the
 * latest view through the glasses as a JPEG ready for the Claude API.
 */
class FrameGrabber {

    private class RawFrame(val i420: ByteArray, val width: Int, val height: Int)

    private val latest = AtomicReference<RawFrame?>(null)

    /**
     * Call for every frame emitted by `stream.videoStream`. Copies the frame
     * data immediately — the SDK may recycle the buffer after emission.
     * Cheap (one memcpy of ~675KB at MEDIUM quality); safe at 24–30 fps.
     */
    fun onFrame(frame: VideoFrame) {
        // Only raw I420 frames are convertible here. Compressed/codec-config
        // frames appear when StreamConfiguration(compressVideo = true) is used.
        if (frame.isCodecConfig || frame.isCompressed) return

        val expectedSize = frame.width * frame.height * 3 / 2
        // duplicate() so we never disturb the buffer position seen by the
        // preview pipeline collecting the same frame.
        val src = frame.buffer.duplicate()
        if (src.remaining() < expectedSize) {
            Log.w(TAG, "Frame buffer smaller than expected I420 size, skipping " +
                    "(${src.remaining()} < $expectedSize for ${frame.width}x${frame.height})")
            return
        }
        val copy = ByteArray(expectedSize)
        src.get(copy)
        latest.set(RawFrame(copy, frame.width, frame.height))
    }

    /** True once at least one frame has been captured since start/clear. */
    fun hasFrame(): Boolean = latest.get() != null

    /** Drop the held frame, e.g. when the stream stops (avoid stale checks). */
    fun clear() = latest.set(null)

    /**
     * Convert the most recent frame to JPEG. Returns null if no frame has
     * arrived yet. Runs in a few ms; still best called off the main thread.
     *
     * @param quality JPEG quality 1..100. 85 keeps text/labels legible for
     *        Claude while staying well under the API's 10MB image limit.
     */
    fun grabJpeg(quality: Int = 85): ByteArray? {
        val f = latest.get() ?: return null
        val nv21 = i420ToNv21(f.i420, f.width, f.height)
        val out = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, f.width, f.height, null)
            .compressToJpeg(Rect(0, 0, f.width, f.height), quality, out)
        return out.toByteArray()
    }

    /**
     * DAT frames are planar I420 (Y plane, then U plane, then V plane).
     * Android's YuvImage JPEG encoder wants NV21 (Y plane, then interleaved
     * V/U), so re-pack the chroma planes.
     */
    private fun i420ToNv21(i420: ByteArray, width: Int, height: Int): ByteArray {
        val ySize = width * height
        val chromaSize = ySize / 4
        val nv21 = ByteArray(ySize + 2 * chromaSize)

        System.arraycopy(i420, 0, nv21, 0, ySize)

        val uOffset = ySize
        val vOffset = ySize + chromaSize
        var out = ySize
        for (i in 0 until chromaSize) {
            nv21[out++] = i420[vOffset + i] // V first in NV21
            nv21[out++] = i420[uOffset + i] // then U
        }
        return nv21
    }

    private companion object {
        const val TAG = "SeeEye:FrameGrabber"
    }
}
