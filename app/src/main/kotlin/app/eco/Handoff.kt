package app.eco

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import app.eco.core.sync.Computer
import app.eco.core.sync.PlayerAnswer
import app.eco.core.sync.PlayerAsk
import app.eco.core.sync.Playing
import app.eco.core.t
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Moves the music between this phone and a paired computer. The computer asks once a second (see [PlayerAsk]); what is
 * decided here travels in the next answer.
 */
class Handoff(private val repo: Repository) {
    /** A computer that has asked in the last few seconds. */
    data class Peer(val id: String, val name: String, val now: Playing?)

    var peer by mutableStateOf<Peer?>(null); private set
    /** What went wrong the last time, to be told once. */
    var problem by mutableStateOf<String?>(null)
    /** Waiting for the computer to answer. */
    var moving by mutableStateOf(false); private set

    /** The player, while there is one, and the way to start it, only while Eco is on screen: Android allows it no other way. */
    var player: Player? = null
    var start: ((Playing) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private var toComputer: Playing? = null
    private var wanted = false
    private var seen = 0L

    private val forget = Runnable { if (SystemClock.elapsedRealtime() - seen >= GONE_MS - 100) { peer = null; settle() } }
    private val tired = Runnable { if (moving) { settle(); problem = t("El otro aparato no contesta. Comprueba que Eco esté abierto en los dos.") } }

    fun sendToComputer() { val now = playing(full = true) ?: return; begin(); toComputer = now }
    fun bringHere() { begin(); wanted = true }

    private fun begin() { settle(); moving = true; main.removeCallbacks(tired); main.postDelayed(tired, 6_000) }
    private fun settle() { moving = false; toComputer = null; wanted = false }

    fun playing(full: Boolean = false): Playing? {
        val p = player ?: return null
        val id = p.currentMediaItem?.mediaId ?: return null
        val speed = p.playbackParameters.speed.takeIf { it > 0 } ?: 1f
        return Playing(id, (p.currentPosition.coerceAtLeast(0) / speed).toLong(), p.playWhenReady && p.playbackState != Player.STATE_ENDED,
            when (p.repeatMode) { Player.REPEAT_MODE_ONE -> "one"; Player.REPEAT_MODE_ALL -> "all"; else -> "off" }, p.shuffleModeEnabled,
            if (full) List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId } else emptyList())
    }

    /** Called from the server's threads. */
    fun answer(computer: Computer, ask: PlayerAsk): PlayerAnswer {
        val done = CompletableFuture<PlayerAnswer>()
        main.post { done.complete(runCatching { reply(computer, ask) }.getOrElse { PlayerAnswer() }) }
        return runCatching { done.get(3, TimeUnit.SECONDS) }.getOrElse { PlayerAnswer() }
    }

    internal fun reply(computer: Computer, ask: PlayerAsk): PlayerAnswer {
        seen = SystemClock.elapsedRealtime()
        main.removeCallbacks(forget); main.postDelayed(forget, GONE_MS)
        peer = Peer(computer.id, computer.name, ask.now?.takeIf { repo.library.value.track(it.sound) != null })
        var took: Boolean? = null
        var given: Playing? = null
        ask.play?.let { took = takeOver(it); settle() }
        // It keeps playing here until the computer says that it could go on with it.
        if (ask.give) given = playing(full = true)
        when (ask.took) {
            true -> { player?.pause(); settle() }
            false -> { settle(); problem = t("Ese sonido aún no está en el ordenador. Sincroniza y vuelve a intentarlo.") }
            null -> {}
        }
        return PlayerAnswer(playing(), given ?: toComputer.also { toComputer = null }, wanted.also { wanted = false }, took)
    }

    private fun takeOver(p: Playing): Boolean {
        val library = repo.library.value
        if (library.track(p.sound) == null) return false
        (start ?: return false)(p.copy(queue = p.queue.filter { library.track(it) != null }.ifEmpty { listOf(p.sound) }))
        return true
    }

    private companion object { const val GONE_MS = 5_000L }
}
