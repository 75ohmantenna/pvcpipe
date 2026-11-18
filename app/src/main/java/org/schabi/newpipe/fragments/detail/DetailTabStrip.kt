package org.schabi.newpipe.fragments.detail

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.viewpager.widget.ViewPager
import org.schabi.newpipe.util.PvcAppTheme

internal class DetailTabStrip(view: ComposeView, private val pager: ViewPager) {
    private var labels by mutableStateOf<List<Int>>(emptyList())
    private var selected by mutableStateOf(0)
    private val pageChangeListener = object : ViewPager.SimpleOnPageChangeListener() {
        override fun onPageSelected(position: Int) {
            selected = position
        }
    }

    init {
        pager.addOnPageChangeListener(pageChangeListener)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            PvcAppTheme {
                DetailTabs(labels, selected) { pager.currentItem = it }
            }
        }
    }

    fun update(adapter: TabAdapter) {
        labels = (0 until adapter.count).map(adapter::getDetailTabDescription)
        selected = pager.currentItem
    }

    fun detach() {
        pager.removeOnPageChangeListener(pageChangeListener)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailTabs(labels: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    if (labels.size < 2) return
    val current = selected.coerceIn(labels.indices)
    PrimaryTabRow(selectedTabIndex = current) {
        labels.forEachIndexed { index, label ->
            Tab(
                selected = index == current,
                onClick = { onSelect(index) },
                modifier = Modifier.heightIn(min = 48.dp),
                text = { Text(stringResource(label), textAlign = TextAlign.Center) }
            )
        }
    }
}
