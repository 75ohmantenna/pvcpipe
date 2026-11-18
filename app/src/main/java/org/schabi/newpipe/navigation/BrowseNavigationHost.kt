/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.navigation

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.IdRes
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.fragments.list.channel.ChannelFragment
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment
import org.schabi.newpipe.fragments.list.kiosk.KioskFragment
import org.schabi.newpipe.fragments.list.playlist.PlaylistFragment
import org.schabi.newpipe.fragments.list.search.SearchFragment
import org.schabi.newpipe.local.feed.FeedFragment
import org.schabi.newpipe.local.library.LibraryFragment
import org.schabi.newpipe.local.subscription.SubscriptionFragment
import org.schabi.newpipe.local.subscription.SubscriptionsImportFragment
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.reflect.typeOf

/**
 * Owns browsing routes. The activity receives system Back so its player and compatibility
 * controls can consume it before browsing is popped. The fragment container hosts legacy views
 * selected by the current graph entry and never adds fragment back stack entries.
 */
class BrowseNavigationHost(
    private val activity: MainActivity,
    private val view: ComposeView,
    private val destinationChanged: Runnable,
) {
    private val fragments = activity.supportFragmentManager
    private val pending = ArrayDeque<(NavHostController) -> Unit>()
    private var controller: NavHostController? = null
    private var compatibilityEntry: NavBackStackEntry? = null
    private val refresh = Runnable {
        val nav = controller
        if (nav != null && fragments.backStackEntryCount > 0 && !fragments.isStateSaved &&
            nav.currentDestination?.hasRoute<BrowseAnchor>() == false
        ) {
            migrateLegacyBrowseStack(nav)
        }
        nav?.let(::flushPending)
        updateCompatibilityHost()
    }
    private val restoredState = activity.savedStateRegistry.consumeRestoredStateForKey(COMPATIBILITY_TAGS)
    private val mountedTags = restoredState?.getStringArrayList(COMPATIBILITY_TAGS).orEmpty().toMutableSet()
    private val savedTagsByRoot = BrowseRoot.entries.associateWith { root ->
        restoredState?.getStringArrayList(root.name).orEmpty().toMutableSet()
    }

    init {
        hosts[fragments] = WeakReference(this)
        activity.savedStateRegistry.registerSavedStateProvider(COMPATIBILITY_TAGS) {
            Bundle().apply {
                putStringArrayList(COMPATIBILITY_TAGS, ArrayList(mountedTags))
                savedTagsByRoot.forEach { (root, tags) ->
                    putStringArrayList(root.name, ArrayList(tags))
                }
            }
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                view.post(refresh)
            }

            override fun onDestroy(owner: LifecycleOwner) {
                hosts.remove(fragments)
            }
        })

        val browseBackDispatcher = object : OnBackPressedDispatcherOwner {
            override val lifecycle = activity.lifecycle
            override val onBackPressedDispatcher = OnBackPressedDispatcher()
        }
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            val navController = rememberNavController()
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides browseBackDispatcher) {
                NavHost(
                    navController = navController,
                    startDestination = BrowseAnchor,
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                ) {
                    composable<BrowseAnchor> {
                        LaunchedEffect(navController) {
                            if (navController.currentDestination?.hasRoute<BrowseAnchor>() == true) {
                                navigateRoot(navController, BrowseDestination.Home)
                            }
                        }
                    }
                    composable<BrowseDestination.Home> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Library> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Subscriptions> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.History> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Search> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Feed>(typeMap = nullableRouteTypes) { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Kiosk> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.LocalPlaylist>(typeMap = nullableRouteTypes) { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.ImportSubscriptions> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.Channel> { CompatibilityContent(navController, it) }
                    composable<BrowseDestination.RemotePlaylist> { CompatibilityContent(navController, it) }
                    composable<Replies> { CompatibilityContent(navController, it) }
                }
            }
            DisposableEffect(navController) {
                controller = navController
                onDispose {
                    view.removeCallbacks(refresh)
                    controller = null
                    compatibilityEntry = null
                }
            }
        }
    }

    val currentDestination: BrowseDestination?
        get() = controller?.currentBackStackEntry?.browseDestination()

    @get:IdRes
    val selectedRoot: Int
        get() = selectedBrowseRoot.menuItem

    private val selectedBrowseRoot: BrowseRoot
        get() = controller?.currentBackStackEntry?.savedStateHandle?.get<String>(SELECTED_ROOT)
            ?.let { name -> BrowseRoot.entries.firstOrNull { it.name == name } }
            ?: BrowseRoot.HOME

    fun navigate(destination: BrowseDestination) = dispatch { nav ->
        when (destination) {
            BrowseDestination.Home, BrowseDestination.Library,
            is BrowseDestination.Search -> navigateRoot(nav, destination)
            BrowseDestination.Bookmarks -> navigateRoot(nav, BrowseDestination.Library)
            BrowseDestination.Downloads, is BrowseDestination.Stream ->
                error("The activity handles $destination outside the browse host")
            is BrowseDestination.Feed -> if (destination.groupId == FeedGroupEntity.GROUP_ALL_ID) {
                navigateRoot(nav, destination)
            } else {
                navigateWithinRoot(nav, destination)
            }
            else -> navigateWithinRoot(nav, destination)
        }
    }

    fun selectRoot(destination: BrowseDestination) = dispatch { nav ->
        navigateRoot(nav, destination, restore = true)
    }

    @SuppressLint("RestrictedApi") // Fragment retention must include hidden entries in this stack.
    private fun navigateRoot(
        nav: NavHostController,
        destination: BrowseDestination,
        restore: Boolean = false,
    ) {
        val root = checkNotNull(destination.root())
        val current = currentDestination
        if (nav.currentDestination?.hasRoute<BrowseAnchor>() != true && selectedBrowseRoot == root) {
            if (destination == BrowseDestination.Home) {
                nav.popBackStack<BrowseDestination.Home>(inclusive = false)
            } else if (!restore && current != destination) {
                navigateWithinRoot(nav, destination)
            }
            return
        }

        val outgoing = selectedBrowseRoot
        val outgoingTags = nav.currentBackStack.value.map(::fragmentTag).filter(mountedTags::contains)
        nav.navigate(destination) {
            popUpTo<BrowseAnchor> { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        if (!restore && currentDestination != destination) {
            navigateWithinRoot(nav, destination)
        }
        nav.currentBackStackEntry?.savedStateHandle?.set(SELECTED_ROOT, root.name)
        savedTagsByRoot.getValue(outgoing).addAll(outgoingTags)
        savedTagsByRoot.getValue(root).clear()
    }

    private fun navigateWithinRoot(nav: NavHostController, destination: BrowseDestination) {
        val root = selectedBrowseRoot
        nav.navigate(destination)
        nav.currentBackStackEntry?.savedStateHandle?.set(SELECTED_ROOT, root.name)
    }

    fun popBackStack(): Boolean = controller?.let { nav ->
        val previous = nav.previousBackStackEntry
        if (previous?.destination?.hasRoute<BrowseAnchor>() != false) {
            if (selectedBrowseRoot == BrowseRoot.HOME) {
                false
            } else {
                navigateRoot(nav, BrowseDestination.Home, restore = true)
                true
            }
        } else {
            nav.popBackStack()
        }
    } == true

    fun popToSearch(): Boolean =
        currentDestination is BrowseDestination.Search ||
            controller?.popBackStack<BrowseDestination.Search>(inclusive = false) == true

    fun openCommentReplies(comment: CommentsInfoItem) = dispatch { nav ->
        closeCommentReplies()
        val root = selectedBrowseRoot
        nav.navigate(Replies)
        nav.currentBackStackEntry?.savedStateHandle?.apply {
            set(SELECTED_ROOT, root.name)
            // Until FragmentManager has mounted the legacy replies view, keep its existing
            // serializable compatibility state with the navigation entry.
            set(PENDING_REPLY, comment)
        }
    }

    fun closeCommentReplies() {
        while (controller?.currentBackStackEntry?.destination?.hasRoute<Replies>() == true) {
            if (!popBackStack()) {
                return
            }
        }
    }

    private fun dispatch(action: (NavHostController) -> Unit) {
        val nav = controller
        if (nav == null || nav.currentDestination?.hasRoute<BrowseAnchor>() == true ||
            fragments.isStateSaved || fragments.backStackEntryCount > 0
        ) {
            pending.addLast(action)
        } else {
            action(nav)
        }
    }

    private fun flushPending(nav: NavHostController) {
        while (pending.isNotEmpty() && !fragments.isStateSaved) {
            pending.removeFirst()(nav)
        }
    }

    @Composable
    private fun CompatibilityContent(nav: NavHostController, entry: NavBackStackEntry) {
        val current by nav.currentBackStackEntryAsState()
        LaunchedEffect(entry, current) {
            if (entry == current) {
                compatibilityEntry = entry
                view.post(refresh)
            }
        }
    }

    private fun migrateLegacyBrowseStack(nav: NavHostController) {
        adoptLegacyBrowseStack(fragments, activity.classLoader) { entries ->
            val transaction = fragments.beginTransaction().setReorderingAllowed(true)
            for ((route, fragment) in entries) {
                if (route != BrowseDestination.Home) {
                    nav.navigate(route ?: Replies)
                }
                val entry = checkNotNull(nav.currentBackStackEntry)
                entry.savedStateHandle[SELECTED_ROOT] = BrowseRoot.HOME.name
                val tag = fragmentTag(entry)
                if (tag !in mountedTags) {
                    transaction.add(R.id.fragment_holder, fragment, tag).detach(fragment)
                    mountedTags.add(tag)
                }
            }
            transaction.commitNow()
        }
    }

    @SuppressLint("RestrictedApi") // Include hidden navigation entries when pruning detached views.
    private fun updateCompatibilityHost() {
        val nav = controller ?: return
        val entry = compatibilityEntry ?: return
        if (entry != nav.currentBackStackEntry || fragments.isStateSaved || fragments.isDestroyed) {
            return
        }

        val tag = fragmentTag(entry)
        val current = fragments.findFragmentById(R.id.fragment_holder)
        val restored = fragments.findFragmentByTag(tag)
        val target = try {
            restored ?: createCompatibilityFragment(entry)
        } catch (exception: ExtractionException) {
            ErrorUtil.showUiErrorSnackbar(activity, "Opening browse destination", exception)
            null
        }
        if (target == null) {
            popBackStack()
            return
        }

        val liveTags = nav.currentBackStack.value.mapTo(mutableSetOf(), ::fragmentTag)
        savedTagsByRoot.values.forEach(liveTags::addAll)
        val transaction = fragments.beginTransaction().setReorderingAllowed(true)
        // FragmentManager owns the detached fragments and can look them up by tag, but its
        // getFragments() only returns added fragments. Track each legacy entry as it is mounted.
        for (obsolete in mountedTags - liveTags) {
            fragments.findFragmentByTag(obsolete)?.let(transaction::remove)
            mountedTags.remove(obsolete)
        }
        if (current != target && current != null && current.tag?.let(liveTags::contains) == true) {
            transaction.detach(current)
        } else if (current != target && current != null && current.tag?.startsWith(FRAGMENT_PREFIX) != true) {
            transaction.remove(current)
        }

        if (restored == null) {
            transaction.add(R.id.fragment_holder, target, tag)
        } else if (target.isDetached) {
            transaction.attach(target)
        }
        transaction.commitNow()
        mountedTags.add(tag)
        entry.savedStateHandle.remove<CommentsInfoItem>(PENDING_REPLY)
        destinationChanged.run()
    }

    private fun createCompatibilityFragment(entry: NavBackStackEntry): Fragment? =
        when (val destination = entry.browseDestination()) {
            BrowseDestination.Home -> MainFragment()
            BrowseDestination.Library, BrowseDestination.Bookmarks -> LibraryFragment()
            BrowseDestination.Subscriptions -> SubscriptionFragment()
            BrowseDestination.History -> LibraryFragment.forHistory()
            is BrowseDestination.Search -> withAvailableService(destination.serviceId) {
                SearchFragment.getInstance(destination.serviceId, destination.query)
            }
            is BrowseDestination.Feed -> FeedFragment.newInstance(destination.groupId, destination.name)
            is BrowseDestination.Kiosk -> withAvailableService(destination.serviceId) {
                KioskFragment.getInstance(destination.serviceId, destination.kioskId)
            }
            is BrowseDestination.LocalPlaylist -> LibraryFragment.forPlaylist(
                destination.playlistId,
                destination.name.orEmpty(),
            )
            is BrowseDestination.ImportSubscriptions -> withAvailableService(destination.serviceId) {
                SubscriptionsImportFragment.getInstance(destination.serviceId)
            }
            is BrowseDestination.Channel -> withAvailableService(destination.serviceId) {
                ChannelFragment.getInstance(destination.serviceId, destination.url, destination.title)
            }
            is BrowseDestination.RemotePlaylist -> withAvailableService(destination.serviceId) {
                PlaylistFragment.getInstance(destination.serviceId, destination.url, destination.title)
            }
            null -> if (entry.destination.hasRoute<Replies>()) {
                entry.savedStateHandle.get<CommentsInfoItem>(PENDING_REPLY)?.let(::CommentRepliesFragment)
            } else {
                null
            }
            BrowseDestination.Downloads, is BrowseDestination.Stream -> null
        }

    private inline fun withAvailableService(serviceId: Int, create: () -> Fragment): Fragment =
        if (NewPipe.getServices().any { it.serviceId == serviceId }) {
            create()
        } else {
            UnavailableServiceFragment.forService(serviceId)
        }

    private fun fragmentTag(entry: NavBackStackEntry) = FRAGMENT_PREFIX + entry.id

    @Serializable
    @SerialName("browse.anchor")
    internal data object BrowseAnchor

    @Serializable
    @SerialName("browse.replies")
    internal data object Replies

    companion object {
        private const val COMPATIBILITY_TAGS = "browse_compatibility_tags"
        private const val FRAGMENT_PREFIX = "browse_compat:"
        private const val PENDING_REPLY = "browse_pending_reply"
        private const val SELECTED_ROOT = "browse_selected_root"
        private val hosts = WeakHashMap<FragmentManager, WeakReference<BrowseNavigationHost>>()

        @JvmStatic
        fun find(fragments: FragmentManager): BrowseNavigationHost? = hosts[fragments]?.get()
    }
}

private enum class BrowseRoot(@get:IdRes val menuItem: Int) {
    HOME(R.id.browse_home),
    FEED(R.id.browse_feed),
    LIBRARY(R.id.browse_library),
    SEARCH(R.id.browse_search),
}

private fun BrowseDestination.root(): BrowseRoot? = when (this) {
    BrowseDestination.Home -> BrowseRoot.HOME
    BrowseDestination.Library, BrowseDestination.Bookmarks -> BrowseRoot.LIBRARY
    is BrowseDestination.Feed -> BrowseRoot.FEED
    is BrowseDestination.Search -> BrowseRoot.SEARCH
    else -> null
}

private fun NavBackStackEntry.browseDestination(): BrowseDestination? = when {
    destination.hasRoute<BrowseDestination.Home>() -> BrowseDestination.Home
    destination.hasRoute<BrowseDestination.Library>() -> BrowseDestination.Library
    destination.hasRoute<BrowseDestination.Subscriptions>() -> BrowseDestination.Subscriptions
    destination.hasRoute<BrowseDestination.History>() -> BrowseDestination.History
    destination.hasRoute<BrowseDestination.Search>() -> toRoute<BrowseDestination.Search>()
    destination.hasRoute<BrowseDestination.Feed>() -> toRoute<BrowseDestination.Feed>()
    destination.hasRoute<BrowseDestination.Kiosk>() -> toRoute<BrowseDestination.Kiosk>()
    destination.hasRoute<BrowseDestination.LocalPlaylist>() -> toRoute<BrowseDestination.LocalPlaylist>()
    destination.hasRoute<BrowseDestination.ImportSubscriptions>() -> toRoute<BrowseDestination.ImportSubscriptions>()
    destination.hasRoute<BrowseDestination.Channel>() -> toRoute<BrowseDestination.Channel>()
    destination.hasRoute<BrowseDestination.RemotePlaylist>() -> toRoute<BrowseDestination.RemotePlaylist>()
    else -> null
}

// AndroidX's nullable String NavType treats the literal text "null" as absent.
private val nullableRouteTypes = mapOf(typeOf<String?>() to object : NavType<String?>(true) {
    override fun put(bundle: Bundle, key: String, value: String?) = bundle.putString(key, value)

    override fun get(bundle: Bundle, key: String): String? = bundle.getString(key)

    override fun parseValue(value: String): String? = value.takeUnless { it == "-" }?.drop(1)

    override fun serializeAsValue(value: String?): String = if (value == null) {
        "-"
    } else {
        Uri.encode("+$value")
    }
})
