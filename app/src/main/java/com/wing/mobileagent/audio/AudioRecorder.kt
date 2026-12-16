package com.wing.mobileagent.audio

import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File

class AudioRecorder {
    private var recorder: MediaRecorder? = null
    private var startAt = 0L

    data class Result(val durationMs: Long, val mime: String)

    fun start(output: File) {
        stop()
        val r = MediaRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(output.absolutePath)
            prepare()
            start()
        }
        recorder = r
        startAt = SystemClock.elapsedRealtime()
    }

    fun stop(): Result? {
        val r = recorder ?: return null
        val duration = SystemClock.elapsedRealtime() - startAt
        runCatching {
            r.stop()
            r.release()
        }
        recorder = null
        return Result(duration, "audio/mp4")
    }

    fun isRecording(): Boolean = recorder != null

    fun cancel() {
        recorder?.let { runCatching { it.stop(); it.release() } }
        recorder = null
    }
}
