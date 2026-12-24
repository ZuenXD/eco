package app.eco

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class EcoApp : Application() {
    /** Outlives the screens, so closing the share card does not cancel a save. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repo by lazy { Repository(File(filesDir, "music")) }
    val saver by lazy { SoundSaver(this, repo) }
    val lyrics by lazy { LyricsFinder() }

    override fun onCreate() {
        super.onCreate()
        saver.clearLeftovers()
    }
}

val Context.eco get() = applicationContext as EcoApp
