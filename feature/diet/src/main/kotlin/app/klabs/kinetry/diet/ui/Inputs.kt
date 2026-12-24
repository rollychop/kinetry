package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.keepInViewWhenFocused
import app.klabs.kinetry.ui.kit.nextOrClose
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/** A labelled field in the kit's style: mono label over a sunk well with an outline edge. */
@Composable
fun DietField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    number: Boolean = false,
    decimal: Boolean = false,
    note: String? = null,
    /** Digits a whole-number field keeps (a barcode needs 14). */
    maxDigits: Int = 5,
    /** What's wrong with the value: shown in the error colour with an icon, the edge turns red, TalkBack reads it once. */
    error: String? = null,
    /** The keyboard's action key does this (Done), instead of moving on to the next field. */
    onDone: (() -> Unit)? = null,
    /** The note carries the info icon (a fact to notice, not help text). */
    noteIcon: Boolean = false,
    /** False: no visible label (a sheet's title already says it); TalkBack still reads [label]. */
    showLabel: Boolean = true,
    /** Room kept clear below the field while it has focus, for a button that follows it (its Save). */
    keepClearBelow: androidx.compose.ui.unit.Dp = 0.dp,
    /**
     * The form's last text field: its keyboard key is Done and closes the keyboard. Next can't do that by itself:
     * in touch mode it skips buttons and chips and wraps round to the form's first field.
     */
    last: Boolean = false,
) {
    val c = Kt.colors
    val focus = LocalFocusManager.current
    // The whole field (label, well, error and note) stays above the keyboard and the sticky bar while focused.
    Column(modifier.fillMaxWidth().keepInViewWhenFocused(keepClearBelow), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showLabel) AnnotationText(label)
        BasicTextField(
            value = value,
            onValueChange = { v ->
                val clean = when {
                    decimal -> cleanDecimal(v)
                    number -> cleanWhole(v, maxDigits)
                    else -> v.take(80)
                }
                onChange(clean)
            },
            singleLine = true,
            textStyle = Kt.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(
                capitalization = if (number || decimal) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
                keyboardType = when {
                    decimal -> KeyboardType.Decimal
                    number -> KeyboardType.Number
                    else -> KeyboardType.Text
                },
                imeAction = if (onDone != null || last) ImeAction.Done else ImeAction.Next,
            ),
            // Next goes on to the next field; the last one's Done closes the keyboard (or does [onDone]).
            keyboardActions = when {
                onDone != null -> KeyboardActions(onDone = { onDone() })
                last -> KeyboardActions(onDone = { focus.clearFocus() })
                else -> KeyboardActions(onNext = { focus.nextOrClose() })
            },
            modifier = Modifier.fillMaxWidth().focusRing(KtShape.control).semantics {
                contentDescription = label
                error?.let { this.error(it) }
            },
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(KtShape.control).background(c.surfaceSunk)
                        .border(if (error != null) 2.dp else 1.dp, if (error != null) c.error else c.outline, KtShape.control)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && hint != null) Text(hint, style = Kt.type.body, color = c.inkMuted)
                    inner()
                }
            },
        )
        if (error != null) {
            Row(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Outlined.Info, null, tint = c.error, modifier = Modifier.size(20.dp))
                Text(error, style = Kt.type.bodyS, color = c.error)
            }
        }
        if (note != null) {
            if (noteIcon) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.Info, null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
                    Text(note, style = Kt.type.bodyS, color = c.inkMuted)
                }
            } else {
                Text(note, style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
    }
}

/** A single choice of a few, as wrapping chips (labels may be long in Hindi or at 1.6× text). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) AnnotationText(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, text) ->
                KtChip(text, { onSelect(v) }, selected = v == selected, showCheck = true, role = Role.RadioButton)
            }
        }
    }
}

/** Any Unicode digit (Devanagari ३, Arabic-Indic, …) as its ASCII digit; other characters unchanged. */
private fun asciiDigits(s: String): String = buildString(s.length) {
    for (ch in s) append(if (ch.isDigit()) Character.forDigit(Character.digit(ch, 10).coerceAtLeast(0), 10) else ch)
}

/**
 * A decimal field's text: digits in any script become ASCII, and a decimal comma (Decimal keyboards in many
 * locales) becomes a point, so "62,5" is 62.5 and never 625. Up to 7 characters.
 */
internal fun cleanDecimal(v: String): String = asciiDigits(v).map { if (it == ',' || it == '٫') '.' else it }
    .filter { it.isDigit() || it == '.' }.joinToString("").take(7)

/** A whole-number field's text: digits only (any script, shown as ASCII), up to [max] (5 by default). */
internal fun cleanWhole(v: String, max: Int = 5): String = asciiDigits(v).filter { it in '0'..'9' }.take(max)

/** Parses a typed decimal ("62.5", "62,5", "६२.५"), or null when it isn't one number ("1.2.3"). */
fun parseNumber(s: String): Double? {
    val t = asciiDigits(s.trim()).replace(',', '.')
    if (t.isEmpty() || t.count { it == '.' } > 1 || !t.all { it in '0'..'9' || it == '.' }) return null
    return t.toDoubleOrNull()
}

/** Parses a typed whole number in any script ("1994", "१९९४"), or null. */
fun parseWholeNumber(s: String): Int? {
    val t = asciiDigits(s.trim())
    return if (t.isNotEmpty() && t.length <= 9 && t.all { it in '0'..'9' }) t.toIntOrNull() else null
}

/** Spacing helper for form columns. */
val FormGap = 16.dp

internal fun Modifier.formPadding(): Modifier = this.padding(vertical = 4.dp)
