package app.klabs.kinetry.core.packs

import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The verification is plain ES256: a published test vector verifies, the signing script (openssl, as in the publish
 * workflow) makes envelopes the app reads, and the pinned key is either the placeholder or a real P-256 key that
 * matches tools/content/keys/k1.pub.pem.
 */
class ContentCryptoTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun hex(s: String) = BigInteger(s, 16)

    private fun der(r: BigInteger, s: BigInteger): ByteArray {
        fun int(x: BigInteger): ByteArray { val b = x.toByteArray(); return byteArrayOf(2, b.size.toByte()) + b }
        val body = int(r) + int(s)
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    /** RFC 6979 A.2.5, P-256 with SHA-256, message "sample" (deterministic k, so a fixed r and s). */
    @Test fun rfc6979VectorVerifies() {
        val params = (ContentTestKit.keyPair().public as ECPublicKey).params
        val q = ECPoint(hex("60FED4BA255A9D31C961EB74C6356D68C049B8923B61FA6CE669622E60F29FB6"), hex("7903FE1008B8BC99A41AE9E95628BC64F2F1B20C2D7E9F5177A3C294D4462299"))
        val pub = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(q, params))
        val sig = der(hex("EFD48B2AACB6A8FD1140DD9CD45E81D69D2C877B56AAF991C34D0EA84EAF3716"), hex("F7CB1C942D657C41D436C7A1B6E29F65F3E900DBB9AFF4064DC4AB2F843ACDA8"))
        assertTrue(ContentEnvelope.strictDer(sig))
        fun verify(msg: String) = Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update(msg.toByteArray()); verify(sig) }
        assertTrue(verify("sample"))
        assertFalse(verify("test"))
        // and through the envelope: the same bytes, as the app opens them
        val env = """{"v":1,"kid":"k1","alg":"ES256","payload":"${Base64.getEncoder().encodeToString("sample".toByteArray())}","sig":"${Base64.getEncoder().encodeToString(sig)}"}"""
        assertContentEquals("sample".toByteArray(), ContentEnvelope.open(env.toByteArray(), mapOf("k1" to pub)))
        // SPKI round trip through ContentKeys
        assertEquals(pub, ContentKeys.p256(pub.encoded))
    }

    @Test fun onlyP256KeysAreTrusted() {
        val p384 = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp384r1")) }.generateKeyPair()
        assertFailsWith<IllegalArgumentException> { ContentKeys.p256(p384.public.encoded) }
        val rsa = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertFailsWith<Exception> { ContentKeys.p256(rsa.public.encoded) }
    }

    @Test fun thePinnedKeyIsThePlaceholderOrMatchesThePemInTheRepo() {
        val pem = File(ContentTestKit.root, "tools/content/keys/${ContentKeys.K1_KID}.pub.pem")
        if (ContentKeys.K1_SPKI.isEmpty()) {
            assertFalse(pem.isFile, "k1.pub.pem is in the repo but ContentKeys.K1_SPKI is empty: paste the key into ContentKeys too")
            assertTrue(ContentKeys.trusted.isEmpty())
            return
        }
        assertTrue(pem.isFile, "ContentKeys.K1_SPKI is set: commit the same key as tools/content/keys/k1.pub.pem")
        val der = Base64.getMimeDecoder().decode(pem.readText().lines().filter { !it.startsWith("-----") }.joinToString(""))
        assertEquals(ContentKeys.K1_SPKI, Base64.getEncoder().encodeToString(der))
        assertEquals(setOf(ContentKeys.K1_KID), ContentKeys.trusted.keys)
    }

    private fun run(dir: File, vararg cmd: String): Pair<Int, String> {
        val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(false).start()
        val out = p.inputStream.readBytes().decodeToString()
        p.errorStream.readBytes()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private fun opensslOk(): Boolean = runCatching { ProcessBuilder("openssl", "version").start().waitFor() == 0 }.getOrDefault(false)

    /** The workflow's own signing script with a key made here (never kept): the app accepts what it signs. */
    @Test fun theSigningScriptMakesEnvelopesTheAppAccepts() {
        assumeTrue("openssl not on this machine", opensslOk())
        val d = tmp.newFolder()
        assertEquals(0, run(d, "openssl", "genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", "k.pem").first)
        assertEquals(0, run(d, "openssl", "pkey", "-in", "k.pem", "-pubout", "-outform", "DER", "-out", "k.pub.der").first)
        assertEquals(0, run(d, "openssl", "pkey", "-in", "k.pem", "-pubout", "-out", "k.pub.pem").first)
        val pub = ContentKeys.p256(File(d, "k.pub.der").readBytes())
        val payload = ContentTestKit.payload(4)
        File(d, "p.json").writeBytes(payload)
        val script = File(ContentTestKit.root, "tools/content/sign/envelope.sh").absolutePath
        val (code, env) = run(d, "bash", script, "p.json", "k1", "k.pem", "k.pub.pem")
        assertEquals(0, code)
        val store = ContentIndexStore(tmp.newFolder(), ContentTestKit.bundled, mapOf("k1" to pub), setOf("stable"), ContentTestKit.APP)
        assertEquals(ContentIndexStore.Offer.Accepted(4), store.offer(env.toByteArray()))
        // a public key that isn't the signing key's: the script refuses and prints nothing
        assertEquals(0, run(d, "openssl", "genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", "other.pem").first)
        assertEquals(0, run(d, "openssl", "pkey", "-in", "other.pem", "-pubout", "-out", "other.pub.pem").first)
        val (bad, out) = run(d, "bash", script, "p.json", "k1", "k.pem", "other.pub.pem")
        assertTrue(bad != 0 && out.isEmpty())
        val (badKid, _) = run(d, "bash", script, "p.json", "k1;x", "k.pem", "k.pub.pem")
        assertTrue(badKid != 0)
        File(d, "k.pem").delete(); File(d, "other.pem").delete()
    }
}
