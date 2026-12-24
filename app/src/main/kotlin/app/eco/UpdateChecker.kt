package app.eco

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.eco.core.Hosts
import app.eco.core.Release
import app.eco.core.SafeHttp
import app.eco.core.isNewer
import app.eco.core.issuesUrl
import app.eco.core.latestReleaseUrl
import app.eco.core.parseRelease
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Asks GitHub for the latest version, only when told to. Downloading and installing are left to the browser and Android. */
class UpdateChecker(private val scope: CoroutineScope, private val repo: String = BuildConfig.REPO, val version: String = BuildConfig.VERSION_NAME) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object Latest : State
        data object Failed : State
        data class Found(val release: Release) : State
    }

    var state by mutableStateOf<State>(State.Idle)

    fun check() {
        if (state == State.Checking) return
        state = State.Checking
        scope.launch {
            val release = runCatching {
                withContext(Dispatchers.IO) { parseRelease(SafeHttp(Hosts::isUpdates).getText(latestReleaseUrl(repo), mapOf("User-Agent" to "Eco")).body, repo) }
            }.getOrNull()
            state = when {
                release == null -> State.Failed
                isNewer(release.version, version) -> State.Found(release)
                else -> State.Latest
            }
        }
    }

    fun issue(template: String) = issuesUrl(repo, template, "$version (Android ${Build.VERSION.RELEASE})")
}
