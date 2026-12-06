/*
 * Ported from AARE (https://github.com/prototux/AARE), licensed under the GNU General Public License v3.0
 * (same as DroidCar); see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carapp.templates

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.carapp.LocalCarDimens
import io.github.ezn24.droidcar.carapp.carClickable

/** Layout of the on-screen keyboard, from InputSignInMethod.KEYBOARD_* or search. */
internal enum class KeyboardMode { Text, Email, Number, Phone }

/**
 * Typing through the system input method (user request 2026-12-06: our keyboard had no Chinese and was
 * not the user's keyboard). [onChange] gets every edit, composing text included, as an IME field does.
 */
internal class ImeInput(
    val mode: KeyboardMode,
    val submitAction: ImeAction,
    val onChange: (String) -> Unit,
    val onSubmit: () -> Unit,
    val onFocusLost: () -> Unit,
)

/**
 * A read-only text field look: the text (or hint), a blinking caret while the keyboard is open,
 * and a clear button. Tapping it asks for the keyboard via [onFocus].
 */
@Composable
internal fun CarTextField(
    value: String,
    hint: String,
    editing: Boolean,
    onFocus: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = Icons.Rounded.Search,
    password: Boolean = false,
    error: Boolean = false,
    ime: ImeInput? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val d = LocalCarDimens.current
    // animate only while editing: the car display is a video stream, idle frames are free
    val caretAlpha =
        if (editing) {
            val alpha by rememberInfiniteTransition(label = "caret").animateFloat(
                initialValue = 1f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(tween(530), RepeatMode.Reverse),
                label = "caret",
            )
            alpha
        } else {
            1f
        }
    val border =
        when {
            error -> scheme.error
            editing -> scheme.primary
            else -> Color.Transparent
        }
    Row(
        modifier
            .height(d.touchTarget - 4.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(border)
            .padding(2.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(scheme.surfaceContainerHigh)
            .carClickable(RoundedCornerShape(percent = 50), onClick = onFocus)
            .padding(start = 22.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
        }
        val shown = if (password) "•".repeat(value.length) else value
        if (ime != null && editing) {
            ImeTextField(value, hint, password, ime, Modifier.weight(1f))
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                if (shown.isEmpty() && !editing) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    // keep the end (where the caret is) visible for long text
                    Text(
                        shown.takeLast(60),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (editing) {
                        Box(
                            Modifier
                                .padding(start = 2.dp)
                                .width(3.dp)
                                .height(30.dp)
                                .alpha(caretAlpha)
                                .background(scheme.primary),
                        )
                    }
                    if (shown.isEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .carClickable(CircleShape, onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    stringResource(R.string.carhost_common_clear),
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

/** The editable part of [CarTextField] while the system input method types into it. */
@Composable
private fun ImeTextField(
    value: String,
    hint: String,
    password: Boolean,
    ime: ImeInput,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Kept here so the IME's composing region and the caret survive; the app only sees the text
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    val style = MaterialTheme.typography.titleMedium.copy(color = scheme.onSurface)
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = field,
            onValueChange = {
                val changed = it.text != field.text
                field = it
                if (changed) ime.onChange(it.text)
            },
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(scheme.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType =
                        when {
                            password -> KeyboardType.Password
                            ime.mode == KeyboardMode.Email -> KeyboardType.Email
                            ime.mode == KeyboardMode.Number -> KeyboardType.Number
                            ime.mode == KeyboardMode.Phone -> KeyboardType.Phone
                            else -> KeyboardType.Text
                        },
                    imeAction = ime.submitAction,
                ),
            keyboardActions = KeyboardActions(onAny = { ime.onSubmit() }),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged {
                        if (it.isFocused) {
                            hadFocus = true
                        } else if (hadFocus) {
                            hadFocus = false
                            ime.onFocusLost()
                        }
                    },
        )
    }
}
