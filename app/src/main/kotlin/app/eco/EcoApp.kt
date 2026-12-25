package app.eco

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class EcoApp : Application() {
    /** Outlives the screens, so closing the share card does not cancel a save. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repo by lazy { Repository(File(filesDir, "music")) }
    val repeats by lazy { RepeatFinder(repo, scope) }
    val saver by lazy { SoundSaver(this, repo, repeats) }
    val handoff by lazy { Handoff(repo) }
    val link by lazy { ComputerLink(repo, handoff) { repeats.repeated.value } }
    val sleep by lazy { SleepTimer() }
    val transfer by lazy { Transfer(this, repo, scope) }
    val lyrics by lazy { LyricsFinder() }

    val updates by lazy { Updater(this, scope) { onScreen || playing || picking || saver.busy || transfer.state is Transfer.State.Working } }

    /** Whether any of Eco's screens can be seen. */
    var onScreen = false; private set
    /** Another app was opened to choose something for Eco. */
    var picking = false
    var playing = false
        set(value) { if (field != value) { field = value; changed(AFTER_MUSIC_MS) } }

    /** Paired computers are listened to while Eco is in use, and updates wait until it is not. */
    private fun changed(wait: Long) {
        link.inUse = onScreen || playing
        if (!onScreen && !playing) updates.left(wait)
    }

    private val screens = object : ActivityLifecycleCallbacks {
        private var shown = 0
        override fun onActivityStarted(a: Activity) { if (++shown == 1) { onScreen = true; changed(0) } }
        override fun onActivityStopped(a: Activity) { if (--shown == 0 && !a.isChangingConfigurations) { onScreen = false; changed(AFTER_SCREEN_MS) } }
        override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
        override fun onActivityResumed(a: Activity) = Unit
        override fun onActivityPaused(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = Unit
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LanguageChoice(this) {}.apply()
    }

    override fun onCreate() {
        super.onCreate()
        LanguageChoice(this) {}.apply()
        saver.clearLeftovers()
        registerActivityLifecycleCallbacks(screens)
    }

    private companion object {
        const val AFTER_SCREEN_MS = 8_000L
        /** Longer than a phone call takes to be turned down. */
        const val AFTER_MUSIC_MS = 90_000L
    }
}

val Context.eco get() = applicationContext as EcoApp
