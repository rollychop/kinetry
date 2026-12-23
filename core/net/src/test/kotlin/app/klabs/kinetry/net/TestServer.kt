package app.klabs.kinetry.net

import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.io.File
import java.net.InetAddress
import java.net.Proxy

/** An HTTPS MockWebServer on localhost and a [SafeHttp] that trusts only its test certificate. */
class TestServer : AutoCloseable {
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        start(InetAddress.getByName("localhost"), 0)
    }
    private val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()

    fun url(path: String) = "https://localhost:${server.port}$path"

    fun client(allowed: AllowedHosts = AllowedHosts.forTest("localhost")) = SafeHttp.forTest(allowed) {
        it.sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager).proxy(Proxy.NO_PROXY)
    }

    override fun close() = server.shutdown()
}

/** The repository root (the Gradle build passes it; otherwise found by walking up). */
fun repoRoot(): File {
    System.getProperty("kinetry.root")?.let { p -> File(p).takeIf { File(it, "core/net/allowed-hosts.txt").exists() }?.let { return it } }
    var dir: File? = File("").absoluteFile
    while (dir != null && !File(dir, "core/net/allowed-hosts.txt").exists()) dir = dir.parentFile
    return dir ?: error("repo root not found")
}
