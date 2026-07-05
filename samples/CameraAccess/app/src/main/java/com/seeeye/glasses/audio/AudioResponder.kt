package com.seeeye.glasses.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.annotation.RawRes
import java.util.Locale

/**
 * Speaks GO / NO-GO results through whatever audio device is active — when
 * Ray-Ban Meta glasses are connected they are a standard Bluetooth audio
 * device, so playback lands on the glasses speakers with no extra routing.
 *
 * Two layers:
 *  1. Instant earcon via SoundPool (pre-loaded clip, ~0ms latency) so the
 *     user gets the verdict the moment it arrives.
 *  2. Optional spoken detail via TextToSpeech ("No go — wrong part number"),
 *     played right after the earcon.
 *
 * Construct with your app's resource IDs (clips ship in this module's
 * res/raw as seeeye_go.wav / seeeye_no_go.wav):
 *
 * ```
 * val audio = AudioResponder(context, R.raw.seeeye_go, R.raw.seeeye_no_go)
 * audio.announce(isGo = true, spokenDetail = result.reason)
 * ```
 *
 * Call [release] from onCleared()/onDestroy().
 */
class AudioResponder(
    context: Context,
    @RawRes goClipRes: Int,
    @RawRes noGoClipRes: Int,
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val goSoundId: Int = soundPool.load(context, goClipRes, 1)
    private val noGoSoundId: Int = soundPool.load(context, noGoClipRes, 1)
    @Volatile private var soundsReady = false

    private var ttsReady = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts.language = Locale.getDefault()
        } else {
            Log.w(TAG, "TextToSpeech init failed; earcons only")
        }
    }

    init {
        soundPool.setOnLoadCompleteListener { _, _, status ->
            if (status == 0) soundsReady = true
            else Log.w(TAG, "Sound clip failed to load (status=$status)")
        }
    }

    /**
     * Announce a verdict. Safe to call from any thread.
     *
     * @param isGo         true → GO earcon, false → NO-GO earcon
     * @param spokenDetail optional sentence spoken after the earcon
     *                     (e.g. the model's reason). Null/blank skips TTS.
     */
    fun announce(isGo: Boolean, spokenDetail: String? = null) {
        mainHandler.post {
            if (soundsReady) {
                val id = if (isGo) goSoundId else noGoSoundId
                soundPool.play(id, 1f, 1f, 1, 0, 1f)
            }
            if (!spokenDetail.isNullOrBlank() && ttsReady) {
                // Let the earcon land first, then speak the detail.
                mainHandler.postDelayed({
                    tts.speak(spokenDetail, TextToSpeech.QUEUE_FLUSH, null, "seeeye-detail")
                }, EARCON_LEAD_MS)
            }
        }
    }

    /** Speak arbitrary text (errors, prompts) without an earcon. */
    fun speak(text: String) {
        if (text.isBlank()) return
        mainHandler.post {
            if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "seeeye-speak")
        }
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        soundPool.release()
        tts.stop()
        tts.shutdown()
    }

    private companion object {
        const val TAG = "SeeEye:AudioResponder"
        const val EARCON_LEAD_MS = 550L
    }
}
