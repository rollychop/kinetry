package app.klabs.kinetry.core.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.PublicKey
import java.security.Signature
import java.util.Base64

/** A content index (or its envelope) that fails a check; nothing of it is used and nothing on disk changes. */
class ContentIndexException(message: String) : RuntimeException(message)

/**
 * The signed envelope around an index payload (plan §3.1):
 * `{"v":1,"kid":"k1","alg":"ES256","payload":"<base64 of the exact payload bytes>","sig":"<base64 DER>"}`.
 * [open] checks the signature over the payload bytes with the platform's SHA256withECDSA before anything parses
 * them, so there is no canonical-JSON question: the bytes signed are the bytes read.
 */
object ContentEnvelope {
    const val MAX_ENVELOPE = 512 * 1024
    const val MAX_PAYLOAD = 384 * 1024
    const val ALG = "ES256"
    private val KID = Regex("k[0-9]{1,3}")
    private val JSON = Json { isLenient = false }

    /** The verified payload bytes of [envelope], signed by one of [keys] (kid -> P-256 key); throws otherwise. */
    fun open(envelope: ByteArray, keys: Map<String, PublicKey>): ByteArray {
        if (envelope.isEmpty() || envelope.size > MAX_ENVELOPE) fail("envelope size ${envelope.size}")
        val text = utf8(envelope) ?: fail("envelope is not UTF-8")
        val o = try {
            JSON.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: fail("envelope is not a JSON object")
        fun str(k: String): String {
            val p = o[k] as? JsonPrimitive ?: fail("envelope: no $k")
            if (!p.isString) fail("envelope: $k is not a string")
            return p.content
        }
        val v = (o["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
        if (v != "1") fail("envelope version ${v?.take(8)}")
        if (str("alg") != ALG) fail("algorithm ${str("alg").take(16)}")
        val kid = str("kid")
        if (!KID.matches(kid)) fail("key id")
        val key = keys[kid] ?: fail("unknown key $kid")
        val payload = b64(str("payload"), MAX_PAYLOAD) ?: fail("payload encoding")
        if (payload.isEmpty()) fail("empty payload")
        val sig = b64(str("sig"), 80) ?: fail("signature encoding")
        if (!strictDer(sig)) fail("signature encoding")
        val ok = try {
            Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(payload); verify(sig) }
        } catch (e: Exception) {
            false
        }
        if (!ok) fail("signature does not verify")
        return payload
    }

    /** Strict UTF-8 (a malformed byte fails, never a replacement character). */
    fun utf8(b: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b)).toString()
    } catch (e: Exception) {
        null
    }

    private fun b64(s: String, max: Int): ByteArray? {
        if (s.length > (max / 3 + 1) * 4) return null
        return try { Base64.getDecoder().decode(s) } catch (e: IllegalArgumentException) { null }?.takeIf { it.size <= max }
    }

    /**
     * An ECDSA signature in minimal DER, SEQUENCE { INTEGER r, INTEGER s }, with 0 < r, s < n (P-256): no long forms,
     * no padding, nothing trailing. The range check is defence in depth against verifiers that once accepted r = s = 0.
     */
    fun strictDer(sig: ByteArray): Boolean {
        if (sig.size < 8 || sig[0] != 0x30.toByte() || sig[1].toInt() != sig.size - 2) return false
        var i = 2
        repeat(2) {
            if (i + 2 > sig.size || sig[i] != 0x02.toByte()) return false
            val len = sig[i + 1].toInt()
            if (len !in 1..33 || i + 2 + len > sig.size) return false
            val v = sig.copyOfRange(i + 2, i + 2 + len)
            if (v[0] < 0) return false // negative
            if (len > 1 && v[0] == 0.toByte() && v[1] >= 0) return false // padded
            val n = BigInteger(1, v)
            if (n.signum() <= 0 || n >= ContentKeys.P256_N) return false
            i += 2 + len
        }
        return i == sig.size
    }

    private fun fail(msg: String): Nothing = throw ContentIndexException(msg)
}
