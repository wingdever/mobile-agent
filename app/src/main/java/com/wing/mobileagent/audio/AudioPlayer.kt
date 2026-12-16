package com.wing.mobileagent.audio

import android.media.MediaPlayer
import java.io.File

class AudioPlayer {
    private var player: MediaPlayer? = null

    fun play(file: File, onComplete: () -> Unit) {
        stop()
        val p = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { onComplete() }
            prepare()
            start()
        }
        player = p
    }

    fun stop() {
        player?.let {
            runCatching {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        player = null
    }
}
