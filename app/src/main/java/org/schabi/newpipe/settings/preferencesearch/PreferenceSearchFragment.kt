package org.schabi.newpipe.settings.preferencesearch

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.Fragment
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsResourceRegistry
import org.schabi.newpipe.ui.settings.SettingsSearchLabels
import org.schabi.newpipe.ui.settings.SettingsSearchRow
import org.schabi.newpipe.ui.settings.SettingsSearchScreen
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ThemeHelper

class PreferenceSearchFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val searcher = buildSettingsSearchIndex(requireContext())
        val indexedRows = mutableMapOf<String, PreferenceSearchItem>()
        val search: (String) -> List<SettingsSearchRow> = { query ->
            searcher.searchFor(query).map { item ->
                val resourceName = resources.getResourceEntryName(item.searchIndexItemResId)
                val id = "$resourceName:${item.key}"
                indexedRows[id] = item
                SettingsSearchRow(id, item.title, item.breadcrumbs)
            }.distinctBy { it.id }
        }

        return ComposeView(requireContext()).apply {
            id = R.id.settings_search_compose
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    SettingsSearchScreen(
                        labels = SettingsSearchLabels(
                            search = stringResource(R.string.search_settings),
                            clear = stringResource(R.string.clear),
                            noResults = stringResource(R.string.search_no_results)
                        ),
                        search = search,
                        onResultSelected = { row ->
                            indexedRows[row.id]?.let {
                                (requireActivity() as PreferenceSearchResultListener)
                                    .onSearchResultClicked(it)
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.setTitleToAppCompatActivity(requireActivity(), getString(R.string.settings))
    }

    companion object {
        const val NAME = "PreferenceSearchFragment"
    }
}

internal fun buildSettingsSearchIndex(context: Context): PreferenceSearcher {
    val configuration = PreferenceSearchConfiguration()
    val parser = PreferenceParser(context, configuration)
    val searcher = PreferenceSearcher(configuration)
    SettingsResourceRegistry.getInstance().allEntries
        .filter { it.isSearchable || (MainActivity.DEBUG && it.preferencesResId == R.xml.debug_settings) }
        .forEach { searcher.add(parser.parse(it.preferencesResId)) }
    return searcher
}
