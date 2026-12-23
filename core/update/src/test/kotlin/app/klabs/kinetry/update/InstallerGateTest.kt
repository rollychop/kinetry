package app.klabs.kinetry.update

import org.junit.Test
import kotlin.test.assertEquals

/** Which builds get Play updates (critique "InstallerGateTest"). */
class InstallerGateTest {
    @Test fun vendingIsPlay() = assertEquals(Distribution.PLAY, InstallerGate.of("com.android.vending", debug = false))

    @Test fun everythingElseIsGitHub() {
        for (i in listOf(null, "", "adb", "com.google.android.packageinstaller", "com.android.packageinstaller", "org.fdroid.fdroid", "com.android.vending.evil")) {
            assertEquals(Distribution.GITHUB, InstallerGate.of(i, debug = false), "$i")
        }
    }

    @Test fun debugIsNoOpWhateverInstalledIt() {
        for (i in listOf(null, "com.android.vending", "adb")) assertEquals(Distribution.DEBUG, InstallerGate.of(i, debug = true))
    }
}
