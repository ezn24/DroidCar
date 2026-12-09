package io.github.ezn24.droidcar.bt.capture

import android.content.Context
import android.net.Uri
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.bt.BtSessionGate
import io.github.ezn24.droidcar.bt.TargetDevicePrefs
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.shizuku.Shell
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Puts the Bluetooth steps of a CarPlay attempt that failed into DroidCar's log (`BT-CAP:`). On by default.
 *
 * Source 1, always, in a second or two: `dumpsys bluetooth_manager`, which has a connection history ([BluetoothHistory]) and the
 * last HCI packets in short form ([HciSummary]). Both end with the Bluetooth process, so they are also read before DroidCar
 * restarts Bluetooth.
 * Source 2, only when asked and only when the HCI log of the developer options is on: that log, out of a system report which
 * is made, read and deleted on the phone. It adds which services the car asked for. An unrooted shell cannot switch it on.
 *
 * Reading blocks: not for the main thread.
 */
object BluetoothCapture {
    private const val PROPERTY = "persist.bluetooth.btsnooplogmode"
    private const val PREFS = "bt_capture"
    private const val KEY_AUTO = "history_after_failure"

    /** A bug report takes one to three minutes, more on a full phone. */
    private const val REPORT_MILLIS = 9 * 60_000L

    /** For the last packets of a link that just ended. */
    private const val SETTLE_MILLIS = 1_500L
    private const val DUMP_MILLIS = 20_000L

    /** Copying a log must not wait long. */
    private const val COPY_MILLIS = 5_000L
    private const val LOOK_MILLIS = 30_000L
    private const val BRIEF_MILLIS = 2 * 60_000L
    private const val KEEP_MILLIS = 30 * 60_000L

    private const val FILE = "bt_capture.txt"
    private const val MAX_TEXT = 200_000
    private const val OTHERS = 30
    private const val LEAD_MILLIS = 60_000L
    private const val DAY_MILLIS = 24 * 3_600_000L
    private val SECTIONS =
        listOf("shim::btm", "shim::acl", "shim::l2cap", "is_locally_initiated", "BTSNOOP_LOG_SUMMARY", "BluetoothRemoteDevices --")
    private const val SEEN_MAX = 2_000

    enum class Result { OK, NO_SHIZUKU, NO_REPORT, NO_CAPTURE, NOTHING_SEEN }

    /** A CarPlay attempt without a picture yet. */
    @Volatile
    private var attempt = false

    /** The car that connected over Bluetooth last. */
    @Volatile
    private var car: String? = null
    private val waiting =
        java.util.concurrent.atomic
            .AtomicBoolean(false)
    private val looking =
        java.util.concurrent.atomic
            .AtomicBoolean(false)
    private val reading = Any()

    /** Lines already in the log. */
    private val seen = HashSet<String>()
    private val busy =
        java.util.concurrent.atomic
            .AtomicBoolean(false)

    /** How the last reading in this process ended; null = none yet. */
    @Volatile
    var lastResult: Result? = null
        private set

    @Volatile
    private var app: Context? = null
    private var kept: StringBuilder? = null

    /** The capture's own log: what the last readings found. It survives a restart of the app. */
    fun text(context: Context): String {
        app = context.applicationContext
        return synchronized(this) { own().toString() }
    }

    fun clear(context: Context) {
        app = context.applicationContext
        synchronized(this) { own().setLength(0) }
        lastResult = null
        save()
    }

    private fun own(): StringBuilder =
        kept ?: StringBuilder(runCatching { app?.let { java.io.File(it.filesDir, FILE).readText() } }.getOrNull().orEmpty())
            .also { if (app != null) kept = it }

    private fun save() {
        val dir = app?.filesDir ?: return
        val text = synchronized(this) { own().toString() }
        runCatching { java.io.File(dir, FILE).writeText(text) }
    }

    val isBusy: Boolean get() = busy.get()

    /** A CarPlay attempt began. */
    fun onStarted() {
        // A car that connected just before started it
        if (!attempt) since = stamp(System.currentTimeMillis() - LEAD_MILLIS)
        attempt = true
        wantedUntil = Long.MAX_VALUE
    }

    /** Until then a copied log gets the steps of the last attempt, however it went. */
    @Volatile
    private var wantedUntil = 0L

    @Volatile
    private var pictureAt = 0L

    private fun uptime() = android.os.SystemClock.elapsedRealtime()

    /** Where the running attempt begins in the history. */
    @Volatile
    private var since: String? = null

    private fun stamp(millis: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(millis))

    /** [address] just connected over Bluetooth. A car that then does nothing gives no sign of failure: look once anyway. */
    fun onCarLinked(
        context: Context,
        address: String,
    ) {
        car = address
        if (attempt) readSoon(context, LOOK_MILLIS, looking)
    }

    /** CarPlay shows a picture. */
    fun onConnected() {
        attempt = false
        pictureAt = uptime()
    }

    /** The car hung up or left. Several at once are read once. */
    fun onSetback(context: Context) {
        if (attempt) readSoon(context, SETTLE_MILLIS, waiting)
    }

    private fun readSoon(
        context: Context,
        delayMillis: Long,
        pending: java.util.concurrent.atomic.AtomicBoolean,
    ) {
        if (!isOn(context) || !pending.compareAndSet(false, true)) return
        val app = context.applicationContext
        io.github.ezn24.droidcar.util.Bg.run("bt-history") {
            Thread.sleep(delayMillis)
            pending.set(false)
            readHistory(app, asked = false)
        }
    }

    /** Also for a session that got a picture and lost it again soon. */
    fun onEnded(context: Context) {
        val brief = pictureAt != 0L && uptime() - pictureAt < BRIEF_MILLIS
        if (attempt || brief) readSoon(context, SETTLE_MILLIS, waiting)
        if (attempt || pictureAt != 0L) wantedUntil = uptime() + KEEP_MILLIS
        attempt = false
        pictureAt = 0L
    }

    /** The log is about to be copied or exported: nothing may have failed visibly, so the steps are brought up to date here. */
    fun beforeCopy(context: Context) {
        if (since == null || uptime() > wantedUntil || !isOn(context)) return
        readHistory(context.applicationContext, asked = false, COPY_MILLIS)
    }

    /** The history goes with the Bluetooth process. Blocks for a second or two. */
    fun beforeRestart(context: Context) {
        if (attempt && isOn(context)) readHistory(context.applicationContext, asked = false)
    }

    /** Runs [job] in the background, one at a time. */
    fun start(
        context: Context,
        job: () -> Result,
    ): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        app = context.applicationContext
        io.github.ezn24.droidcar.util.Bg.run("bt-capture") {
            var result = Result.NO_REPORT
            try {
                result = job()
            } finally {
                save()
                lastResult = result
                busy.set(false)
            }
        }
        return true
    }

    /** Are failed attempts read by themselves? */
    fun isOn(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setOn(
        context: Context,
        on: Boolean,
    ) = prefs(context).edit().putBoolean(KEY_AUTO, on).apply()

    /** Returns how many lines the history has; only new ones are written. [asked] = by the user, who gets an answer in any case. */
    private fun readHistory(
        context: Context,
        asked: Boolean,
        limitMillis: Long = DUMP_MILLIS,
    ): Int =
        synchronized(reading) {
            app = context
            val dump = Shell.exec("dumpsys bluetooth_manager", limitMillis).output
            val peer = peer(context)
            var lines = BluetoothHistory.lines(dump, peer, if (asked) stamp(System.currentTimeMillis() - DAY_MILLIS) else since)
            if (asked) {
                log(
                    "Android's Bluetooth history: ${lines.size} lines about the car in the last 24 hours, " +
                        "${BluetoothHistory.initiatorLines(lines)} say who opened the link",
                )
                // Which histories this phone has: the makers' differ
                log("sections: " + SECTIONS.filter { it in dump }.joinToString().ifEmpty { "none known" })
                if (lines.isEmpty() && peer != null) {
                    // Tells a car that never connected from a history this phone does not have
                    lines = BluetoothHistory.lines(dump, null).takeLast(OTHERS)
                    log(if (lines.isEmpty()) "none about any device either" else "the last ones about other devices:")
                }
            }
            val fresh = if (asked) lines else lines.filter { it !in seen }
            if (seen.size > SEEN_MAX) seen.clear()
            seen += lines
            fresh.forEach { log(it) }
            lines.size + readSummary(dump, peer, asked)
        }

    /** The last HCI packets, which the same dump carries: channel by channel, who opened and who closed. */
    private fun readSummary(
        dump: String,
        peer: String?,
        asked: Boolean,
    ): Int {
        val capture = HciCapture(peer)
        val now = System.currentTimeMillis()
        val zone =
            java.util.TimeZone
                .getDefault()
                .getOffset(now)
                .toLong()
        val input = HciSummary.find(dump, now, zone)
        if (input == null || !capture.read(input)) {
            if (asked) log("no short HCI record in it")
            return 0
        }
        val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
        if (asked) {
            log(
                "short HCI record: ${capture.packets} packets from ${clock.format(Date(capture.firstMillis))} " +
                    "to ${clock.format(Date(capture.lastMillis))}, ${capture.lines.size} steps with the car",
            )
        }
        if (asked || (capture.dataPackets == 0 && seen.add("no data"))) {
            log("short HCI record: ${capture.dataPackets} of ${capture.packets} packets are data")
        }
        val from = since
        val steps = capture.lines.map { "HCI ${clock.format(Date(it.epochMillis))} ${it.text}" }
        val fresh = if (asked) steps else steps.filter { it !in seen && (from == null || it.substring(4) >= from) }
        seen += steps
        fresh.forEach { log(it) }
        return steps.size
    }

    /** The history, and the HCI log if the user switched it on in the developer options. */
    fun analyse(context: Context): Result {
        val service = CarInputClient.awaitReady(context) ?: return Result.NO_SHIZUKU
        val history = readHistory(context.applicationContext, asked = true)
        if (Shell.exec("getprop $PROPERTY").output.trim() != "full") return if (history > 0) Result.OK else Result.NOTHING_SEEN
        log("the HCI log is on: making a system report, this takes a few minutes")
        val made = Shell.exec("bugreportz", REPORT_MILLIS).output
        val path =
            made
                .lineSequence()
                .firstOrNull { it.startsWith("OK:") }
                ?.removePrefix("OK:")
                ?.trim()
        if (path == null) {
            log("no system report: ${made.takeLast(120).ifBlank { "no answer" }}")
            return Result.NO_REPORT
        }
        try {
            val file = runCatching { service.openBluetoothReport(path) }.getOrNull()
            if (file == null) {
                log("the system report could not be opened")
                return Result.NO_REPORT
            }
            return android.os.ParcelFileDescriptor
                .AutoCloseInputStream(file)
                .use { zip(context, it) }
        } finally {
            runCatching { service.deleteBluetoothReport(path) }
        }
    }

    /** A report made by hand (zip) or a bare btsnoop file. */
    fun analyse(
        context: Context,
        uri: Uri,
    ): Result =
        runCatching {
            val zipped =
                context.contentResolver.openInputStream(uri)?.use { it.read() == 'P'.code && it.read() == 'K'.code } ?: false
            context.contentResolver.openInputStream(uri)?.use { if (zipped) zip(context, it) else report(context, listOf(it)) }
        }.onFailure { log("the file could not be read: ${it.message}") }.getOrNull() ?: Result.NO_REPORT

    private fun zip(
        context: Context,
        input: InputStream,
    ): Result {
        val found = ArrayList<HciCapture>()
        val only = peer(context)
        val related = ArrayList<String>()
        readZip(input, nested = false, onOther = { if (related.size < 20 && RELATED.containsMatchIn(it)) related += it }) { entry ->
            HciCapture(only).also { if (it.read(entry)) found += it }
        }
        // Makers may name or place it differently
        if (found.isEmpty()) log("Bluetooth files in the report: ${related.joinToString().ifEmpty { "none" }}")
        return write(found)
    }

    private val RELATED = Regex("(?i)bluetooth|snoo[pz]|/bt/|hci")

    /** Also used by the tests: calls [onLog] for each Bluetooth log in the report. */
    internal fun readZip(
        input: InputStream,
        nested: Boolean,
        onOther: (String) -> Unit = {},
        onLog: (InputStream) -> Unit,
    ) {
        val zip = ZipInputStream(input.buffered())
        while (true) {
            val entry = zip.nextEntry ?: return
            val name = entry.name.substringAfterLast('/')
            if ((name.contains("btsnoop_hci") || name.contains("btsnooz_hci")) && !name.endsWith(".zip")) {
                onLog(Unclosed(zip))
            } else if (!nested && name.endsWith(".zip")) {
                // Some makers pack the report once more
                readZip(Unclosed(zip), nested = true, onOther, onLog)
            } else {
                onOther(entry.name)
            }
        }
    }

    /** The reader of one entry must not close the archive. */
    private class Unclosed(
        private val zip: ZipInputStream,
    ) : InputStream() {
        override fun read(): Int = zip.read()

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = zip.read(b, off, len)
    }

    private fun report(
        context: Context,
        inputs: List<InputStream>,
    ): Result {
        val only = peer(context)
        return write(inputs.mapNotNull { input -> HciCapture(only).takeIf { it.read(input) } })
    }

    private fun peer(context: Context): String? = TargetDevicePrefs.get(context)?.address ?: car ?: BtSessionGate.lastPeerAddress

    private fun write(captures: List<HciCapture>): Result {
        if (captures.isEmpty()) {
            log("there is no Bluetooth record in it")
            return Result.NO_CAPTURE
        }
        val lines = captures.flatMap { it.lines }.sortedBy { it.epochMillis }
        val omitted = captures.sumOf { it.omitted }
        val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
        val filled = captures.filter { it.packets > 0 }
        log(
            "read ${captures.sumOf { it.packets }} Bluetooth packets" +
                if (filled.isEmpty()) {
                    ""
                } else {
                    " from ${clock.format(Date(filled.minOf { it.firstMillis }))} to ${clock.format(Date(filled.maxOf { it.lastMillis }))}"
                },
        )
        if (lines.isEmpty()) log("none of them is a connection with the car")
        if (omitted > 0) log("$omitted older lines left out")
        for (line in lines) log("${clock.format(Date(line.epochMillis))} ${line.text}")
        return if (lines.isEmpty()) Result.NOTHING_SEEN else Result.OK
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun log(text: String) {
        SessionController.appendLog("BT-CAP: $text")
        val line = "[${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}] $text\n"
        synchronized(this) {
            val own = own()
            own.append(line)
            if (own.length > MAX_TEXT) own.delete(0, own.indexOf("\n", own.length - MAX_TEXT) + 1)
        }
        if (!isBusy) save()
    }
}
