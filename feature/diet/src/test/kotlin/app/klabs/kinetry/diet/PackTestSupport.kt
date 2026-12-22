package app.klabs.kinetry.diet

import android.content.Context
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.PackDownloader
import java.io.File

/** The test packs built by `tools/diet-data/pipeline/build.py --fixture` (test resources). */
object Fixtures {
    fun bytes(name: String): ByteArray =
        requireNotNull(Fixtures::class.java.getResourceAsStream("/diet/$name")) { "missing test resource diet/$name" }.use { it.readBytes() }

    /** Copies a fixture into [packs]' folder and records it as installed, as a finished download would. */
    fun install(packs: PackManager, kind: PackKind, name: String): File {
        packs.packsDir.mkdirs()
        val f = File(packs.packsDir, "${kind.id}-fixture.db").apply { writeBytes(bytes(name)) }
        packs.installed.put(InstalledPacks.Entry(kind.id, 1, f.name, f.length(), PackDownloader.sha256(f), kind.identityHash), 1)
        return f
    }

    fun managerWithoutManifest(context: Context) = PackManager(context) { null }

    fun managerWith(context: Context, manifest: DataManifest) = PackManager(context) { manifest }
}
