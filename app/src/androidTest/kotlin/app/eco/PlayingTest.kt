package app.eco

import android.media.MediaMetadataRetriever
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.eco.core.Adjust
import app.eco.core.Library
import app.eco.core.Track
import app.eco.core.sync.Computer
import app.eco.core.sync.PlayerAsk
import app.eco.core.sync.Playing
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** What is really heard on a phone: each sound with its speed, part and volume; the timer; and the music coming and going. */
@RunWith(AndroidJUnit4::class)
class PlayingTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as EcoApp
    private lateinit var player: PlayerConnection
    /** What the player went through, to be told when something fails. */
    private val story = mutableListOf<String>()
    private val teller = object : Player.Listener {
        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { story += "wanted=$on because $reason" }
        override fun onPlaybackStateChanged(state: Int) { story += "state $state" }
        override fun onPlaybackSuppressionReasonChanged(reason: Int) { story += "held back by $reason" }
        override fun onPositionDiscontinuity(a: Player.PositionInfo, b: Player.PositionInfo, reason: Int) { story += "${a.positionMs}→${b.positionMs} because $reason" }
        override fun onPlayerError(e: androidx.media3.common.PlaybackException) { story += "$e: ${e.cause}" }
    }
    private val lib get() = app.repo.library.value
    private fun <T> main(work: () -> T): T { var out: Result<T>? = null; ins.runOnMainSync { out = runCatching(work) }; return out!!.getOrThrow() }
    private fun await(what: String, seconds: Int = 15, done: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1_000
        while (!main(done)) { assertTrue("$what · ${main { "${player.currentId} ${player.position}/${player.duration} ${player.isPlaying} ${player.failed} · really ${app.handoff.playing()} · $story" }}", System.currentTimeMillis() < until); Thread.sleep(50) }
    }

    @Before fun fill() {
        ins.startActivitySync(android.content.Intent(app, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val sounds = listOf("tune_fast.m4a", "song.mp3", "w.webm").mapIndexed { i, name ->
            val file = app.repo.newFile("f-$i.audio")
            ins.context.assets.open(name).use { from -> file.outputStream().use(from::copyTo) }
            val ms = MediaMetadataRetriever().run { setDataSource(file.path); extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() } }
            Track("f-$i", name, "Prueba", file.name, durationMs = ms, addedAt = 10L - i)
        }
        main { app.repo.update { Library(sounds) }; player = PlayerConnection(app).apply { connect() } }
        await("the player opens") { app.handoff.player != null }
        main { app.handoff.player!!.addListener(teller) }
    }
    @After fun stop() = main { app.sleep.cancel(); app.handoff.player?.run { removeListener(teller); stop(); clearMediaItems() }; player.disconnect(); app.repo.update { Library() } }

    @Test fun eachSoundIsHeardAsItWasAdjusted() {
        for (t in lib.tracks) {
            assertTrue("${t.artist} ${t.durationMs}", t.durationMs > 3_000)
            main { app.repo.update { it.adjust(t.id, Adjust(speed = 1.25f, startMs = 1_000, endMs = t.durationMs - 500, volume = 2f)) } }
            val wanted = lib.track(t.id)!!.playedMs
            main { player.play(lib.tracks, t.id) }
            await("${t.title} plays") { player.currentId == t.id && player.isPlaying && player.position > 400 }
            // A sound that cannot be started half way is heard whole.
            main {
                val whole = (t.durationMs / 1.25).toLong()
                assertTrue("${t.title}: ${player.duration}, not $wanted", abs(player.duration - wanted) < 150 || (t.title == "w.webm" && abs(player.duration - whole) < 300))
                assertEquals(1.25f, app.handoff.player!!.playbackParameters.speed, 0f); assertEquals(1.25f, app.handoff.player!!.playbackParameters.pitch, 0f)
            }
            // Changed while it plays: only the tone and the volume, so it does not start again.
            val before = main { app.handoff.playing()!!.atMs }
            main { app.repo.update { it.adjust(t.id, it.track(t.id)!!.adjust!!.copy(tone = 0f, volume = 0.5f)) } }
            await("the change is heard") { app.handoff.player!!.run { playbackParameters.pitch == 1f && volume == 0.5f } }
            val after = main { app.handoff.playing()!!.atMs }
            assertTrue("${t.title}: from $before to $after · $story", after >= before - 100)
            main { app.repo.update { it.adjust(t.id, null) } }
            await("as saved again") { app.handoff.player!!.run { playbackParameters.speed == 1f && volume == 1f } && abs(player.duration - t.durationMs) < 300 }
        }
    }

    @Test fun aPieceGoesRoundAndRound() {
        val t = lib.tracks[0]
        main { app.repo.update { it.adjust(t.id, Adjust(startMs = 2_000, endMs = 2_800)) }; player.play(listOf(t), t.id) }
        await("plays") { player.isPlaying }
        main { player.loop() }
        var turns = 0; var last = 0L
        await("three turns") { val now = player.position; if (now < last - 200) turns++; last = now; assertTrue(now <= 900); turns >= 3 }
        main { assertEquals(Player.REPEAT_MODE_ONE, player.repeat) }
    }

    @Test fun stopsWhenTheSoundEnds() {
        val t = lib.tracks[1]
        main { app.repo.update { it.adjust(t.id, Adjust(startMs = 1_000, endMs = 2_500)) }; app.sleep.afterThisSound(); player.play(lib.tracks, t.id) }
        await("plays") { player.isPlaying }
        await("stops") { !player.isPlaying && !app.sleep.on }
        assertEquals(t.id, main { player.currentId })
    }

    @Test fun theMusicGoesToTheComputerAndComesBack() {
        val pc = Computer("0".repeat(32), "PC", "")
        for (turn in 1..5) {
            main { player.play(lib.tracks, "f-1") }
            await("plays") { player.isPlaying && app.handoff.playing()!!.atMs > 500 }
            // The computer asks for it, and it only stops here once it is heard there.
            val given = app.handoff.answer(pc, PlayerAsk(give = true)).play!!
            assertEquals("f-1", given.sound); assertEquals(listOf("f-0", "f-1", "f-2"), given.queue); assertTrue(given.atMs >= 500)
            assertTrue(main { player.isPlaying })
            app.handoff.answer(pc, PlayerAsk(now = Playing("f-1"), took = true))
            await("stops here, turn $turn") { !player.isPlaying }
            // And back, with another sound and at another moment.
            main { app.handoff.bringHere() }
            assertTrue(app.handoff.answer(pc, PlayerAsk(now = Playing("f-0"))).give)
            assertEquals(true, app.handoff.answer(pc, PlayerAsk(play = Playing("f-0", 2_000, repeat = "all", queue = listOf("f-2", "f-0", "zz")))).took)
            await("goes on here, turn $turn") { player.currentId == "f-0" && player.isPlaying && player.position > 2_000 && player.repeat == Player.REPEAT_MODE_ALL }
            assertEquals(2, main { app.handoff.player!!.mediaItemCount })
        }
        assertEquals(false, app.handoff.answer(pc, PlayerAsk(play = Playing("zz"))).took)
    }
}
