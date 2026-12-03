package io.github.ezn24.droidcar.legal

import android.app.Activity
import android.os.SystemClock
import androidx.appcompat.app.AlertDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.phone.ui.Animations
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.DialogSheet
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.ui.ComposeDialogs
import kotlinx.coroutines.delay

/**
 * Disclaimer dialog (two forms), drawn with Compose in the phone's dialog sheet:
 *
 * - **First launch (mandatory)**: not cancelable (back key and outside taps are ignored); "Accept" requires both the
 *   10-second countdown and "scrolled to the bottom"; "Decline" is tappable immediately (refusal must not be blocked).
 * - **Menu re-read (read-only)**: no countdown, no scroll requirement, a single "Close" button.
 *
 * The countdown uses an **absolute deadline** ([SystemClock.elapsedRealtime]) rather than a decrementing counter:
 * when rotation recreates the Activity, passing the deadline back resumes the remaining time
 * instead of waiting another 10 seconds from scratch.
 */
object DisclaimerDialog {
    /** Minimum dwell time before mandatory acceptance. */
    const val COUNTDOWN_MS = 10_000L

    /**
     * Show the dialog.
     *
     * @param requireAcceptance true = mandatory acceptance on first launch; false = read-only from the menu
     * @param deadlineAt elapsedRealtime at which the countdown ends (mandatory form only)
     * @param onDecline callback after tapping "Decline" (mandatory form only)
     * @param onDismiss callback after dismissal by any means (the Activity uses it to drop references)
     */
    fun show(
        activity: Activity,
        requireAcceptance: Boolean,
        deadlineAt: Long = 0L,
        onDecline: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null,
    ): AlertDialog {
        if (requireAcceptance) {
            SessionController.appendLog(
                "DISCLAIMER: mandatory notice shown (countdown ${COUNTDOWN_MS / 1000} s + must scroll to the bottom)" +
                    " remain=${(deadlineAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)}ms",
            )
        }
        // Mandatory form: neither the back key nor outside taps may dismiss it
        val dialog =
            ComposeDialogs.show(activity, cancelable = !requireAcceptance) { dismiss ->
                PhoneTheme(
                    pureBlack =
                        io.github.ezn24.droidcar.ui.PhoneTheme
                            .pureBlack(activity),
                ) {
                    Content(activity, requireAcceptance, deadlineAt, dismiss) {
                        dismiss()
                        onDecline?.invoke()
                    }
                }
            }
        // Unified teardown: tell the caller to drop references
        dialog.setOnDismissListener { onDismiss?.invoke() }
        return dialog
    }

    @Composable
    private fun Content(
        activity: Activity,
        requireAcceptance: Boolean,
        deadlineAt: Long,
        dismiss: () -> Unit,
        decline: () -> Unit,
    ) {
        val scroll = rememberScrollState()
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        var scrolledToBottom by remember { mutableStateOf(false) }
        if (requireAcceptance) {
            // Ticks on the second boundary of the countdown and stops at its end (it recomposed the whole dialog 5x/s forever)
            LaunchedEffect(Unit) {
                while (true) {
                    now = SystemClock.elapsedRealtime()
                    val left = deadlineAt - now
                    if (left <= 0L) break
                    delay((left % 1_000L).takeIf { it > 0L } ?: 1_000L)
                }
            }
        }
        // Before the first layout maxValue is Int.MAX_VALUE: "not scrollable" must not be read from an unmeasured list,
        // or the user could accept without scrolling (a real-device bug of the View version)
        val layoutReady = scroll.maxValue != Int.MAX_VALUE
        val contentScrollable = layoutReady && scroll.maxValue > 0
        if (layoutReady && !scroll.canScrollForward && !scrolledToBottom) scrolledToBottom = true
        val remainingMs = (deadlineAt - now).coerceAtLeast(0L)
        val remainingSeconds = ((remainingMs + 999L) / 1000L).toInt()
        val countdownDone = !requireAcceptance || remainingMs <= 0L
        val canAccept = !requireAcceptance || canAcceptDisclaimer(countdownDone, contentScrollable, scrolledToBottom)
        val reason = if (requireAcceptance) disclaimerBlockReason(countdownDone, contentScrollable, scrolledToBottom) else null
        val scheme = MaterialTheme.colorScheme
        DialogSheet(
            title = activity.getString(R.string.ui_059),
            message =
                if (requireAcceptance) {
                    activity.getString(R.string.disclaimer_subtitle_first)
                } else {
                    activity.getString(R.string.disclaimer_subtitle_view, DisclaimerPrefs.CURRENT_VERSION)
                },
            actions = {
                if (requireAcceptance) DialogButton(activity.getString(R.string.ui_073), decline, danger = true)
                DialogButton(
                    text =
                        when {
                            !requireAcceptance -> activity.getString(R.string.disclaimer_close)
                            countdownDone -> activity.getString(R.string.disclaimer_accept)
                            else -> activity.getString(R.string.disclaimer_accept_wait, remainingSeconds)
                        },
                    onClick = {
                        if (requireAcceptance) DisclaimerPrefs.accept(activity)
                        dismiss()
                    },
                    filled = true,
                    enabled = canAccept,
                )
            },
        ) {
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .background(scheme.surfaceContainerHighest, RoundedCornerShape(Defaults.CornerLarge))
                    .verticalScroll(scroll)
                    .padding(16.dp),
            ) {
                DisclaimerContent.sections.forEachIndexed { index, section ->
                    Text(
                        activity.getString(section.title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary,
                        modifier = Modifier.padding(top = if (index == 0) 0.dp else 14.dp, bottom = 4.dp),
                    )
                    Text(activity.getString(section.body), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
            AnimatedVisibility(reason != null, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                Text(
                    when (reason) {
                        DisclaimerBlock.SCROLL_AND_WAIT -> activity.getString(R.string.disclaimer_hint_scroll_wait, remainingSeconds)
                        DisclaimerBlock.WAIT -> activity.getString(R.string.disclaimer_hint_wait, remainingSeconds)
                        DisclaimerBlock.SCROLL -> activity.getString(R.string.disclaimer_hint_scroll)
                        null -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.tertiary,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp),
                )
            }
        }
    }
}
