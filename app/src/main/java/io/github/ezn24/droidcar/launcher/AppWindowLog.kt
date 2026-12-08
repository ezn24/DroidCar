package io.github.ezn24.droidcar.launcher

import android.graphics.Bitmap
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.util.Bg

/**
 * `WINDOW:` lines: a few seconds after an app opens on a car display, on which displays it has a screen, how large and in
 * which orientation, whether it forbids capturing and how much of the car's app area is black. Issue #2 (2026-12-08) had a
 * portrait Amap and a black Douyin on the car and the log could not tell why. Sizes and flags only, no screen content.
 */
internal object AppWindowLog {
    /** One activity of the app. [bounds] is its window, [orientation] what the app is told (port / land). */
    data class Screen(
        val display: Int,
        val activity: String,
        val task: String,
        val bounds: PixelBounds?,
        val full: PixelBounds?,
        val orientation: String?,
        val requested: String?,
        val letterbox: String?,
    ) {
        override fun toString() =
            "#$display $activity t$task ${size(bounds)} of ${size(full)} ${orientation ?: "?"} asked=${requested ?: "?"}" +
                (letterbox?.let { " letterbox=$it" } ?: "")

        private fun size(b: PixelBounds?) = b?.let { "${it.width}x${it.height}" } ?: "?"
    }

    private val lastLine = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Logs [pkg] after 5 s, also when its display is no longer [shown] (it may have closed itself), and after 20 s if it is. */
    fun schedule(
        pkg: String,
        display: Int,
        shown: () -> Boolean,
    ) {
        Bg.run("app-window-log") {
            Thread.sleep(FIRST_MS)
            runCatching { write(pkg, display, FIRST_MS, shown()) }
            Thread.sleep(SECOND_MS - FIRST_MS)
            if (shown()) runCatching { write(pkg, display, SECOND_MS, true) }
        }
    }

    private fun write(
        pkg: String,
        display: Int,
        afterMs: Long,
        inFront: Boolean,
    ) {
        val screens = screensOf(pkg, Shell.exec("dumpsys activity activities", timeoutMs = 4_000).output)
        val secure = forbidsCapture(pkg, Shell.exec("dumpsys window windows", timeoutMs = 4_000).output)
        val black = if (inFront) blackPercent() else null
        // The car UI is DroidCar's own activity, the app has no screen there (the 2026-12-09 drive read "closed itself?")
        val carUi =
            io.github.ezn24.droidcar.carapp.CarAppMapActivity
                .isShowingOn(display)
        val line =
            "opened on #$display${if (carUi) " as car UI" else ""}: ${screens.joinToString(
                "; ",
            ).ifEmpty { if (carUi) "no phone screen" else "no screen anywhere (closed itself?)" }} " +
                "secure=$secure black=${black?.let { "$it%" } ?: "?"}" +
                if (inFront) "" else " (not in front any more)"
        if (lastLine.put(pkg, line) == line) return
        VirtualLauncher.logSink?.invoke("WINDOW: $pkg after ${afterMs / 1000}s $line")
    }

    /** Share of the car's app area that is (nearly) black, from the composed picture. */
    private fun blackPercent(): Int? {
        val area = VirtualLauncher.appAreaRect() ?: return null
        val result = java.util.concurrent.ArrayBlockingQueue<Int>(1)

        fun measure(frame: Bitmap): Int {
            var black = 0
            for (row in 0 until GRID) {
                for (column in 0 until GRID) {
                    val x = (area.left + area.width() * (column + 0.5f) / GRID).toInt().coerceIn(0, frame.width - 1)
                    val y = (area.top + area.height() * (row + 0.5f) / GRID).toInt().coerceIn(0, frame.height - 1)
                    val c = frame.getPixel(x, y)
                    if (maxOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF) < 12) black++
                }
            }
            return black * 100 / (GRID * GRID)
        }
        val asked = VirtualLauncher.requestCarFrame { frame -> result.offer(frame?.let { runCatching { measure(it) }.getOrNull() } ?: -1) }
        if (!asked) return null
        return result.poll(2, java.util.concurrent.TimeUnit.SECONDS)?.takeIf { it >= 0 }
    }

    private val displayLine = Regex("""^\s*Display #(\d+) \(activities""")
    private val historyLine = Regex("""^\s*\* Hist\s+#\d+: ActivityRecord\{\w+ u\d+ ([^/\s]+)/(\S+) t(\d+)""")
    private val boundsLine = Regex("""^\s+bounds=Rect\((-?\d+), (-?\d+) - (-?\d+), (-?\d+)\)""")
    private val maxBounds = Regex("""mMaxBounds=Rect\((-?\d+), (-?\d+) - (-?\d+), (-?\d+)\)""")
    private val orientationWord = Regex("""CurrentConfiguration=\{.*? (port|land) """)
    private val requestedLine = Regex("""\brequestedOrientation=SCREEN_ORIENTATION_(\w+)""")
    private val reasonLine = Regex("""letterboxReason=(\w+)""")

    /** The top activity of every task [pkg] has, on any display (`dumpsys activity activities`). */
    fun screensOf(
        pkg: String,
        dump: String,
    ): List<Screen> {
        val found = ArrayList<Screen>()
        var display = -1
        var current: Screen? = null

        fun close() {
            current?.let { s -> if (found.none { it.display == s.display && it.task == s.task }) found += s }
            current = null
        }
        for (line in dump.lineSequence()) {
            displayLine.find(line)?.let {
                close()
                display = it.groupValues[1].toInt()
            }
            val history = historyLine.find(line)
            if (history != null) {
                close()
                val (owner, activity, task) = history.destructured
                if (owner == pkg) current = Screen(display, activity.substringAfterLast('.'), task, null, null, null, null, null)
                continue
            }
            val screen = current ?: continue
            if (line.trimStart().startsWith("* Task")) {
                close()
                continue
            }
            current =
                screen.copy(
                    bounds = screen.bounds ?: boundsLine.find(line)?.let(::rect),
                    full = screen.full ?: maxBounds.find(line)?.let(::rect),
                    orientation = screen.orientation ?: orientationWord.find(line)?.groupValues?.get(1),
                    requested = screen.requested ?: requestedLine.find(line)?.groupValues?.get(1),
                    letterbox = screen.letterbox ?: reasonLine.find(line)?.groupValues?.get(1),
                )
        }
        close()
        return found
    }

    private fun rect(m: MatchResult) =
        m.groupValues
            .drop(1)
            .map { it.toInt() }
            .let { PixelBounds(it[0], it[1], it[2], it[3]) }

    private val windowLine = Regex("""^\s*Window #\d+ Window\{\w+ u\d+ ([^/\s}]+)""")
    private val secureFlag = Regex("""\bfl=[^}]*\bSECURE\b""")

    /** Whether a window of [pkg] has FLAG_SECURE (`dumpsys window windows`): Android then leaves it out of the car picture. */
    fun forbidsCapture(
        pkg: String,
        dump: String,
    ): Boolean {
        var own = false
        for (line in dump.lineSequence()) {
            windowLine.find(line)?.let { own = it.groupValues[1] == pkg }
            if (own && secureFlag.containsMatchIn(line)) return true
        }
        return false
    }

    private const val FIRST_MS = 5_000L
    private const val SECOND_MS = 20_000L
    private const val GRID = 24
}
