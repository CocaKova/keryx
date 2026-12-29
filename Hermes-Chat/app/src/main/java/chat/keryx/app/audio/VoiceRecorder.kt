package chat.keryx.app.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Push-to-talk microphone capture for composer dictation: one AAC/m4a file per
 * take in the app cache, 16 kHz mono — small on the wire and exactly what ASR
 * models want. The caller owns the returned file (and deletes it after upload).
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null

    val isRecording: Boolean get() = recorder != null

    /** Begins capture; throws if the mic is unavailable (caller shows the error). */
    fun start() {
        stopQuietly()
        val out = File(context.cacheDir, "dictation_${System.currentTimeMillis()}.m4a")
        // Local until it is actually recording: a prepare()/start() that throws (mic held by
        // another app) must not leave a half-built recorder holding the mic or a native handle.
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context)
        else @Suppress("DEPRECATION") MediaRecorder()
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioChannels(1)
            rec.setAudioSamplingRate(16000)
            rec.setAudioEncodingBitRate(64000)
            rec.setOutputFile(out.absolutePath)
            rec.prepare()
            rec.start()
        } catch (e: Throwable) {
            runCatching { rec.release() }
            out.delete()
            throw e
        }
        recorder = rec
        file = out
    }

    /** Ends capture and hands over the take, or null when nothing usable was recorded. */
    fun stop(): File? {
        val out = file
        stopQuietly()
        // MediaRecorder writes a valid header even for near-instant taps; drop empty takes.
        return out?.takeIf { it.exists() && it.length() > 0 }
    }

    /** Aborts and discards the current take. */
    fun cancel() {
        val out = file
        stopQuietly()
        out?.delete()
    }

    private fun stopQuietly() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        file = null
    }
}
