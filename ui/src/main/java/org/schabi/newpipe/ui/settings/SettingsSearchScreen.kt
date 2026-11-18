package org.schabi.newpipe.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.schabi.newpipe.design.PvcSpacing
import org.seventyfiveohmantenna.pvcpipe.ui.R

data class SettingsSearchRow(
    val id: String,
    val title: String,
    val category: String
)

data class SettingsSearchLabels(
    val search: String,
    val clear: String,
    val noResults: String
)

@Composable
fun SettingsSearchScreen(
    labels: SettingsSearchLabels,
    search: (String) -> List<SettingsSearchRow>,
    onResultSelected: (SettingsSearchRow) -> Unit,
    modifier: Modifier = Modifier,
    focusOnEntry: Boolean = true,
    initialQuery: String = ""
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var entered by rememberSaveable { mutableStateOf(false) }
    var returnFocusId by rememberSaveable { mutableStateOf<String?>(null) }
    val results = remember(query, search) { search(query) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val inputMode = LocalInputModeManager.current
    val queryFocus = remember { FocusRequester() }

    fun updateQuery(value: String) {
        query = value
        returnFocusId = null
        listState.requestScrollToItem(0)
    }

    LaunchedEffect(Unit) {
        if (!entered) {
            entered = true
            if (focusOnEntry) {
                queryFocus.requestFocus()
                if (inputMode.inputMode == InputMode.Touch) {
                    keyboard?.show()
                }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.widthIn(max = PvcSpacing.readableWidth).fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = ::updateQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(PvcSpacing.medium)
                    .focusRequester(queryFocus),
                label = { Text(labels.search) },
                singleLine = true,
                trailingIcon = if (query.isEmpty()) {
                    null
                } else {
                    {
                        IconButton(
                            onClick = {
                                updateQuery("")
                                queryFocus.requestFocus()
                            }
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_settings_search_clear),
                                contentDescription = labels.clear
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    if (results.isNotEmpty()) {
                        scope.launch { listState.scrollToItem(0) }
                    }
                })
            )

            LazyColumn(state = listState) {
                if (query.isNotBlank() && results.isEmpty()) {
                    item {
                        Text(
                            text = labels.noResults,
                            modifier = Modifier
                                .padding(PvcSpacing.medium)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
                items(results, key = { it.id }) { result ->
                    val resultFocus = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        if (result.id == returnFocusId && inputMode.inputMode != InputMode.Touch) {
                            resultFocus.requestFocus()
                        }
                    }
                    SettingsSearchResult(
                        result = result,
                        modifier = Modifier.focusRequester(resultFocus),
                        onClick = {
                            returnFocusId = result.id
                            keyboard?.hide()
                            onResultSelected(result)
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SettingsSearchResult(
    result: SettingsSearchRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PvcSpacing.minimumTouchTarget)
            .border(
                width = 2.dp,
                color = if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = MaterialTheme.shapes.small
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
                onClick = onClick
            )
            .padding(PvcSpacing.medium)
    ) {
        Text(
            text = result.title,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyLarge
        )
        if (result.category.isNotEmpty()) {
            Text(
                text = result.category,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
