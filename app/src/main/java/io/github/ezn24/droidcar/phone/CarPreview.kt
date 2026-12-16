package io.github.ezn24.droidcar.phone

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.AssistiveDot
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.render.DashLayout
import io.github.ezn24.droidcar.ui.WallpaperStore

/**
 * The car screen in miniature for settings that change how it looks (user request 2026-12-07), drawn with the same
 * geometry the launcher uses (`VirtualLauncher.attach`, `dashSplitFractionFor`, `DashMetrics`; the first version used
 * rough fractions and looked off, user 2026-12-07):
 * - canvas = the car currently connected, else the last car's (saved at attach), else 1920x720;
 * - layout = [DashLayout.resolve] of the preference and that canvas (a wide car is always side by side);
 * - dock = 48 dp at the dock density (126 px per 540 px of short side) x the width setting, x0.72 at the bottom;
 *   side strip: clock on top, apps, Home at the bottom; bottom bar: Home, apps, clock on the right;
 * - margins 10 px, gap 10 px, corners 24 px per 720 px of short side; map share from the music card's fixed shape;
 * - the music card and the dock are frosted glass over the wallpaper (the blur setting), the dock tinted by its scrim.
 */
@Composable
fun CarPreview(
    modifier: Modifier = Modifier,
    dockWidthPercent: Int = 100,
    dockScrim: Int = 20,
    dockBlur: Int = 40,
    /** Floating dock (DockPrefs.floating): the pill over the desktop / dashboard, as DockPanel draws it on the car. */
    dockFloating: Boolean = false,
    rightHandDrive: Boolean? = null,
    /** Dashboard layout preference to show; null = the saved one. */
    layoutPref: String? = null,
    swapped: Boolean = false,
    dotPercent: Int? = null,
    /**
     * Draw the wallpaper with the dock as frosted glass over it (dock and wallpaper pages, where tint and blur are
     * what is being set). Off = the plain diagram the setup guide used, which the user prefers elsewhere.
     */
    showWallpaper: Boolean = false,
    /** Changes when the wallpaper choice changes, so the picture is decoded again. */
    wallpaperKey: Any? = null,
    mapShare: Int? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val shift by androidx.compose.animation.core.animateFloatAsState(
        if (swapped) 1f else 0f,
        io.github.ezn24.droidcar.phone.ui.Animations
            .listSpring(0.7f),
        label = "car_preview_swap",
    )
    val context = LocalContext.current
    val night = WallpaperStore.isNight(context)
    val density = LocalDensity.current
    val (canvasW, canvasH) = remember { previewCanvas(context) }
    val layout = DashLayout.resolve(layoutPref ?: DisplayPrefs.dashboardLayout(context), canvasW, canvasH)
    var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(night, wallpaperKey, showWallpaper) {
        if (!showWallpaper) return@LaunchedEffect
        val slot = if (night) WallpaperStore.Slot.DARK else WallpaperStore.Slot.LIGHT
        val app = context.applicationContext
        val max = with(density) { 480.dp.roundToPx() }
        wallpaper =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { WallpaperStore.decodeSource(app, slot, WallpaperStore.source(app, slot), max) }
                    .getOrNull()
                    ?.asImageBitmap()
            }
    }
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .aspectRatio(canvasW.toFloat() / canvasH)
            .clip(RoundedCornerShape(Defaults.CornerLarge))
            .background(scheme.surfaceContainerHighest),
    ) {
        val w = maxWidth
        val h = maxHeight
        // Canvas pixels -> preview dp
        val px = w / canvasW.toFloat()
        val short = minOf(canvasW, canvasH).toFloat()
        val metric = (short / 720f).coerceIn(0.4f, 3f)
        val margin = px * 10f * metric
        val gap = px * 10f * metric
        val corner = px * 24f * metric
        val dockScale = dockWidthPercent / 100f * if (layout.dockAtBottom) VirtualLauncher.BOTTOM_DOCK_FACTOR else 1f
        val thickness = px * maxOf(126f * short / 540f * dockScale, 80f * dockScale)
        val dockBottom = layout.dockAtBottom
        val glassBlur = (dockBlur / 100f * 12f).dp

        val backdrop: @Composable () -> Unit = { Wallpaper(wallpaper, Modifier.size(w, h)) }
        if (showWallpaper) backdrop()

        // App area and the two dashboard cards
        val right =
            !dockBottom &&
                (
                    rightHandDrive ?: io.github.ezn24.droidcar.launcher.DockPrefs
                        .rightHandDrive(context)
                )
        val areaX = if (dockBottom || right) 0.dp else thickness
        val areaW = if (dockBottom) w else w - thickness
        val areaH = if (dockBottom) h - thickness else h
        val vertical = layout.splitVertical
        val main = if (vertical) areaH else areaW
        val cross = if (vertical) areaW else areaH
        val usable = main - margin * 2 - gap
        val mediaLen =
            (cross - margin * 2) * if (vertical) VirtualLauncher.MEDIA_CARD_ASPECT_PORTRAIT else VirtualLauncher.MEDIA_CARD_ASPECT_LANDSCAPE
        val fraction =
            DisplayPrefs.fixedMapFraction(mapShare ?: DisplayPrefs.mapShare(context))
                ?: (1f - mediaLen / usable).coerceIn(VirtualLauncher.ADAPTIVE_SPLIT_MIN, VirtualLauncher.ADAPTIVE_SPLIT_MAX)
        val mapLen = usable * fraction
        val cardLen = usable - mapLen
        val crossLen = cross - margin * 2

        fun rect(
            start: Dp,
            len: Dp,
        ): Array<Dp> = if (vertical) arrayOf(areaX + margin, start, crossLen, len) else arrayOf(areaX + start, margin, len, crossLen)
        // Swapping slides the two cards past each other (the setup guide's spring)
        val mapStart = margin + (cardLen + gap) * shift
        val cardStart = margin + (mapLen + gap) * (1f - shift)
        Tile(rect(mapStart, mapLen), corner, scheme.primaryContainer, scheme.onPrimaryContainer, R.drawable.ic_menu_map)
        if (showWallpaper) {
            // The music card is frosted glass on the car (user 2026-12-07: show the glass setting on it)
            val card = rect(cardStart, cardLen)
            Glass(card, corner, backdrop, glassBlur, tint = 0f, sheen = 0.16f) {
                Icon(
                    painterResource(R.drawable.ic_music),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(minOf(card[2], card[3]) * 0.3f),
                )
            }
        } else {
            Tile(rect(cardStart, cardLen), corner, scheme.tertiaryContainer, scheme.onTertiaryContainer, R.drawable.ic_music)
        }

        // Dock: the strip, or the floating pill (margin off the screen edges, flush with the app area, round ends)
        val dockRect =
            when {
                !dockFloating && dockBottom -> arrayOf(0.dp, h - thickness, w, thickness)
                !dockFloating -> arrayOf(if (right) w - thickness else 0.dp, 0.dp, thickness, h)
                dockBottom -> arrayOf(margin, h - thickness, w - margin * 2, thickness - margin)
                else -> arrayOf(if (right) w - thickness else margin, margin, thickness - margin, h - margin * 2)
            }
        val dockCorner = if (dockFloating) minOf(dockRect[2], dockRect[3]) / 2 else 0.dp
        val rim = if (dockFloating) Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(dockCorner)) else Modifier
        if (showWallpaper) {
            Glass(dockRect, dockCorner, backdrop, glassBlur, tint = dockScrim / 100f) {
                DockContent(dockBottom, dockRect[2], dockRect[3], thickness, Color.White)
            }
            if (dockFloating) {
                Box(
                    Modifier
                        .offset(dockRect[0], dockRect[1])
                        .size(dockRect[2], dockRect[3])
                        .then(rim),
                )
            }
        } else {
            Box(
                Modifier
                    .offset(dockRect[0], dockRect[1])
                    .size(dockRect[2], dockRect[3])
                    .clip(RoundedCornerShape(dockCorner))
                    .background(scheme.surfaceContainerLow)
                    .then(rim),
            ) { DockContent(dockBottom, dockRect[2], dockRect[3], thickness, scheme.onSurfaceVariant) }
        }

        if (dotPercent != null) {
            val heightPx = with(density) { h.roundToPx() }
            val dot =
                remember(dotPercent, heightPx, night) {
                    AssistiveDot.renderDot(night, (heightPx * AssistiveDot.dotFractionOfHeight(dotPercent)).toInt()).asImageBitmap()
                }
            Image(
                dot,
                contentDescription = null,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = if (right) thickness + margin else margin),
            )
        }
    }
}

/** The car screen with the edges the car covers (percent) left dark and the launcher in the rest. */
@Composable
internal fun CoveredPreview(
    safety: io.github.ezn24.droidcar.launcher.ScreenSafety,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val fallback = remember { previewCanvas(context) }
    val (w, h) = VirtualLauncher.outputSize() ?: fallback
    val router = io.github.ezn24.droidcar.input.TouchRouter
    val edge =
        io.github.ezn24.droidcar.launcher.SlopedEdge
            .from(safety.mode, w, h, router.reportedArea, router.advisoryArea)
    val inner = safety.copy(corners = emptyList()).resolve(w, h, router.reportedArea, router.advisoryArea)
    val left = inner.left * 100f / w
    val top = inner.top * 100f / h
    val right = (w - inner.width - inner.left) * 100f / w
    val bottom = (h - inner.height - inner.top) * 100f / h
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            // A tall screen (motorcycles) would fill the page: half width is enough to judge the edges
            .then(if (h > w) Modifier.wrapContentSize(Alignment.Center).fillMaxWidth(0.45f) else Modifier)
            .aspectRatio(w.toFloat() / h)
            .clip(RoundedCornerShape(Defaults.CornerLarge))
            .background(scheme.inverseSurface),
    ) {
        if (edge != null) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val outline =
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width * inner.left / w, size.height * inner.top / h)
                        for (i in 0..64) {
                            val y = inner.top + inner.height * i / 64
                            lineTo(size.width * (w - edge.rightAt(y)) / w, size.height * y / h)
                        }
                        lineTo(size.width * inner.left / w, size.height * (inner.top + inner.height) / h)
                        close()
                    }
                drawPath(outline, scheme.primaryContainer)
            }
        } else if (safety.mode == io.github.ezn24.droidcar.launcher.SafetyMode.MANUAL) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val shade = scheme.inverseSurface
                drawRect(scheme.primaryContainer)
                safety.corners.take(4).forEachIndexed { index, value ->
                    val radius = size.minDimension * value.coerceIn(0, 100) / 100f
                    if (radius > 0f) {
                        val path =
                            androidx.compose.ui.graphics.Path().apply {
                                moveTo(0f, 0f)
                                lineTo(radius, 0f)
                                arcTo(
                                    androidx.compose.ui.geometry
                                        .Rect(0f, 0f, radius * 2, radius * 2),
                                    270f,
                                    -90f,
                                    false,
                                )
                                close()
                            }
                        scale(
                            if (index % 2 == 0) 1f else -1f,
                            if (index < 2) 1f else -1f,
                            center,
                        ) { drawPath(path, shade) }
                    }
                }
                // Sloped sides run from their top end to their bottom end (percent of the width)
                val sideBottoms = safety.sideBottoms
                val leftTop = if (sideBottoms.isEmpty()) left else safety.edges.left.toFloat()
                val leftBottom = sideBottoms.getOrNull(0)?.toFloat() ?: left
                val rightTop = if (sideBottoms.isEmpty()) right else safety.edges.right.toFloat()
                val rightBottom = sideBottoms.getOrNull(1)?.toFloat() ?: right
                drawPath(
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width * leftTop / 100f, 0f)
                        lineTo(size.width * leftBottom / 100f, size.height)
                        lineTo(0f, size.height)
                        close()
                    },
                    shade,
                )
                drawRect(
                    shade,
                    size =
                        androidx.compose.ui.geometry
                            .Size(size.width, size.height * top / 100f),
                )
                drawPath(
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width, 0f)
                        lineTo(size.width * (1 - rightTop / 100f), 0f)
                        lineTo(size.width * (1 - rightBottom / 100f), size.height)
                        lineTo(size.width, size.height)
                        close()
                    },
                    shade,
                )
                drawRect(
                    shade,
                    topLeft =
                        androidx.compose.ui.geometry
                            .Offset(0f, size.height * (1 - bottom / 100f)),
                )
            }
        } else {
            Tile(
                arrayOf(
                    maxWidth * (left / 100f),
                    maxHeight * (top / 100f),
                    maxWidth * (1f - (left + right) / 100f),
                    maxHeight * (1f - (top + bottom) / 100f),
                ),
                0.dp,
                scheme.primaryContainer,
                scheme.onPrimaryContainer,
                R.drawable.ic_menu_map,
            )
        }
    }
}

/** The connected car's canvas, else the last car's, else 1920x720. */
private fun previewCanvas(context: android.content.Context): Pair<Int, Int> {
    if (VirtualLauncher.streamWidthPx > 0 && VirtualLauncher.streamHeightPx > 0) {
        return VirtualLauncher.streamWidthPx to VirtualLauncher.streamHeightPx
    }
    val p = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    val w = p.getInt(VirtualLauncher.KEY_LAST_CANVAS_W, 0)
    val h = p.getInt(VirtualLauncher.KEY_LAST_CANVAS_H, 0)
    return if (w > 0 && h > 0) w to h else 1920 to 720
}

@Composable
private fun Wallpaper(
    bitmap: ImageBitmap?,
    modifier: Modifier,
) {
    if (bitmap == null) return
    Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

/** A rectangle of frosted glass: [backdrop] (the whole screen) blurred under it, a dark tint, then [content] centred. */
@Composable
private fun Glass(
    r: Array<Dp>,
    corner: Dp,
    backdrop: @Composable () -> Unit,
    blur: Dp,
    tint: Float,
    /** White wash that makes a card read as translucent glass. */
    sheen: Float = 0f,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .offset(r[0], r[1])
            .size(r[2], r[3])
            .clip(RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset(-r[0], -r[1])
                .then(if (blur > 0.dp) Modifier.blur(blur, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded) else Modifier),
        ) { backdrop() }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = tint.coerceIn(0f, 1f))))
        if (sheen > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = sheen)))
        content()
    }
}

/** A dashboard card of the diagram: a tonal block with its glyph. */
@Composable
private fun Tile(
    r: Array<Dp>,
    corner: Dp,
    container: Color,
    content: Color,
    icon: Int,
) {
    Box(
        Modifier
            .offset(r[0], r[1])
            .size(r[2], r[3])
            .clip(RoundedCornerShape(corner))
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(minOf(r[2], r[3]) * 0.3f))
    }
}

/** Side strip: clock on top, apps, Home at the bottom. Bottom bar: Home, apps, clock on the right. */
@Composable
private fun DockContent(
    bottom: Boolean,
    w: Dp,
    h: Dp,
    thickness: Dp,
    color: Color,
) {
    val icon = thickness * if (bottom) 0.5f else 0.42f
    val app = color.copy(alpha = 0.4f)
    val ink = color.copy(alpha = 0.92f)
    val clockSize = with(LocalDensity.current) { (thickness * if (bottom) 0.3f else 0.2f).toSp() }
    Box(Modifier.size(w, h)) {
        if (bottom) {
            HomeGlyph(Modifier.align(Alignment.CenterStart).padding(start = thickness * 0.25f).size(icon), ink)
            Row3(icon, app, Modifier.align(Alignment.Center), horizontal = true)
            Text(
                "12:30",
                color = ink,
                fontSize = clockSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = thickness * 0.2f),
            )
        } else {
            Text(
                "12:30",
                color = ink,
                fontSize = clockSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = thickness * 0.12f),
            )
            Row3(icon, app, Modifier.align(Alignment.Center), horizontal = false)
            HomeGlyph(Modifier.align(Alignment.BottomCenter).padding(bottom = thickness * 0.15f).size(icon), ink)
        }
    }
}

@Composable
private fun HomeGlyph(
    modifier: Modifier,
    tint: Color,
) = Icon(painterResource(R.drawable.ic_dock_home), contentDescription = null, tint = tint, modifier = modifier)

/** Three app icons in a row or column. */
@Composable
private fun Row3(
    icon: Dp,
    color: Color,
    modifier: Modifier,
    horizontal: Boolean,
) {
    val step = icon * 1.35f
    Box(modifier.size(if (horizontal) step * 3 else icon, if (horizontal) icon else step * 3)) {
        for (i in 0 until 3) {
            Box(
                Modifier
                    .offset(x = if (horizontal) step * i else 0.dp, y = if (horizontal) 0.dp else step * i)
                    .size(icon)
                    .clip(RoundedCornerShape(icon * 0.26f))
                    .background(color),
            )
        }
    }
}
