package app.eco

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.eco.core.Library
import app.eco.core.Listening
import app.eco.core.sync.Computer
import app.eco.core.sync.Pairing
import app.eco.core.sync.PlayerAsk
import app.eco.core.sync.SYNC_PORT
import app.eco.core.sync.SyncData
import app.eco.core.sync.SyncEvent
import app.eco.core.sync.SyncServer
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.security.auth.x500.X500Principal
import app.eco.core.t

/** The certificate that identifies this phone to its computers. The private key never leaves Android's key store. */
object PhoneIdentity {
    private const val ALIAS = "eco-sync"

    fun open(address: InetAddress, port: Int): Pair<ServerSocket, ByteArray> {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) create()
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, null) }.keyManagers
        val ssl = SSLContext.getInstance("TLS").apply { init(managers, null, null) }
        val socket = ssl.serverSocketFactory.createServerSocket(port, 20, address)
        return socket to Pairing.sha256(store.getCertificate(ALIAS).encoded)
    }

    private fun create() = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
        initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setKeySize(256)
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(X500Principal("CN=Eco"))
            .setCertificateSerialNumber(BigInteger.ONE)
            .setCertificateNotBefore(Date(1_600_000_000_000)).setCertificateNotAfter(Date(3_000_000_000_000))
            .build())
        generateKeyPair()
        Unit
    }
}

/** This phone's address in the home network, never the one of mobile data. */
fun homeAddress(): InetAddress? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && Regex("(wlan|swlan|ap|eth).*").matches(it.name) }
        .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
}.getOrNull()

/**
 * Lets the computer in. New ones, only between [start] and [stop], with a code. Those that were already paired are trusted: they
 * are let in, without any code, whenever Eco is on screen or playing.
 */
class ComputerLink(private val repo: Repository, private val handoff: Handoff? = null, private val repeated: () -> Map<String, String>) {
    sealed interface State {
        data object Off : State
        data object NoWifi : State
        data object Failed : State
        data class On(val code: String, val address: String, val note: String) : State
    }

    var state by mutableStateOf<State>(State.Off); private set
    private val main = Handler(Looper.getMainLooper())
    private val opener = Executors.newSingleThreadExecutor()
    private var server: SyncServer? = null
    private var address: InetAddress? = null
    private var inviting = false
    private var find: () -> InetAddress? = ::homeAddress

    /** Eco is on screen or playing. */
    var inUse = false
        set(value) { if (field != value) { field = value; follow() } }

    /** Also called now and then while open, to follow a change of wifi. */
    fun start(find: () -> InetAddress? = ::homeAddress) { this.find = find; inviting = true; follow() }

    fun stop() { inviting = false; find = ::homeAddress; follow() }

    private val again = Runnable { follow() }

    private fun follow() {
        main.removeCallbacks(again)
        if (!inviting && !(inUse && repo.computers.value.isNotEmpty())) { close(); state = State.Off; return }
        if (inUse) main.postDelayed(again, 10_000)
        val now = find()
        val before = state
        if (now != null && now == address && before is State.On) {
            server?.inviting = inviting
            return
        }
        close()
        if (now == null) { state = State.NoWifi; return }
        address = now
        state = State.On("", now.hostAddress.orEmpty(), t("Esperando al ordenador…"))
        // Android's key store takes its time.
        opener.execute {
            val opened = runCatching { PhoneIdentity.open(now, SYNC_PORT) }.getOrNull()
            main.post {
                if (address !== now) { runCatching { opened?.first?.close() }; return@post }
                if (opened == null) { address = null; state = State.Failed; return@post }
                server = SyncServer(opened.first, opened.second, data, inviting) { e -> main.post { show(e) } }.apply { start() }
            }
        }
    }

    fun forget(computer: Computer) = repo.updateComputers { list -> list.filter { it.id != computer.id } }

    private fun close() { server?.close(); server = null; address = null }

    private fun show(e: SyncEvent) {
        val on = state as? State.On ?: return
        state = when (e) {
            is SyncEvent.NewCode -> on.copy(code = e.code)
            is SyncEvent.Paired -> on.copy(note = t("{0} vinculado", e.computer))
            is SyncEvent.Sending -> on.copy(note = t("Enviando sonidos a {0}…", e.computer))
            is SyncEvent.Receiving -> on.copy(note = t("Recibiendo sonidos de {0}…", e.computer))
            is SyncEvent.Synced -> on.copy(note = t("Sincronizado con {0}", e.computer))
            is SyncEvent.Done -> on.copy(note = t("{0} está al día", e.computer))
        }
    }

    private val data = object : SyncData {
        override val phoneName = "${Build.MANUFACTURER} ${Build.MODEL}".replaceFirstChar(Char::uppercase).take(60)
        override fun library() = repo.library.value
        override fun listening() = repo.listening.value
        override fun repeated() = this@ComputerLink.repeated()
        override fun file(name: String) = repo.newFile(name)
        override fun computers() = repo.computers.value
        override fun saveComputer(computer: Computer) = repo.updateComputers { list -> list.filter { it.id != computer.id } + computer }
        override fun update(change: (Library) -> Library) = repo.update(change)
        override fun updateListening(change: (Listening) -> Listening) = repo.updateListening(change)
        override fun player(computer: Computer, ask: PlayerAsk) = handoff?.answer(computer, ask) ?: super.player(computer, ask)
    }
}
