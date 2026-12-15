package io.github.ezn24.droidcar.launcher.settings

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.util.Bg

/** Settings panel host: in-page hints (head unit = in-page Toast view; phone = system Toast). */
interface SettingsToastHost {
    fun showToast(text: String)
}

/**
 * Base class of the settings content panels: shared app list (direct cache read + asynchronous cold-path scan) and host hints.
 * The app list is shared process-wide (VirtualLauncher cache), so panels open instantly once the desktop has scanned.
 */
abstract class SettingsPanelFragment : Fragment() {
    var apps: List<VirtualLauncher.AppEntry> = emptyList()
        private set

    /** List-ready callback (main thread; synchronous on a cache hit). */
    protected fun loadApps(onReady: () -> Unit) {
        val appContext = requireContext().applicationContext
        VirtualLauncher.peekCachedApps()?.takeIf { it.isNotEmpty() }?.let {
            apps = it
            onReady()
            return
        }
        Bg.run("apps-scan") {
            val scanned = VirtualLauncher.launchableApps(appContext)
            VirtualLauncher.adoptAppsCache(scanned)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!isAdded || isDetached || view == null) return@post
                apps = scanned
                onReady()
            }
        }
    }

    /** Common setup of the app-list screens: LayoutManager + letter index bar + async loading (with a loading placeholder). */
    protected fun setupAppList(
        container: View,
        listId: Int,
        indexBarId: Int,
        adapter: AppRowsAdapter,
        onAppsReady: () -> Unit = {},
    ) {
        val list = container.findViewById<RecyclerView>(listId)
        list.layoutManager = LinearLayoutManager(requireContext())
        // iOS list on the car: one rounded card, hairlines between app rows inset to the label
        list.setBackgroundResource(R.drawable.ios_cell)
        list.clipToOutline = true
        list.setPadding(0, 0, 0, 0)
        (list.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.marginEnd = Ios.dp(requireContext(), 22f)
            list.layoutParams = it
        }
        list.addItemDecoration(IosRowSeparators(requireContext()))
        list.adapter = adapter
        val bar = container.findViewById<LinearLayout>(indexBarId)
        SettingsRows.setupIndexBar(this, bar, list) { adapter.rows }
        if (VirtualLauncher.curvedListEdge && activity is io.github.ezn24.droidcar.launcher.SettingsActivity &&
            activity?.display?.displayId == VirtualLauncher.gridDisplayId
        ) {
            followSlopedEdge(container, list, bar)
        }
        val loading = container.findViewById<TextView>(R.id.listLoading)
        loadApps {
            loading.visibility = View.GONE
            onAppsReady()
            adapter.notifyDataSetChanged()
        }
    }

    // Keep the list background full width. Padding participates in layout and hit testing,
    // so scrolling a switch past the curved shoulder moves its tap target with it.
    private fun followSlopedEdge(
        container: View,
        list: RecyclerView,
        bar: LinearLayout,
    ) {
        val scale = VirtualLauncher.gridScale()
        val original = java.util.WeakHashMap<View, Int>()
        val pos = IntArray(2)

        fun clearance(view: View): Int {
            view.getLocationInWindow(pos)
            val top = (pos[1] / scale).toInt()
            val below = VirtualLauncher.streamHeightPx - kotlin.math.ceil((pos[1] + view.height) / scale).toInt()
            val right = VirtualLauncher.controls.band(top, below, VirtualLauncher.slopedEdge).right
            return kotlin.math.ceil(right * scale).toInt()
        }

        fun protect(view: View) {
            val base = original.getOrPut(view) { view.paddingRight }
            val right = base + clearance(view).coerceAtMost(view.width / 2)
            if (right != view.paddingRight) view.setPadding(view.paddingLeft, view.paddingTop, right, view.paddingBottom)
        }

        fun update() {
            for (i in 0 until list.childCount) protect(list.getChildAt(i))
        }
        list.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(
                    recyclerView: RecyclerView,
                    dx: Int,
                    dy: Int,
                ) = update()
            },
        )
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        // The fixed index stays on the straight side, clear of moving row actions.
        (bar.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let {
            it.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            bar.layoutParams = it
        }
        (list.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.marginStart = it.marginEnd
            it.marginEnd = 0
            list.layoutParams = it
        }
        // Fixed page headings and search controls above the scrolling frame.
        val root = container as? ViewGroup ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.findViewById<View>(list.id) == null) {
                child.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> protect(v) }
            }
        }
    }

    protected fun hostToast(text: String) {
        val host = activity
        if (host is SettingsToastHost) {
            host.showToast(text)
        } else {
            android.widget.Toast
                .makeText(requireContext(), text, android.widget.Toast.LENGTH_SHORT)
                .show()
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        onViewCreated(view)
    }

    /** Simplified onViewCreated (this page has no state-restore need). */
    protected abstract fun onViewCreated(view: View)
}

/** Hairlines between consecutive app rows (not around section headers), inset to the label as in iOS lists. */
internal class IosRowSeparators(
    context: android.content.Context,
) : RecyclerView.ItemDecoration() {
    private val paint = android.graphics.Paint().apply { color = context.getColor(R.color.ios_separator) }
    private val inset = Ios.dp(context, 60f).toFloat()
    private val height = maxOf(1, Ios.dp(context, 0.5f)).toFloat()

    override fun onDrawOver(
        canvas: android.graphics.Canvas,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        for (i in 0 until parent.childCount - 1) {
            val a = parent.getChildAt(i)
            val b = parent.getChildAt(i + 1)
            if (a is TextView || b is TextView) continue
            val y = a.bottom + a.translationY
            canvas.drawRect(parent.paddingLeft + inset, y - height, parent.width.toFloat(), y, paint)
        }
    }
}
