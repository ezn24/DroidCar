/*
 * Ported from AARE (https://github.com/prototux/AARE), licensed under the GNU General Public License v3.0
 * (same as DroidCar); see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carapp

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.car.app.model.Alert
import androidx.car.app.model.AlertCallback
import androidx.car.app.model.CarIcon
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.carapp.templates.LocalCompactMap
import io.github.ezn24.droidcar.carapp.templates.MapCard
import io.github.ezn24.droidcar.carapp.templates.RenderTemplate
import io.github.ezn24.droidcar.carapp.templates.TemplateHost
import io.github.ezn24.droidcar.carapp.templates.narrow
import io.github.ezn24.droidcar.carapp.templates.panelWidth
import kotlinx.coroutines.delay

/**
 * One hosted car app on the car screen: its current template, its alerts, and loading/error
 * states. [compact] is the dashboard card version (a navigation app's map and next turn): no
 * buttons or panels over the map, so the app gets the whole card as its visible area, and a
 * tap calls [onOpen] (the app full screen) instead of going to the map.
 */
@Composable
fun CarAppScreen(
    conn: CarAppConnection,
    runtime: CarRuntime,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onOpen: (() -> Unit)? = null,
) {
    DisposableEffect(conn) {
        runtime.acquireVisible(conn)
        onDispose { runtime.releaseVisible(conn) }
    }
    val host = remember(conn) { ConnectionTemplateHost(conn, runtime) }
    Box(modifier) {
        val template = conn.template
        // The map surface outlives template changes: recreating it with each new template (as a
        // navigation app sends them every second or so) blanks the map until the app redraws.
        // Only an app with a SurfaceCallback draws on it; otherwise (PlaceListMapTemplate expects
        // the host to draw the map, which AARE can't) a plain background instead of a black hole.
        if (usesMap(template)) {
            if (conn.wantsSurface) {
                host.MapSurface(Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer))
            }
        }
        when {
            conn.status == CarAppConnection.Status.FAILED -> {
                val message = conn.error ?: stringResource(R.string.carhost_common_something_went_wrong)
                AppMessage(conn, message, retry = { conn.connect() })
            }
            template == null -> AppMessage(conn, null, retry = null)
            // A new screen (new template id) starts fresh; refreshes keep scroll position and input.
            // Over the app's map, a glass theme's cards are made solid (OverMap): readable on a day map.
            else ->
                androidx.compose.runtime.key(conn.templateId) {
                    val render: @Composable () -> Unit = {
                        CompositionLocalProvider(LocalCompactMap provides compact) {
                            RenderTemplate(template, host, Modifier.fillMaxSize())
                        }
                    }
                    if (usesMap(template)) OverMap(render) else render()
                }
        }
        if (compact && onOpen != null) Box(Modifier.fillMaxSize().carClickable(RectangleShape, onClick = onOpen))
        conn.alert?.let { OverMap { AlertCard(it, conn, host, Modifier) } }
    }
}

/** Templates drawn over the app's own map surface (see MapScaffold). */
private fun usesMap(t: Template?): Boolean =
    t is NavigationTemplate ||
        t is MapWithContentTemplate ||
        t is PlaceListMapTemplate ||
        t is PlaceListNavigationTemplate ||
        t is RoutePreviewNavigationTemplate ||
        t is MapTemplate

/** Loading spinner or error with the app's icon. */
@Composable
private fun AppMessage(
    conn: CarAppConnection,
    message: String?,
    retry: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        conn.info.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(72.dp).clip(CircleShape)) }
        Spacer(Modifier.height(20.dp))
        if (message == null) {
            CircularProgressIndicator()
        } else {
            Text(
                message,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 560.dp),
            )
            if (retry != null) {
                Spacer(Modifier.height(20.dp))
                Text(
                    stringResource(R.string.carhost_common_try_again),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier =
                        Modifier
                            .clip(MaterialTheme.shapes.extraLarge)
                            .background(MaterialTheme.colorScheme.primary)
                            .carClickable(MaterialTheme.shapes.extraLarge, onClick = retry)
                            .padding(horizontal = 32.dp, vertical = 18.dp),
                )
            }
        }
    }
}

/**
 * Car app alerts (e.g. "Accept new route?", Waze's hazard ahead): Android Auto's map card (dark grey, thin outline)
 * where its turn card sits, at the start side over the app's own card, title / subtitle in the card's text colours
 * and up to two pill buttons. Before 2026-12-07 the text took Compose's default black (no Surface sets a content
 * colour here) on a mid-grey card spanning the whole width.
 */
@Composable
private fun AlertCard(
    alert: Alert,
    conn: CarAppConnection,
    host: TemplateHost,
    modifier: Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(alert) {
        // The driver's choice wins over the app's own duration (Map settings, CarUiMaps.alertSeconds)
        val millis = CarUiMaps.alertMillis(context, alert.durationMillis)
        if (millis > 0) {
            delay(millis)
            runCatching { alert.callbackDelegate?.sendCancel(AlertCallback.REASON_TIMEOUT, host.done) }
            conn.dismissAlert()
        }
    }
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = if (narrow) maxWidth - 24.dp else panelWidth()
        val shape = RoundedCornerShape(LocalCarDimens.current.cardRadius)
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
            MapCard(
                modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .width(width)
                    .shadow(8.dp, shape),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        alert.icon?.let { icon ->
                            host.loadIcon(icon, 96)?.let {
                                Image(it, null, Modifier.size(48.dp))
                                Spacer(Modifier.width(16.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(alert.title.toString(), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                            alert.subtitle?.let {
                                Text(it.toString(), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (alert.actions.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            alert.actions.forEach { action ->
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .clip(CircleShape)
                                        .background(scheme.secondaryContainer)
                                        .carClickable(CircleShape) {
                                            runCatching { action.onClickDelegate?.sendClick(host.done) }
                                            conn.dismissAlert()
                                        }.padding(horizontal = 20.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        action.title?.toString() ?: stringResource(R.string.carhost_common_ok),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = scheme.onSecondaryContainer,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A navigation app's instrument-cluster session: only its map surface, as Android Auto shows it
 * on the cluster (the app draws the map and its own turn hints on it).
 */
@Composable
fun CarAppClusterScreen(
    conn: CarAppConnection,
    runtime: CarRuntime,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(conn) {
        runtime.acquireVisible(conn)
        onDispose { runtime.releaseVisible(conn) }
    }
    val host = remember(conn) { ConnectionTemplateHost(conn, runtime) }
    Box(modifier) { host.MapSurface(Modifier.fillMaxSize()) }
}

/** Bridges the renderer to one app connection. */
private class ConnectionTemplateHost(
    val conn: CarAppConnection,
    val runtime: CarRuntime,
) : TemplateHost {
    override val driving: Boolean get() = runtime.ui.drivingRestricted
    override val night: Boolean get() = runtime.ui.night
    override val touchscreen: Boolean get() = runtime.touchscreen
    override val appLabel: String get() = conn.info.label
    override val forceIconTint: Boolean = AppQuirks.FORCE_ICON_TINT.matches(conn.info.packageName, conn.info.versionCode)

    override fun contentLimit(type: Int): Int = runtime.contentLimit(type)

    override val done = CarAppConnection.templateDone

    override fun back() = conn.back()

    override fun loadIcon(
        icon: CarIcon,
        sizePx: Int,
    ): ImageBitmap? = if (icon.type == CarIcon.TYPE_APP_ICON) appIcon(sizePx) else runtime.icons.load(icon, sizePx, conn.info.packageName)

    /** CarIcon.APP_ICON (Action.APP_ICON headers): the launcher icon we already have, scaled. */
    private fun appIcon(sizePx: Int): ImageBitmap? {
        val b = conn.info.icon ?: return null
        val scale = sizePx.toFloat() / maxOf(b.width, b.height)
        return Bitmap.createScaledBitmap(b, maxOf(1, (b.width * scale).toInt()), maxOf(1, (b.height * scale).toInt()), true).asImageBitmap()
    }

    override fun showParkedOnlyMessage() =
        runtime.notice(
            runtime.context.getString(R.string.carhost_notif_parked_only_title),
            runtime.context.getString(R.string.carhost_notif_parked_only_text),
        )

    override val appColors get() = conn.themeColors
    override val timedActionParams = TemplateQuirks.timedActionParams(conn.info.packageName)

    @Composable
    override fun MapSurface(modifier: Modifier) {
        // A new surface for a new size (a pane resized, or back to full screen): an app given its
        // old surface at another size may crash or keep drawing at the old one. Each surface has
        // its own owner, so the old one going away can't take the new one with it.
        // Only in a split pane: elsewhere the app is told of a new size on the same surface.
        if (!LocalInSplitPane.current) {
            SizedMapSurface(modifier)
        } else {
            BoxWithConstraints(modifier) { key(constraints.maxWidth, constraints.maxHeight) { SizedMapSurface(Modifier.fillMaxSize()) } }
        }
    }

    @Composable
    private fun SizedMapSurface(modifier: Modifier) {
        val owner = remember { Any() }
        val dpi = runtime.densityDpi
        AndroidView(
            // Clipped: up to Android 10 a SurfaceView punches its hole by clearing the whole canvas
            // clip, which without this erases everything drawn before it (a bar on the left, the
            // background), leaving it black.
            modifier = modifier.clipToBounds(),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) = Unit

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int,
                            ) {
                                conn.surfaceAvailable(owner, holder.surface, width, height, dpi)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) = conn.surfaceDestroyed(owner)
                        },
                    )
                }
            },
        )
        DisposableEffect(owner) { onDispose { conn.surfaceDestroyed(owner) } }
    }

    override val mapCardBottomInsetDp: Int get() = runtime.settings.mapCardBottomInset

    override fun setVisibleArea(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) = conn.setVisibleArea(Rect(left, top, right, bottom))

    override fun setStableArea(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) = conn.setStableArea(Rect(left, top, right, bottom))

    override fun mapScroll(
        dx: Float,
        dy: Float,
    ) {
        conn.scroll(dx, dy)
    }

    override fun mapFling(
        vx: Float,
        vy: Float,
    ) {
        conn.fling(vx, vy)
    }

    override fun mapScale(
        focusX: Float,
        focusY: Float,
        factor: Float,
    ) {
        conn.scale(focusX, focusY, factor)
    }

    override fun mapClick(
        x: Float,
        y: Float,
    ) {
        conn.click(x, y)
    }
}

/**
 * The dashboard card of a navigation app that runs full screen only: for
 * versions older than the one it knows works on its dashboard ([AppQuirks.dashboardNavigationSupported]):
 * the app's icon and name, and a tap opens it.
 */
@Composable
fun CarAppLauncherCard(
    info: CarAppInfo,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(
                MaterialTheme.colorScheme.surfaceContainer,
            ).carClickable(RectangleShape, onClick = onOpen)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        info.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(72.dp).clip(CircleShape)) }
        Spacer(Modifier.height(16.dp))
        Text(info.label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}
