package io.github.ezn24.droidcar.launcher.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.assist.AssistantMode
import io.github.ezn24.droidcar.bt.AutoConnectPrefs
import io.github.ezn24.droidcar.input.TouchRouter
import io.github.ezn24.droidcar.launcher.AppIcons
import io.github.ezn24.droidcar.launcher.AssistiveDot
import io.github.ezn24.droidcar.launcher.ChatMode
import io.github.ezn24.droidcar.launcher.DockPrefs
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.ui.UiStrings

/**
 * Car "Dock" panel, iOS-like (2026-11-29): width, scrim and blur (all live) as slider rows.
 */
class DockPanelFragment : SettingsPanelFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val (scroll, page) = Ios.page(ctx)
        Ios.largeTitle(page, SettingsMenus.titleOf(SettingsMenus.DOCK))
        val size = Ios.group(page)
        val sides = arrayOf(getString(R.string.dock_status_left), getString(R.string.dock_status_right))
        val side = Ios.valueAccessory(ctx, sides[if (DockPrefs.rightHandDrive(ctx)) 1 else 0])
        Ios.row(size, getString(R.string.dock_right), icon = R.drawable.ic_menu_dock, tile = R.color.ios_indigo, accessory = side) {
            androidx.appcompat.app.AlertDialog
                .Builder(ctx, R.style.DroidCarAppPicker)
                .setTitle(R.string.dock_right)
                .setSingleChoiceItems(sides, if (DockPrefs.rightHandDrive(ctx)) 1 else 0) { dialog, i ->
                    dialog.dismiss()
                    side.text = sides[i]
                    DockPrefs.setRightHandDrive(ctx, i == 1)
                }.show()
        }
        // Bar width (50%-100%, step 5): the dock display is sized from it, so a running session rebuilds its car screen (VirtualLauncher.requestRelayout)
        Ios.sliderRow(
            size,
            getString(R.string.ui_101),
            steps = (DockPrefs.WIDTH_MAX - DockPrefs.WIDTH_MIN) / DockPrefs.WIDTH_STEP,
            progress = (DockPrefs.widthPercent(ctx) - DockPrefs.WIDTH_MIN) / DockPrefs.WIDTH_STEP,
            format = { "${DockPrefs.WIDTH_MIN + it * DockPrefs.WIDTH_STEP}%" },
            onStop = {
                val percent = DockPrefs.WIDTH_MIN + it * DockPrefs.WIDTH_STEP
                DockPrefs.setWidthPercent(ctx, percent)
                hostToast(UiStrings.format(R.string.dock_scale_saved, percent))
            },
        )
        Ios.footer(page, getString(R.string.ui_102))
        val look = Ios.group(page)
        Ios.sliderRow(look, getString(R.string.ui_099), 100, DockPrefs.scrimOpacity(ctx), { "$it%" }, onChange = {
            DockPrefs.setScrimOpacity(ctx, it)
        })
        // The blur is the wallpaper page's frosted glass (same setting), only there since 2026-12-10
        Ios.footer(page, getString(R.string.ui_098))
        return scroll
    }

    override fun onViewCreated(view: View) = Unit
}

/**
 * Car "Display" panel, iOS-like (2026-11-29): grouped sections (general, dashboard, picture, connection, advanced)
 * with switches, value rows, a segmented control and sliders, instead of the old On / Off segment pairs.
 */
class DisplayPanelFragment : SettingsPanelFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val (scroll, page) = Ios.page(ctx)
        Ios.largeTitle(page, SettingsMenus.titleOf(SettingsMenus.DISPLAY))

        // ---- General ----
        Ios.header(page, getString(R.string.sp_sec_general))
        val general = Ios.group(page)
        val languageTags = listOf("", "zh-Hant", "zh-Hans", "en")
        val languageNames = arrayOf(getString(R.string.follow_system), "繁體中文", "简体中文", "English")
        val currentLanguage =
            languageTags
                .indexOf(
                    io.github.ezn24.droidcar.ui.AppLanguage
                        .current(ctx),
                ).coerceAtLeast(0)
        Ios.row(
            general,
            getString(R.string.language),
            icon = R.drawable.ic_language,
            tile = R.color.ios_blue,
            accessory = Ios.valueAccessory(ctx, languageNames[currentLanguage]),
        ) {
            choose(getString(R.string.language), languageNames, currentLanguage) { index ->
                if (index != currentLanguage) {
                    io.github.ezn24.droidcar.ui.AppLanguage
                        .set(ctx, languageTags[index])
                }
            }
        }

        // ---- Dashboard ----
        Ios.header(page, getString(R.string.sp_sec_dashboard))
        val dash = Ios.group(page)
        val layoutKeys =
            listOf(io.github.ezn24.droidcar.render.DashLayout.PREF_SIDE, io.github.ezn24.droidcar.render.DashLayout.PREF_DOCK_BOTTOM)
        val layoutNames = arrayOf(getString(R.string.dash_layout_side), getString(R.string.dash_layout_dock_bottom))
        val layoutValue = Ios.valueAccessory(ctx, layoutNames[layoutKeys.indexOf(DisplayPrefs.dashboardLayout(ctx)).coerceAtLeast(0)])
        Ios.row(
            dash,
            getString(R.string.dash_layout),
            icon = R.drawable.ic_dock_dashboard,
            tile = R.color.ios_indigo,
            accessory = layoutValue,
        ) {
            choose(
                getString(R.string.dash_layout),
                layoutNames,
                layoutKeys.indexOf(DisplayPrefs.dashboardLayout(ctx)).coerceAtLeast(0),
            ) { index ->
                DisplayPrefs.setDashboardLayout(ctx, layoutKeys[index])
                layoutValue.text = layoutNames[index]
            }
        }
        val ratios = DisplayPrefs.shareLabels(getString(R.string.car_ui_scale_auto)).toTypedArray()
        val ratioValue = Ios.valueAccessory(ctx, ratios[DisplayPrefs.mapShares.indexOf(DisplayPrefs.mapShare(ctx))])
        Ios.row(
            dash,
            getString(R.string.dashboard_ratio),
            icon = R.drawable.ic_dock_dashboard,
            tile = R.color.ios_indigo,
            accessory = ratioValue,
        ) {
            choose(getString(R.string.dashboard_ratio), ratios, DisplayPrefs.mapShares.indexOf(DisplayPrefs.mapShare(ctx))) { i ->
                DisplayPrefs.setMapShare(ctx, DisplayPrefs.mapShares[i])
                ratioValue.text = ratios[i]
            }
        }
        Ios.switchRow(
            dash,
            getString(R.string.swap_dashboard_panes),
            ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("dashboardPanesSwapped", false),
            icon = R.drawable.ic_swap,
            tile = R.color.ios_indigo,
        ) { VirtualLauncher.setDashboardPanesSwapped(ctx, it) }
        Ios.switchRow(dash, getString(R.string.chat_mode), ChatMode.enabled(ctx), icon = R.drawable.ic_chat, tile = R.color.ios_green) {
            ChatMode.setEnabled(ctx, it)
        }
        val notifValue = Ios.valueAccessory(ctx, notificationAppsText())
        Ios.row(dash, getString(R.string.notif_apps), icon = R.drawable.ic_bell, tile = R.color.ios_red, accessory = notifValue) {
            io.github.ezn24.droidcar.util.Bg.run("notif-apps-scan") {
                val apps =
                    VirtualLauncher
                        .cachedApps(ctx.applicationContext)
                        .distinctBy { it.component.packageName }
                        .sortedBy { it.label.lowercase() }
                notifValue.post {
                    if (!isAdded) return@post
                    showNotificationAppsPicker(apps) { notifValue.text = notificationAppsText() }
                }
            }
        }
        Ios.segmentedRow(
            dash,
            getString(R.string.show_assist_overlay),
            listOf(getString(R.string.banner_off), getString(R.string.assist_glow), getString(R.string.assist_native)),
            DisplayPrefs.assistMode(ctx).ordinal,
        ) { DisplayPrefs.setAssistMode(ctx, AssistantMode.entries[it]) }
        Ios.sliderRow(
            dash,
            getString(R.string.assistive_dot_size),
            AssistiveDot.SIZE_MAX - AssistiveDot.SIZE_MIN,
            AssistiveDot.sizePercent(ctx) - AssistiveDot.SIZE_MIN,
            { "${it + AssistiveDot.SIZE_MIN}%" },
            onChange = { AssistiveDot.setSizePercent(ctx, it + AssistiveDot.SIZE_MIN) },
        )
        Ios.footer(page, getString(R.string.dash_layout_note) + "\n" + getString(R.string.chat_mode_note))

        Ios.header(page, getString(R.string.covered_title))
        val safetyGroup = Ios.group(page)
        val safety = DisplayPrefs.safety(ctx)
        Ios.segmentedRow(
            safetyGroup,
            getString(R.string.safety_fit),
            listOf(getString(R.string.car_ui_scale_auto), getString(R.string.safety_manual), getString(R.string.banner_off)),
            safety.mode.ordinal,
        ) { DisplayPrefs.safetyMode(ctx, it) }
        if (safety.mode == io.github.ezn24.droidcar.launcher.SafetyMode.MANUAL) {
            val labels =
                listOf(
                    R.string.covered_top,
                    R.string.covered_bottom,
                    R.string.covered_left,
                    R.string.covered_right,
                    R.string.corner_tl,
                    R.string.corner_tr,
                    R.string.corner_bl,
                    R.string.corner_br,
                    R.string.covered_left_bottom,
                    R.string.covered_right_bottom,
                )
            // Sliders preview on this screen; the Apply row saves them and rebuilds the car screen once
            val pending = DisplayPrefs.manualValues(ctx).toMutableList()
            val bars = arrayOfNulls<android.widget.SeekBar>(labels.size)
            DisplayPrefs.safetySliderOrder.forEach { i ->
                val key = DisplayPrefs.safetyKeys[i]
                bars[i] =
                    Ios.sliderRow(
                        safetyGroup,
                        getString(labels[i]),
                        DisplayPrefs.maxMargin(key),
                        pending[i],
                        { "$it%" },
                        onChange = {
                            // A straight side's bottom end follows its top end
                            DisplayPrefs.linkedBottom(i)?.let { b ->
                                if (pending[b] == pending[i]) {
                                    pending[b] = it
                                    bars[b]?.progress = it
                                }
                            }
                            pending[i] = it
                            io.github.ezn24.droidcar.launcher.VirtualLauncher
                                .previewSafety(ctx, DisplayPrefs.manualSafety(pending))
                        },
                    )
            }
            Ios.row(safetyGroup, getString(R.string.safety_apply), titleColor = R.color.ios_blue) {
                DisplayPrefs.applySafety(ctx, pending.toList())
            }
        }
        Ios.footer(page, getString(R.string.covered_note))
        // ---- Picture and encoding ----
        Ios.header(page, getString(R.string.sp_sec_video))
        val video = Ios.group(page)
        Ios.sliderRow(
            video,
            getString(R.string.ui_092),
            (DisplayPrefs.SCALE_MAX - DisplayPrefs.SCALE_MIN) / DisplayPrefs.SCALE_STEP,
            (DisplayPrefs.scalePercent(ctx) - DisplayPrefs.SCALE_MIN) / DisplayPrefs.SCALE_STEP,
            { "${DisplayPrefs.SCALE_MIN + it * DisplayPrefs.SCALE_STEP}%" },
            onStop = {
                val percent = DisplayPrefs.SCALE_MIN + it * DisplayPrefs.SCALE_STEP
                DisplayPrefs.setScalePercent(ctx, percent)
                hostToast(UiStrings.format(R.string.resolution_saved, percent))
            },
        )
        Ios.segmentedRow(video, getString(R.string.ui_094), listOf("30 fps", "60 fps"), if (DisplayPrefs.fps(ctx) < 60) 0 else 1) { index ->
            val fps = if (index == 0) 30 else 60
            DisplayPrefs.setFps(ctx, fps)
            VirtualLauncher.setStreamFps(fps)
            hostToast(UiStrings.format(R.string.frame_rate_saved, fps))
        }
        Ios.switchRow(video, getString(R.string.clarity_first), DisplayPrefs.clarityFirst(ctx)) { DisplayPrefs.setClarityFirst(ctx, it) }
        Ios.switchRow(video, getString(R.string.hevc_video), DisplayPrefs.hevc(ctx)) { DisplayPrefs.setHevc(ctx, it) }
        val throttleText: (Int) -> String = { ms -> if (ms <= 0) UiStrings.text(R.string.touch_off) else "${ms}ms" }
        TouchRouter.moveThrottleMs = DisplayPrefs.moveThrottleMs(ctx).toLong()
        Ios.sliderRow(
            video,
            getString(R.string.ui_096),
            DisplayPrefs.MOVE_THROTTLE_MAX / 8,
            DisplayPrefs.moveThrottleMs(ctx) / 8,
            { throttleText(it * 8) },
            onChange = {
                DisplayPrefs.setMoveThrottleMs(ctx, it * 8)
                TouchRouter.moveThrottleMs = (it * 8).toLong()
            },
        )
        val live = VirtualLauncher.streamFps != null
        Ios.footer(
            page,
            (
                if (live) {
                    UiStrings.text(
                        R.string.ui_137,
                    ) + UiStrings.format(R.string.resolution_active, SessionController.activeScalePercent)
                } else {
                    getString(R.string.ui_093)
                }
            ) +
                "\n" + getString(R.string.ui_095) + "\n" + getString(R.string.ui_097),
        )

        // ---- Connection and power ----
        Ios.header(page, getString(R.string.sp_sec_connection))
        val conn = Ios.group(page)
        Ios.switchRow(
            conn,
            getString(R.string.ui_088),
            AutoConnectPrefs.enabled(ctx),
            icon = R.drawable.ic_bluetooth,
            tile = R.color.ios_blue,
        ) {
            AutoConnectPrefs.setEnabled(ctx, it)
            hostToast(UiStrings.text(if (it) R.string.ui_133 else R.string.ui_134))
        }
        Ios.switchRow(
            conn,
            getString(R.string.ui_084),
            DisplayPrefs.screenOffOnConnect(ctx),
            icon = R.drawable.ic_power,
            tile = R.color.ios_gray,
        ) {
            DisplayPrefs.setScreenOffOnConnect(ctx, it)
            // Operable on the car screen: applied at once, no need to wait for the next connection
            SessionController.applyScreenOffPreference(it)
            hostToast(UiStrings.text(if (it) R.string.ui_131 else R.string.ui_132))
        }
        Ios.switchRow(
            conn,
            getString(R.string.mute_phone_audio),
            DisplayPrefs.mutePhoneAudio(ctx),
            icon = R.drawable.ic_volume_off_small,
            tile = R.color.ios_orange,
        ) {
            DisplayPrefs.setMutePhoneAudio(ctx, it)
        }
        Ios.switchRow(
            conn,
            getString(R.string.split_phone_audio),
            DisplayPrefs.splitPhoneAudio(ctx),
            icon = R.drawable.ic_volume_off_small,
            tile = R.color.ios_orange,
        ) {
            DisplayPrefs.setSplitPhoneAudio(ctx, it)
        }
        Ios.switchRow(
            conn,
            getString(R.string.car_notification_sounds),
            DisplayPrefs.carNotificationSounds(ctx),
            icon = R.drawable.ic_bell,
            tile = R.color.ios_red,
        ) {
            DisplayPrefs.setCarNotificationSounds(ctx, it)
        }
        Ios.footer(page, getString(R.string.ui_087))

        // ---- Advanced ----
        Ios.header(page, getString(R.string.sp_sec_advanced))
        val advanced = Ios.group(page)
        Ios.switchRow(
            advanced,
            getString(R.string.ui_090),
            DisplayPrefs.hidRawLog(ctx),
            icon = R.drawable.ic_terminal,
            tile = R.color.ios_gray,
        ) {
            DisplayPrefs.setHidRawLog(ctx, it)
            hostToast(UiStrings.text(if (it) R.string.ui_135 else R.string.ui_136))
        }
        Ios.footer(page, getString(R.string.ui_091))
        return scroll
    }

    override fun onViewCreated(view: View) = Unit

    private fun notificationAppsText(): String {
        val chosen = DisplayPrefs.notificationApps(requireContext())
        return if (chosen.isEmpty()) getString(R.string.notif_apps_all) else getString(R.string.notif_apps_count, chosen.size)
    }

    /** Single choice in the car's alert style (checkmark rows), closing on pick. */
    private fun choose(
        title: String,
        options: Array<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        androidx.appcompat.app.AlertDialog
            .Builder(requireContext(), R.style.DroidCarAppPicker)
            .setTitle(title)
            .setSingleChoiceItems(options, selected) { dialog, index ->
                dialog.dismiss()
                onPick(index)
            }.show()
    }

    /**
     * Notification-app multi-select: search box + rounded icon list with a checkmark per chosen app; "All apps" =
     * clear the list (no filtering), "Done" saves.
     */
    private fun showNotificationAppsPicker(
        candidates: List<VirtualLauncher.AppEntry>,
        onSaved: () -> Unit,
    ) {
        val ctx = requireContext()
        val body = layoutInflater.inflate(R.layout.dialog_map_picker, null)
        val list = body.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.mapPickerList)
        val search = body.findViewById<android.widget.EditText>(R.id.mapPickerSearch)
        val empty = body.findViewById<View>(R.id.mapPickerEmpty)
        val selected = DisplayPrefs.notificationApps(ctx).toMutableSet()
        val privacy = android.widget.RadioGroup(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        val labels = listOf(R.string.banner_full, R.string.banner_app, R.string.banner_off)
        val current =
            if (!DisplayPrefs.showCarNotifications(ctx)) {
                2
            } else if (DisplayPrefs.hideNotificationText(ctx)) {
                1
            } else {
                0
            }
        labels.forEachIndexed { i, label ->
            val button =
                android.widget.RadioButton(ctx).apply {
                    id = View.generateViewId()
                    setText(label)
                }
            privacy.addView(button, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            if (i == current) privacy.check(button.id)
        }
        (body as android.widget.LinearLayout).addView(privacy, 0)

        fun savePrivacy() {
            val mode = privacy.indexOfChild(privacy.findViewById<View>(privacy.checkedRadioButtonId))
            if (mode in 0..1) DisplayPrefs.setHideNotificationText(ctx, mode == 1)
            DisplayPrefs.setShowCarNotifications(ctx, mode in 0..1)
        }

        // Selected ones first, for easy checking
        val all = candidates.sortedBy { if (it.component.packageName in selected) 0 else 1 }
        var filtered = all

        class Row(
            val root: View,
        ) : androidx.recyclerview.widget.RecyclerView.ViewHolder(root)
        val adapter =
            object : androidx.recyclerview.widget.RecyclerView.Adapter<Row>() {
                override fun getItemCount(): Int = filtered.size

                override fun onCreateViewHolder(
                    parent: ViewGroup,
                    viewType: Int,
                ): Row = Row(layoutInflater.inflate(R.layout.item_map_option, parent, false))

                override fun onBindViewHolder(
                    holder: Row,
                    position: Int,
                ) {
                    val entry = filtered[position]
                    val pkg = entry.component.packageName
                    val mark = holder.root.findViewById<ImageView>(R.id.mapOptionRadio)
                    holder.root.findViewById<TextView>(R.id.mapOptionName).text = entry.label
                    holder.root.findViewById<ImageView>(R.id.mapOptionIcon).setImageBitmap(
                        AppIcons.rounded(entry.icon, (34 * resources.displayMetrics.density).toInt()),
                    )
                    mark.setImageResource(if (pkg in selected) R.drawable.ios_check_on else R.drawable.ios_check_off)
                    holder.root.setOnClickListener {
                        if (!selected.add(pkg)) selected.remove(pkg)
                        mark.setImageResource(if (pkg in selected) R.drawable.ios_check_on else R.drawable.ios_check_off)
                    }
                }
            }
        list.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(ctx)
        list.adapter = adapter
        empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        search.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) {
                    filtered = all.filter { matchesAppSearch(s?.toString().orEmpty(), it.label, it.component.packageName) }
                    empty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
                    adapter.notifyDataSetChanged()
                    list.scrollToPosition(0)
                }

                override fun afterTextChanged(s: android.text.Editable?) = Unit
            },
        )
        val dialog =
            androidx.appcompat.app.AlertDialog
                .Builder(ctx, R.style.DroidCarAppPicker)
                .setTitle(R.string.notif_apps)
                .setView(body)
                .setPositiveButton(R.string.notif_apps_done) { _, _ ->
                    DisplayPrefs.setNotificationApps(ctx, selected)
                    savePrivacy()
                    onSaved()
                }.setNeutralButton(R.string.notif_apps_all) { _, _ ->
                    DisplayPrefs.setNotificationApps(ctx, emptySet())
                    savePrivacy()
                    onSaved()
                }.create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show()
    }
}
