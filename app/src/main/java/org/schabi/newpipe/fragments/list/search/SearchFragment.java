package org.schabi.newpipe.fragments.list.search;

import static org.schabi.newpipe.extractor.utils.Utils.isBlank;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import org.schabi.newpipe.App;
import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.FragmentSearchBinding;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ReCaptchaActivity;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.MetaInfo;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.search.filter.FilterItem;
import org.schabi.newpipe.extractor.search.filter.LibraryStringIds;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.list.BaseListFragment;
import org.schabi.newpipe.fragments.list.search.filter.SearchFilterLogic;
import org.schabi.newpipe.ktx.ExceptionUtils;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.pvc.feature.savesearchpresets.ui.PresetListDialogFragment;
import org.schabi.newpipe.settings.NewPipeSettings;
import org.schabi.newpipe.settings.SettingsPreferences;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.NavigationHelper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.reactivex.rxjava3.subjects.PublishSubject;

public class SearchFragment extends BaseListFragment<SearchInfo, ListExtractor.InfoItemsPage<?>>
        implements BackPressable {
    private static final String STATE_SUFFIX =
            "org.schabi.newpipe.fragments.list.search.SearchFragment$$StateSaver";

    /*//////////////////////////////////////////////////////////////////////////
    // Search
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * The suggestions will only be fetched from network if the query meet this threshold (>=).
     * (local ones will be fetched regardless of the length)
     */
    private static final int THRESHOLD_NETWORK_SUGGESTION = 1;

    /**
     * How much time have to pass without emitting a item (i.e. the user stop typing)
     * to fetch/show the suggestions, in milliseconds.
     */
    private static final int SUGGESTIONS_DEBOUNCE = 120; //ms
    private final PublishSubject<String> suggestionPublisher = PublishSubject.create();

    protected int serviceId = Constants.NO_SERVICE_ID;

    // these three represents the current search query
    String searchString;

    List<FilterItem> selectedContentFilter = new ArrayList<>();

    List<FilterItem> selectedSortFilter = new ArrayList<>();

    // The editor may differ from the query that owns the current results and next page.
    @Nullable
    private String searchDraft;

    // these represents the last search
    String lastSearchedString;

    String searchSuggestion;

    boolean isCorrectedSearch;

    MetaInfo[] metaInfo;

    boolean wasSearchFocused = false;

    @Nullable
    private Page nextPage;
    private boolean showLocalSuggestions = true;
    private boolean showRemoteSuggestions = true;

    private Disposable searchDisposable;
    private Disposable suggestionDisposable;
    private final CompositeDisposable disposables = new CompositeDisposable();

    private HistoryRecordManager historyRecordManager;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    private FragmentSearchBinding searchBinding;

    private SearchControls searchControls;
    private boolean suggestionsPanelVisible;

    ArrayList<Integer> userSelectedContentFilterList;

    ArrayList<Integer> userSelectedSortFilterList = null;

    protected SearchViewModel searchViewModel;
    protected SearchFilterLogic.Factory.Variant logicVariant =
            SearchFilterLogic.Factory.Variant.SEARCH_FILTER_LOGIC_DEFAULT;


    public static SearchFragment getInstance(final int serviceId, final String searchString) {
        final SearchFragment searchFragment;
        final App app = App.getInstance();


        final String searchUi = SettingsPreferences.get(app)
                .getString(app.getString(R.string.search_filter_ui_key),
                        app.getString(R.string.search_filter_ui_value));
        if (app.getString(R.string.search_filter_ui_option_menu_legacy_key).equals(searchUi)) {
            searchFragment = new SearchFragmentLegacy();
        } else {
            searchFragment = new SearchFragment();
        }

        searchFragment.setQuery(serviceId, searchString);

        if (!TextUtils.isEmpty(searchString)) {
            searchFragment.setSearchOnResume();
        }

        return searchFragment;
    }

    /**
     * Set wasLoading to true so when the fragment onResume is called, the initial search is done.
     */
    private void setSearchOnResume() {
        wasLoading.set(true);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Fragment's LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onAttach(@NonNull final Context context) {
        super.onAttach(context);

        final SharedPreferences prefs = SettingsPreferences.get(activity);
        showLocalSuggestions = NewPipeSettings.showLocalSearchSuggestions(activity, prefs);
        showRemoteSuggestions = NewPipeSettings.showRemoteSearchSuggestions(activity, prefs);

        historyRecordManager = new HistoryRecordManager(context);
    }

    @Override
    protected boolean useComposeBrowseList() {
        return true;
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {

        if (userSelectedContentFilterList == null) {
            userSelectedContentFilterList = new ArrayList<>();
        }

        if (userSelectedSortFilterList == null) {
            userSelectedSortFilterList = new ArrayList<>();
        }

        initViewModel();

        // observe the content/sort filter items lists
        searchViewModel.getSelectedContentFilterItemListLiveData().observe(
                getViewLifecycleOwner(), filterItems -> selectedContentFilter = filterItems);
        searchViewModel.getSelectedSortFilterItemListLiveData().observe(
                getViewLifecycleOwner(), filterItems -> selectedSortFilter = filterItems);

        // Observe the content/sort filter IDs so they can be saved with the fragment state.
        searchViewModel.getUserSelectedContentFilterListLiveData().observe(
                getViewLifecycleOwner(), filterIds -> userSelectedContentFilterList = filterIds);
        searchViewModel.getUserSelectedSortFilterListLiveData().observe(
                getViewLifecycleOwner(), filterIds -> userSelectedSortFilterList = filterIds);

        searchViewModel.getDoSearchLiveData().observe(
                getViewLifecycleOwner(), doSearch -> {
                    if (doSearch) {
                        selectedFilters(selectedContentFilter, selectedSortFilter);
                        searchViewModel.weConsumedDoSearchLiveData();
                    }
                });

        return inflater.inflate(R.layout.fragment_search, container, false);
    }

    protected void initViewModel() {
        searchViewModel = new ViewModelProvider(this, SearchViewModel.Companion
                .getFactory(
                        requireContext(),
                        serviceId,
                        logicVariant,
                        userSelectedContentFilterList,
                        userSelectedSortFilterList))
                .get(SearchViewModel.class);
    }

    @Override
    public void onViewCreated(@NonNull final View rootView, final Bundle savedInstanceState) {
        searchBinding = FragmentSearchBinding.bind(rootView);
        super.onViewCreated(rootView, savedInstanceState);

        initSearchControls();
        updateSearchHint(searchViewModel.getSearchFilterLogic().getSelectedContentFilterItems());
    }

    private void initSearchControls() {
        searchControls = new SearchControls(searchBinding, searchViewModel,
                getSearchEditString(), showComposeFilters(), new SearchControls.Actions() {
                    @Override
                    public void draftChanged(final String draft) {
                        searchDraft = draft;
                        suggestionPublisher.onNext(draft.trim());
                    }

                    @Override
                    public void editorFocused() {
                        if (!isErrorPanelVisible()) {
                            showSuggestionsPanel();
                        }
                    }

                    @Override
                    public void submit(final String query) {
                        final String trimmed = query.trim();
                        searchControls.setQuery(trimmed);
                        search(trimmed);
                    }

                    @Override
                    public void clear() {
                        if (isSearchEditBlank()) {
                            NavigationHelper.gotoMainFragment(getFM());
                            return;
                        }
                        searchControls.setCorrection(null, false);
                        searchControls.setQuery("");
                        searchControls.setSuggestions(Collections.emptyList());
                        showKeyboardSearch();
                    }

                    @Override
                    public void deleteSuggestion(final SuggestionItem item, final boolean confirm) {
                        if (confirm) {
                            showDeleteSuggestionDialog(item);
                        } else {
                            SearchFragment.this.deleteSuggestion(item.query);
                        }
                    }

                    @Override
                    public void showPresets() {
                        showPresetList();
                    }
                });
    }

    @Override
    public void onStart() {
        if (DEBUG) {
            Log.d(TAG, "onStart() called");
        }
        super.onStart();
    }

    @Override
    public void onPause() {
        super.onPause();

        wasSearchFocused = searchControls != null && searchControls.isEditorFocused();

        if (searchDisposable != null) {
            searchDisposable.dispose();
        }
        if (suggestionDisposable != null) {
            suggestionDisposable.dispose();
        }
        disposables.clear();
        hideKeyboardSearch();
    }

    @Override
    public void onResume() {
        if (DEBUG) {
            Log.d(TAG, "onResume() called");
        }
        super.onResume();

        if (suggestionDisposable == null || suggestionDisposable.isDisposed()) {
            initSuggestionObserver();
        }

        if (!TextUtils.isEmpty(searchString)) {
            if (wasLoading.getAndSet(false)) {
                search(searchString);
                return;
            } else if (infoListAdapter.getItemsList().isEmpty()) {
                if (savedState == null) {
                    search(searchString);
                    return;
                } else if (!isLoading.get() && !wasSearchFocused && lastPanelError == null
                        && !hasMoreItems()) {
                    infoListAdapter.clearStreamItemList();
                    showEmptyState();
                }
            }
        }

        restoreBrowseResults();
        handleSearchSuggestion();

        searchControls.setMetaInfo(metaInfo);

        if (TextUtils.isEmpty(searchString) || wasSearchFocused) {
            showKeyboardSearch();
            showSuggestionsPanel();
        } else {
            hideKeyboardSearch();
            hideSuggestionsPanel();
        }
        wasSearchFocused = false;
    }

    @Override
    public void onDestroyView() {
        if (DEBUG) {
            Log.d(TAG, "onDestroyView() called");
        }
        searchControls = null;

        searchBinding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (searchDisposable != null) {
            searchDisposable.dispose();
        }
        if (suggestionDisposable != null) {
            suggestionDisposable.dispose();
        }
        disposables.clear();
    }

    @Override
    public void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        if (requestCode == ReCaptchaActivity.RECAPTCHA_REQUEST) {
            if (resultCode == Activity.RESULT_OK
                    && !TextUtils.isEmpty(searchString)) {
                search(searchString);
            } else {
                Log.e(TAG, "ReCaptcha failed");
            }
        } else {
            Log.e(TAG, "Request code from activity not supported [" + requestCode + "]");
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        setEmptyStateMessage(R.string.search_no_results);
        activity.findViewById(R.id.toolbar_search_container).setVisibility(View.GONE);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // State Saving
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void writeTo(final Queue<Object> objectsToSave) {
        super.writeTo(objectsToSave);
        objectsToSave.add(nextPage);
    }

    @Override
    public void readFrom(@NonNull final Queue<Object> savedObjects) throws Exception {
        super.readFrom(savedObjects);
        nextPage = (Page) savedObjects.poll();
    }

    @Override
    protected void saveFragmentState(@NonNull final Bundle state) {
        super.saveFragmentState(state);
        state.putBoolean("isCorrectedSearch" + STATE_SUFFIX, isCorrectedSearch);
        state.putString("lastSearchedString" + STATE_SUFFIX, lastSearchedString);
        state.putSerializable("metaInfo" + STATE_SUFFIX, metaInfo);
        state.putString("searchString" + STATE_SUFFIX, searchString);
        state.putString("searchDraft" + STATE_SUFFIX, searchDraft);
        state.putString("searchSuggestion" + STATE_SUFFIX, searchSuggestion);
        state.putInt("serviceId" + STATE_SUFFIX, serviceId);
        state.putIntegerArrayList("userSelectedContentFilterList" + STATE_SUFFIX,
                userSelectedContentFilterList);
        state.putIntegerArrayList("userSelectedSortFilterList" + STATE_SUFFIX,
                userSelectedSortFilterList);
        state.putBoolean("wasSearchFocused" + STATE_SUFFIX, wasSearchFocused
                || (searchControls != null && searchControls.isEditorFocused()));
    }

    @Override
    protected void restoreFragmentState(@NonNull final Bundle state) {
        super.restoreFragmentState(state);
        state.setClassLoader(getClass().getClassLoader());
        if (state.containsKey("isCorrectedSearch" + STATE_SUFFIX)) {
            isCorrectedSearch = state.getBoolean("isCorrectedSearch" + STATE_SUFFIX);
        }
        if (state.containsKey("lastSearchedString" + STATE_SUFFIX)) {
            lastSearchedString = state.getString("lastSearchedString" + STATE_SUFFIX);
        }
        if (state.containsKey("metaInfo" + STATE_SUFFIX)) {
            metaInfo = (MetaInfo[]) state.getSerializable("metaInfo" + STATE_SUFFIX);
        }
        if (state.containsKey("searchString" + STATE_SUFFIX)) {
            searchString = state.getString("searchString" + STATE_SUFFIX);
        }
        if (state.containsKey("searchDraft" + STATE_SUFFIX)) {
            searchDraft = state.getString("searchDraft" + STATE_SUFFIX);
        }
        if (state.containsKey("searchSuggestion" + STATE_SUFFIX)) {
            searchSuggestion = state.getString("searchSuggestion" + STATE_SUFFIX);
        }
        if (state.containsKey("serviceId" + STATE_SUFFIX)) {
            serviceId = state.getInt("serviceId" + STATE_SUFFIX);
        }
        if (state.containsKey("userSelectedContentFilterList" + STATE_SUFFIX)) {
            userSelectedContentFilterList =
                    state.getIntegerArrayList("userSelectedContentFilterList" + STATE_SUFFIX);
        }
        if (state.containsKey("userSelectedSortFilterList" + STATE_SUFFIX)) {
            userSelectedSortFilterList =
                    state.getIntegerArrayList("userSelectedSortFilterList" + STATE_SUFFIX);
        }
        if (state.containsKey("wasSearchFocused" + STATE_SUFFIX)) {
            wasSearchFocused = state.getBoolean("wasSearchFocused" + STATE_SUFFIX);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init's
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void reloadContent() {
        if (!TextUtils.isEmpty(searchString) || (searchControls != null
                && !isSearchEditBlank())) {
            search(!TextUtils.isEmpty(searchString)
                    ? searchString
                    : getSearchEditString());
        } else {
            if (searchControls != null) {
                searchControls.setQuery("");
                showKeyboardSearch();
            }
            hideErrorPanel();
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Menu
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreateOptionsMenu(@NonNull final Menu menu,
                                    @NonNull final MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);

        final ActionBar supportActionBar = activity.getSupportActionBar();
        if (supportActionBar != null) {
            supportActionBar.setDisplayShowTitleEnabled(false);
            supportActionBar.setDisplayHomeAsUpEnabled(true);
        }

        createMenu(menu, inflater);
    }

    protected boolean showComposeFilters() {
        return true;
    }

    protected void createMenu(@NonNull final Menu menu,
                              @NonNull final MenuInflater inflater) {
        // Search controls provide their own filter action.
    }

    private void showSuggestionsPanel() {
        if (searchControls != null && (showLocalSuggestions || showRemoteSuggestions)) {
            suggestionsPanelVisible = true;
            searchBinding.suggestionsPanel.setVisibility(View.VISIBLE);
        }
    }

    private void hideSuggestionsPanel() {
        suggestionsPanelVisible = false;
        if (searchBinding != null) {
            searchBinding.suggestionsPanel.setVisibility(View.GONE);
        }
    }

    private void showKeyboardSearch() {
        if (searchControls != null) {
            searchControls.requestKeyboard(true);
        }
    }

    protected void hideKeyboardSearch() {
        if (searchControls != null) {
            searchControls.requestKeyboard(false);
        }
    }

    private void showDeleteSuggestionDialog(final SuggestionItem item) {
        new AlertDialog.Builder(activity)
                .setTitle(item.query)
                .setMessage(R.string.delete_item_search_history)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete,
                        (dialog, which) -> deleteSuggestion(item.query))
                .show();
    }

    private void deleteSuggestion(final String query) {
        disposables.add(historyRecordManager.deleteSearchHistory(query)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(howManyDeleted -> suggestionPublisher
                                .onNext(getSearchEditString().trim()),
                        throwable -> showSnackBarError(new ErrorInfo(throwable,
                                UserAction.DELETE_FROM_HISTORY, "Deleting item failed"))));
    }

    @Override
    public boolean onBackPressed() {
        if (suggestionsPanelVisible
                && !infoListAdapter.getItemsList().isEmpty()
                && !isLoading.get()) {
            hideSuggestionsPanel();
            hideKeyboardSearch();
            searchControls.setQuery(lastSearchedString);
            return true;
        }
        return false;
    }


    private Observable<List<SuggestionItem>> getLocalSuggestionsObservable(
            final String query, final int similarQueryLimit) {
        return historyRecordManager
                .getRelatedSearches(query, similarQueryLimit, 25)
                .toObservable()
                .map(searchHistoryEntries ->
                        searchHistoryEntries.stream()
                                .map(entry -> new SuggestionItem(true, entry))
                                .collect(Collectors.toList()));
    }

    private Observable<List<SuggestionItem>> getRemoteSuggestionsObservable(final String query) {
        return ExtractorHelper
                .suggestionsFor(serviceId, query)
                .toObservable()
                .map(strings -> {
                    final List<SuggestionItem> result = new ArrayList<>();
                    for (final String entry : strings) {
                        result.add(new SuggestionItem(false, entry));
                    }
                    return result;
                });
    }

    private void initSuggestionObserver() {
        if (DEBUG) {
            Log.d(TAG, "initSuggestionObserver() called");
        }
        if (suggestionDisposable != null) {
            suggestionDisposable.dispose();
        }

        suggestionDisposable = suggestionPublisher
                .debounce(SUGGESTIONS_DEBOUNCE, TimeUnit.MILLISECONDS)
                .startWithItem(getSearchEditString().trim())
                .switchMap(query -> {
                    // Only show remote suggestions if they are enabled in settings and
                    // the query length is at least THRESHOLD_NETWORK_SUGGESTION
                    final boolean shallShowRemoteSuggestionsNow = showRemoteSuggestions
                            && query.length() >= THRESHOLD_NETWORK_SUGGESTION;

                    if (showLocalSuggestions && shallShowRemoteSuggestionsNow) {
                        return Observable.zip(
                                getLocalSuggestionsObservable(query, 3),
                                getRemoteSuggestionsObservable(query),
                                (local, remote) -> {
                                    remote.removeIf(remoteItem -> local.stream().anyMatch(
                                            localItem -> localItem.equals(remoteItem)));
                                    local.addAll(remote);
                                    return local;
                                })
                                .materialize();
                    } else if (showLocalSuggestions) {
                        return getLocalSuggestionsObservable(query, 25)
                                .materialize();
                    } else if (shallShowRemoteSuggestionsNow) {
                        return getRemoteSuggestionsObservable(query)
                                .materialize();
                    } else {
                        return Single.fromCallable(Collections::<SuggestionItem>emptyList)
                                .toObservable()
                                .materialize();
                    }
                })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        listNotification -> {
                            if (listNotification.isOnNext()) {
                                if (listNotification.getValue() != null) {
                                    handleSuggestions(listNotification.getValue());
                                }
                            } else if (listNotification.isOnError()
                                    && listNotification.getError() != null
                                    && !ExceptionUtils.isInterruptedCaused(
                                    listNotification.getError())) {
                                showSnackBarError(new ErrorInfo(listNotification.getError(),
                                        UserAction.GET_SUGGESTIONS, searchString, serviceId));
                            }
                        }, throwable -> showSnackBarError(new ErrorInfo(
                                throwable, UserAction.GET_SUGGESTIONS, searchString, serviceId)));
    }

    @Override
    protected void doInitialLoadLogic() {
        // no-op
    }

    /**
     * Perform a search.
     * @param theSearchString the trimmed search string
     */
    private void search(@NonNull final String theSearchString) {
        if (DEBUG) {
            Log.d(TAG, "search() called with: query = [" + theSearchString + "]");
        }
        if (theSearchString.isEmpty()) {
            return;
        }

        // Check if theSearchString is a URL which can be opened by NewPipe directly
        // and open it if possible.
        try {
            final StreamingService streamingService = NewPipe.getServiceByUrl(theSearchString);
            showLoading();
            disposables.add(Observable
                    .fromCallable(() -> NavigationHelper.getIntentByLink(activity,
                            streamingService, theSearchString))
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(intent -> {
                        NavigationHelper.popBrowseDestination(getFM());
                        activity.startActivity(intent);
                    }, throwable -> showTextError(getString(R.string.unsupported_url))));
            return;
        } catch (final Exception ignored) {
            // Exception occurred, it's not a url
        }

        // prepare search
        lastSearchedString = this.searchString;
        this.searchString = theSearchString;
        infoListAdapter.clearStreamItemList();
        nextPage = null;
        metaInfo = null;
        searchSuggestion = null;
        hideSuggestionsPanel();
        searchControls.setMetaInfo(null);
        searchControls.setCorrection(null, false);
        hideKeyboardSearch();

        // The write survives leaving the screen; error presentation does not retain its view.
        final int searchedServiceId = serviceId;
        final WeakReference<SearchFragment> searchFragment = new WeakReference<>(this);
        historyRecordManager.recordSearch(searchedServiceId, theSearchString, error -> {
            final SearchFragment fragment = searchFragment.get();
            if (fragment != null && fragment.isAdded() && fragment.searchBinding != null) {
                fragment.showSnackBarError(new ErrorInfo(error, UserAction.SEARCHED,
                        theSearchString, searchedServiceId));
            } else {
                Log.e("SearchFragment", "Could not save search history", error);
            }
        });

        // load search results
        suggestionPublisher.onNext(theSearchString);
        startLoading(false);
    }

    @Override
    public void startLoading(final boolean forceLoad) {
        super.startLoading(forceLoad);
        disposables.clear();
        if (searchDisposable != null) {
            searchDisposable.dispose();
        }
        searchDisposable = ExtractorHelper.searchFor(serviceId,
                searchString,
                selectedContentFilter,
                selectedSortFilter)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .doOnEvent((searchResult, throwable) -> isLoading.set(false))
                .subscribe(this::handleResult, this::onItemError);
    }

    @Override
    protected void loadMoreItems() {
        if (!Page.isValid(nextPage)) {
            return;
        }
        isLoading.set(true);
        showListFooter(true);
        if (searchDisposable != null) {
            searchDisposable.dispose();
        }
        searchDisposable = ExtractorHelper.getMoreSearchItems(
                serviceId,
                searchString,
                selectedContentFilter,
                selectedSortFilter,
                nextPage)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .doOnEvent((nextItemsResult, throwable) -> isLoading.set(false))
                .subscribe(this::handleNextItems, this::onItemError);
    }

    @Override
    protected boolean hasMoreItems() {
        return Page.isValid(nextPage);
    }

    @Override
    protected void onItemSelected(final InfoItem selectedItem) {
        super.onItemSelected(selectedItem);
        hideKeyboardSearch();
    }

    private void onItemError(final Throwable exception) {
        if (exception instanceof SearchExtractor.NothingFoundException) {
            nextPage = null;
            if (infoListAdapter.getItemsList().isEmpty()) {
                showEmptyState();
            } else {
                hideLoading();
            }
        } else {
            showError(new ErrorInfo(exception, UserAction.SEARCHED, searchString, serviceId,
                    getOpenInBrowserUrlForErrors(), requireContext()));
        }
    }

    @Nullable
    private String getOpenInBrowserUrlForErrors() {
        if (TextUtils.isEmpty(searchString)) {
            return null;
        }
        try {
            final StreamingService service = searchViewModel.getService();
            return service.getSearchQHFactory().getUrl(searchString,
                    selectedContentFilter, selectedSortFilter);
        } catch (final NullPointerException | ParsingException ignored) {
            return null;
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    public void selectedFilters(@NonNull final List<FilterItem> theSelectedContentFilter,
                                @NonNull final List<FilterItem> theSelectedSortFilter) {

        selectedContentFilter = theSelectedContentFilter;
        selectedSortFilter = theSelectedSortFilter;

        updateSearchHint(theSelectedContentFilter);
        if (searchControls != null && !TextUtils.isEmpty(searchString)) {
            search(searchString);
        }
    }

    private void updateSearchHint(final List<FilterItem> theSelectedContentFilter) {
        if (searchControls == null) {
            return;
        }
        final StreamingService service = searchViewModel.getService();
        if (service != null) {
            final boolean isNotFiltered = theSelectedContentFilter.isEmpty()
                    || theSelectedContentFilter.get(0).getNameId()
                    .equals(LibraryStringIds.SEARCH_FILTERS_ALL);
            if (isNotFiltered) {
                searchControls.setHint(
                        getString(R.string.search_with_service_name,
                                service.getServiceInfo().getName()));
            } else {
                searchControls.setHint(getString(R.string.search_with_service_name_and_filter,
                        service.getServiceInfo().getName(),
                        searchViewModel.getFilterTitle(theSelectedContentFilter.get(0),
                                requireContext())));
            }
        }
    }

    private void setQuery(final int theServiceId,
                          final String theSearchString) {
        serviceId = theServiceId;
        searchString = theSearchString;
    }

    private String getSearchEditString() {
        if (searchControls != null) {
            return searchControls.getQuery();
        }
        if (searchDraft != null) {
            return searchDraft;
        }
        return searchString == null ? "" : searchString;
    }

    private boolean isSearchEditBlank() {
        return isBlank(getSearchEditString());
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Suggestion Results
    //////////////////////////////////////////////////////////////////////////*/

    public void handleSuggestions(@NonNull final List<SuggestionItem> suggestions) {
        if (DEBUG) {
            Log.d(TAG, "handleSuggestions() called with: suggestions = [" + suggestions + "]");
        }
        if (searchControls != null) {
            searchControls.setSuggestions(suggestions);
        }

        if (suggestionsPanelVisible && isErrorPanelVisible()) {
            hideLoading();
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void hideLoading() {
        super.hideLoading();
        showListFooter(false);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Search Results
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void handleResult(@NonNull final SearchInfo result) {
        final List<Throwable> failures = result.getErrors().stream()
                .filter(error -> !(error instanceof SearchExtractor.NothingFoundException))
                .collect(Collectors.toList());
        if (!failures.isEmpty()) {
            final ErrorInfo error = new ErrorInfo(failures, UserAction.SEARCHED,
                    searchString, serviceId, getOpenInBrowserUrlForErrors(), requireContext());
            if (infoListAdapter.getItemsList().isEmpty()
                    && result.getRelatedItems().isEmpty()
                    && !Page.isValid(result.getNextPage())) {
                nextPage = null;
                showError(error);
                return;
            }
            showSnackBarError(error);
        }

        searchSuggestion = result.getSearchSuggestion();
        if (searchSuggestion != null) {
            searchSuggestion = searchSuggestion.trim();
        }
        isCorrectedSearch = result.isCorrectedSearch();

        // List<MetaInfo> cannot be bundled without creating some containers
        metaInfo = result.getMetaInfo().toArray(new MetaInfo[0]);
        searchControls.setMetaInfo(metaInfo);

        handleSearchSuggestion();

        lastSearchedString = searchString;
        nextPage = result.getNextPage();

        if (infoListAdapter.getItemsList().isEmpty()) {
            if (!result.getRelatedItems().isEmpty()) {
                infoListAdapter.addInfoItemList(result.getRelatedItems());
            } else if (!hasMoreItems()) {
                infoListAdapter.clearStreamItemList();
                showEmptyState();
                return;
            }
        }

        super.handleResult(result);
    }

    private void handleSearchSuggestion() {
        searchControls.setCorrection(searchSuggestion, isCorrectedSearch);
    }

    @Override
    public void handleNextItems(final ListExtractor.InfoItemsPage<?> result) {
        showListFooter(false);
        infoListAdapter.addInfoItemList(result.getItems());

        if (!result.getErrors().isEmpty()) {
            // nextPage should be non-null at this point, because it refers to the page
            // whose results are handled here, but let's check it anyway
            if (nextPage == null) {
                showSnackBarError(new ErrorInfo(result.getErrors(), UserAction.SEARCHED,
                        "\"" + searchString + "\" → nextPage == null", serviceId,
                        getOpenInBrowserUrlForErrors()));
            } else {
                showSnackBarError(new ErrorInfo(result.getErrors(), UserAction.SEARCHED,
                        "\"" + searchString + "\" → pageUrl: " + nextPage.getUrl() + ", "
                                + "pageIds: " + nextPage.getIds(),
                        serviceId, getOpenInBrowserUrlForErrors()));
            }
        }

        // keep the reassignment of nextPage after the error handling to ensure that nextPage
        // still holds the correct value during the error handling
        nextPage = result.getNextPage();
        super.handleNextItems(result);
        if (!hasMoreItems() && infoListAdapter.getItemsList().isEmpty()
                && result.getErrors().isEmpty()) {
            showEmptyState();
        }
    }

    @Override
    public void handleError() {
        super.handleError();
        hideSuggestionsPanel();
        hideKeyboardSearch();
    }

    private void showPresetList() {
        final FragmentManager fragmentManager = getChildFragmentManager();
        if (fragmentManager.findFragmentByTag("fragment_search_presets") == null) {
            new PresetListDialogFragment()
                    .show(fragmentManager, "fragment_search_presets");
        }
    }
}
