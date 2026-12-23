package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Tester pass on the M-V / M-Y settings: defaults, "Ask before opening" (Don't ask again) surviving a restart,
 * the stored video ids read back through the link checks (a restored backup or an edited file can't smuggle
 * a bad id in), the voice speed kept within 70-130 %, and the settings file being part of Android backup as
 * the privacy policy says.
 */
class VoiceVideoSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val id = "dQw4w9WgXcQ"

    @After fun stop() = scope.cancel()

    private fun file(name: String) = tmp.newFile("$name.preferences_pb").also { it.delete() }
    private fun dataStore(f: File) = PreferenceDataStoreFactory.create(scope = scope) { f }

    @Test fun defaults() = runBlocking {
        val s = SettingsStore(dataStore(file("d"))).settings.first()
        assertFalse("form videos are off by default", s.formVideos)
        assertTrue("ask before opening is on by default", s.videoAsk)
        assertTrue(s.videos.isEmpty())
        assertEquals(100, s.voiceRate)
        assertFalse(s.voiceDetailPicked)
    }

    @Test fun dontAskAgainSurvivesARestart() = runBlocking {
        val f = file("ask")
        val store = dataStore(f)
        SettingsStore(store).update { it.copy(formVideos = true, videos = mapOf("tree_pose" to id)) }
        SettingsStore(store).update { it.copy(videoAsk = false) }
        val again = SettingsStore(store).settings.first()
        assertFalse(again.videoAsk)
        assertTrue(again.formVideos)
        assertEquals(mapOf("tree_pose" to id), again.videos)
        // Turned back on in Settings → Form videos → Ask before opening.
        SettingsStore(store).update { it.copy(videoAsk = true) }
        assertTrue(SettingsStore(store).settings.first().videoAsk)
    }

    @Test fun unrelatedSettingChangesKeepTheVideosAndTheAskChoice() = runBlocking {
        val store = dataStore(file("keep"))
        val st = SettingsStore(store)
        st.update { it.copy(formVideos = true, videoAsk = false, videos = mapOf("tree_pose" to id, "cobra_pose" to id)) }
        st.update { it.copy(cueVolume = 40, voiceRate = 85) }
        st.update { it.copy(formVideos = false) }
        val s = st.settings.first()
        assertEquals(2, s.videos.size)
        assertFalse(s.videoAsk)
        assertEquals(85, s.voiceRate)
    }

    @Test fun badIdsNeverGetStoredOrReadBack() = runBlocking {
        val store = dataStore(file("bad"))
        val st = SettingsStore(store)
        st.update { it.copy(videos = mapOf("tree_pose" to id, "Bad Id" to id, "cobra_pose" to "javascript:alert(1)", "plank" to "$id$id")) }
        assertEquals(mapOf("tree_pose" to id), st.settings.first().videos)
        // A restored or hand-edited file.
        store.edit {
            it[stringPreferencesKey("form_video_ids")] = "tree_pose=$id,evil=https://evil.tld,=x,squat=$id;rm -rf,lunge=aaaaaaaaaaa"
            it[intPreferencesKey("voice_rate")] = -999
            it[booleanPreferencesKey("form_videos")] = true
        }
        val s = st.settings.first()
        assertEquals(mapOf("tree_pose" to id, "lunge" to "aaaaaaaaaaa"), s.videos)
        assertEquals(70, s.voiceRate)
        assertTrue(s.videoAsk)
    }

    @Test fun removingTheLastVideoRemovesTheKey() = runBlocking {
        val store = dataStore(file("rm"))
        val st = SettingsStore(store)
        st.update { it.copy(videos = mapOf("tree_pose" to id)) }
        assertEquals("tree_pose=$id", store.data.first()[stringPreferencesKey("form_video_ids")])
        st.update { it.copy(videos = it.videos - "tree_pose") }
        assertNull(store.data.first()[stringPreferencesKey("form_video_ids")])
    }

    @Test fun voiceSpeedIsKeptWithinTheSheetsRange() = runBlocking {
        val st = SettingsStore(dataStore(file("rate")))
        for ((asked, kept) in listOf(10 to 70, 69 to 70, 70 to 70, 95 to 95, 130 to 130, 131 to 130, 500 to 130)) {
            st.update { it.copy(voiceRate = asked) }
            assertEquals("$asked", kept, st.settings.first().voiceRate)
        }
    }

    // ---------------------------------------------------------------- backup (privacy policy: settings, incl. video ids, are backed up)

    private fun xml(name: String): Element {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "app/src/main/res/xml/$name").exists() && !File(dir, "src/main/res/xml/$name").exists()) dir = dir.parentFile
        val f = listOf(File(dir, "app/src/main/res/xml/$name"), File(dir, "src/main/res/xml/$name")).first { it.exists() }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement
    }

    private fun rules(parent: Element, tag: String): Set<String> {
        val list = parent.getElementsByTagName(tag)
        return (0 until list.length).map { list.item(it) as Element }.map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }.toSet()
    }

    @Test fun theSettingsFileGoesToBackupAndTransferLikeThePolicySays() {
        val settingsFile = "file:datastore/settings.preferences_pb"
        val extraction = xml("data_extraction_rules.xml")
        for (tag in listOf("cloud-backup", "device-transfer")) {
            val section = extraction.getElementsByTagName(tag).item(0) as Element
            assertTrue(tag, "file:datastore/" in rules(section, "include"))
            assertFalse(tag, settingsFile in rules(section, "exclude"))
        }
        val legacy = xml("backup_rules.xml")
        assertTrue("file:datastore/" in rules(legacy, "include"))
        assertFalse(settingsFile in rules(legacy, "exclude"))
        // The policy says so in words.
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "docs/privacy-policy.md").exists()) dir = dir.parentFile
        val policy = File(dir, "docs/privacy-policy.md").readText()
        assertTrue(policy.contains("11-character ID") && policy.contains("included in Android backup"))
    }
}
