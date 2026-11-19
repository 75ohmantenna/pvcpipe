package org.schabi.newpipe.fragments.list.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;

import androidx.appcompat.app.AppCompatActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.FragmentSearchBinding;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.info_list.InfoListAdapter;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.StateSaver;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34)
public class SearchDraftOwnershipTest {
    private static final String SUFFIX =
            "org.schabi.newpipe.fragments.list.search.SearchFragment$$StateSaver";

    @Test
    public void saveRecreateBackAndPaginationPreserveOwnerAndExactDraft() throws Exception {
        for (final String draft : List.of("  B  ", "")) {
            final Probe source = new Probe();
            source.editor().setQuery(draft);
            final Page page = new Page("https://fixture.invalid/page-A");
            ReflectionHelpers.setField(source, "nextPage", page);
            final Bundle saved = new Bundle();
            try (var saver = mockStatic(StateSaver.class)) {
                source.onSaveInstanceState(saved);
            }
            org.mockito.Mockito.verify(source.adapter(), org.mockito.Mockito.never())
                    .clearStreamItemList();
            assertEquals("A", source.searchString);
            assertSame(page, ReflectionHelpers.getField(source, "nextPage"));
            assertEquals(draft, saved.getString("searchDraft" + SUFFIX));
            final java.util.Queue<Object> rowsAndPage = new java.util.LinkedList<>();
            source.writeTo(rowsAndPage);
            final Probe restored = new Probe();
            restored.restoreFragmentState(parcelRoundTrip(saved));
            restored.readFrom(rowsAndPage);
            assertEquals(source.adapter().getItemsList(), restored.adapter().getItemsList());
            assertSame(page, ReflectionHelpers.getField(restored, "nextPage"));
            restored.bindEditor();
            assertEquals(draft, restored.editor().getQuery());
            assertEquals("A", restored.searchString);
            restored.finishLoading();
            ReflectionHelpers.setField(restored, "suggestionsPanelVisible", true);
            assertTrue(restored.onBackPressed());
            assertEquals("A", restored.editor().getQuery());
            assertEquals("A", restored.searchString);
            try (var extractor = mockStatic(ExtractorHelper.class)) {
                extractor.when(() -> ExtractorHelper.getMoreSearchItems(
                        -1, "A", List.of(), List.of(), page)).thenReturn(Single.never());
                restored.loadMoreItems();
                extractor.verify(() -> ExtractorHelper.getMoreSearchItems(
                        -1, "A", List.of(), List.of(), page));
            }
        }
    }

    @Test
    public void loadingResumeKeepsDraftAndExplicitSubmissionChangesOwner() {
        final Probe source = new Probe();
        source.editor().setQuery("");
        source.markLoading();
        final Bundle saved = new Bundle();
        try (var saver = mockStatic(StateSaver.class)) {
            source.onSaveInstanceState(saved);
        }
        final Probe restored = new Probe();
        restored.restoreFragmentState(parcelRoundTrip(saved));
        restored.bindEditor();
        assertEquals("A", restored.searchString);
        restored.onResume();
        assertEquals("A", restored.searchString);
        assertEquals("", restored.editor().getQuery());
        assertEquals(1, restored.loads);
        restored.editor().setQuery("B");
        restored.submitDraft();
        assertEquals("B", restored.searchString);
        assertEquals(2, restored.loads);
    }

    @Test
    public void legacyKeyRemainsReadableWithoutInventingADifferentOwner() {
        final Bundle legacy = new Bundle();
        legacy.putString("searchString" + SUFFIX, "legacy ambiguous value");
        final Probe fragment = new Probe();
        fragment.restoreFragmentState(parcelRoundTrip(legacy));
        fragment.bindEditor();
        assertEquals("legacy ambiguous value", fragment.searchString);
        assertEquals(fragment.searchString, fragment.editor().getQuery());
    }

    private static Bundle parcelRoundTrip(final Bundle saved) {
        final android.os.Parcel parcel = android.os.Parcel.obtain();
        try {
            saved.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return parcel.readBundle(SearchFragment.class.getClassLoader());
        } finally {
            parcel.recycle();
        }
    }

    private static final class Probe extends SearchFragment {
        private int loads;

        Probe() {
            final var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                    R.style.DarkTheme);
            activity = mock(AppCompatActivity.class);
            ReflectionHelpers.setField(this, "searchBinding",
                    FragmentSearchBinding.inflate(LayoutInflater.from(context)));
            ReflectionHelpers.setField(this, "historyRecordManager",
                    mock(HistoryRecordManager.class));
            ReflectionHelpers.setField(this, "suggestionDisposable", Disposable.empty());
            infoListAdapter = mock(InfoListAdapter.class);
            when(infoListAdapter.getItemsList()).thenReturn(
                    new ArrayList<>(List.of(mock(InfoItem.class))));
            searchString = "A";
            lastSearchedString = "A";
            searchViewModel = mock(SearchViewModel.class);
            bindEditor();
        }

        void bindEditor() {
            ReflectionHelpers.setField(this, "searchControls", null);
            ReflectionHelpers.callInstanceMethod(this, "initSearchControls");
        }

        SearchControls editor() {
            return ReflectionHelpers.getField(this, "searchControls");
        }

        void submitDraft() {
            final SearchControls.Actions actions = ReflectionHelpers.getField(editor(), "actions");
            actions.submit(editor().getQuery());
        }

        InfoListAdapter adapter() {
            return infoListAdapter;
        }

        void markLoading() {
            wasLoading.set(true);
        }

        void finishLoading() {
            isLoading.set(false);
        }

        @Override
        protected void hideKeyboardSearch() {
            // No keyboard in this controlled fragment fixture.
        }

        @Override
        public void showListFooter(final boolean show) {
            // No RecyclerView layout needed to verify extraction ownership.
        }

        @Override
        public void startLoading(final boolean forceLoad) {
            loads++;
        }
    }
}
