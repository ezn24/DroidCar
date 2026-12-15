package io.github.ezn24.droidcar.launcher

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import io.github.ezn24.droidcar.PhoneSettingsActivity
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.settings.DefaultMapPanelFragment
import io.github.ezn24.droidcar.launcher.settings.DesktopPanelFragment
import io.github.ezn24.droidcar.launcher.settings.DisplayPanelFragment
import io.github.ezn24.droidcar.launcher.settings.DockPanelFragment
import io.github.ezn24.droidcar.launcher.settings.OrientationPanelFragment
import io.github.ezn24.droidcar.launcher.settings.SettingsMenus
import io.github.ezn24.droidcar.launcher.settings.SettingsToastHost
import io.github.ezn24.droidcar.launcher.settings.SupersamplePanelFragment

/**
 * Head-unit settings (two-pane host: left menu / right content Fragment container).
 * Content pages are Fragments (settings package); the head-unit two-pane and the phone-side secondary menu share the same panels.
 */
class SettingsActivity :
    AppCompatActivity(),
    SettingsToastHost {
    private var toastView: TextView? = null
    private val menus = mutableListOf<LinearLayout>()
    private var currentMenu = -1

    override fun onResume() {
        super.onResume()
        // Knob focus frames this screen's controls while it is on the car
        io.github.ezn24.droidcar.input.KnobFocus
            .onOwnScreenResumed(this)
    }

    override fun onPause() {
        io.github.ezn24.droidcar.input.KnobFocus
            .onOwnScreenPaused(this)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light/dark follows the phone (same criterion as the head-unit wallpaper dark/light slots), accent follows system Material You
        super.onCreate(savedInstanceState)
        if (VirtualLauncher.isPortraitCanvas()) {
            // Narrow portrait: two panes get cramped - forward to the phone-side secondary menu (list -> content page)
            startActivity(
                android.content.Intent(
                    this,
                    PhoneSettingsActivity::class.java,
                ),
            )
            finish()
            return
        }
        setContentView(R.layout.activity_settings)
        // Keep the grouped background opaque all the way to the window edges.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(getColor(R.color.ios_bg_grouped)))
        toastView = findViewById(R.id.settingsToast)
        findViewById<TextView>(R.id.btnBack).setOnClickListener { close() }

        collectMenus()
        if (savedInstanceState == null) showMenu(0) else restoreCurrentMenu()
    }

    /** Collected from the XML menu entries (id order is menu order). */
    private fun collectMenus() {
        val ids =
            intArrayOf(
                R.id.menuDesktopApps,
                R.id.menuSupersample,
                R.id.menuOrientation,
                R.id.menuDock,
                R.id.menuDefaultMap,
                R.id.menuDisplay,
                R.id.menuWallpaper,
                R.id.menuDefaultMusic,
            )
        ids.forEach { id -> menus.add(findViewById<LinearLayout>(id)) }
        // iPad Settings look (2026-11-29): each row has its own system-colour icon tile with a white glyph
        val tiles =
            listOf(
                R.color.ios_indigo,
                R.color.ios_orange,
                R.color.ios_purple,
                R.color.ios_gray,
                R.color.ios_green,
                R.color.ios_blue,
                R.color.ios_teal,
                R.color.ios_red,
            )
        menus.forEachIndexed { index, menu ->
            menu.setOnClickListener { showMenu(index) }
            (menu.getChildAt(0) as? android.widget.ImageView)?.apply {
                backgroundTintList = getColorStateList(tiles[index % tiles.size])
                imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(android.graphics.Color.WHITE)
            }
        }
    }

    /** Menu switch: selected-state styling + replaces the right-pane Fragment. */
    private fun showMenu(index: Int) {
        if (index == currentMenu) {
            applyMenuStyle(index)
            return
        }
        currentMenu = index
        applyMenuStyle(index)
        if (display?.displayId == VirtualLauncher.gridDisplayId) {
            val p = VirtualLauncher.gridBand()
            val listPage = index == SettingsMenus.DESKTOP || index == SettingsMenus.SUPERSAMPLE || index == SettingsMenus.ORIENTATION
            val root = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
            root.setPadding(p.left, p.top, if (listPage && VirtualLauncher.curvedListEdge) 0 else p.right, p.bottom)
        }
        val fragment = fragmentFor(index)
        supportFragmentManager
            .beginTransaction()
            .setCustomAnimations(R.anim.ios_push_in, R.anim.ios_push_out)
            .replace(R.id.settingsContainer, fragment)
            .commit()
    }

    private fun restoreCurrentMenu() {
        currentMenu = -1
        val restored = supportFragmentManager.findFragmentById(R.id.settingsContainer)
        val index =
            when (restored) {
                is DesktopPanelFragment -> SettingsMenus.DESKTOP
                is SupersamplePanelFragment -> SettingsMenus.SUPERSAMPLE
                is OrientationPanelFragment -> SettingsMenus.ORIENTATION
                is DockPanelFragment -> SettingsMenus.DOCK
                is DefaultMapPanelFragment -> SettingsMenus.DEFAULT_MAP
                is DisplayPanelFragment -> SettingsMenus.DISPLAY
                is io.github.ezn24.droidcar.launcher.settings.WallpaperPanelFragment -> SettingsMenus.WALLPAPER
                is io.github.ezn24.droidcar.launcher.settings.DefaultMusicPanelFragment -> SettingsMenus.DEFAULT_MUSIC
                else -> 0
            }
        showMenu(index)
    }

    /** The selected row fills with the system blue and turns its label white; the others grey while pressed. */
    private fun applyMenuStyle(index: Int) {
        menus.forEachIndexed { i, menu ->
            menu.background = getDrawable(if (i == index) R.drawable.ios_sidebar_sel else R.drawable.ios_row)
            for (c in 0 until menu.childCount) {
                val child = menu.getChildAt(c)
                if (child is TextView) {
                    child.setTextColor(if (i == index) android.graphics.Color.WHITE else getColor(R.color.ios_label))
                }
            }
        }
    }

    private fun fragmentFor(index: Int): Fragment = SettingsMenus.createFragment(index)

    private fun close() {
        finish()
    }

    override fun onBackPressed() = close()

    /** In-page light hint (no system Toast: its position on a virtual display is uncontrollable). */
    override fun showToast(text: String) {
        val view = toastView ?: return
        view.text = text
        view.animate().cancel()
        view.alpha = 0f
        view
            .animate()
            .alpha(1f)
            .setDuration(160)
            .withEndAction {
                view.postDelayed({
                    view
                        .animate()
                        .alpha(0f)
                        .setDuration(220)
                        .start()
                }, 1_250)
            }.start()
    }
}
