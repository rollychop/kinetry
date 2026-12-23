package app.klabs.kinetry.ui.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt

/**
 * What Kinetry does with Health Connect, opened from Health Connect's permission screen (Android 13 and
 * lower: ACTION_SHOW_PERMISSIONS_RATIONALE; Android 14+: VIEW_PERMISSION_USAGE through the alias in the
 * manifest). The app's network is download-only (GitHub food data), so the policy is shown here rather than as a web page.
 */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KinetryTheme(darkTheme = isSystemInDarkTheme()) {
                HealthPrivacyScreen(onBack = ::finish)
            }
        }
    }
}

/** The Health Connect privacy note: what is written, what is never read, and how to stop. */
@Composable
fun HealthPrivacyScreen(onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AnnotationText(stringResource(R.string.health_connect_title))
            Headline(stringResource(R.string.health_privacy_title))
            for (res in listOf(R.string.health_privacy_write, R.string.health_privacy_read, R.string.health_privacy_stop, R.string.privacy_line)) {
                Text(stringResource(res), style = Kt.type.body, color = c.ink)
            }
        }
    }
}
