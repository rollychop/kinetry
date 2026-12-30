package app.klabs.kinetry.core.packs

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The public keys a downloaded content index must be signed with (ES256, reviews/3d-packs-plan.md §3.2). Only public
 * halves live here; the private signing key is a GitHub Actions environment secret that Rohit makes and adds
 * himself (docs/release-checklist.md, "Content index signing key"). While [K1_SPKI] is empty, no downloaded index is
 * ever accepted: the app uses the index bundled in the APK only (fail closed).
 */
object ContentKeys {
    /** The key id the publish job writes into the envelope (repository variable CONTENT_INDEX_KID). */
    const val K1_KID = "k1"

    /**
     * PLACEHOLDER: the real K1 public key (X.509 SubjectPublicKeyInfo DER, base64, one line) goes here, and the same
     * key as PEM in tools/content/keys/k1.pub.pem. Empty = no key yet. ContentKeysTest checks the two match.
     */
    const val K1_SPKI = ""

    /** Key ids never trusted again, whatever else lists them (a leaked key; plan §3.3). */
    val REVOKED: Set<String> = emptySet()

    /** The keys this build trusts, by key id; empty while [K1_SPKI] is the placeholder. */
    val trusted: Map<String, PublicKey> by lazy { keys(mapOf(K1_KID to K1_SPKI)) }

    /** Parses kid -> base64 SPKI pairs, skipping empty ones and [REVOKED] ids; a key that isn't P-256 throws. */
    fun keys(spki: Map<String, String>): Map<String, PublicKey> =
        spki.filter { (kid, v) -> v.isNotBlank() && kid !in REVOKED }.mapValues { (_, v) -> p256(Base64.getDecoder().decode(v)) }

    /** An EC public key from SPKI DER, only on the P-256 curve. */
    fun p256(der: ByteArray): PublicKey {
        val k = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
        val ec = k as? ECPublicKey ?: throw IllegalArgumentException("not an EC key")
        if (ec.params.order != P256_N || ec.params.curve.field.fieldSize != 256) throw IllegalArgumentException("not P-256")
        return k
    }

    /** The order n of P-256 (FIPS 186-4 D.1.2.3). */
    val P256_N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
}
