package app.eco.core.sync

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Lets phone and computer check that both know the code on the phone's screen without sending it. The proof is tied
 * to the phone's certificate, so a device in between, with a certificate of its own, cannot pass one side's proof on.
 */
object Pairing {
    /** No I, L, O or U, which are easy to misread. */
    private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val CODE_LENGTH = 10
    private const val ROUNDS = 200_000
    private val random = SecureRandom()

    fun newCode() = String(CharArray(CODE_LENGTH) { LETTERS[random.nextInt(LETTERS.length)] })
    fun newToken() = ByteArray(32).also(random::nextBytes)

    /** Slow on purpose, so that guessing codes offline is out of reach. */
    fun key(code: String, fingerprint: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), fingerprint, ROUNDS, 256)).encoded

    fun proof(key: ByteArray, role: String, nonce: ByteArray, fingerprint: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, algorithm)); update("eco1|$role|".toByteArray()); update(nonce); doFinal(fingerprint) }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}
