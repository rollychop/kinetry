package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The old-reader gate (packs P2 review): every app keeps the content reader it shipped with, so every index and move
 * or prop file published later must still parse in it. Each shipped reader is frozen as a jar in
 * tools/content/readers (tools/content/readers/freeze.py: ContentIndex, KMove, KProp and the classes they reach) and
 * loaded here in a class loader of its own, with only Kotlin's standard library and kotlinx.serialization, so it never
 * sees today's classes. The candidate is the bundled payload and the committed move files, or what the publish job
 * hands in (KINETRY_CANDIDATE_INDEX, KINETRY_CANDIDATE_FILES).
 */
class OldReadersTest {
    private val dir = File(TestMoves.root, "tools/content/readers")
    private val jars: List<File> by lazy {
        dir.listFiles().orEmpty().filter { JAR.matches(it.name) }.sortedBy { JAR.find(it.name)!!.groupValues[1].toInt() }
    }
    /**
     * The candidates: what the publish job hands in, else the bundled payload and the unsigned candidate signed index
     * (tools/content/index-candidate.json: the bundled one plus the content batches, packs P3).
     */
    private val payloads: List<Pair<String, ByteArray>> by lazy {
        System.getenv("KINETRY_CANDIDATE_INDEX")?.let { listOf(it to File(it).readBytes()) }
            ?: listOf("index-payload.json", "index-candidate.json").map { File(TestMoves.root, "tools/content/$it") }.filter { it.isFile }
                .map { it.name to it.readBytes() }
    }
    private val files: File by lazy { System.getenv("KINETRY_CANDIDATE_FILES")?.let(::File) ?: TestMoves.dir }

    /** A class loader that holds [jar] and the libraries it needs, and nothing of this build. */
    private fun loader(jar: File): ClassLoader {
        val libs = listOf(KotlinVersion::class.java, kotlinx.serialization.json.Json::class.java, kotlinx.serialization.KSerializer::class.java)
            .map { it.protectionDomain.codeSource.location }.distinct()
        return URLClassLoader((listOf(jar.toURI().toURL()) + libs).toTypedArray(), ClassLoader.getPlatformClassLoader())
    }

    private fun get(o: Any, name: String): Any? = o.javaClass.getMethod("get" + name.replaceFirstChar { it.uppercase() }).invoke(o)

    /** Runs [f], unwrapping the reflective call's wrapper so the reader's own exception shows. */
    private fun <T> call(what: String, f: () -> T): T = try { f() } catch (e: InvocationTargetException) { fail("$what: ${e.targetException}") }

    private class Frozen(val cl: ClassLoader) {
        val index: Class<*> = Class.forName("app.klabs.kinetry.core.packs.ContentIndex", true, cl)
        val formats: Class<*> = Class.forName("app.klabs.kinetry.core.packs.ContentFormats", true, cl)
        val kmove: Class<*> = Class.forName("app.klabs.kinetry.core.human3d.KMove", true, cl)
        val kprop: Class<*> = Class.forName("app.klabs.kinetry.core.render3d.KProp", true, cl)

        fun parse(payload: ByteArray, app: Long): Any {
            val comp = index.getField("Companion").get(null)
            val fc = formats.getField("Companion").get(null)
            val appFormats = fc.javaClass.getMethod("getAPP").invoke(fc)
            return comp.javaClass.getMethod("parse", ByteArray::class.java, java.lang.Long.TYPE, formats).invoke(comp, payload, app, appFormats)
        }

        fun readMove(bytes: ByteArray, id: String): Any = kmove.getMethod("read", ByteArray::class.java, String::class.java).invoke(kmove.getField("INSTANCE").get(null), bytes, id)

        fun readProp(bytes: ByteArray): Any {
            val comp = kprop.getField("Companion").get(null)
            return comp.javaClass.getMethod("read", ByteArray::class.java).invoke(comp, bytes)
        }
    }

    @Test fun eachFrozenReaderIsTheJarItsNoteNames() {
        assertTrue(jars.isNotEmpty(), "no frozen reader in $dir")
        for (jar in jars) {
            val note = File(dir, jar.name.removeSuffix(".jar") + ".txt").readLines().first()
            val sha = MessageDigest.getInstance("SHA-256").digest(jar.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals("${jar.name}  sha256 $sha", note, "${jar.name} changed after it was frozen")
            // isolated: it can't see this build's classes
            val f = Frozen(loader(jar))
            assertTrue(f.index !== app.klabs.kinetry.core.packs.ContentIndex::class.java)
        }
    }

    @Test fun everyFrozenReaderReadsTheCandidateIndexAndEveryFileItUses() {
        assertTrue(payloads.isNotEmpty())
        for ((what, payload) in payloads) for (jar in jars) {
            val release = JAR.find(jar.name)!!.groupValues[1].toInt()
            val f = Frozen(loader(jar))
            // the app's version code for release-N (app/build.gradle.kts: 1000 + N)
            val idx = call("${jar.name}: the index") { f.parse(payload, 1000L + release) }
            @Suppress("UNCHECKED_CAST") val moves = get(idx, "moves") as Map<String, Any>
            @Suppress("UNCHECKED_CAST") val props = get(idx, "props") as Map<String, Any>
            @Suppress("UNCHECKED_CAST") val exercises = get(idx, "exercises") as Map<String, String>
            assertTrue(moves.isNotEmpty(), "${jar.name} keeps no move of the candidate")
            assertTrue(get(idx, "human3d") != null, "${jar.name} finds no body in the candidate")
            var read = 0
            for ((id, mv) in moves) {
                @Suppress("UNCHECKED_CAST") val mf = get(mv, "files") as Map<String, Any>
                for ((key, file) in mf) {
                    val name = get(file, "file") as String
                    call("${jar.name}: move $id $key ($name)") { f.readMove(File(files, name).readBytes(), id) }
                    read++
                }
            }
            for ((id, p) in props) { call("${jar.name}: prop $id") { f.readProp(File(files, get(p, "file") as String).readBytes()) }; read++ }
            println("${jar.name} on $what: ${moves.size} moves, ${props.size} props, ${exercises.size} exercises, $read files read")
        }
    }

    /** The gate can fail: a frozen reader refuses a cut move file and an index it can't read. */
    @Test fun aFrozenReaderRefusesWhatItCannotRead() {
        val f = Frozen(loader(jars.last()))
        val good = TestMoves.file("squat", "f", 0).readBytes()
        assertTrue(runCatching { f.readMove(good, "squat") }.isSuccess)
        val cut = runCatching { f.readMove(good.copyOf(good.size - 4), "squat") }.exceptionOrNull()
        assertTrue(cut is InvocationTargetException && cut.targetException.javaClass.simpleName == "KMoveFormatException", "$cut")
        val bad = runCatching { f.parse("{\"schema\":1}".toByteArray(), 1023) }.exceptionOrNull()
        assertTrue(bad is InvocationTargetException, "$bad")
    }

    companion object {
        private val JAR = Regex("reader-release-(\\d+)\\.jar")
    }
}
