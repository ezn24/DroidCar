package io.github.ezn24.droidcar

import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.matchesAppSearch
import io.github.ezn24.droidcar.phone.ui.AppPickerDialog
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.phone.ui.PillButton
import io.github.ezn24.droidcar.phone.ui.PillTone
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SegmentedChoice
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SurfaceCard
import io.github.ezn24.droidcar.phone.ui.ToggleSwitch
import io.github.ezn24.droidcar.phone.ui.pageTitle
import io.github.ezn24.droidcar.phone.ui.pressClickable
import io.github.ezn24.droidcar.phone.ui.pressToggleable
import io.github.ezn24.droidcar.phone.ui.sharedAxisZEnter
import io.github.ezn24.droidcar.phone.ui.sharedAxisZExit
import io.github.ezn24.droidcar.util.Bg
import io.github.ezn24.droidcar.util.SessionHooks
import io.github.ezn24.droidcar.util.SessionHooks.Extra
import io.github.ezn24.droidcar.util.SessionHooks.ExtraType
import io.github.ezn24.droidcar.util.SessionHooks.HookIntent
import io.github.ezn24.droidcar.util.SessionHooks.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Connection automation" page (MacroDroid "send Intent" style): two triggers (connected / disconnected), each with
 * a list of Intents that can be switched, tested and edited field by field (target, Action, package + app picker,
 * class, Data, MIME, Categories, typed Extras). Drawn with the phone's Compose components (`phone/ui`), the same
 * look as the other phone pages; it was a hand-built View page before 2026-12-04.
 */
class AutomationActivity : AppCompatActivity() {
    /** Saved hooks per event; reloaded after every change. */
    private val hooks = mutableStateOf<Map<String, List<HookIntent>>>(emptyMap())

    /** The Intent being edited: event + index (-1 = new); null shows the list. */
    private var editing by mutableStateOf<Pair<String, Int>?>(null)

    private fun load(): Map<String, List<HookIntent>> = EVENTS.associate { (event, _) -> event to SessionHooks.load(this, event) }

    private fun save(
        event: String,
        list: List<HookIntent>,
    ) {
        SessionHooks.save(this, event, list)
        hooks.value = load()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Read here, not in a field initializer: the Activity has no base context before attach (crashed on open)
        hooks.value = load()
        enableEdgeToEdge()
        setContent {
            PhoneTheme(
                pureBlack =
                    io.github.ezn24.droidcar.ui.PhoneTheme
                        .pureBlack(this),
            ) {
                BackHandler { if (editing != null) editing = null else finish() }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AnimatedContent(
                        targetState = editing,
                        transitionSpec = {
                            val forward = targetState != null
                            sharedAxisZEnter(forward) togetherWith sharedAxisZExit(forward)
                        },
                        label = "automation_page",
                    ) { target ->
                        if (target == null) ListPage() else EditorPage(target.first, target.second)
                    }
                }
            }
        }
    }

    // ---- List ----

    @Composable
    private fun ListPage() {
        Page(stringResource(R.string.md_hooks), onBack = { finish() }) {
            item {
                Text(
                    io.github.ezn24.droidcar.phone.ui
                        .descriptionText(stringResource(R.string.md_hooks_intro)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp),
                )
            }
            EVENTS.forEach { (event, title) -> eventSection(event, title) }
        }
    }

    private fun LazyListScope.eventSection(
        event: String,
        title: Int,
    ) {
        item(key = "title_$event") { SectionTitle(stringResource(title)) }
        item(key = "list_$event") {
            val list = hooks.value[event].orEmpty()
            if (list.isEmpty()) {
                SurfaceCard {
                    Text(
                        io.github.ezn24.droidcar.phone.ui
                            .descriptionText(stringResource(R.string.md_hooks_empty)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Defaults.SpaceLarge),
                    )
                }
            } else {
                SettingsGroup(
                    list.mapIndexed { index, hook ->
                        { shape -> HookRow(event, list, index, hook, shape) }
                    },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Defaults.SpaceMedium),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
            ) {
                PillButton(
                    stringResource(R.string.md_hooks_add),
                    onClick = { editing = event to -1 },
                    tone = PillTone.Tonal,
                    icon = R.drawable.ic_plus,
                    height = Defaults.PillHeightLarge,
                )
                if (list.isNotEmpty()) {
                    PillButton(
                        stringResource(R.string.md_hooks_test_all),
                        onClick = { testAll(event, list) },
                        tone = PillTone.Outlined,
                        height = Defaults.PillHeightLarge,
                    )
                }
            }
        }
    }

    @Composable
    private fun HookRow(
        event: String,
        list: List<HookIntent>,
        index: Int,
        hook: HookIntent,
        shape: androidx.compose.ui.graphics.Shape,
    ) {
        val detail =
            listOf(targetLabel(hook.target), hook.packageName, if (hook.extras.isEmpty()) "" else "${hook.extras.size} extras")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        // Like every other settings row: icon, a short title (the action's last part; the whole action is long and
        // wrapped mid-word), the details under it (user report 2026-12-10)
        val full = hook.summary()
        val short = full.substringAfterLast('.').ifBlank { full }
        io.github.ezn24.droidcar.phone.ui.SettingsItem(
            title = short.ifBlank { stringResource(R.string.md_hooks_unnamed) },
            onClick = { editing = event to index },
            shape = shape,
            icon = R.drawable.ic_terminal,
            subtitle = listOf(full.takeIf { it != short }.orEmpty(), detail).filter { it.isNotBlank() }.joinToString("\n"),
            trailing = {
                Box(
                    Modifier.pressToggleable(CircleShape, hook.enabled) { on ->
                        save(event, list.toMutableList().also { it[index] = hook.copy(enabled = on) })
                    },
                ) { ToggleSwitch(checked = hook.enabled, onCheckedChange = null) }
            },
        )
    }

    private fun testAll(
        event: String,
        list: List<HookIntent>,
    ) {
        Bg.run("hook-test-all") {
            val results = list.filter { it.enabled }.map { SessionHooks.send(this@AutomationActivity, it, event) }
            runOnUiThread { toast(results.joinToString("\n").ifEmpty { getString(R.string.md_hooks_none_enabled) }) }
        }
    }

    // ---- Editor ----

    @Composable
    private fun EditorPage(
        event: String,
        index: Int,
    ) {
        val list = hooks.value[event].orEmpty()
        val original = remember(event, index) { list.getOrNull(index) ?: HookIntent() }
        var target by remember { mutableStateOf(original.target) }
        var action by remember { mutableStateOf(original.action) }
        var pkg by remember { mutableStateOf(original.packageName) }
        var cls by remember { mutableStateOf(original.className) }
        var data by remember { mutableStateOf(original.data) }
        var mime by remember { mutableStateOf(original.mimeType) }
        var cats by remember { mutableStateOf(original.categories.joinToString(", ")) }
        val extras = remember { mutableStateListOf<Extra>().apply { addAll(original.extras) } }
        var picking by remember { mutableStateOf(false) }

        fun collect() =
            HookIntent(
                target = target,
                action = action.trim(),
                packageName = pkg.trim(),
                className = cls.trim(),
                data = data.trim(),
                mimeType = mime.trim(),
                categories = cats.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                extras = extras.map { it.copy(key = it.key.trim()) }.filter { it.key.isNotEmpty() },
                enabled = original.enabled,
            )

        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                Page(stringResource(if (index < 0) R.string.md_hooks_add else R.string.md_hooks_edit), onBack = { editing = null }) {
                    item { FieldLabel(stringResource(R.string.md_hooks_target)) }
                    item {
                        SegmentedChoice(
                            Target.entries.map { targetLabel(it) },
                            Target.entries.indexOf(target),
                            { target = Target.entries[it] },
                        )
                    }
                    item { Field(R.string.md_hooks_action, action, "com.example.ACTION") { action = it } }
                    item {
                        Field(R.string.md_hooks_package, pkg, "com.example.app", trailing = {
                            Box(
                                Modifier.size(40.dp).pressClickable(CircleShape) { picking = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_menu_grid),
                                    contentDescription = stringResource(R.string.md_hooks_pick_app),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }) { pkg = it }
                    }
                    item { Field(R.string.md_hooks_class, cls, ".MainActivity") { cls = it } }
                    item { Field(R.string.md_hooks_data, data, "https://… / tel:…") { data = it } }
                    item { Field(R.string.md_hooks_mime, mime, "text/plain") { mime = it } }
                    item { Field(R.string.md_hooks_categories, cats, "android.intent.category.DEFAULT") { cats = it } }
                    item { FieldLabel(stringResource(R.string.md_hooks_extras)) }
                    extras.forEachIndexed { i, extra ->
                        item(key = "extra_$i") {
                            ExtraRow(
                                extra,
                                onChange = { extras[i] = it },
                                onRemove = { extras.removeAt(i) },
                            )
                        }
                    }
                    item {
                        Column {
                            PillButton(
                                stringResource(R.string.md_hooks_add_extra),
                                onClick = { extras += Extra("", ExtraType.STRING, "") },
                                tone = PillTone.Tonal,
                                icon = R.drawable.ic_plus,
                                height = Defaults.PillHeightLarge,
                            )
                            Text(
                                io.github.ezn24.droidcar.phone.ui
                                    .descriptionText(stringResource(R.string.md_hooks_extra_note)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = Defaults.SpaceSmall),
                            )
                        }
                    }
                }
            }
            // Actions stay above the keyboard
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceMedium),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
            ) {
                if (index >= 0) {
                    PillButton(
                        stringResource(R.string.md_hooks_delete),
                        onClick = {
                            save(event, list.filterIndexed { i, _ -> i != index })
                            editing = null
                        },
                        tone = PillTone.Destructive,
                    )
                }
                PillButton(
                    stringResource(R.string.md_hooks_test),
                    onClick = {
                        val hook = collect()
                        val error = validate(hook)
                        if (error != null) {
                            toast(error)
                        } else {
                            Bg.run("hook-test") {
                                val result = SessionHooks.send(this@AutomationActivity, hook, event)
                                runOnUiThread { toast(result) }
                            }
                        }
                    },
                    tone = PillTone.Tonal,
                )
                PillButton(
                    stringResource(R.string.md_hooks_save),
                    onClick = {
                        val hook = collect()
                        val error = validate(hook)
                        if (error != null) {
                            toast(error)
                        } else {
                            save(event, list.toMutableList().also { if (index >= 0) it[index] = hook else it += hook })
                            editing = null
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (picking) {
            val apps = rememberApps()
            if (apps != null) {
                AppPickerDialog(
                    title = stringResource(R.string.md_hooks_pick_app),
                    apps = apps.distinctBy { it.component.packageName },
                    isSelected = { it.component.packageName == pkg.trim() },
                    onPick = { pkg = it.component.packageName },
                    onDismiss = { picking = false },
                    searchPlaceholder = stringResource(R.string.search_desktop_apps),
                    emptyText = stringResource(R.string.no_matching_apps),
                    matches = { q, e -> matchesAppSearch(q, e.label, e.component.packageName) },
                )
            }
        }
    }

    @Composable
    private fun ExtraRow(
        extra: Extra,
        onChange: (Extra) -> Unit,
        onRemove: () -> Unit,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = Defaults.SpaceSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TextInput(extra.key, stringResource(R.string.md_hooks_extra_key), { onChange(extra.copy(key = it)) }, Modifier.weight(1f))
            // Tap cycles string / int / long / boolean / float
            Box(
                Modifier
                    .height(48.dp)
                    .pressClickable(Defaults.PillShape) {
                        onChange(extra.copy(type = ExtraType.entries[(extra.type.ordinal + 1) % ExtraType.entries.size]))
                    }.background(MaterialTheme.colorScheme.secondaryContainer, Defaults.PillShape)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    extra.type.name.lowercase(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            TextInput(extra.value, stringResource(R.string.md_hooks_extra_value), { onChange(extra.copy(value = it)) }, Modifier.weight(1f))
            Box(Modifier.size(36.dp).pressClickable(CircleShape, onClick = onRemove), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.md_hooks_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    private fun validate(hook: HookIntent): String? {
        if (hook.action.isEmpty() && hook.className.isEmpty() && hook.packageName.isEmpty() && hook.data.isEmpty()) {
            return getString(R.string.md_hooks_err_empty)
        }
        if (hook.className.isNotEmpty() && hook.packageName.isEmpty()) return getString(R.string.md_hooks_err_class)
        return runCatching { SessionHooks.build(hook) }.exceptionOrNull()?.let { getString(R.string.md_hooks_err_extra, it.message) }
    }

    // ---- Widgets ----

    /** Page with the same top bar as the phone's settings subpages. */
    @Composable
    private fun Page(
        title: String,
        onBack: () -> Unit,
        body: LazyListScope.() -> Unit,
    ) {
        val list = rememberLazyListState()
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 8 } }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Surface(color = MaterialTheme.colorScheme.background, shadowElevation = if (scrolled) 3.dp else 0.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(48.dp).pressClickable(CircleShape, onClick = onBack), contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(R.drawable.ic_chev_left),
                            contentDescription = stringResource(R.string.sp_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.pageTitle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = Defaults.SpaceLarge,
                        end = Defaults.SpaceLarge,
                        top = Defaults.SpaceSmall,
                        bottom = Defaults.SpaceExtraLarge,
                    ),
            ) {
                body()
                item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }
    }

    @Composable
    private fun FieldLabel(text: String) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = Defaults.SpaceLarge, bottom = Defaults.SpaceSmall),
        )
    }

    @Composable
    private fun Field(
        label: Int,
        value: String,
        hint: String,
        trailing: (@Composable () -> Unit)? = null,
        onChange: (String) -> Unit,
    ) {
        Column {
            FieldLabel(stringResource(label))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextInput(value, hint, onChange, Modifier.weight(1f))
                if (trailing != null) {
                    Spacer(Modifier.width(4.dp))
                    trailing()
                }
            }
        }
    }

    /** Single-line field in the look of the phone's search field. */
    @Composable
    private fun TextInput(
        value: String,
        hint: String,
        onChange: (String) -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier
                .heightIn(min = 48.dp)
                .background(scheme.surfaceContainerHighest, RoundedCornerShape(Defaults.CornerMedium))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    /** The launchable apps, from the shared cache or scanned in the background (null while scanning). */
    @Composable
    private fun rememberApps(): List<VirtualLauncher.AppEntry>? {
        val context = LocalContext.current.applicationContext
        val apps by produceState(VirtualLauncher.peekCachedApps()?.takeIf { it.isNotEmpty() }) {
            if (value == null) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching { VirtualLauncher.launchableApps(context).also { VirtualLauncher.adoptAppsCache(it) } }
                            .getOrDefault(emptyList())
                    }
            }
        }
        return apps
    }

    @Composable
    private fun targetLabel(target: Target): String =
        stringResource(
            when (target) {
                Target.BROADCAST -> R.string.md_hooks_target_broadcast
                Target.ACTIVITY -> R.string.md_hooks_target_activity
                Target.SERVICE -> R.string.md_hooks_target_service
            },
        )

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        val EVENTS =
            listOf(
                SessionHooks.EVENT_CONNECTED to R.string.md_hooks_connected,
                SessionHooks.EVENT_DISCONNECTED to R.string.md_hooks_disconnected,
            )
    }
}
