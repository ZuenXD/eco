package app.eco

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eco.ui.Waveform
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The waveform moves many times a second while playing, so its movement must not rebuild the screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlayingCostTest {
    @Test fun movingTheBarRebuildsNothing() {
        var at by mutableFloatStateOf(0f)
        var built = 0
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { SideEffect { built++ }; Waveform(ByteArray(80) { 100 }, { at }, {}, {}) }
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofSeconds(1))
        val before = built
        repeat(60) { at = it / 60f; main.idleFor(Duration.ofMillis(16)) }
        assertEquals(before, built)
        activity.finish()
    }
}
