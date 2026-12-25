package app.eco

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/** Stops the music after a while or when the sound ends. The last seconds get quieter and quieter. */
class SleepTimer {
    /** When it stops, on the clock that never goes back. */
    private var ends by mutableStateOf<Long?>(null)
    var afterSound by mutableStateOf(false); private set
    private var now by mutableLongStateOf(0)
    private val clock = Handler(Looper.getMainLooper())

    /** Milliseconds left, while it is counting. */
    val left: Long? get() = ends?.let { (it - now).coerceAtLeast(0) }
    val on get() = ends != null || afterSound

    /** What the volume is multiplied by. */
    val fade: Float get() = left?.let { (it / FADE_MS.toFloat()).coerceIn(0f, 1f) } ?: 1f

    var player: ExoPlayer? = null
        set(value) { field = value; value?.pauseAtEndOfMediaItems = afterSound; value?.addListener(listener) }
    var onFade: () -> Unit = {}

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancel()
        }
    }

    fun minutes(n: Int) { cancel(); now = SystemClock.elapsedRealtime(); ends = now + n * 60_000L; tick.run() }
    fun afterThisSound() { cancel(); afterSound = true; player?.pauseAtEndOfMediaItems = true }
    fun cancel() {
        clock.removeCallbacks(tick)
        ends = null; afterSound = false
        player?.pauseAtEndOfMediaItems = false
        onFade()
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            now = SystemClock.elapsedRealtime()
            val left = left ?: return
            if (left <= 0) { player?.pause(); cancel(); return }
            if (left <= FADE_MS) onFade()
            // Steps of a tenth of a second at the end, and of a second before.
            clock.postDelayed(this, if (left <= FADE_MS) 100 else minOf(1_000, left - FADE_MS + 1))
        }
    }

    private companion object { const val FADE_MS = 15_000L }
}
