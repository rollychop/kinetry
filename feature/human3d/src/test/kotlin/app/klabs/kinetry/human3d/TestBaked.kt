package app.klabs.kinetry.human3d

import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.packs.ContentIndex
import java.io.File

/**
 * The bundled content index (tools/content/index-payload.json) and its baked moves (tools/content/moves, packs P2),
 * read from the repository: what the app plays once a body is downloaded. No network.
 */
object TestBaked {
    val root: File by lazy {
        System.getProperty("kinetry.root")?.let { File(it) } ?: run {
            var d: File? = File("").absoluteFile
            while (d != null && !File(d, "tools/content/index-payload.json").isFile) d = d.parentFile
            d ?: File(".")
        }
    }
    val index: ContentIndex by lazy { ContentIndex.parse(File(root, "tools/content/index-payload.json").readBytes(), 1) }

    fun load(id: String, sex: String = "f", lod: Int = 0): BakedMove {
        val f = index.moves.getValue(id).files.getValue(ContentIndex.variant(sex, lod))
        return KMove.read(File(root, "tools/content/moves/${f.file}").readBytes(), id)
    }
}
