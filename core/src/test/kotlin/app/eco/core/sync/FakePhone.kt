package app.eco.core.sync

import app.eco.core.Library
import app.eco.core.Listening
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** A phone for tests, with a certificate made by keytool. */
class FakePhone(val dir: File, var lib: Library, port: Int = 0, address: InetAddress = InetAddress.getLoopbackAddress(), onEvent: (SyncEvent) -> Unit = {}) : SyncData {
    @Volatile var code = ""; private set
    @Volatile var heard = Listening()
    private val paired = mutableMapOf<String, Computer>()
    val fingerprint: ByteArray
    private val socket: java.net.ServerSocket
    val server: SyncServer

    init {
        val store = Files.createTempFile("eco", ".p12").toFile().apply { delete() }
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        check(ProcessBuilder(keytool, "-genkeypair", "-alias", "eco", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "30", "-dname", "CN=Eco",
            "-keystore", store.path, "-storetype", "PKCS12", "-storepass", "secret").redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor() == 0)
        val ks = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "secret".toCharArray()) } }
        store.delete()
        fingerprint = Pairing.sha256(ks.getCertificate("eco").encoded)
        val ssl = SSLContext.getInstance("TLS").apply {
            init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "secret".toCharArray()) }.keyManagers, null, null)
        }
        socket = ssl.serverSocketFactory.createServerSocket(port, 50, address)
        server = SyncServer(socket, fingerprint, this, true) { if (it is SyncEvent.NewCode) code = it.code; onEvent(it) }
        server.start()
    }

    val port get() = socket.localPort
    override val phoneName = "Móvil de prueba"
    override fun library() = lib
    override fun listening() = heard
    override fun repeated() = mapOf("s2" to "s0")
    override fun file(name: String) = File(dir, name)
    override fun computers() = paired.values.toList()
    override fun saveComputer(computer: Computer) { paired[computer.id] = computer }
    override fun update(change: (Library) -> Library) { lib = change(lib) }
    @Volatile var asked: PlayerAsk? = null
    @Volatile var says = PlayerAnswer()
    override fun player(computer: Computer, ask: PlayerAsk): PlayerAnswer { asked = ask; return says }
    override fun updateListening(change: (Listening) -> Listening) { heard = change(heard) }
}

/** `gradle :core:fakePhone --args="folder"`: serves a folder with a library.json, to develop the computer app. */
fun main(args: Array<String>) {
    val dir = File(args[0])
    val lib = app.eco.core.LibraryFile(File(dir, "library.json")).load()
    val phone = FakePhone(dir, lib, SYNC_PORT, InetAddress.getByName(args.getOrElse(1) { "127.0.0.1" })) {
        println(it); if (it is SyncEvent.NewCode) File(dir, "code.txt").writeText(it.code)
    }
    println("tracks ${phone.lib.tracks.size}")
    while (true) { Thread.sleep(500); File(dir, "state.txt").writeText("${phone.lib.favorites.map { it.id }} ${phone.lib.playlists} ${phone.heard}") }
}
