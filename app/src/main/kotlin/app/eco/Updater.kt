package app.eco

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import app.eco.core.Hosts
import app.eco.core.Release
import app.eco.core.SafeHttp
import app.eco.core.isNewer
import app.eco.core.issuesUrl
import app.eco.core.latestReleaseUrl
import app.eco.core.parseRelease
import app.eco.core.t
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class BadSignatureException : IOException()

/** Tells whether a file is a newer Eco signed by the same hand as the one installed. */
class ApkCheck(private val context: Context) {
    /** Its version, or null when it must not be installed. */
    fun versionOf(apk: File): String? {
        val theirs = read(apk) ?: return null
        val mine = context.packageManager.getPackageInfo(context.packageName, FLAGS)
        val same = theirs.packageName == mine.packageName && signers(mine).let { it.isNotEmpty() && it == signers(theirs) }
        return theirs.versionName.takeIf { same && PackageInfoCompat.getLongVersionCode(theirs) > PackageInfoCompat.getLongVersionCode(mine) }
    }

    private fun read(apk: File): PackageInfo? = if (apk.isFile) runCatching { context.packageManager.getPackageArchiveInfo(apk.path, FLAGS) }.getOrNull() else null

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo) = p.signatures.orEmpty().map { it.toCharsString() }.toSet()

    private companion object {
        // Android 9 only checks a file's signature when asked with this one; the newer flag comes back empty.
        @Suppress("DEPRECATION") const val FLAGS = PackageManager.GET_SIGNATURES
    }
}

/**
 * Looks for new versions on GitHub, downloads them and hands them to Android's installer, always after checking the signature.
 * From Android 12 on, once Eco is allowed to install, this needs no taps: it is done while nobody is using it.
 */
class Updater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repo: String = BuildConfig.REPO,
    val version: String = BuildConfig.VERSION_NAME,
    /** Whether Eco is on screen, playing or in the middle of something. */
    private val inUse: () -> Boolean = { true },
) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object Latest : State
        data class Failed(val text: String) : State
        data class Found(val release: Release) : State
        data class Downloading(val version: String) : State
        data class Ready(val version: String) : State
        data class Installing(val version: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)
    private val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var automaticNow by mutableStateOf(saved.getBoolean("auto_update", true))
    private var allowed by mutableStateOf(context.packageManager.canRequestPackageInstalls())
    private val apk = File(context.cacheDir, "update/Eco.apk")
    private val check = ApkCheck(context)
    private var leaving: Job? = null
    /** The person tapped Install and is giving permission for it. */
    private var asked = false

    var automatic: Boolean
        get() = automaticNow
        set(on) {
            saved.edit().putBoolean("auto_update", on).apply()
            automaticNow = on
            if (on) look(byHand = false)
            else if (state is State.Ready) { apk.delete(); state = State.Idle }
        }

    /** Whether it can be installed without anyone tapping anything. */
    private val quiet get() = Build.VERSION.SDK_INT >= 31 && allowed && saved.getString("update_needs_tap", null) != (state as? State.Ready)?.version

    /** Whether the person has to do something for the new version to be installed. */
    val waitsForTap get() = state is State.Ready && !(automatic && quiet)

    /** Eco is on screen. */
    fun arrived(install: () -> Unit) {
        leaving?.cancel()
        allowed = context.packageManager.canRequestPackageInstalls()
        if (asked) { asked = false; if (allowed && state is State.Ready) return install() }
        val since = System.currentTimeMillis() - saved.getLong("update_checked", 0)
        if (state == State.Idle) scope.launch {
            val waiting = withContext(Dispatchers.IO) { check.versionOf(apk).also { if (it == null) apk.delete() } }
            if (waiting != null && state == State.Idle && automatic) state = State.Ready(waiting)
            if (automatic && since !in 0..EVERY_MS) look(byHand = false)
        } else if (automatic && since !in 0..EVERY_MS) look(byHand = false)
    }

    /** Eco left the screen or stopped playing: if it stays so for [wait], it is a good moment. */
    fun left(wait: Long) {
        leaving?.cancel()
        leaving = scope.launch {
            delay(wait)
            if (automatic && quiet && state is State.Ready && !inUse()) install(null)
        }
    }

    fun look(byHand: Boolean) {
        val before = state
        if (before == State.Checking || before is State.Downloading || before is State.Installing) return
        if (byHand || before !is State.Ready) state = State.Checking
        scope.launch {
            val release = runCatching {
                withContext(Dispatchers.IO) { parseRelease(SafeHttp(Hosts::isUpdates).getText(latestReleaseUrl(repo), mapOf("User-Agent" to "Eco")).body, repo) }
            }.getOrNull()
            if (release != null) saved.edit().putLong("update_checked", System.currentTimeMillis()).apply()
            when {
                release == null -> state = if (byHand && before !is State.Ready) State.Failed(t("No se ha podido comprobar. Inténtalo más tarde.")) else before
                // One that was waiting and is no longer published was taken back for some reason.
                release.apk == null || !isNewer(release.version, version) -> { withContext(Dispatchers.IO) { apk.delete() }; state = State.Latest }
                before is State.Ready && before.version == release.version -> state = before
                automatic -> download(release, byHand)
                else -> state = State.Found(release)
            }
        }
    }

    /** Someone chose to have this version, or Eco updates by itself. */
    fun download(release: Release, byHand: Boolean = true) {
        val from = release.apk ?: return
        state = State.Downloading(release.version)
        scope.launch {
            val problem = try {
                withContext(Dispatchers.IO) {
                    val part = File(apk.parentFile!!.apply { mkdirs() }, "part")
                    SafeHttp { Hosts.isUpdateFiles(it) }.download(from, part, MAX, mapOf("User-Agent" to "Eco"))
                    if (check.versionOf(part) != release.version) { part.delete(); throw BadSignatureException() }
                    apk.delete()
                    if (!part.renameTo(apk)) throw IOException()
                }
                null
            } catch (e: CancellationException) { throw e }
            catch (e: BadSignatureException) { State.Failed(t("La versión nueva no lleva la firma de Eco, así que no se ha instalado.")) }
            catch (e: IOException) { if (byHand) State.Failed(t("No se ha podido descargar. Inténtalo más tarde.")) else State.Idle }
            state = problem ?: State.Ready(release.version)
            // Turned off meanwhile.
            if (problem == null && !byHand && !automatic) { apk.delete(); state = State.Idle }
        }
    }

    /** Opens Android's page to let Eco install, if it is needed. Returns whether it was. */
    fun askPermission(open: (Intent) -> Unit): Boolean {
        allowed = context.packageManager.canRequestPackageInstalls()
        if (allowed) return false
        asked = true
        open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        return true
    }

    /** With [confirm], Android's question is shown when it asks one. Without it, nobody is looking, so it is left for later. */
    fun install(confirm: ((Intent) -> Unit)?) {
        val ready = state as? State.Ready ?: return
        state = State.Installing(ready.version)
        ask = confirm
        scope.launch {
            try { withContext(Dispatchers.IO) { hand(ready.version) } }
            catch (e: CancellationException) { throw e }
            catch (e: BadSignatureException) { apk.delete(); state = State.Failed(t("La versión nueva no lleva la firma de Eco, así que no se ha instalado.")) }
            catch (e: Exception) { failed(ready.version) }
        }
    }

    private var ask: ((Intent) -> Unit)? = null

    private fun hand(version: String) {
        // Once more, right before: what counts is the file that is about to be installed.
        if (check.versionOf(apk) != version) throw BadSignatureException()
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val how = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.openSession(installer.createSession(how)).use { session ->
            session.openWrite("Eco", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val answer = Intent(context, InstallReceiver::class.java).setPackage(context.packageName).putExtra(VERSION, version)
            // Android writes its answer in it, so it has to be mutable; nobody else can reach the receiver.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, 0, answer, flags).intentSender)
        }
    }

    /** What Android's installer says. When it goes well Eco is closed before hearing it. */
    fun heard(intent: Intent) {
        val version = intent.getStringExtra(VERSION) ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                val show = ask
                if (question != null && show != null) show(question)
                else {
                    // This phone wants a tap even so: from now on it is asked for.
                    saved.edit().putString("update_needs_tap", version).apply()
                    runCatching { context.packageManager.packageInstaller.abandonSession(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0)) }
                    state = State.Ready(version)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            // The person said no.
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (apk.isFile) state = State.Ready(version)
            else -> failed(version)
        }
    }

    private fun failed(version: String) {
        saved.edit().putString("update_needs_tap", version).apply()
        state = State.Failed(t("No se ha podido instalar. Inténtalo más tarde."))
    }

    fun issue(template: String) = issuesUrl(repo, template, "$version (Android ${Build.VERSION.RELEASE})")

    private companion object {
        const val EVERY_MS = 12 * 3_600_000L
        const val MAX = 100_000_000L
        const val VERSION = "version"
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.eco.updates.heard(intent)
}
