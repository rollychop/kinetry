package app.klabs.kinetry.human3d

import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.packs.ContentIndex
import app.klabs.kinetry.core.render3d.HumanRenderer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory pack source: counts download taps, never touches a network. */
class FakePacks(
    var installedBodies: MutableSet<Body> = mutableSetOf(),
    val progressFlow: MutableStateFlow<H3dProgress> = MutableStateFlow(H3dProgress(H3dProgress.State.IDLE)),
    var hasPacks: Boolean = true,
) : BodyPackSource {
    val downloads = ArrayList<Triple<Body, Boolean, Boolean>>()
    var cancels = 0
    var removes = 0
    override fun available() = hasPacks
    override fun downloadBytes(body: Body): Long? = if (hasPacks) 659_000L else null
    override fun installed(body: Body) = body in installedBodies
    override fun installedBytes(): Long = installedBodies.size * 626_000L + if (installedBodies.isEmpty()) 0 else 33_000L
    override fun progress(): Flow<H3dProgress> = progressFlow
    override fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) { downloads += Triple(body, wifiOnly, mobileDataOnce) }
    override fun cancel() { cancels++ }
    override suspend fun remove() { removes++; installedBodies.clear() }
    val discards = ArrayList<Body>()
    override suspend fun discard(body: Body) { discards += body; installedBodies.remove(body) }
    /** Screens with a poster never need the real files: this waits forever, like a slow disk. */
    override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = awaitCancellation()
    // P2: the moves the bundled index lists, baked files read from the repository
    override fun moveFor(exerciseId: String?, archetype: String?): ContentIndex.MoveRef? = TestBaked.index.moveFor(exerciseId, archetype)
    override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = TestBaked.load(ref.id, body.sex, lod)
    override fun moveCredits(): List<ContentIndex.Credit> = TestBaked.index.credits.values.toList()
    /** What the automatic set was asked for (D2: the 3D card queues the preselected body with no tap). */
    val autos = ArrayList<Pair<Human3dSettings, Boolean>>()
    override fun ensureAuto(s: Human3dSettings, manual: Boolean) { synchronized(autos) { autos += s to manual } }
    /** A Cancel on a card holds the download until a tap. */
    var held = false
    override fun heldForTap(): Boolean = held
}

class FakeSettings(initial: Human3dSettings = Human3dSettings()) : H3dSettingsSource {
    val state = MutableStateFlow(initial)
    override val settings: Flow<Human3dSettings> = state
    override suspend fun update(change: (Human3dSettings) -> Human3dSettings) { state.value = change(state.value) }
}
