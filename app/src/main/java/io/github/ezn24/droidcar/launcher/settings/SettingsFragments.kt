package io.github.ezn24.droidcar.launcher.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.AppIcons
import io.github.ezn24.droidcar.launcher.DefaultMapPrefs
import io.github.ezn24.droidcar.launcher.DefaultMusicPrefs
import io.github.ezn24.droidcar.launcher.DesktopApps
import io.github.ezn24.droidcar.launcher.SupersamplePrefs
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.AppRowsAdapter.AppHolder
import io.github.ezn24.droidcar.ui.DarkMessageDialog
import io.github.ezn24.droidcar.ui.UiStrings
import io.github.ezn24.droidcar.util.Bg

/**
 * Head-unit settings content panels (as Fragments): the right pane of the head-unit SettingsActivity two-pane and
 * the phone-side secondary menu pages share the same panel instances, with zero logic duplication.
 */
class DesktopPanelFragment : SettingsPanelFragment() {
    private var countText: TextView? = null
    private var selected: MutableSet<String> = mutableSetOf()
    private lateinit var adapter: DesktopAdapter
    private var searchQuery = ""

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_panel_desktop, container, false)

    override fun onViewCreated(view: View) {
        countText = view.findViewById(R.id.settingsCount)
        adapter = DesktopAdapter()
        val search = view.findViewById<android.widget.EditText>(R.id.desktopSearch)
        val empty = view.findViewById<View>(R.id.desktopSearchEmpty)

        fun refreshSearch() {
            adapter.notifyDataSetChanged()
            empty.visibility = if (apps.isNotEmpty() && filteredApps().isEmpty()) View.VISIBLE else View.GONE
            view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.appList).scrollToPosition(0)
        }
        search.setText(searchQuery)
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
                    searchQuery = s?.toString().orEmpty()
                    refreshSearch()
                }

                override fun afterTextChanged(s: android.text.Editable?) = Unit
            },
        )
        setupAppList(view, R.id.appList, R.id.appListIndex, adapter) {
            selected.clear()
            selected += DesktopApps.selected(requireContext(), apps)
            updateCount()
            refreshSearch()
        }
    }

    private fun filteredApps(): List<VirtualLauncher.AppEntry> =
        apps.filter {
            matchesAppSearch(searchQuery, it.label, it.component.packageName)
        }

    private fun updateCount() {
        countText?.text = UiStrings.format(R.string.selected_apps, selected.size)
    }

    private fun toggle(
        entry: VirtualLauncher.AppEntry,
        checked: Boolean,
    ) {
        val key = entry.component.flattenToString()
        if (checked) selected.add(key) else selected.remove(key)
        DesktopApps.save(requireContext(), selected)
        updateCount()
        hostToast(if (checked) UiStrings.format(R.string.app_shown, entry.label) else UiStrings.format(R.string.app_hidden, entry.label))
        adapter.notifyDataSetChanged()
    }

    private inner class DesktopAdapter : AppRowsAdapter(this@DesktopPanelFragment, R.layout.item_app_pick, { filteredApps() }) {
        override fun onCreateAppHolder(row: View): AppHolder = PickerHolder(row)
    }

    private inner class PickerHolder(
        private val row: View,
    ) : AppHolder(row) {
        private val icon: ImageView = row.findViewById(R.id.pickIcon)
        private val name: TextView = row.findViewById(R.id.pickName)
        private val check: ImageView = row.findViewById(R.id.pickCheck)

        override fun bind(entry: VirtualLauncher.AppEntry) {
            val key = entry.component.flattenToString()
            val iconPx = (30 * resources.displayMetrics.density).toInt()
            icon.setImageBitmap(AppIcons.rounded(entry.icon, iconPx))
            name.text = entry.label
            check.setImageResource(
                if (key in selected) R.drawable.ios_check_on else R.drawable.ios_check_off,
            )
            row.setOnClickListener {
                val nowChecked = key !in selected
                toggle(entry, nowChecked)
                check.setImageResource(
                    if (nowChecked) R.drawable.ios_check_on else R.drawable.ios_check_off,
                )
            }
        }
    }
}

class SupersamplePanelFragment : SettingsPanelFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_panel_supersample, container, false)

    override fun onViewCreated(view: View) {
        setupAppList(view, R.id.ssList, R.id.ssListIndex, SupersampleAdapter())
    }

    private inner class SupersampleAdapter : AppRowsAdapter(this@SupersamplePanelFragment, R.layout.item_app_ss, { apps }) {
        override fun onCreateAppHolder(row: View): AppHolder = SsHolder(row)
    }

    private inner class SsHolder(
        private val row: View,
    ) : AppHolder(row) {
        private val icon: ImageView = row.findViewById(R.id.ssIcon)
        private val name: TextView = row.findViewById(R.id.ssName)
        private val segAuto: TextView = row.findViewById(R.id.ssAuto)
        private val segOn: TextView = row.findViewById(R.id.ssOn)
        private val segOff: TextView = row.findViewById(R.id.ssOff)

        override fun bind(entry: VirtualLauncher.AppEntry) {
            val iconPx = (28 * resources.displayMetrics.density).toInt()
            icon.setImageBitmap(AppIcons.rounded(entry.icon, iconPx))
            name.text = entry.label
            refresh(SupersamplePrefs.mode(requireContext(), entry.component))

            fun pick(
                mode: Int,
                label: String,
            ) {
                SupersamplePrefs.setMode(requireContext(), entry.component, mode)
                refresh(mode)
                hostToast(UiStrings.format(R.string.supersampling_saved, entry.label, label))
            }
            segAuto.setOnClickListener {
                pick(
                    SupersamplePrefs.MODE_AUTO,
                    UiStrings
                        .text(R.string.ui_106),
                )
            }
            segOn.setOnClickListener {
                pick(
                    SupersamplePrefs.MODE_ON,
                    UiStrings
                        .text(R.string.ui_107),
                )
            }
            segOff.setOnClickListener {
                pick(
                    SupersamplePrefs.MODE_OFF,
                    UiStrings
                        .text(R.string.ui_108),
                )
            }
        }

        private fun refresh(mode: Int) {
            val segs =
                listOf(
                    segAuto to SupersamplePrefs.MODE_AUTO,
                    segOn to SupersamplePrefs.MODE_ON,
                    segOff to SupersamplePrefs.MODE_OFF,
                )
            segs.forEach { (view, segMode) ->
                val active = segMode == mode
                view.background = if (active) requireActivity().getDrawable(R.drawable.ios_segment_sel) else null
                view.setTextColor(SettingsRows.color(requireContext(), R.attr.panelTextPrimary))
                view.typeface =
                    android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
                    )
            }
        }
    }
}

class OrientationPanelFragment : SettingsPanelFragment() {
    /**
     * Set of packages for which the system side really has the override on (queried once in the background when the panel opens, rows only
     * do in-memory lookups -
     * a single `dumpsys platform_compat` is about 30ms/36KB, never one per row).
     * Refreshed when the panel opens / after clearing leftovers; row switch clicks update in place to avoid re-querying.
     */
    private var systemOn: Set<String> = emptySet()
    private var systemStateLoaded = false
    private lateinit var listAdapter: OrientationAdapter
    private lateinit var panelView: View

    /**
     * Whether this device supports "force landscape" - null = probing.
     *
     * The two ChangeIds are OEM-specific (absent from the AOSP standard table): Honor Android 15 registers them,
     * Redmi Android 13 does not. When unsupported the whole column is greyed out with the reason, otherwise users would keep tapping the
     * switch
     * and only get a failure hint each time (measured 2026-10-18).
     */
    private var supported: Boolean? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_panel_orientation, container, false)

    override fun onViewCreated(view: View) {
        panelView = view
        listAdapter = OrientationAdapter()
        // Recompute the banner once the app list is ready (on the first frame apps is empty and everything would be misjudged as "not in
        // the list")
        setupAppList(view, R.id.oriList, R.id.oriListIndex, listAdapter) { updateOrphanBanner() }
        // Capability probe: one dumpsys (about 30ms, cached in-process), in parallel with the system-state query
        Bg.run("orientation-capability") {
            val ok = AppOrientationCompat.changeIdsRegistered()
            activity?.runOnUiThread {
                if (!isAdded || isDetached) return@runOnUiThread
                supported = ok
                applyCapabilityState()
                listAdapter.notifyDataSetChanged()
            }
        }
        Bg.run("orientation-system-state") {
            val state = AppOrientationCompat.systemEnabled()
            activity?.runOnUiThread {
                if (!isAdded || isDetached) return@runOnUiThread
                systemOn = state
                systemStateLoaded = true
                listAdapter.notifyDataSetChanged()
                updateOrphanBanner()
            }
        }
    }

    /**
     * Adjusts the panel according to the capability probe: when unsupported, show a banner and make the whole column dim and non-clickable.
     *
     * Grey out rather than hide the list: users see "this device cannot do it" instead of facing a vanished feature
     * and guessing why. The banner text explains it is a missing ROM item that only another device model fixes (to avoid mistaking it for
     * a Shizuku problem).
     */
    private fun applyCapabilityState() {
        if (!::panelView.isInitialized) return
        val banner = panelView.findViewById<TextView>(R.id.oriUnsupportedBanner) ?: return
        val list = panelView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.oriList)
        val index = panelView.findViewById<LinearLayout>(R.id.oriListIndex)
        if (supported != false) {
            banner.visibility = View.GONE
            list?.alpha = 1f
            index?.alpha = 1f
            return
        }
        banner.visibility = View.VISIBLE
        banner.text =
            UiStrings
                .text(R.string.ui_117) +
            UiStrings
                .text(R.string.ui_118) +
            UiStrings.format(R.string.orientation_android_note, android.os.Build.VERSION.RELEASE, android.os.Build.VERSION.SDK_INT)
        // A dimmed column conveys "not operable"; click events are intercepted in OriHolder by supported
        list?.alpha = 0.38f
        index?.alpha = 0.38f
    }

    /**
     * Banner for out-of-panel leftovers (keys unreachable in the list but with the override still on): tap to confirm in a dialog, then
     * clean up.
     * Covers two kinds: uninstalled apps (override visible only in rawOverrides) and `package/component`
     * keys from historical dirty data - neither has a row in the app list, so the in-row small text cannot reach them.
     */
    private fun updateOrphanBanner() {
        if (!::panelView.isInitialized) return
        val banner = panelView.findViewById<TextView>(R.id.oriOrphanBanner) ?: return
        // Do not judge before the app list is ready: an empty apps would make every enabled override "look like an out-of-list leftover"
        // (onAppsReady calls this again once the list is really loaded)
        if (apps.isEmpty()) return
        val known = apps.map { it.component.packageName }.toSet()
        val orphans = systemOn.filter { it !in known }.sorted()
        if (orphans.isEmpty()) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        // Component keys (containing /) are long: show only the package-name part, keep the full key for the dialog
        val summary =
            orphans.take(3).joinToString(", ") { it.substringBefore('/') } + if (orphans.size > 3) " …" else ""
        banner.text = UiStrings.format(R.string.orientation_orphans, orphans.size, summary)
        banner.setOnClickListener {
            val host = activity ?: return@setOnClickListener
            DarkMessageDialog.show(
                activity = host,
                title =
                    UiStrings
                        .text(R.string.ui_119),
                message =
                    UiStrings
                        .text(R.string.ui_120) +
                        orphans.joinToString("\n") { "· $it" } +
                        UiStrings
                            .text(R.string.ui_121) +
                        UiStrings
                            .text(R.string.ui_122),
                actions =
                    listOf(
                        DarkMessageDialog.Action(
                            UiStrings
                                .text(R.string.ui_081),
                        ) {},
                        DarkMessageDialog.Action(
                            UiStrings
                                .text(R.string.ui_123),
                            DarkMessageDialog.Emphasis.DANGER,
                        ) {
                            Bg.run("orientation-orphan-clear") {
                                val cleared = orphans.count { AppOrientationCompat.clearSystemOnly(it) }
                                activity?.runOnUiThread {
                                    if (!isAdded || isDetached) return@runOnUiThread
                                    hostToast(UiStrings.format(R.string.overrides_cleared, cleared, orphans.size))
                                    systemOn = systemOn - orphans.toSet()
                                    listAdapter.notifyDataSetChanged()
                                    updateOrphanBanner()
                                }
                            }
                        },
                    ),
            )
        }
    }

    private inner class OrientationAdapter :
        AppRowsAdapter(this@OrientationPanelFragment, R.layout.item_orientation_car, { apps }) {
        override fun onCreateAppHolder(row: View): AppHolder = OriHolder(row)
    }

    private inner class OriHolder(
        private val row: View,
    ) : AppHolder(row) {
        private val icon: ImageView = row.findViewById(R.id.oriIcon)
        private val name: TextView = row.findViewById(R.id.oriName)
        private val hint: TextView = row.findViewById(R.id.oriHint)
        private val check: ImageView = row.findViewById(R.id.oriCheck)
        private lateinit var entry: VirtualLauncher.AppEntry
        private var shown = false

        override fun bind(entry: VirtualLauncher.AppEntry) {
            this.entry = entry
            val iconPx = (30 * resources.displayMetrics.density).toInt()
            icon.setImageBitmap(AppIcons.rounded(entry.icon, iconPx))
            name.text = entry.label
            // The checked state on screen is the source of truth: click = invert the displayed state (do not re-read the preference,
            // to avoid a distorted read flipping the direction - measured: "cancel" turned into "enable" again)
            shown = AppOrientationCompat.isEnabled(requireContext(), pkg())
            refresh(shown)

            row.setOnClickListener {
                // The panel top already detected this device as unsupported (ROM did not register the ChangeId): ignore the click directly,
                // do not start a shell round trip doomed to fail, and do not nag with toasts.
                if (supported == false) return@setOnClickListener
                // **Async**: setEnabled does 2 shell calls inside (4s timeout each, 8s worst case);
                // calling it synchronously would block the main thread running the click callback into an ANR.
                val target = !shown
                shown = target
                refresh(shown) // Echo immediately (optimistic update), roll back on failure
                AppOrientationCompat.setEnabledAsync(requireContext(), pkg(), target) { result ->
                    if (!isAdded || isDetached) return@setEnabledAsync
                    when (result) {
                        AppOrientationCompat.WriteResult.OK -> {
                            // Update the system-side cache in place (the write has completed synchronously, no need to re-query dumpsys)
                            systemOn = if (target) systemOn + pkg() else systemOn - pkg()
                            refresh(target)
                            // am compat takes effect on write: the system kills the target app on the spot and it restarts with the new
                            // orientation on return
                            // (measured 2026-10-15: pid vanishes right after enable/disable). The old "check alive +
                            // ask whether to end it" flow asked about an app the system had already killed, and pidof races with the kill,
                            // so the prompt was sometimes right and sometimes wrong ("not running" misled); removed entirely, just inform
                            // honestly.
                            hostToast(
                                UiStrings.format(
                                    R.string.orientation_saved,
                                    entry.label,
                                    if (target) UiStrings.text(R.string.ui_085) else UiStrings.text(R.string.ui_086),
                                ),
                            )
                        }

                        AppOrientationCompat.WriteResult.UNSUPPORTED -> {
                            shown = !target
                            refresh(shown)
                            supported = false
                            applyCapabilityState()
                            hostToast(
                                if (AppOrientationCompat.changeIdsRegistered()) {
                                    UiStrings
                                        .text(R.string.ui_124)
                                } else {
                                    UiStrings
                                        .text(R.string.ui_125)
                                },
                            )
                        }

                        AppOrientationCompat.WriteResult.FAILED -> {
                            shown = !target
                            refresh(shown)
                            hostToast(
                                UiStrings
                                    .text(R.string.ui_126),
                            )
                        }
                    }
                }
            }
        }

        private fun pkg() = entry.component.packageName

        /**
         * Checkbox + system-side state small text. Three states:
         *   checked on + system on  -> grey text "landscape enabled (effective during the session)" (normal)
         *  checked off + system on -> red highlighted text "system leftover: landscape still active, tap to clear" (abnormal, tap to clear)
         *   otherwise               -> hidden (the checkbox itself conveys the preference, no extra noise)
         */
        private fun refresh(enabled: Boolean) {
            check.setImageResource(
                if (enabled) R.drawable.ios_switch_on else R.drawable.ios_switch_off,
            )
            val onSystem = systemStateLoaded && pkg() in systemOn
            when {
                onSystem && enabled -> {
                    hint.text =
                        UiStrings
                            .text(R.string.ui_127)
                    hint.setTextColor(SettingsRows.color(requireContext(), R.attr.panelTextSecondary))
                    hint.visibility = View.VISIBLE
                    hint.setOnClickListener(null)
                    hint.isClickable = false
                }

                onSystem -> {
                    hint.text =
                        UiStrings
                            .text(R.string.ui_128)
                    hint.setTextColor(SettingsRows.color(requireContext(), R.attr.panelDanger))
                    hint.visibility = View.VISIBLE
                    hint.isClickable = true
                    // Clears only the system-side override, not the preference (the preference is already off); the dialog warns the app
                    // will restart
                    hint.setOnClickListener {
                        val host = activity ?: return@setOnClickListener
                        DarkMessageDialog.show(
                            activity = host,
                            title =
                                UiStrings
                                    .text(R.string.ui_119),
                            message =
                                UiStrings.format(R.string.orientation_still_on, entry.label) +
                                    UiStrings
                                        .text(R.string.ui_129),
                            actions =
                                listOf(
                                    DarkMessageDialog.Action(
                                        UiStrings
                                            .text(R.string.ui_081),
                                    ) {},
                                    DarkMessageDialog.Action(
                                        UiStrings
                                            .text(R.string.ui_123),
                                        DarkMessageDialog.Emphasis.DANGER,
                                    ) {
                                        Bg.run("orientation-row-clear") {
                                            val ok = AppOrientationCompat.clearSystemOnly(pkg())
                                            activity?.runOnUiThread {
                                                if (!isAdded || isDetached) return@runOnUiThread
                                                if (ok) {
                                                    systemOn = systemOn - pkg()
                                                    refresh(shown)
                                                    hostToast(UiStrings.format(R.string.orientation_cleared, entry.label))
                                                } else {
                                                    hostToast(
                                                        UiStrings.text(
                                                            R.string.ui_130,
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    },
                                ),
                        )
                    }
                }

                else -> {
                    hint.visibility = View.GONE
                    hint.setOnClickListener(null)
                }
            }
        }
    }
}

class DefaultMapPanelFragment : SettingsPanelFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_panel_map, container, false)

    override fun onViewCreated(view: View) {
        loadApps {
            if (isAdded) renderOptions(view)
        }
    }

    private fun renderOptions(view: View) {
        val container = view.findViewById<LinearLayout>(R.id.mapOptions)
        container.removeAllViews()
        container.setBackgroundResource(R.drawable.ios_cell)
        container.clipToOutline = true
        val current = DefaultMapPrefs.resolve(requireContext())?.packageName
        val suggested =
            apps
                .filter {
                    it.component.packageName in VirtualLauncher.MAP_PACKAGES_PRIORITY ||
                        it.component.packageName == current
                }.distinctBy { it.component.packageName }
        suggested.forEach { entry ->
            val row = layoutInflater.inflate(R.layout.item_map_option, container, false)
            row.findViewById<TextView>(R.id.mapOptionName).text = entry.label
            val iconPx = (34 * resources.displayMetrics.density).toInt()
            row
                .findViewById<ImageView>(R.id.mapOptionIcon)
                .setImageBitmap(AppIcons.rounded(entry.icon, iconPx))
            row.findViewById<ImageView>(R.id.mapOptionRadio).setImageResource(
                if (entry.component.packageName == current) R.drawable.ios_check_on else R.drawable.ios_check_off,
            )
            row.setOnClickListener { select(entry.component.packageName, view) }
            Ios.separatorIfNeeded(container, 60f)
            container.addView(row)
        }
        Ios.separatorIfNeeded(container, 60f)
        container.addView(
            layoutInflater.inflate(R.layout.item_map_option, container, false).apply {
                findViewById<TextView>(R.id.mapOptionName).setText(R.string.choose_other_map)
                findViewById<ImageView>(R.id.mapOptionIcon).setImageResource(R.drawable.ic_menu_grid)
                findViewById<ImageView>(R.id.mapOptionRadio).apply {
                    setImageResource(R.drawable.ic_chevron_right)
                    imageTintList =
                        android.content.res.ColorStateList
                            .valueOf(SettingsRows.color(requireContext(), R.attr.panelTextSecondary))
                }
                isFocusable = true
                setOnClickListener {
                    showAppPicker(R.string.choose_other_map, apps, current) { entry ->
                        select(entry.component.packageName, view)
                    }
                }
            },
        )
    }

    private fun select(
        pkg: String,
        view: View,
    ) {
        DefaultMapPrefs.set(requireContext(), pkg)
        renderOptions(view)
        val context = requireContext().applicationContext
        Bg.run("default-map-changed") {
            if (VirtualLauncher.mapFullscreen) {
                DefaultMapPrefs.resolve(context)?.let { VirtualLauncher.launchApp(it) }
            } else if (VirtualLauncher.dashboardMode) {
                DefaultMapPrefs.resolve(context)?.let { VirtualLauncher.switchMap(it) }
            }
        }
    }
}

/** Searchable list of installed apps (default map, default music app). */
private fun SettingsPanelFragment.showAppPicker(
    title: Int,
    candidates: List<VirtualLauncher.AppEntry>,
    selected: String?,
    onSelect: (VirtualLauncher.AppEntry) -> Unit,
) {
    val ctx = requireContext()
    val body = layoutInflater.inflate(R.layout.dialog_map_picker, null)
    val list = body.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.mapPickerList)
    val search = body.findViewById<android.widget.EditText>(R.id.mapPickerSearch)
    val empty = body.findViewById<View>(R.id.mapPickerEmpty)
    val all = candidates.distinctBy { it.component.packageName }
    var filtered = all
    val dialog =
        androidx.appcompat.app.AlertDialog
            .Builder(ctx, R.style.DroidCarAppPicker)
            .setTitle(title)
            .setView(body)
            .create()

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
                holder.root.findViewById<TextView>(R.id.mapOptionName).text = entry.label
                holder.root.findViewById<ImageView>(R.id.mapOptionIcon).setImageBitmap(
                    AppIcons.rounded(entry.icon, (34 * resources.displayMetrics.density).toInt()),
                )
                holder.root.findViewById<ImageView>(R.id.mapOptionRadio).setImageResource(
                    if (entry.component.packageName == selected) R.drawable.ios_check_on else R.drawable.ios_check_off,
                )
                holder.root.setOnClickListener {
                    dialog.dismiss()
                    onSelect(entry)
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
    dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    dialog.show()
}

/** Which app the dashboard's music card opens, see [DefaultMusicPrefs]. */
class DefaultMusicPanelFragment : SettingsPanelFragment() {
    private var players: List<VirtualLauncher.AppEntry> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_panel_music, container, false)

    override fun onViewCreated(view: View) {
        loadApps {
            if (!isAdded) return@loadApps
            val context = requireContext().applicationContext
            val all = apps.toList()
            Bg.run("music-players") {
                val found = DefaultMusicPrefs.players(context, all)
                view.post {
                    if (!isAdded) return@post
                    players = found
                    renderOptions(view)
                }
            }
        }
    }

    private fun renderOptions(view: View) {
        val container = view.findViewById<LinearLayout>(R.id.musicOptions)
        container.removeAllViews()
        container.setBackgroundResource(R.drawable.ios_cell)
        container.clipToOutline = true
        val current = DefaultMusicPrefs.chosen(requireContext())?.takeIf { pkg -> apps.any { it.component.packageName == pkg } }

        fun choose(pkg: String?) {
            DefaultMusicPrefs.choose(requireContext(), pkg)
            renderOptions(view)
        }

        fun row(bind: (View) -> Unit) {
            Ios.separatorIfNeeded(container, 60f)
            container.addView(layoutInflater.inflate(R.layout.item_map_option, container, false).also(bind))
        }
        row {
            it.findViewById<TextView>(R.id.mapOptionName).setText(R.string.default_music_last)
            it.findViewById<ImageView>(R.id.mapOptionIcon).setImageResource(R.drawable.ic_music)
            it.findViewById<ImageView>(R.id.mapOptionRadio).setImageResource(
                if (current == null) R.drawable.ios_check_on else R.drawable.ios_check_off,
            )
            it.setOnClickListener { choose(null) }
        }
        val others = apps.filter { it.component.packageName == current && players.none { p -> p.component.packageName == current } }
        (players + others).distinctBy { it.component.packageName }.forEach { entry ->
            row {
                it.findViewById<TextView>(R.id.mapOptionName).text = entry.label
                it
                    .findViewById<ImageView>(R.id.mapOptionIcon)
                    .setImageBitmap(AppIcons.rounded(entry.icon, (34 * resources.displayMetrics.density).toInt()))
                it.findViewById<ImageView>(R.id.mapOptionRadio).setImageResource(
                    if (entry.component.packageName == current) R.drawable.ios_check_on else R.drawable.ios_check_off,
                )
                it.setOnClickListener { choose(entry.component.packageName) }
            }
        }
        row {
            it.findViewById<TextView>(R.id.mapOptionName).setText(R.string.choose_other_map)
            it.findViewById<ImageView>(R.id.mapOptionIcon).setImageResource(R.drawable.ic_menu_grid)
            it.findViewById<ImageView>(R.id.mapOptionRadio).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(SettingsRows.color(requireContext(), R.attr.panelTextSecondary))
            }
            it.isFocusable = true
            it.setOnClickListener {
                showAppPicker(R.string.choose_other_map, apps, current) { entry -> choose(entry.component.packageName) }
            }
        }
    }
}
