package com.voicebubble.app

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.File

/**
 * 말소리를 m4a(AAC, 16kHz, 모노, 32kbps)로 녹음한다.
 * 1분에 약 240KB라 Groq 무료 한도(25MB)보다 훨씬 작다.
 */
class Recorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var startedAt = 0L

    var file: File? = null
        private set

    fun start() {
        val out = File(context.cacheDir, "rec_${System.currentTimeMillis()}.m4a")
        val r = newRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            out.delete()
            throw e
        }
        recorder = r
        file = out
        startedAt = SystemClock.elapsedRealtime()
    }

    /** 마지막으로 부른 뒤 가장 컸던 소리 크기 (0~32767) */
    fun amplitude(): Int = try {
        recorder?.maxAmplitude ?: 0
    } catch (e: Exception) {
        0
    }

    /** 녹음을 멈추고 길이(ms)를 돌려준다. 너무 짧아 실패하면 -1. */
    fun stop(): Long {
        val r = recorder ?: return -1
        recorder = null
        val duration = SystemClock.elapsedRealtime() - startedAt
        return try {
            r.stop()
            duration
        } catch (e: RuntimeException) {
            -1
        } finally {
            r.release()
        }
    }

    fun discard() {
        file?.delete()
        file = null
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
}
