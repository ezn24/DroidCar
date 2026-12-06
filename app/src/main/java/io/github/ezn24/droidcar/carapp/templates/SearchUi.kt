/*
 * Ported from AARE (https://github.com/prototux/AARE), licensed under the GNU General Public License v3.0
 * (same as DroidCar); see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carapp.templates

import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.SearchTemplate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.carapp.LocalCarDimens

/**
 * SearchTemplate: a search field in the header, results below; typing goes through the system input method.
 * Typing is refused while driving (like Android Auto); results stay usable.
 */
@Composable
internal fun SearchTemplateView(t: SearchTemplate) {
    val host = LocalTemplateHost.current
    val d = LocalCarDimens.current
    val delegate = t.searchCallbackDelegate
    // local text state: the app echoes results, not the text, so we own what is typed
    var query by remember { mutableStateOf(t.initialSearchText.orEmpty()) }
    var keyboardWanted by remember { mutableStateOf(t.isShowKeyboardByDefault) }
    val keyboard = keyboardWanted && !host.driving

    fun changed(text: String) {
        query = text
        safeCall("onSearchTextChanged") { delegate.sendSearchTextChanged(text, host.done) }
    }
    val ime =
        ImeInput(
            KeyboardMode.Text,
            ImeAction.Search,
            onChange = ::changed,
            onSubmit = {
                keyboardWanted = false
                safeCall("onSearchSubmitted") { delegate.sendSearchSubmitted(query, host.done) }
            },
            onFocusLost = { keyboardWanted = false },
        )

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().height(d.touchTarget + 20.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            t.headerAction?.let {
                ActionView(it, ActionLook.Header)
                Spacer(Modifier.width(8.dp))
            }
            CarTextField(
                value = query,
                hint = t.searchHint ?: stringResource(R.string.carhost_media_action_search),
                editing = keyboard,
                onFocus = {
                    if (host.driving) host.showParkedOnlyMessage() else keyboardWanted = true
                },
                onClear = { changed("") },
                modifier = Modifier.weight(1f),
                leadingIcon = Icons.Rounded.Search,
                ime = ime,
            )
            ActionStripView(t.actionStrip, ActionLook.Strip, vertical = false, Modifier.padding(start = 12.dp))
        }
        // The system keyboard covers the bottom of the window (adjustResize); results fill what is left
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = t.itemList
            when {
                t.isLoading -> LoadingBox()
                list != null && list.items.isNotEmpty() ->
                    ItemListView(listOf(ListSection(null, list)), ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
                list != null && query.isNotEmpty() && !keyboard ->
                    EmptyMessage(
                        list.noItemsMessage,
                        stringResource(R.string.carhost_tpl_no_results),
                    )
            }
        }
    }
}
