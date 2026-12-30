package app.klabs.kinetry.human3d

import android.content.Context
import android.content.pm.ApplicationInfo
import app.klabs.kinetry.core.packs.ContentIndexStore
import app.klabs.kinetry.core.packs.ContentKeys
import java.io.File

/**
 * The app's one content index store (reviews/3d-packs-plan.md §3): the payload bundled in the APK
 * (assets/packs/index.json, copied at build time from tools/content/index-payload.json) and the last downloaded
 * signed index in `noBackupFilesDir/content`, verified with [ContentKeys] on every start. P0 makes no connection:
 * nothing offers a downloaded index yet (P1's sync will), so the bundled index is what every screen reads.
 * Release builds take the stable channel only; debuggable builds also take beta.
 */
object ContentIndexes {
    const val ASSET = "packs/index.json"

    @Volatile private var instance: ContentIndexStore? = null

    fun get(context: Context): ContentIndexStore =
        instance ?: synchronized(this) { instance ?: create(context.applicationContext).also { instance = it } }

    /** Tests: replace the store (null: build it again from the context). */
    fun setForTest(s: ContentIndexStore?) { instance = s }

    fun channels(context: Context): Set<String> =
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) setOf("stable", "beta") else setOf("stable")

    /** This build's versionCode (a test build with none counts as 1, the bundled index's minApp). */
    fun appVersion(context: Context): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    }.getOrDefault(1L).coerceAtLeast(1L)

    private fun create(app: Context): ContentIndexStore {
        val bundled = runCatching { app.assets.open(ASSET).use { it.readBytes() } }.getOrDefault(ByteArray(0))
        val keys = runCatching { ContentKeys.trusted }.getOrDefault(emptyMap())
        return ContentIndexStore(File(app.noBackupFilesDir, "content"), bundled, keys, channels(app), appVersion(app))
    }
}
