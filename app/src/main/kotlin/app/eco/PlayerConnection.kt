package app.eco

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.eco.core.Track
import app.eco.core.sync.Playing
import com.google.common.util.concurrent.ListenableFuture

/** What the screens see and use of the player. */
class PlayerConnection(private val context: Context) {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var waiting: ((MediaController) -> Unit)? = null

    var currentId by mutableStateOf<String?>(null); private set
    var isPlaying by mutableStateOf(false); private set
    var shuffle by mutableStateOf(false); private set
    var repeat by mutableStateOf(Player.REPEAT_MODE_OFF); private set
    var failed by mutableStateOf(false)

    /** Both as they are heard: a sound at twice its speed lasts half as long. */
    val position get() = controller?.run { (currentPosition.coerceAtLeast(0) / speed).toLong() } ?: 0
    val duration get() = controller?.run { (duration.coerceAtLeast(0) / speed).toLong() } ?: 0
    private val Player.speed get() = playbackParameters.speed.takeIf { it > 0 } ?: 1f

    fun connect() {
        val f = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = read(player)
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
            })
            read(c)
            waiting?.invoke(c)
            waiting = null
        }, ContextCompat.getMainExecutor(context))
    }

    fun disconnect() {
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
    }

    @OptIn(UnstableApi::class)
    private fun read(p: Player) {
        currentId = p.currentMediaItem?.mediaId
        isPlaying = !Util.shouldShowPlayButton(p)
        shuffle = p.shuffleModeEnabled
        repeat = p.repeatMode
    }

    private fun withPlayer(action: (MediaController) -> Unit) {
        val c = controller
        if (c != null) action(c) else waiting = action
    }

    fun play(tracks: List<Track>, startId: String) = withPlayer { c ->
        c.setMediaItems(items(tracks), tracks.indexOfFirst { it.id == startId }.coerceAtLeast(0), 0)
        c.prepare(); c.play()
    }

    /** Goes on with what another device was playing. */
    fun resume(tracks: List<Track>, from: Playing) = withPlayer { c ->
        val at = tracks.indexOfFirst { it.id == from.sound }.coerceAtLeast(0)
        c.shuffleModeEnabled = from.shuffle
        c.repeatMode = when (from.repeat) { "one" -> Player.REPEAT_MODE_ONE; "all" -> Player.REPEAT_MODE_ALL; else -> Player.REPEAT_MODE_OFF }
        c.setMediaItems(items(tracks), at, (from.atMs * (tracks[at].adjust?.speed ?: 1f)).toLong())
        c.prepare(); if (from.playing) c.play()
    }

    fun loop() = withPlayer { it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE }

    fun playShuffled(tracks: List<Track>) = withPlayer { c ->
        if (tracks.isEmpty()) return@withPlayer
        c.shuffleModeEnabled = true
        c.setMediaItems(items(tracks), tracks.indices.random(), 0)
        c.prepare(); c.play()
    }

    fun playNext(track: Track) = withPlayer { c ->
        if (c.mediaItemCount == 0) { c.setMediaItems(items(listOf(track))); c.prepare(); c.play() }
        else c.addMediaItems(c.currentMediaItemIndex + 1, items(listOf(track)))
    }

    /** Also starts again after an error or at the end of the list. */
    @OptIn(UnstableApi::class)
    fun toggle() = withPlayer { Util.handlePlayPauseButtonAction(it) }

    fun next() = withPlayer { it.seekToNext() }
    fun previous() = withPlayer { it.seekToPrevious() }
    fun seek(ms: Long) = withPlayer { it.seekTo((ms * it.speed).toLong()) }
    fun toggleShuffle() = withPlayer { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = withPlayer {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun forget(trackId: String) = withPlayer { c ->
        for (i in c.mediaItemCount - 1 downTo 0) if (c.getMediaItemAt(i).mediaId == trackId) c.removeMediaItem(i)
    }

    private fun items(tracks: List<Track>) = tracks.map { MediaItem.Builder().setMediaId(it.id).build() }
}
