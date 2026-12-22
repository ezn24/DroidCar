package io.github.ezn24.droidcar.ui

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Display
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.DialogSheet

/**
 * Dialog windows whose content is drawn with Compose. Phone and car look different on purpose (user decision
 * 2026-11-29): on the phone the Morphe-style sheet of the Compose phone UI, on a car display an iOS-style alert.
 */
object ComposeDialogs {
    /** Whether [activity] is on a car virtual display rather than the phone's own screen. */
    fun onCar(activity: Activity): Boolean = (activity.display?.displayId ?: Display.DEFAULT_DISPLAY) != Display.DEFAULT_DISPLAY

    /**
     * Shows [content] in a dialog window: transparent, full width (the content sizes and centres itself), dimmed
     * behind. [content] receives the dismiss function.
     */
    fun show(
        activity: Activity,
        cancelable: Boolean = true,
        onCancel: (() -> Unit)? = null,
        content: @Composable (dismiss: () -> Unit) -> Unit,
    ): AlertDialog {
        val view = ComposeView(activity)
        // The window is the dialog's, but the lifecycle and saved state are the Activity's (the dialog lives as long as it shows)
        (activity as? ComponentActivity)?.let {
            view.setViewTreeLifecycleOwner(it)
            view.setViewTreeSavedStateRegistryOwner(it)
            view.setViewTreeViewModelStoreOwner(it)
        }
        val dialog =
            AlertDialog
                .Builder(activity)
                .setView(view)
                .create()
        view.setContent { content { if (dialog.isShowing) dialog.dismiss() } }
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)
        if (cancelable) dialog.setOnCancelListener { onCancel?.invoke() }
        // Size the window before show(): sizing it after drew the first frame at the system default width
        dialog.create()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (onCar(activity)) 0.4f else 0.5f)
            // The content animates in on its own; the system window animation would double it
            setWindowAnimations(0)
        }
        dialog.show()
        // AlertDialog looks for an EditText in its custom view when it is created, finds only the ComposeView and sets
        // ALT_FOCUSABLE_IM, which keeps the keyboard away from any text field inside (ICCOA PIN dialog, issue #12,
        // Motorola Android 16: "showSoftInput() ... is not served"). A dialog without a field just never asks for one.
        dialog.window?.clearFlags(
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        )
        return dialog
    }

    /** One button of a message dialog, as the call sites describe it. */
    class Button(
        val label: String,
        val primary: Boolean,
        val danger: Boolean,
        val onClick: () -> Unit,
    )

    /** Message content on the phone: the Morphe sheet with pill buttons (stacked when there are more than two). */
    @Composable
    fun PhoneMessage(
        title: String,
        message: String,
        buttons: List<Button>,
        extra: android.view.View?,
    ) {
        io.github.ezn24.droidcar.phone.ui.PhoneTheme(pureBlack = PhoneTheme.pureBlack(androidx.compose.ui.platform.LocalContext.current)) {
            val stacked = buttons.size > 2
            DialogSheet(
                title = title,
                message = message,
                stackedActions = stacked,
                scrollMessage = true,
                actions = {
                    buttons.forEach { b ->
                        DialogButton(
                            b.label,
                            b.onClick,
                            danger = b.danger,
                            filled = b.primary || (stacked && b.danger),
                            modifier = if (stacked) Modifier.fillMaxWidth() else Modifier,
                        )
                    }
                },
            ) {
                if (extra != null) ExtraView(extra, Modifier.padding(horizontal = 24.dp))
            }
        }
    }

    /**
     * Message content on the car: an iOS-style alert. Centred title and message, buttons under a hairline in the system
     * blue (red for destructive, semibold for the preferred one), side by side for two and stacked otherwise; it springs
     * in from 1.1 like UIAlertController.
     */
    @Composable
    fun CarAlert(
        title: String,
        message: String,
        buttons: List<Button>,
        extra: android.view.View?,
        night: Boolean,
    ) {
        val c = IosColors(night)
        val state = remember { MutableTransitionState(false).apply { targetState = true } }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            AnimatedVisibility(
                state,
                enter = scaleIn(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), initialScale = 1.12f) + fadeIn(tween(160)),
            ) {
                Column(
                    Modifier
                        .padding(vertical = 24.dp)
                        .width(300.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.panel),
                ) {
                    Column(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            title,
                            style =
                                TextStyle(
                                    fontSize = 17.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.label,
                                    textAlign = TextAlign.Center,
                                ),
                        )
                        if (message.isNotEmpty()) {
                            Text(
                                message,
                                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, color = c.label, textAlign = TextAlign.Center),
                                modifier = Modifier.padding(top = 4.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                            )
                        }
                        if (extra != null) ExtraView(extra, Modifier.padding(top = 12.dp))
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                    if (buttons.size == 2) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            IosButton(buttons[0], c, Modifier.weight(1f))
                            Box(Modifier.width(0.5.dp).fillMaxHeight().background(c.separator))
                            IosButton(buttons[1], c, Modifier.weight(1f))
                        }
                    } else {
                        buttons.forEachIndexed { i, b ->
                            if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                            IosButton(b, c, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun IosButton(
        button: Button,
        c: IosColors,
        modifier: Modifier,
    ) {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        Box(
            modifier
                .height(44.dp)
                .background(if (pressed) c.pressed else androidx.compose.ui.graphics.Color.Transparent)
                .clickable(source, indication = null, onClick = button.onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                button.label,
                style =
                    TextStyle(
                        fontSize = 17.sp,
                        fontWeight = if (button.primary) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (button.danger) c.red else c.blue,
                    ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun ExtraView(
        extra: android.view.View,
        modifier: Modifier,
    ) {
        AndroidView(
            factory = {
                (extra.parent as? ViewGroup)?.removeView(extra)
                extra
            },
            modifier = modifier.fillMaxWidth(),
        )
    }

    fun isNight(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** iOS system colours (UIKit dynamic colours, dark and light). */
    class IosColors(
        night: Boolean,
    ) {
        val panel =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0xF22C2C2E)
            } else {
                androidx.compose.ui.graphics
                    .Color(0xF2F2F2F7)
            }
        val label = if (night) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black
        val secondary =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0x99EBEBF5)
            } else {
                androidx.compose.ui.graphics
                    .Color(0x993C3C43)
            }
        val separator =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0x99545458)
            } else {
                androidx.compose.ui.graphics
                    .Color(0x4A3C3C43)
            }
        val pressed =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0x33FFFFFF)
            } else {
                androidx.compose.ui.graphics
                    .Color(0x1F000000)
            }
        val blue =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0xFF0A84FF)
            } else {
                androidx.compose.ui.graphics
                    .Color(0xFF007AFF)
            }
        val red =
            if (night) {
                androidx.compose.ui.graphics
                    .Color(0xFFFF453A)
            } else {
                androidx.compose.ui.graphics
                    .Color(0xFFFF3B30)
            }
    }
}

/** Remembers a one-shot flag, so a button that navigates away cannot fire twice. */
@Composable
internal fun rememberOnce(): (() -> Unit) -> Unit {
    var fired by remember { mutableStateOf(false) }
    return { action ->
        if (!fired) {
            fired = true
            action()
        }
    }
}
