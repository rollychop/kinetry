package app.klabs.kinetry.core.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Test helpers: a throwaway P-256 key pair made inside the test run (never written anywhere), envelopes signed with
 * it, and payloads bent from the committed bundled payload (tools/content/index-payload.json).
 */
object ContentTestKit {
    val root: File = File(System.getProperty("kinetry.root") ?: "../..").absoluteFile
    val bundled: ByteArray by lazy { File(root, "tools/content/index-payload.json").readBytes() }
    const val APP = 200L

    fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    val testKeys: KeyPair by lazy { keyPair() }

    fun keys(pub: PublicKey = testKeys.public, kid: String = "k1"): Map<String, PublicKey> = mapOf(kid to pub)

    fun sigOf(payload: ByteArray, key: PrivateKey = testKeys.private): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(key); update(payload); sign() }

    fun envelope(
        payload: ByteArray, key: PrivateKey = testKeys.private, kid: String = "k1", alg: String = "ES256",
        sig: ByteArray = sigOf(payload, key), v: String = "1",
    ): ByteArray {
        val b64 = Base64.getEncoder()
        return """{"v":$v,"kid":"$kid","alg":"$alg","payload":"${b64.encodeToString(payload)}","sig":"${b64.encodeToString(sig)}"}""".toByteArray()
    }

    fun obj(bytes: ByteArray = bundled): JsonObject = Json.parseToJsonElement(bytes.decodeToString()) as JsonObject

    /** The bundled payload with [edit] applied to its top-level object (seq set to [seq] unless edit changes it). */
    fun payload(seq: Long = 2, edit: (MutableMap<String, JsonElement>) -> Unit = {}): ByteArray {
        val m = obj().toMutableMap()
        m["seq"] = kotlinx.serialization.json.JsonPrimitive(seq)
        edit(m)
        return JsonObject(m).toString().toByteArray()
    }

    fun store(dir: File, keys: Map<String, PublicKey> = keys(), channels: Set<String> = setOf("stable"), formats: ContentFormats = ContentFormats.APP) =
        ContentIndexStore(dir, bundled, keys, channels, APP, formats)
}
