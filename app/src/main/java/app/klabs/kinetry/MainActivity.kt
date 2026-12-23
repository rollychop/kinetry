package app.klabs.kinetry

import android.content.Intent
import android.content.IntentSender
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.klabs.kinetry.data.ThemeChoice
import app.klabs.kinetry.ui.KinetryApp
import app.klabs.kinetry.ui.screens.FirstRunScreen
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.update.AwayFromApp

class MainActivity : ComponentActivity() {
    // Every screen Kinetry opens in another app (a file picker, a share sheet, the Chrome sheet, a browser, Play's
    // update screen) passes here: until the user is back, the app being stopped is not the background, so no
    // update installs silently under them (AwayFromApp, docs/release-checklist.md "In-app updates").
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        AwayFromApp.leaving()
        super.startActivityForResult(intent, requestCode, options)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun startIntentSenderForResult(
        intent: IntentSender, requestCode: Int, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int, options: Bundle?,
    ) {
        AwayFromApp.leaving()
        super.startIntentSenderForResult(intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options)
    }

    override fun onResume() {
        super.onResume()
        AwayFromApp.back()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            // Content follows the UI language: read it again when the locale changes (the ViewModel stays).
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            androidx.compose.runtime.LaunchedEffect(locale) { vm.useLocale(locale) }
            val settings by vm.settings.collectAsStateWithLifecycle()
            val repo by vm.content.collectAsStateWithLifecycle()
            val library by vm.library.collectAsStateWithLifecycle()
            val s = settings
            val dark = when (s?.theme ?: ThemeChoice.SYSTEM) {
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
                ThemeChoice.LIGHT -> false
                ThemeChoice.DARK -> true
            }
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            KinetryTheme(darkTheme = dark, reduceMotion = s?.reduceMotion ?: ReduceMotionChoice.SYSTEM) {
                val r = repo
                val updates = androidx.compose.runtime.remember { app.klabs.kinetry.update.AppUpdates.get(this) }
                // The forced screen's "Back up my data": the same JSON export as Settings → Data.
                val backup: suspend (java.io.OutputStream) -> Unit = { out ->
                    val log = vm.training
                    app.klabs.kinetry.data.LogTransfer(log, vm::updateSettingsNow, isBuiltIn = { id -> vm.content.value?.program(id) != null })
                        .writeJson(out, vm.settings.value?.activePlan, System.currentTimeMillis())
                }
                app.klabs.kinetry.update.UpdateRoot(updates, onboarded = s?.onboarded == true, backup = backup) {
                    when {
                        s == null || r == null -> Box(Modifier.fillMaxSize().background(Kt.colors.bg))
                        !s.onboarded -> FirstRunScreen(s, onFinish = { done ->
                            // The first launch after onboarding shows no update surface but the dot.
                            updates.markFirstLaunchAfterOnboarding()
                            vm.updateSettings { done }
                        })
                        else -> KinetryApp(r, s, library, vm::setLibrary, vm::updateSettings, training = vm.training, onSettingsNow = vm::updateSettingsNow, replays = vm.replays)
                    }
                }
            }
        }
    }
}
