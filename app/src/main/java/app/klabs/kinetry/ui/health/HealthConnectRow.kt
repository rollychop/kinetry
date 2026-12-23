package app.klabs.kinetry.ui.health

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.klabs.kinetry.R
import app.klabs.kinetry.data.HealthConnectMapping
import app.klabs.kinetry.data.HealthConnectStatus
import app.klabs.kinetry.data.HealthConnectSync
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.openStore
import kotlinx.coroutines.launch

/** What the Health Connect row shows, read from the phone; screenshots provide a fixed one. */
data class HealthConnectState(val status: HealthConnectStatus, val granted: Boolean)

/** A fixed state for screenshots and tests; null reads the phone. */
val LocalHealthConnectState = staticCompositionLocalOf<HealthConnectState?> { null }

/** The row's words for its state. */
enum class HealthConnectRowState { OFF, ON, NOT_INSTALLED, UPDATE_REQUIRED, PERMISSION_MISSING }

/**
 * What the row says: not installed or out of date (tap: Play Store), on (the permission is granted and the
 * setting is on), the permission taken back in Health Connect while the setting is on, or off.
 */
fun healthConnectRowState(enabled: Boolean, state: HealthConnectState): HealthConnectRowState = when {
    state.status == HealthConnectStatus.NOT_INSTALLED -> HealthConnectRowState.NOT_INSTALLED
    state.status == HealthConnectStatus.UPDATE_REQUIRED -> HealthConnectRowState.UPDATE_REQUIRED
    enabled && state.granted -> HealthConnectRowState.ON
    enabled -> HealthConnectRowState.PERMISSION_MISSING
    else -> HealthConnectRowState.OFF
}

/**
 * Settings → Health Connect (off by default). Turning it on asks Health Connect for one permission, write
 * exercise sessions; the setting stays off unless it is granted. Kinetry never reads health data. Without
 * Health Connect (Android 9–13) the row opens its Play Store page instead.
 */
@Composable
fun HealthConnectRow(enabled: Boolean, onEnabled: (Boolean) -> Unit) {
    val context = LocalContext.current
    val fixed = LocalHealthConnectState.current
    val sync = remember(context) { HealthConnectSync(context) }
    var state by remember { mutableStateOf(fixed ?: HealthConnectState(sync.status(), false)) }
    val scope = rememberCoroutineScope()
    suspend fun read() {
        if (fixed == null) state = HealthConnectState(sync.status(), sync.granted())
    }
    val lifecycle = LocalLifecycleOwner.current
    // Read again on every return: Health Connect may have been installed, or the permission changed there.
    LaunchedEffect(lifecycle, fixed) {
        if (fixed != null) state = fixed else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { read() }
    }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val ok = granted.containsAll(HealthConnectMapping.PERMISSIONS)
        onEnabled(ok)
        scope.launch { read() }
    }
    val title = stringResource(R.string.health_connect_title)
    when (healthConnectRowState(enabled, state)) {
        HealthConnectRowState.NOT_INSTALLED, HealthConnectRowState.UPDATE_REQUIRED -> KtRow(
            title,
            subtitle = stringResource(
                if (state.status == HealthConnectStatus.UPDATE_REQUIRED) R.string.health_connect_update else R.string.health_connect_install,
            ),
            chevron = true,
            onClick = { openStore(context, HealthConnectMapping.PROVIDER) },
        )
        HealthConnectRowState.PERMISSION_MISSING -> KtRow(
            title,
            subtitle = stringResource(R.string.health_connect_permission_missing),
            checked = false,
            onCheckedChange = { on -> if (on) launcher.launch(HealthConnectMapping.PERMISSIONS) else onEnabled(false) },
        )
        HealthConnectRowState.ON, HealthConnectRowState.OFF -> {
            val on = enabled && state.granted
            KtRow(
                title,
                subtitle = stringResource(if (on) R.string.health_connect_on else R.string.health_connect_sub),
                checked = on,
                onCheckedChange = { v ->
                    when {
                        !v -> onEnabled(false)
                        state.granted -> onEnabled(true)
                        else -> runCatching { launcher.launch(HealthConnectMapping.PERMISSIONS) }
                    }
                },
            )
        }
    }
}

/**
 * Settings → Food and body → Save weigh-ins to Health Connect (D3, off by default). Shown only while Settings →
 * Health Connect is on. Turning it on asks for one more permission, write weight; nothing is ever read.
 */
@Composable
fun HealthWeightRow(enabled: Boolean, onEnabled: (Boolean) -> Unit) {
    val context = LocalContext.current
    val fixed = LocalHealthConnectState.current
    val sync = remember(context) { HealthConnectSync(context) }
    var granted by remember { mutableStateOf(fixed?.granted ?: false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, fixed) {
        if (fixed != null) granted = fixed.granted else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = sync.weightGranted() }
    }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        val ok = got.containsAll(HealthConnectMapping.WEIGHT_PERMISSIONS)
        onEnabled(ok)
        scope.launch { if (fixed == null) granted = sync.weightGranted() }
    }
    val on = enabled && granted
    KtRow(
        stringResource(R.string.health_weight_title),
        subtitle = stringResource(
            when {
                on -> R.string.health_weight_on
                enabled -> R.string.health_weight_missing
                else -> R.string.health_weight_sub
            },
        ),
        checked = on,
        onCheckedChange = { v ->
            when {
                !v -> onEnabled(false)
                granted -> onEnabled(true)
                else -> runCatching { launcher.launch(HealthConnectMapping.WEIGHT_PERMISSIONS) }
            }
        },
    )
}
