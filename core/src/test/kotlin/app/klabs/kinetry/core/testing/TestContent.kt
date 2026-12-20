package app.klabs.kinetry.core.testing

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import java.io.File

/** The app's real content files (path from the `kinetry.content` system property set by Gradle). */
object TestContent {
    val dir: File by lazy {
        val path = System.getProperty("kinetry.content") ?: error("kinetry.content system property not set")
        File(path).also { require(File(it, "exercises.json").exists()) { "no exercises.json in $it" } }
    }

    val source: ContentSource by lazy {
        ContentSource(File(dir, "exercises.json").readText(), File(dir, "programs.json").readText())
    }

    val repo: ContentRepository by lazy { ContentRepository.load(source) }
}
