import java.io.File
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

// Local equivalent of .github/workflows/debug-build.yml.
// Everything collected by these tasks goes under results/ (gitignored) and stays local.
val expectedPoseModelSha256 = "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a"
val resultsDir: File = rootProject.layout.projectDirectory.dir("results").asFile
val isWindows: Boolean = System.getProperty("os.name").lowercase().contains("win")

fun runCommand(
    command: List<String>,
    workDir: File,
    logFile: File? = null,
    appendLog: Boolean = true,
): Int {
    val pb = ProcessBuilder(command)
        .directory(workDir)
        .redirectErrorStream(true)
    val process = pb.start()
    val writer = logFile?.let {
        it.parentFile.mkdirs()
        java.io.BufferedWriter(java.io.FileWriter(it, appendLog))
    }
    try {
        process.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                println(line)
                writer?.write(line)
                writer?.newLine()
            }
        }
    } finally {
        writer?.flush()
        writer?.close()
    }
    return process.waitFor()
}

fun runGradleStep(
    workDir: File,
    gradleArgs: List<String>,
    logFile: File? = null,
) {
    val wrapper = if (isWindows) workDir.resolve("gradlew.bat") else workDir.resolve("gradlew")
    val command = if (isWindows) {
        listOf("cmd.exe", "/c", wrapper.absolutePath) + gradleArgs
    } else {
        listOf(wrapper.absolutePath) + gradleArgs
    }
    val header = "\n=== gradlew ${gradleArgs.joinToString(" ")} ==="
    println(header)
    if (logFile != null) {
        logFile.parentFile.mkdirs()
        logFile.appendText("$header\n")
    }
    val code = runCommand(command, workDir, logFile, appendLog = true)
    if (code != 0) {
        throw GradleException("Step failed (exit $code): gradlew ${gradleArgs.joinToString(" ")}")
    }
}

fun checkContentFiles(workDir: File) {
    val candidates = if (isWindows) {
        listOf(listOf("python3"), listOf("python"), listOf("py", "-3"))
    } else {
        listOf(listOf("python3"), listOf("python"))
    }
    val python = candidates.firstOrNull { cmd ->
        try {
            ProcessBuilder(cmd + "--version")
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        } catch (_: Exception) {
            false
        }
    } ?: throw GradleException("Python 3 not found. Install Python 3 to run tools/build_content.py --check.")

    val code = runCommand(python + listOf("-I", "tools/build_content.py", "--check"), workDir)
    if (code != 0) {
        throw GradleException("Content check failed (exit $code). Run tools/build_content.py to regenerate content.")
    }
}

fun checkPoseModelHash(workDir: File) {
    val modelFile = workDir.resolve("app/src/main/assets/models/pose_landmarker_lite.task")
    if (!modelFile.isFile) {
        throw GradleException("Pose model missing: ${modelFile.relativeTo(workDir)}")
    }
    val digest = MessageDigest.getInstance("SHA-256")
    modelFile.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    if (actual != expectedPoseModelSha256) {
        throw GradleException(
            "Pose model SHA-256 mismatch for ${modelFile.relativeTo(workDir)}:\n" +
                "  expected: $expectedPoseModelSha256\n" +
                "  actual:   $actual"
        )
    }
    println("Pose model SHA-256 OK: $actual")
}

fun checkMergedManifestNoInternet(workDir: File) {
    val intermediates = workDir.resolve("app/build/intermediates")
    val preferred = intermediates.resolve("merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml")
    val manifest = if (preferred.isFile) {
        preferred
    } else {
        intermediates.walkTopDown()
            .firstOrNull {
                it.isFile &&
                    it.name == "AndroidManifest.xml" &&
                    it.path.contains("debug", ignoreCase = true) &&
                    it.path.contains("merged", ignoreCase = true)
            }
            ?: throw GradleException("Merged debug AndroidManifest.xml not found under ${intermediates.relativeTo(workDir)}")
    }
    println("Merged manifest: ${manifest.relativeTo(workDir)}")
    if (manifest.readText().contains("android.permission.INTERNET")) {
        throw GradleException("INTERNET permission leaked into ${manifest.relativeTo(workDir)}")
    }
    println("No INTERNET permission found.")
}

fun hasScreenshotTests(workDir: File): Boolean {
    val testDir = workDir.resolve("app/src/test")
    if (!testDir.isDirectory) return false
    return testDir.walkTopDown().any { it.isFile && it.extension == "kt" && it.readText().contains("class ScreenshotsTest") }
}

fun copyScreenshotsToResults(workDir: File, outDir: File): Int {
    val srcDir = workDir.resolve("app/build/screens")
    if (!srcDir.isDirectory) return 0
    val destDir = outDir.resolve("screens")
    destDir.mkdirs()
    var count = 0
    srcDir.walkTopDown().filter { it.isFile }.forEach { file ->
        val rel = file.relativeTo(srcDir)
        val target = destDir.resolve(rel)
        target.parentFile.mkdirs()
        file.copyTo(target, overwrite = true)
        count++
    }
    return count
}

fun appVersionName(workDir: File): String {
    val buildFile = workDir.resolve("app/build.gradle.kts").readText()
    val match = Regex("""versionName\s*=\s*"([^"]+)"""").find(buildFile)
    return match?.groupValues?.get(1) ?: "unknown"
}

fun collectLocalResults(workDir: File, outDir: File) {
    outDir.mkdirs()
    val screensCount = copyScreenshotsToResults(workDir, outDir)

    val testOutDir = outDir.resolve("test-results")
    listOf(
        "core" to workDir.resolve("core/build/test-results/test"),
        "app" to workDir.resolve("app/build/test-results/testDebugUnitTest"),
    ).forEach { (module, dir) ->
        if (dir.isDirectory) {
            dir.walkTopDown().filter { it.isFile && it.extension == "xml" }.forEach { xml ->
                val target = testOutDir.resolve(module).resolve(xml.name)
                target.parentFile.mkdirs()
                xml.copyTo(target, overwrite = true)
            }
        }
    }

    val version = appVersionName(workDir)
    val apkOutDir = outDir.resolve("apk")
    val artifacts = listOf(
        workDir.resolve("app/build/outputs/apk/debug/app-debug.apk") to "kinetry-$version-debug.apk",
        workDir.resolve("app/build/outputs/apk/release/app-release.apk") to "kinetry-$version-release-debugsigned.apk",
        workDir.resolve("app/build/outputs/bundle/release/app-release.aab") to "kinetry-$version-release.aab",
    )
    artifacts.forEach { (src, name) ->
        if (src.isFile) {
            apkOutDir.mkdirs()
            src.copyTo(apkOutDir.resolve(name), overwrite = true)
        }
    }

    println()
    println("Local results saved to: ${outDir.absolutePath}")
    println("  Screenshots: $screensCount file(s) in ${outDir.resolve("screens").absolutePath}")
    if (testOutDir.isDirectory) {
        println("  Test XMLs:   ${testOutDir.absolutePath}")
    }
    if (apkOutDir.isDirectory) {
        println("  APKs / AAB:  ${apkOutDir.absolutePath}")
    }
    val logFile = outDir.resolve("build.log")
    if (logFile.isFile) {
        println("  Build log:   ${logFile.absolutePath}")
    }
}

tasks.register("checkContent") {
    group = "verification"
    description = "Checks that app content files match tools/research via tools/build_content.py --check."
    val workDir = rootProject.projectDir
    doLast { checkContentFiles(workDir) }
}

tasks.register("checkPoseModel") {
    group = "verification"
    description = "Verifies the SHA-256 checksum of app/src/main/assets/models/pose_landmarker_lite.task."
    val workDir = rootProject.projectDir
    doLast { checkPoseModelHash(workDir) }
}

tasks.register("checkNoInternetPermission") {
    group = "verification"
    description = "Fails if android.permission.INTERNET appears in the merged debug AndroidManifest.xml."
    dependsOn(":app:processDebugMainManifest")
    val workDir = rootProject.projectDir
    doLast { checkMergedManifestNoInternet(workDir) }
}

tasks.register("localScreens") {
    group = "verification"
    description = "Runs Robolectric screenshot tests locally and copies PNGs into results/screens/."
    val workDir = rootProject.projectDir
    val outDir = resultsDir
    doLast {
        if (!hasScreenshotTests(workDir)) {
            println("No screenshot tests found.")
            return@doLast
        }
        workDir.resolve("app/build/screens").deleteRecursively()
        outDir.resolve("screens").deleteRecursively()
        try {
            runGradleStep(
                workDir,
                listOf("--no-daemon", ":app:testDebugUnitTest", "--tests", "*ScreenshotsTest*", "-PktScreens=true"),
            )
        } finally {
            val count = copyScreenshotsToResults(workDir, outDir)
            println("Screenshots: $count file(s) copied to ${outDir.resolve("screens").absolutePath}")
        }
    }
}

tasks.register("localCi") {
    group = "verification"
    description = "Runs the full debug-build GitHub Actions pipeline locally and collects outputs in results/."
    dependsOn("checkContent", "checkPoseModel")
    val workDir = rootProject.projectDir
    val outDir = resultsDir
    doLast {
        outDir.deleteRecursively()
        outDir.mkdirs()
        workDir.resolve("app/build/screens").deleteRecursively()
        val logFile = outDir.resolve("build.log")
        logFile.writeText("")

        var failure: Throwable? = null
        try {
            runGradleStep(
                workDir,
                listOf("--no-daemon", "--stacktrace", ":core:test", ":app:testDebugUnitTest", ":app:assembleDebug", ":app:bundleRelease"),
                logFile = logFile,
            )
            checkMergedManifestNoInternet(workDir)
            runGradleStep(
                workDir,
                listOf("--no-daemon", "--stacktrace", ":app:assembleRelease", "-PktDebugSignedRelease=true"),
                logFile = logFile,
            )
            if (hasScreenshotTests(workDir)) {
                runGradleStep(
                    workDir,
                    listOf("--no-daemon", ":app:testDebugUnitTest", "--tests", "*ScreenshotsTest*", "-PktScreens=true"),
                    logFile = logFile,
                )
            } else {
                println("No screenshot tests found; skipping.")
            }
        } catch (t: Throwable) {
            failure = t
        } finally {
            collectLocalResults(workDir, outDir)
        }
        if (failure != null) throw failure
    }
}
