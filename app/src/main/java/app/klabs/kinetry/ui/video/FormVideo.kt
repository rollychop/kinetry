package app.klabs.kinetry.ui.video

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.video.VideoOpen
import app.klabs.kinetry.core.video.YouTubeLink
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.ImeViewport
import app.klabs.kinetry.ui.kit.keepInViewWhenFocused
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/**
 * Form videos (M-Y, the owner's choice): a YouTube link the user adds to an exercise opens in a Partial
 * Custom Tab, a sheet over Kinetry, in the user's own browser (Chrome 107+; other browsers show it full
 * height). If that can't start: a full Custom Tab, then the YouTube app or the browser by a plain link.
 * The browser's own process does all the networking; Kinetry has no WebView and sends nothing. Each
 * intent carries the app as its referrer (`android-app://<package>`), as YouTube asks of apps.
 */
object FormVideoIntents {
    /** YouTube's terms and Google's privacy policy, linked next to the feature (YouTube API ToS III.A.1–2). */
    const val YOUTUBE_TERMS = "https://www.youtube.com/t/terms"
    const val GOOGLE_PRIVACY = "https://policies.google.com/privacy"

    /** The sheet's first height: 70% of the screen (the user can drag it up or down). */
    const val SHEET_HEIGHT_FRACTION = 0.7f

    /** The browser that offers Custom Tabs, the default one first; null when none does. */
    fun customTabsPackage(context: Context): String? = runCatching { CustomTabsClient.getPackageName(context, null) }.getOrNull()

    fun referrer(context: Context): Uri = Uri.parse("android-app://" + context.packageName)

    /** A Custom Tab for [url] in [pkg]: a sheet [heightPx] high when given, else full height. */
    fun customTab(context: Context, pkg: String, url: String, heightPx: Int?, toolbarArgb: Int): Intent {
        val b = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(toolbarArgb).build())
        if (heightPx != null) {
            b.setInitialActivityHeightPx(heightPx, CustomTabsIntent.ACTIVITY_HEIGHT_ADJUSTABLE)
                .setToolbarCornerRadiusDp(16)
                .setCloseButtonPosition(CustomTabsIntent.CLOSE_BUTTON_POSITION_END)
        }
        return b.build().intent.apply {
            data = Uri.parse(url)
            setPackage(pkg)
            putExtra(Intent.EXTRA_REFERRER, referrer(context))
        }
    }

    /** The plain link: the YouTube app if installed (its verified link), else the browser. */
    fun view(context: Context, url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .putExtra(Intent.EXTRA_REFERRER, referrer(context))
            .apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /**
     * Opens video [id], trying each way of [VideoOpen.order] until one starts. [startForResult] starts the
     * sheet (a Partial Custom Tab only works when started for a result). False when nothing could open it.
     */
    fun open(
        context: Context,
        id: String,
        heightPx: Int,
        toolbarArgb: Int,
        startForResult: (Intent) -> Unit,
        pkg: String? = customTabsPackage(context),
    ): Boolean {
        val url = YouTubeLink.watchUrl(id)
        for (way in VideoOpen.order(pkg)) {
            val started = runCatching {
                when (way) {
                    VideoOpen.PARTIAL_TAB -> startForResult(customTab(context, pkg!!, url, heightPx, toolbarArgb))
                    VideoOpen.FULL_TAB -> context.startActivity(
                        customTab(context, pkg!!, url, null, toolbarArgb).apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
                    )
                    VideoOpen.VIEW -> context.startActivity(view(context, url))
                }
            }.exceptionOrNull()
            // Any failure (an OEM browser can throw anything, e.g. IllegalArgumentException for the sheet's
            // height) falls through to the next way: the full tab, then the plain link (tests, bug 4).
            if (started == null) return true
        }
        return false
    }

    /** Opens one of the fixed policy pages in the browser. */
    fun openPage(context: Context, url: String) {
        runCatching { context.startActivity(view(context, url)) }
    }
}

/** Opens a form video from a screen; shows a toast when nothing on the phone can open it. */
@Composable
fun rememberVideoOpener(): (String) -> Unit {
    val context = LocalContext.current
    val launcher: ActivityResultLauncher<Intent> = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val height = (LocalConfiguration.current.screenHeightDp * FormVideoIntents.SHEET_HEIGHT_FRACTION).let { dp -> with(LocalDensity.current) { dp.dp.roundToPx() } }
    val toolbar = Kt.colors.surface.toArgb()
    val noBrowser = stringResource(R.string.video_no_browser)
    val h by rememberUpdatedState(height)
    val t by rememberUpdatedState(toolbar)
    return remember(context, launcher) {
        { id: String ->
            val ok = FormVideoIntents.open(context, id, h, t, startForResult = { launcher.launch(it) })
            if (!ok) android.widget.Toast.makeText(context, noBrowser, android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

/** The one-line note and the two policy links, shown next to the feature wherever it is offered. */
@Composable
fun VideoTermsNote(modifier: Modifier = Modifier) {
    val c = Kt.colors
    val context = LocalContext.current
    Column(modifier.fillMaxWidth()) {
        Text(stringResource(R.string.video_note), style = Kt.type.bodyS, color = c.inkMuted)
        Spacer(Modifier.height(8.dp))
        PolicyLinks()
    }
}

/** YouTube's terms and Google's privacy policy, wrapping as whole links (never "Policy" alone on a line). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PolicyLinks() {
    val context = LocalContext.current
    // No gap between wrapped rows: each link's 48dp touch target already gives the room (UI critique #20).
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        PolicyLink(stringResource(R.string.video_terms)) { FormVideoIntents.openPage(context, FormVideoIntents.YOUTUBE_TERMS) }
        PolicyLink(stringResource(R.string.video_google_privacy)) { FormVideoIntents.openPage(context, FormVideoIntents.GOOGLE_PRIVACY) }
    }
}

@Composable
private fun PolicyLink(text: String, onClick: () -> Unit) {
    Text(
        "$text\u00A0\u2197",
        Modifier
            .clip(KtShape.control)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically),
        style = Kt.type.label, color = Kt.colors.ink,
    )
}

/** What the exercise page needs for its form video; null hides the feature (Settings → Form videos off). */
class FormVideoUi(
    /** The saved video id, or null when none was added. */
    val id: String?,
    /** Show what YouTube can see before opening (until "Don't ask again"). */
    val ask: Boolean,
    /** Saves a video id for the exercise, or removes it (null). */
    val onSave: (String?) -> Unit,
    /** "Don't ask again" was ticked. */
    val onDontAsk: () -> Unit,
)

/** Which form-video sheet is open on the exercise page (tests open one directly). */
enum class VideoSheet { LINK, CONSENT }

/**
 * The exercise page's form video. With no link: a quiet "+ Add a YouTube link" text row (placed under the
 * tab's content: an optional extra, not the page's lead). With a link: the "Watch" row with a pencil to
 * change or remove it (after the consent sheet, while it's asked for), and the one-line note on where it
 * opens and that Google sees it, shown once, here (the link sheet carries its own).
 */
@Composable
fun FormVideoSection(exerciseName: String, ui: FormVideoUi, modifier: Modifier = Modifier, initialSheet: VideoSheet? = null) {
    val c = Kt.colors
    var sheet by rememberSaveable { mutableStateOf(initialSheet) }
    val open = rememberVideoOpener()
    val id = ui.id
    if (id == null) {
        Row(
            modifier
                .clip(KtShape.control)
                .focusRing(KtShape.control)
                .clickable(role = Role.Button) { sheet = VideoSheet.LINK }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(KtIcons.Plus, null, Modifier.size(18.dp), tint = c.inkMuted)
            Text(stringResource(R.string.detail_video_add), style = Kt.type.label, color = c.ink)
        }
    } else {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AnnotationText(stringResource(R.string.detail_video))
            Row(
                Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .clip(KtShape.control)
                        .focusRing(KtShape.control)
                        .clickable(role = Role.Button) { if (ui.ask) sheet = VideoSheet.CONSENT else open(id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(40.dp).clip(KtShape.control).background(c.ink), contentAlignment = Alignment.Center) {
                        Icon(KtIcons.Play, null, Modifier.size(20.dp), tint = c.bg)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.detail_video_watch), style = Kt.type.titleS, color = c.ink)
                        Text(stringResource(R.string.video_label), style = Kt.type.bodyS, color = c.inkMuted)
                    }
                }
                KtIconButton(Icons.Filled.Edit, stringResource(R.string.detail_video_edit), { sheet = VideoSheet.LINK })
            }
            Text(stringResource(R.string.video_note), style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
    when (sheet) {
        VideoSheet.LINK -> VideoLinkSheet(
            exerciseName, ui.id,
            onSave = { v -> ui.onSave(v); sheet = null },
            onDismiss = { sheet = null },
        )
        VideoSheet.CONSENT -> VideoConsentSheet(
            onOpen = { dontAsk ->
                if (dontAsk) ui.onDontAsk()
                sheet = null
                ui.id?.let(open)
            },
            onDismiss = { sheet = null },
        )
        null -> Unit
    }
}

/**
 * Add, change or remove the link. Only a youtube.com watch, Shorts, live or embed link or a youtu.be link is taken; only its
 * 11-character id is kept (no thumbnail is ever fetched: nothing leaves the app).
 */
@Composable
fun VideoLinkSheet(
    exerciseName: String,
    current: String?,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
    initialText: String? = null,
) {
    val c = Kt.colors
    var text by rememberSaveable { mutableStateOf(initialText ?: current?.let { YouTubeLink.watchUrl(it) }.orEmpty()) }
    var invalid by rememberSaveable { mutableStateOf(initialText != null && YouTubeLink.parse(initialText) == null) }
    val label = stringResource(R.string.video_field)
    val errorText = stringResource(R.string.video_error)
    fun save() {
        val id = YouTubeLink.parse(text)
        if (id == null) invalid = true else onSave(id)
    }
    // How tall the notes and Save under the field are: kept in view with the field while typing, as far as the
    // sheet's height allows (at large text the field comes first; the sheet scrolls, so Save is always reachable).
    var afterField by remember { mutableIntStateOf(0) }
    val afterFieldDp = with(LocalDensity.current) { afterField.toDp() }
    KtSheet(onDismiss) { ImeViewport { Column(Modifier.verticalScroll(rememberScrollState())) {
        SheetTitle(stringResource(R.string.video_sheet_title), stringResource(R.string.video_sheet_sub, exerciseName))
        Column(Modifier.keepInViewWhenFocused(extraBelow = afterFieldDp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AnnotationText(label, color = if (invalid) c.accentInk else c.inkMuted)
            BasicTextField(
                value = text,
                onValueChange = { text = it; invalid = false },
                singleLine = true,
                textStyle = Kt.type.body.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRing(KtShape.control)
                    .semantics {
                        contentDescription = label
                        if (invalid) this.error(errorText)
                    },
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(KtShape.control).background(c.surfaceSunk)
                            .border(if (invalid) 2.dp else 1.dp, if (invalid) c.accent else c.outline, KtShape.control)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) Text(stringResource(R.string.video_field_hint), style = Kt.type.body, color = c.inkMuted)
                        inner()
                    }
                },
            )
            if (invalid) Text(errorText, style = Kt.type.bodyS, color = c.accentInk)
            else if (current != null) AnnotationText(stringResource(R.string.video_saved_as, current))
        }
        Column(Modifier.onSizeChanged { afterField = it.height }) {
            Spacer(Modifier.height(12.dp))
            VideoTermsNote()
            Spacer(Modifier.height(16.dp))
            KtButton(stringResource(R.string.common_save), { save() }, Modifier.fillMaxWidth(), tall = true, enabled = text.isNotBlank())
        }
        if (current != null) {
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.video_remove), { onSave(null) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
    } } }
}

/**
 * What YouTube can see, before a video opens (critique R3): where it opens, that Google sees it and may
 * show ads and know who you are, that Kinetry sends nothing, and the two policies. "Don't ask again"
 * turns Settings → Form videos → Ask before opening off.
 */
@Composable
fun VideoConsentSheet(onOpen: (dontAsk: Boolean) -> Unit, onDismiss: () -> Unit) {
    var dontAsk by rememberSaveable { mutableStateOf(false) }
    KtSheet(onDismiss) { Column(Modifier.verticalScroll(rememberScrollState())) {
        SheetTitle(stringResource(R.string.video_consent_title), null)
        Text(stringResource(R.string.video_consent_body), style = Kt.type.body, color = Kt.colors.ink)
        Spacer(Modifier.height(8.dp))
        PolicyLinks()
        Hairline()
        KtRow(
            stringResource(R.string.video_consent_dont_ask),
            checked = dontAsk, onCheckedChange = { dontAsk = it },
            horizontalPadding = 0.dp,
        )
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.video_open), { onOpen(dontAsk) }, Modifier.fillMaxWidth(), tall = true, icon = KtIcons.OpenOut)
        Spacer(Modifier.height(8.dp))
        KtButton(stringResource(R.string.video_cancel), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
    } }
}
