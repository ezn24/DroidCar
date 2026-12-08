package io.github.ezn24.droidcar.launcher.settings

import androidx.fragment.app.Fragment
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.ui.UiStrings

/**
 * Head-unit settings menu registry: shared by the head-unit two-pane and the phone-side secondary menu (entries / titles / Fragment
 * factories).
 */
object SettingsMenus {
    const val DESKTOP = 0
    const val SUPERSAMPLE = 1
    const val ORIENTATION = 2
    const val DOCK = 3
    const val DEFAULT_MAP = 4
    const val DISPLAY = 5
    const val WALLPAPER = 6
    const val DEFAULT_MUSIC = 7

    data class Item(
        val id: Int,
        val title: String,
        val desc: String,
        val iconRes: Int,
    )

    val ALL get() =
        listOf(
            Item(
                DESKTOP,
                UiStrings
                    .text(R.string.ui_066),
                UiStrings
                    .text(R.string.ui_139),
                R.drawable.ic_menu_grid,
            ),
            Item(
                SUPERSAMPLE,
                UiStrings
                    .text(R.string.ui_067),
                UiStrings
                    .text(R.string.ui_140),
                R.drawable.ic_menu_zoom,
            ),
            Item(
                ORIENTATION,
                UiStrings
                    .text(R.string.ui_068),
                UiStrings
                    .text(R.string.ui_141),
                R.drawable.ic_screen_rotation,
            ),
            Item(
                DOCK,
                UiStrings
                    .text(R.string.ui_069),
                UiStrings
                    .text(R.string.ui_142),
                R.drawable.ic_menu_dock,
            ),
            Item(
                WALLPAPER,
                UiStrings
                    .text(R.string.wp_menu_title),
                UiStrings
                    .text(R.string.wp_menu_desc),
                R.drawable.ic_wallpaper,
            ),
            Item(
                DEFAULT_MAP,
                UiStrings
                    .text(R.string.ui_070),
                UiStrings
                    .text(R.string.ui_143),
                R.drawable.ic_menu_map,
            ),
            Item(
                DEFAULT_MUSIC,
                UiStrings
                    .text(R.string.default_music),
                UiStrings
                    .text(R.string.default_music_desc),
                R.drawable.ic_music,
            ),
            Item(
                DISPLAY,
                UiStrings
                    .text(R.string.ui_071),
                UiStrings
                    .text(R.string.ui_144),
                R.drawable.ic_menu_display,
            ),
        )

    fun titleOf(id: Int): String = ALL.first { it.id == id }.title

    fun createFragment(id: Int): Fragment =
        when (id) {
            DESKTOP -> DesktopPanelFragment()
            SUPERSAMPLE -> SupersamplePanelFragment()
            ORIENTATION -> OrientationPanelFragment()
            DOCK -> DockPanelFragment()
            DISPLAY -> DisplayPanelFragment()
            WALLPAPER -> WallpaperPanelFragment()
            DEFAULT_MUSIC -> DefaultMusicPanelFragment()
            else -> DefaultMapPanelFragment()
        }
}
