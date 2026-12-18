package io.github.remdee13.pavlovtv.ui.search

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.data.TvSource
import io.github.remdee13.pavlovtv.search.SearchMatch
import io.github.remdee13.pavlovtv.search.SearchTargets
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.components.SectionTitle
import io.github.remdee13.pavlovtv.ui.home.AppTile
import io.github.remdee13.pavlovtv.ui.home.InputTile
import io.github.remdee13.pavlovtv.ui.home.inputIcon
import io.github.remdee13.pavlovtv.ui.home.inputTitles
import io.github.remdee13.pavlovtv.ui.settings.GlassTextField
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import kotlinx.coroutines.delay

class SearchActions(
    /** Ask the TV's speech recognizer; the text comes back as a new query. */
    val listen: () -> Unit,
    val launchApp: (AppEntry) -> Unit,
    val appOptions: (AppEntry) -> Unit,
    val openInput: (TvSource) -> Unit,
    val open: (Intent) -> Unit,
)

/**
 * Voice and text search inside the launcher: installed apps and the TV's inputs first,
 * then the same words in YouTube or in the TV's own search.
 */
@Composable
fun SearchScreen(
    vm: LauncherViewModel,
    query: String,
    onQueryChange: (String) -> Unit,
    /** Grows with every spoken query, to jump straight to the best result. */
    spoken: Int,
    onBack: () -> Unit,
    actions: SearchActions,
) {
    val context = LocalContext.current
    val apps by vm.allApps.collectAsState()
    val inputs by vm.inputs.collectAsState()
    val titles = inputTitles(inputs)
    val field = remember { FocusRequester() }
    val speak = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    // Opening search starts listening: focus waits on "Speak", not on the field, which would
    // bring up the on-screen keyboard under the voice prompt.
    val canListen = remember { SearchTargets.canListen(context) }
    val q = query.trim()
    val foundApps = remember(q, apps) { if (q.isEmpty()) emptyList() else SearchMatch.rank(q, apps) { it.label } }
    val foundInputs = remember(q, inputs, titles) {
        if (q.isEmpty()) emptyList() else inputs.indices.filter { SearchMatch.score(q, titles[it]) != null }
    }
    val youtube = remember(q) { if (q.isEmpty()) null else SearchTargets.youtube(context, q) }
    val everywhere = remember(q) { if (q.isEmpty()) null else SearchTargets.everywhere(context, q) }
    // The first thing in reading order takes focus after a spoken query.
    val first = when {
        foundApps.isNotEmpty() -> 0
        foundInputs.isNotEmpty() -> 1
        youtube != null -> 2
        everywhere != null -> 3
        else -> -1
    }
    LaunchedEffect(spoken) {
        if (spoken > 0 && first >= 0) {
            delay(150)
            runCatching { firstResult.requestFocus() }
        }
    }

    ScreenLayer(onBack = onBack, scrim = Color.Black.copy(alpha = 0.62f), initialFocus = if (canListen) speak else field) {
        Column(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.search_title), style = Type.clock.copy(fontSize = 28.sp))
                Spacer(Modifier.width(20.dp))
                GlassTextField(
                    query,
                    onQueryChange,
                    stringResource(R.string.search_placeholder),
                    modifier = Modifier.weight(1f),
                    focusRequester = field,
                    imeAction = ImeAction.Search,
                    onAction = { if (first >= 0) runCatching { firstResult.requestFocus() } },
                )
                Spacer(Modifier.width(14.dp))
                GlassButton(stringResource(R.string.search_speak), actions.listen, icon = Icons.Outlined.Mic, focusRequester = speak, accent = true)
            }
            if (q.isEmpty()) {
                Text(stringResource(R.string.search_hint), style = Type.body, color = Palette.TextSecondary)
                return@Column
            }
            if (foundApps.isEmpty() && foundInputs.isEmpty()) {
                Text(stringResource(R.string.search_nothing), style = Type.body, color = Palette.TextSecondary)
            }
            if (foundApps.isNotEmpty()) {
                SectionTitle(stringResource(R.string.search_apps))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    itemsIndexed(foundApps, key = { _, app -> app.key }) { i, app ->
                        AppTile(
                            app = app,
                            onClick = { actions.launchApp(app) },
                            onLongClick = { actions.appOptions(app) },
                            focusRequester = if (i == 0 && first == 0) firstResult else null,
                        )
                    }
                }
            }
            if (foundInputs.isNotEmpty()) {
                SectionTitle(stringResource(R.string.search_inputs))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    foundInputs.forEachIndexed { i, index ->
                        val source = inputs[index]
                        InputTile(
                            title = titles[index],
                            icon = inputIcon(source.kind),
                            onClick = { actions.openInput(source) },
                            subtitle = source.device,
                            dimmed = !source.connected,
                            focusRequester = if (i == 0 && first == 1) firstResult else null,
                        )
                    }
                }
            }
            if (youtube != null || everywhere != null) {
                SectionTitle(stringResource(R.string.search_more))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    youtube?.let { intent ->
                        GlassButton(
                            stringResource(R.string.search_youtube, q),
                            { actions.open(intent) },
                            icon = Icons.Outlined.SmartDisplay,
                            focusRequester = if (first == 2) firstResult else null,
                        )
                    }
                    everywhere?.let { intent ->
                        GlassButton(
                            stringResource(R.string.search_everywhere, q),
                            { actions.open(intent) },
                            icon = Icons.Outlined.Search,
                            focusRequester = if (first == 3) firstResult else null,
                        )
                    }
                }
            }
        }
    }
}
