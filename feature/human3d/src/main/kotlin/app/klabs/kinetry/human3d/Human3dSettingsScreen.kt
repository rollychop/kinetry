package app.klabs.kinetry.human3d

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * Settings → 3D view: body (the one asked on first open), skin tone (4, by shader), quality, Automatic 3D downloads
 * (on) and Wi-Fi only (off) (P1), the downloaded files with their size, Check now and Delete, and the credits the
 * packs' licences ask for.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Human3dSettingsScreen(
    onBack: () -> Unit,
    source: BodyPackSource? = null,
    store: H3dSettingsSource? = null,
) {
    val context = LocalContext.current
    val src = source ?: Human3dTestHooks.source ?: remember { Human3dPacks.get(context) }
    val moveCredits = remember(src) { src.moveCredits() }
    val st = store ?: Human3dTestHooks.settings ?: remember { Human3dSettingsStore.get(context) }
    val flow = remember(st) { st.settings }
    val settings by flow.collectAsStateWithLifecycle(initialValue = (flow as? StateFlow<Human3dSettings>)?.value ?: Human3dSettings())
    val progressFlow: Flow<H3dProgress> = remember(src) { src.progress() }
    val progress by progressFlow.collectAsStateWithLifecycle(initialValue = H3dProgress(H3dProgress.State.IDLE))
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var deleted by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var checkResult by remember { mutableStateOf<CheckResult?>(null) }
    val installedBytes = remember(refresh, progress) { src.installedBytes() }
    val margin = screenMargin()
    val c = Kt.colors
    fun update(f: (Human3dSettings) -> Human3dSettings) { scope.launch { st.update(f) } }

    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column(Modifier.padding(horizontal = margin)) {
                    Headline(stringResource(R.string.h3d_settings_title), Modifier.padding(bottom = 8.dp))
                    Text(stringResource(R.string.h3d_settings_intro), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(bottom = 16.dp))
                }
            }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.h3d_body_title), style = Kt.type.titleS, color = c.ink)
                        KtSegmented(
                            listOf(Body.FEMALE to stringResource(R.string.h3d_body_female), Body.MALE to stringResource(R.string.h3d_body_male)),
                            settings.body ?: Body.FEMALE,
                            { b ->
                                update { it.copy(body = b) }
                                // P1: a new body arrives by itself; the one in use stays until it is in
                                if (settings.autoDownload && src.available() && !src.installed(b)) src.download(b, settings.wifiOnly, mobileDataOnce = false)
                            },
                        )
                        val b = settings.body ?: Body.FEMALE
                        if (!src.installed(b) && src.available()) {
                            Text(
                                stringResource(if (settings.autoDownload) R.string.h3d_body_downloads_auto else R.string.h3d_body_needs_download),
                                style = Kt.type.bodyS, color = c.inkMuted,
                            )
                        }
                    }
                    RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.h3d_skin_tone), style = Kt.type.titleS, color = c.ink)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (i in HumanRenderer.SKIN_TONES.indices) ToneSwatch(i, settings.skinTone == i) { update { s -> s.copy(skinTone = i) } }
                        }
                    }
                    RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.h3d_quality), style = Kt.type.titleS, color = c.ink)
                        Text(stringResource(R.string.h3d_quality_sub), style = Kt.type.bodyS, color = c.inkMuted)
                        KtSegmented(
                            listOf(
                                Quality.AUTO to stringResource(R.string.h3d_quality_auto),
                                Quality.HIGH to stringResource(R.string.h3d_quality_high),
                                Quality.SAVER to stringResource(R.string.h3d_quality_saver),
                            ),
                            settings.quality,
                            { q -> update { it.copy(quality = q) } },
                        )
                    }
                    RowDivider()
                    KtRow(
                        stringResource(R.string.h3d_auto), subtitle = stringResource(R.string.h3d_auto_sub),
                        checked = settings.autoDownload,
                        onCheckedChange = { v ->
                            // saved first, then it reaches queued work: off stops what the automatic set queued (C-B1)
                            val n = settings.copy(autoDownload = v)
                            scope.launch { st.update { it.copy(autoDownload = v) }; src.applySwitches(n) }
                        },
                    )
                    RowDivider()
                    KtRow(
                        stringResource(R.string.h3d_wifi_only), subtitle = stringResource(R.string.h3d_wifi_only_sub),
                        checked = settings.wifiOnly,
                        onCheckedChange = { v ->
                            // a download already waiting follows the new choice (C-S1)
                            val n = settings.copy(wifiOnly = v)
                            scope.launch { st.update { it.copy(wifiOnly = v) }; src.applySwitches(n) }
                        },
                    )
                }
            }
            item {
                Text(
                    stringResource(R.string.h3d_downloads), style = Kt.type.label, color = c.inkMuted,
                    modifier = Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp).semantics { heading() },
                )
            }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(
                        stringResource(R.string.h3d_files),
                        value = if (installedBytes > 0) Formatter.formatShortFileSize(context, installedBytes) else stringResource(R.string.h3d_none_installed),
                    )
                    RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val body = settings.body ?: Body.FEMALE
                        when {
                            progress.state == H3dProgress.State.RUNNING || progress.state == H3dProgress.State.WAITING -> {
                                Text(
                                    if (progress.state == H3dProgress.State.WAITING) {
                                        // the body it fetches and why it waits (S3, UI 17)
                                        val b = progress.body ?: body
                                        val name = stringResource(if (b == Body.FEMALE) R.string.h3d_body_female else R.string.h3d_body_male)
                                        val size = Formatter.formatShortFileSize(context, src.downloadBytes(b) ?: progress.total)
                                        val wait = progress.wait ?: if (settings.wifiOnly) H3dWait.WIFI else H3dWait.CONNECTION
                                        stringResource(
                                            when (wait) {
                                                H3dWait.WIFI -> R.string.h3d_waiting_wifi
                                                H3dWait.CONNECTION -> R.string.h3d_waiting_connection
                                                H3dWait.SPACE -> R.string.h3d_waiting_space
                                                H3dWait.BATTERY -> R.string.h3d_waiting_battery
                                            },
                                            name, size,
                                        )
                                    } else stringResource(
                                        R.string.h3d_downloading,
                                        Formatter.formatShortFileSize(context, progress.done), Formatter.formatShortFileSize(context, progress.total),
                                    ),
                                    style = Kt.type.bodyS, color = c.ink,
                                )
                                KtButton(stringResource(R.string.h3d_cancel), { src.cancel() }, style = KtButtonStyle.Ghost)
                            }
                            !src.installed(body) && src.available() -> {
                                val bytes = src.downloadBytes(body)
                                KtButton(
                                    if (bytes != null) stringResource(R.string.h3d_download_size, Formatter.formatShortFileSize(context, bytes)) else stringResource(R.string.h3d_download),
                                    {
                                        deleted = false
                                        update { it.copy(body = body) }
                                        src.download(body, settings.wifiOnly, mobileDataOnce = false)
                                    },
                                    style = KtButtonStyle.Outlined,
                                )
                            }
                        }
                        // U-B2: only a build with a trusted key can check (no key: no index is ever fetched)
                        if (settings.autoDownload && src.canCheck()) {
                            KtButton(
                                stringResource(R.string.h3d_check_now),
                                {
                                    if (!checking) scope.launch {
                                        checking = true
                                        checkResult = try {
                                            src.checkNow()
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            CheckResult.FAILED
                                        }
                                        // U-B1: "Checking…" only until the check ended; then its result or the new time
                                        checking = false
                                        refresh++
                                    }
                                },
                                style = KtButtonStyle.Outlined,
                            )
                            val last = remember(refresh, progress) { src.lastChecked() }
                            Text(
                                when {
                                    checking -> stringResource(R.string.h3d_checking)
                                    checkResult == CheckResult.FAILED -> stringResource(R.string.h3d_check_failed)
                                    checkResult == CheckResult.WAITING -> stringResource(
                                        if (settings.wifiOnly || src.dataSaverOn()) R.string.h3d_check_waits_wifi else R.string.h3d_check_waits_connection,
                                    )
                                    last > 0 -> stringResource(
                                        R.string.h3d_last_checked,
                                        android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
                                    )
                                    else -> stringResource(R.string.h3d_auto_note)
                                },
                                style = Kt.type.bodyS, color = c.inkMuted,
                                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                            )
                        }
                        if (installedBytes > 0) {
                            KtButton(
                                stringResource(R.string.h3d_delete),
                                {
                                    scope.launch {
                                        src.remove()
                                        // the body is asked again on the next 3D open, so nothing downloads by itself
                                        // until then (D2)
                                        st.update { it.copy(body = null) }
                                        deleted = true; refresh++
                                    }
                                },
                                style = KtButtonStyle.Outlined,
                            )
                        }
                        if (deleted) Text(stringResource(R.string.h3d_deleted), style = Kt.type.bodyS, color = c.inkMuted)
                        Text(stringResource(R.string.h3d_privacy), style = Kt.type.bodyS, color = c.inkMuted)
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.h3d_credits), style = Kt.type.label, color = c.inkMuted,
                    modifier = Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp).semantics { heading() },
                )
            }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (r in listOf(R.string.h3d_credit_gnm, R.string.h3d_credit_skin, R.string.h3d_credit_light)) {
                            Text(stringResource(r), style = Kt.type.bodyS, color = c.ink)
                        }
                        // the moves' data credits (walk/jog: Bath, CC BY 4.0) come with the moves in the content index (P2)
                        for (cr in moveCredits) Text(localText(cr.text), style = Kt.type.bodyS, color = c.ink)
                        Text(stringResource(R.string.h3d_credit_muscles), style = Kt.type.bodyS, color = c.ink)
                    }
                }
            }
        }
    }
}

/** A 40dp swatch of the tone's skin colour (the neutral skin times the tone, in display sRGB), with its name. */
@Composable
private fun ToneSwatch(index: Int, selected: Boolean, onClick: () -> Unit) {
    val c = Kt.colors
    val t = HumanRenderer.SKIN_TONES[index]
    fun enc(x: Float) = if (x <= 0.0031308f) 12.92f * x else 1.055f * x.toDouble().pow(1 / 2.4).toFloat() - 0.055f
    val color = Color(enc(BASE_SKIN[0] * t[0]), enc(BASE_SKIN[1] * t[1]), enc(BASE_SKIN[2] * t[2]))
    val name = stringResource(TONE_NAMES[index])
    Column(
        Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(color)
                .border(if (selected) 3.dp else 1.dp, if (selected) c.ink else c.hairline, CircleShape),
        )
        Text(name, style = Kt.type.bodyS, color = c.ink)
    }
}

/** The Light tone's skin, linear: every tone is this times its multiplier, on either body (the renderer's own). */
private val BASE_SKIN = HumanRenderer.SKIN_BASE_LIN
private val TONE_NAMES = intArrayOf(R.string.h3d_tone_light, R.string.h3d_tone_medium, R.string.h3d_tone_brown, R.string.h3d_tone_deep)
