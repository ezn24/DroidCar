package io.github.ezn24.droidcar.iccoa

import io.github.ezn24.droidcar.carlife.ProtoReader
import io.github.ezn24.droidcar.carlife.ProtoWriter

/**
 * "App fullscreen" projection (work mode 4). The GAC AION i60 takes nothing else: in the normal mode it said the phone does
 * not support integrated desktop casting and never showed the picture. In this mode the car asks for an app list, puts the
 * apps into its own menu and shows the video only after the driver tapped one and the phone confirmed it. We offer one app,
 * our launcher. Message numbers and the order are facts from AionLink Open's drives in that car (2026-11-02, GPL-3.0, no
 * code copied). (unverified on a car by DroidCar)
 */
internal object IccoaFullscreen {
    const val MODE_NORMAL = 1L
    const val MODE_APP_FULLSCREEN = 4L

    /** Work modes offered in the sign-in: normal, mirror window, launcher window; app fullscreen only where needed. */
    const val DEFAULT_MODES = 769
    const val FULLSCREEN_MODES = 769 or 4

    private const val CONTROL = 1
    private const val CATEGORY_ACK = 7
    private const val FORMAT_RAW = 0
    private const val FORMAT_PB = 1
    private const val TYPE_REQUEST = 1
    private const val TYPE_RESPONSE = 2
    private const val TYPE_SEND_SYNC = 3

    private const val APP_LIST_REQUEST = 26
    private const val APP_DETAIL_REQUEST = 28
    private const val INVOKE_APP = 30
    private const val APP_STATE_CHANGED = 31

    /** The car always asks for the details of id 1 and takes them as the product's name and icon. */
    private const val PRODUCT_ID = 1
    private const val APP_ID = 2
    private const val LABEL = "DroidCar"
    private const val CATEGORY_MEDIA = 1

    private const val INVOKE_START = 0L
    private const val INVOKE_RESUME = 3L
    private const val INVOKE_UPDATE = 4L

    /** A frame to send; [sequence] null = the next one of ours, otherwise the car's own number is answered. */
    class Reply(
        val category: Int,
        val method: Int,
        val type: Int,
        val format: Int,
        val body: ByteArray,
        val sequence: Int?,
    )

    /** Whether the car's configuration (method 25, field 18) rules the normal mode out and offers this one. */
    fun needed(config: ByteArray): Boolean {
        val modes = IccoaControl.Fields(config).number(18, -1)
        return modes > 0 && modes and MODE_NORMAL == 0L && modes and MODE_APP_FULLSCREEN != 0L
    }

    /** What the car's [frame] with the decrypted [body] is answered with, in order. */
    fun replies(
        frame: IccoaControl.Frame,
        body: ByteArray,
        packageName: String,
        icon: () -> ByteArray,
    ): List<Reply> =
        buildList {
            if (frame.type == TYPE_SEND_SYNC) {
                add(Reply(CATEGORY_ACK, 0, TYPE_RESPONSE, FORMAT_RAW, ByteArray(0), frame.sequence))
            }
            if (frame.category != CONTROL) return@buildList
            when (frame.method) {
                APP_LIST_REQUEST ->
                    if (frame.type == TYPE_REQUEST) {
                        add(Reply(CONTROL, APP_LIST_REQUEST + 1, TYPE_RESPONSE, FORMAT_PB, appList(), frame.sequence))
                    }
                APP_DETAIL_REQUEST ->
                    if (frame.type == TYPE_REQUEST) {
                        add(
                            Reply(
                                CONTROL,
                                APP_DETAIL_REQUEST + 1,
                                TYPE_RESPONSE,
                                FORMAT_PB,
                                appDetails(packageName, icon()),
                                frame.sequence,
                            ),
                        )
                    }
                // The car accepts the state only as SEND_SYNC, and closed the session on one it had not asked for
                INVOKE_APP ->
                    appState(body)?.let { add(Reply(CONTROL, APP_STATE_CHANGED, TYPE_SEND_SYNC, FORMAT_PB, it, null)) }
            }
        }

    /** The total must equal the number of entries or the car drops the list. */
    private fun appList(): ByteArray =
        ProtoWriter()
            .int32(1, 1)
            .message(2, ProtoWriter().int32(1, APP_ID).string(2, LABEL).int32(3, CATEGORY_MEDIA))
            .toByteArray()

    private fun appDetails(
        packageName: String,
        icon: ByteArray,
    ): ByteArray {
        val ids = listOf(APP_ID, PRODUCT_ID)
        val list = ProtoWriter().int32(1, ids.size)
        for (id in ids) {
            list.message(
                2,
                ProtoWriter()
                    .int32(1, id)
                    .string(2, LABEL)
                    .int32(3, CATEGORY_MEDIA)
                    .string(4, packageName)
                    .bytes(5, icon),
            )
        }
        return list.toByteArray()
    }

    /**
     * InvokeApp {id 1, invocation 3, displayMode 4} -> AppStateChanged {id 1, isNeedShow 2, displayMode 3, state 4}.
     * Invocation and state share 0 start, 1 stop, 2 pause, 3 resume; 4 only changes the display mode of a shown app. An
     * empty message is a valid start of app 0.
     */
    private fun appState(invoke: ByteArray): ByteArray? {
        val fields = runCatching { ProtoReader(invoke) }.getOrNull() ?: return null
        val invocation = fields.long(3)
        if (invocation !in INVOKE_START..INVOKE_UPDATE) return null
        val show = invocation == INVOKE_START || invocation == INVOKE_RESUME || invocation == INVOKE_UPDATE
        return ProtoWriter()
            .int64(1, fields.long(1))
            .bool(2, show)
            .int64(3, fields.long(4))
            .int64(4, if (invocation == INVOKE_UPDATE) INVOKE_RESUME else invocation)
            .toByteArray()
    }
}
