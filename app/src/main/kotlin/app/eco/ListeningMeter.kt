package app.eco

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player

/** Counts the time in which sound is really playing. Saves twice a minute, so little is lost if the phone turns off. */
class ListeningMeter(private val repo: Repository) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private var since: Long? = null
    private val tick = object : Runnable {
        override fun run() { save(); handler.postDelayed(this, EVERY_MS) }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) stop()
        else if (since == null) { since = SystemClock.elapsedRealtime(); handler.postDelayed(tick, EVERY_MS) }
    }

    fun stop() {
        handler.removeCallbacks(tick)
        save()
        since = null
    }

    private fun save() {
        val start = since ?: return
        val now = SystemClock.elapsedRealtime()
        since = now
        repo.addListening(now - start)
    }

    private companion object { const val EVERY_MS = 30_000L }
}
