package org.schabi.newpipe.fragments.list.search

import android.text.Html
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentSearchBinding
import org.schabi.newpipe.extractor.MetaInfo
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.text.InternalUrlsHandler

internal class SearchControls(
    binding: FragmentSearchBinding,
    model: SearchViewModel,
    initialQuery: String?,
    private val showComposeFilters: Boolean,
    private val actions: Actions
) {
    interface Actions {
        fun draftChanged(draft: String)
        fun editorFocused()
        fun submit(query: String)
        fun clear()
        fun deleteSuggestion(item: SuggestionItem, confirm: Boolean)
        fun showPresets()
    }

    private val context = binding.root.context
    private var value by mutableStateOf(initialQuery.orEmpty().asEditorValue())
    private var editorHint by mutableStateOf(context.getString(R.string.search))
    private var suggestionItems by mutableStateOf(emptyList<SuggestionItem>())
    private var correction by mutableStateOf<String?>(null)
    private var corrected by mutableStateOf(false)
    private var metaHtml by mutableStateOf<String?>(null)
    private var keyboardRequest by mutableStateOf<Pair<Int, Boolean>?>(null)
    private var editorFocused = false

    init {
        binding.searchControls.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    Surface {
                        SearchEditor(
                            onFilterOpened = { requestKeyboard(false) },
                            model = model
                        )
                    }
                }
            }
        }
        binding.suggestionsPanel.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { PvcAppTheme { Surface { Suggestions() } } }
        }
    }

    fun isEditorFocused() = editorFocused

    fun setQuery(query: String?) {
        val next = query.orEmpty()
        val textChanged = value.text != next
        value = next.asEditorValue()
        if (textChanged) actions.draftChanged(next)
    }

    fun setHint(text: String) {
        editorHint = text
    }

    fun setSuggestions(items: List<SuggestionItem>) {
        suggestionItems = items.distinctBy { it.query }
    }

    fun setCorrection(query: String?, isCorrected: Boolean) {
        correction = query?.takeIf { it.isNotEmpty() }
        corrected = isCorrected
    }

    fun setMetaInfo(items: Array<MetaInfo>?) {
        val preferences = SettingsPreferences.get(context)
        metaHtml = items?.takeIf {
            it.isNotEmpty() && preferences.getBoolean(
                context.getString(R.string.show_meta_info_key),
                true
            )
        }?.let { ExtractorHelper.getMetaInfoHtml(it.asList()) }
    }

    fun requestKeyboard(show: Boolean) {
        keyboardRequest = ((keyboardRequest?.first ?: 0) + 1) to show
    }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
    @Composable
    private fun SearchEditor(onFilterOpened: () -> Unit, model: SearchViewModel) {
        val focusRequester = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        var filtersOpen by rememberSaveable { mutableStateOf(false) }

        LaunchedEffect(keyboardRequest) {
            when (keyboardRequest?.second) {
                true -> {
                    focusRequester.requestFocus()
                    keyboard?.show()
                }

                false -> {
                    keyboard?.hide()
                    focusManager.clearFocus(force = true)
                }

                null -> Unit
            }
        }

        Column(
            Modifier.fillMaxWidth()
                .semantics { testTagsAsResourceId = true }
        ) {
            Row(
                Modifier.widthIn(max = 840.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { next ->
                        val textChanged = value.text != next.text
                        value = next
                        if (textChanged) actions.draftChanged(next.text)
                    },
                    modifier = Modifier.weight(1f)
                        .testTag("toolbar_search_edit_text")
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            val gainedFocus = it.isFocused && !editorFocused
                            editorFocused = it.isFocused
                            if (gainedFocus) actions.editorFocused()
                        },
                    label = { Text(editorHint) },
                    trailingIcon = {
                        IconButton(onClick = actions::clear) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.submit(value.text) })
                )
                IconButton(onClick = { actions.submit(value.text) }) {
                    Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search))
                }
                if (showComposeFilters) {
                    IconButton(onClick = {
                        onFilterOpened()
                        filtersOpen = true
                    }) {
                        Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.filter))
                    }
                }
            }

            correction?.let { query ->
                val formatted = stringResource(
                    if (corrected) R.string.search_showing_result_for else R.string.did_you_mean,
                    "<b><i>${Html.escapeHtml(query)}</i></b>"
                )
                Text(
                    remember(formatted) { AnnotatedString.fromHtml(formatted) },
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = { actions.submit(query) },
                        onLongClick = {
                            setQuery(query)
                            requestKeyboard(true)
                        }
                    ).padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            metaHtml?.let { html ->
                SearchMetadata(
                    html = html,
                    onOpenLink = { url ->
                        if (!InternalUrlsHandler.handleUrlDescriptionTimestamp(context, url)) {
                            ShareUtils.openUrlInApp(context, url)
                        }
                    },
                    onCopyLink = { url -> ShareUtils.copyToClipboard(context, url) }
                )
                HorizontalDivider()
            }
        }

        if (filtersOpen) {
            SearchFilterControls(
                model = model,
                onDismiss = { filtersOpen = false },
                onPresets = actions::showPresets
            )
        }
    }

    @Composable
    private fun Suggestions() {
        val listState = rememberLazyListState()
        val items = suggestionItems
        LaunchedEffect(items) {
            if (items.isNotEmpty()) listState.scrollToItem(0)
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 840.dp).fillMaxSize().align(Alignment.TopCenter),
                state = listState
            ) {
                items(items, key = { it.query }) { item ->
                    if (item.fromHistory) {
                        val dismissState = rememberSwipeToDismissBoxState()
                        val scope = rememberCoroutineScope()
                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {},
                            onDismiss = {
                                actions.deleteSuggestion(item, false)
                                // Keep the row available until the database reports deletion.
                                scope.launch { dismissState.reset() }
                            }
                        ) {
                            SuggestionRow(item)
                        }
                    } else {
                        SuggestionRow(item)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun SuggestionRow(item: SuggestionItem) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .background(MaterialTheme.colorScheme.surface)
                .combinedClickable(
                    onClick = { actions.submit(item.query) },
                    onLongClick = if (item.fromHistory) {
                        { actions.deleteSuggestion(item, true) }
                    } else {
                        null
                    }
                )
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(if (item.fromHistory) R.drawable.ic_history else R.drawable.ic_search),
                contentDescription = null
            )
            Text(item.query, Modifier.weight(1f).padding(horizontal = 12.dp))
            IconButton(onClick = {
                setQuery(item.query)
                requestKeyboard(true)
            }) {
                Icon(
                    painterResource(R.drawable.ic_search_add),
                    stringResource(R.string.insert_search_suggestion, item.query)
                )
            }
        }
    }

    private fun String.asEditorValue() = TextFieldValue(this, TextRange(length))
}
