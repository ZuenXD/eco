package app.eco

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.eco.core.Adjust
import app.eco.core.Track
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.log10

/** Keeps the music playing with the screen off, feeds the lock-screen controls and plays each sound with its [Adjust]. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val meter by lazy { ListeningMeter(eco.repo) }
    private val scope = MainScope()
    private lateinit var player: ExoPlayer
    private var louder: LoudnessEnhancer? = null
    /** Sounds in formats that cannot be started half way: they are played whole. */
    private val whole = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()
        val music = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        // Without an index, the place to start from is worked out from the size.
        val sources = DefaultMediaSourceFactory(this, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true))
        player = ExoPlayer.Builder(this, sources)
            .setAudioAttributes(music, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(meter)
        player.addListener(follower)
        eco.handoff.player = player
        eco.sleep.player = player
        eco.sleep.onFade = ::setVolume
        scope.launch { eco.repo.library.collect { followLibrary() } }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(Callback()).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        meter.stop()
        scope.cancel()
        eco.playing = false
        eco.handoff.player = null
        eco.sleep.player = null; eco.sleep.onFade = {}; eco.sleep.cancel()
        louder?.release()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    private val follower = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { eco.playing = isPlaying }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            val before = player.playbackParameters
            follow()
            // What was already on its way to the speaker had the speed of the sound before.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && player.playbackParameters != before) player.seekTo(0)
        }

        override fun onPlayerError(error: PlaybackException) {
            val id = player.currentMediaItem?.mediaId ?: return
            if (error.cause is ClippingMediaSource.IllegalClippingException && whole.add(id)) { followLibrary(); player.prepare() }
        }
    }

    private val adjust get() = player.currentMediaItem?.let { eco.repo.library.value.track(it.mediaId) }?.adjust ?: Adjust()

    private fun follow() {
        val a = adjust
        PlaybackParameters(a.speed, a.pitch).let { if (it != player.playbackParameters) player.playbackParameters = it }
        setVolume()
    }

    /** Up to its own volume with the player's; beyond that, with Android's enhancer, which keeps it from distorting. */
    private fun setVolume() {
        val volume = adjust.volume
        player.volume = volume.coerceAtMost(1f) * eco.sleep.fade
        if (louder == null && volume > 1f) louder = runCatching { LoudnessEnhancer(player.audioSessionId) }.getOrNull()
        runCatching {
            louder?.setTargetGain((2_000 * log10(volume.coerceAtLeast(1f))).toInt())
            louder?.enabled = volume > 1f
        }
    }

    /** Something was changed while it is in the player. */
    private fun followLibrary() {
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val track = eco.repo.library.value.track(item.mediaId) ?: continue
            if (item.clippingConfiguration != part(track)) player.replaceMediaItem(i, item.buildUpon().setClippingConfiguration(part(track)).build())
        }
        follow()
    }

    private fun part(track: Track): MediaItem.ClippingConfiguration {
        val a = track.adjust?.takeIf { it.trimmed && track.id !in whole } ?: return MediaItem.ClippingConfiguration.UNSET
        return MediaItem.ClippingConfiguration.Builder().setStartPositionMs(a.startMs).setEndPositionMs(a.endMs ?: C.TIME_END_OF_SOURCE).build()
    }

    private inner class Callback : MediaSession.Callback {
        /** Only this app and the system (lock screen, headphones) may control the player. */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.packageName == packageName || controller.isTrusted) super.onConnect(session, controller)
            else MediaSession.ConnectionResult.reject()

        /** Controllers send track ids only; the files behind them are decided here. */
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val library = eco.repo.library.value
            return Futures.immediateFuture(mediaItems.mapNotNull { item ->
                val track = library.track(item.mediaId) ?: return@mapNotNull null
                MediaItem.Builder().setMediaId(track.id).setUri(Uri.fromFile(eco.repo.audio(track))).setClippingConfiguration(part(track))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
                        .setArtworkUri(eco.repo.cover(track)?.let(Uri::fromFile)).build())
                    .build()
            })
        }
    }
}
