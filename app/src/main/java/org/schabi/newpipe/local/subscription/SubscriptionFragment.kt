package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity.Companion.GROUP_ALL_ID
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.DialogTitleBinding
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.local.feed.FeedArtwork
import org.schabi.newpipe.local.feed.feedLayoutPreference
import org.schabi.newpipe.local.feed.feedServiceAccent
import org.schabi.newpipe.local.feed.observeDisplay
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.ui.feed.FeedLayout
import org.schabi.newpipe.ui.feed.GroupEditorChannel
import org.schabi.newpipe.ui.feed.GroupEditorLabels
import org.schabi.newpipe.ui.feed.OrderDialogItem
import org.schabi.newpipe.ui.feed.OrderDialogLabels
import org.schabi.newpipe.ui.feed.SubscriptionChoice
import org.schabi.newpipe.ui.feed.SubscriptionGroup
import org.schabi.newpipe.ui.feed.SubscriptionGroupEditor
import org.schabi.newpipe.ui.feed.SubscriptionOptionsDialog
import org.schabi.newpipe.ui.feed.SubscriptionOrderDialog
import org.schabi.newpipe.ui.feed.SubscriptionRow
import org.schabi.newpipe.ui.feed.SubscriptionSection
import org.schabi.newpipe.ui.feed.SubscriptionTransferOption
import org.schabi.newpipe.ui.feed.SubscriptionsActions
import org.schabi.newpipe.ui.feed.SubscriptionsScreen
import org.schabi.newpipe.ui.feed.SubscriptionsScreenLabels
import org.schabi.newpipe.ui.feed.SubscriptionsScreenState
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.external_communication.ShareUtils

class SubscriptionFragment : BaseFragment() {
    private lateinit var viewModel: SubscriptionViewModel
    private lateinit var subscriptionManager: SubscriptionManager
    private lateinit var transfer: SubscriptionsImportExportHelper

    private var content by mutableStateOf(SubscriptionViewModel.Content())
    private var layout by mutableStateOf(FeedLayout.Auto)
    private var groupWriteInProgress by mutableStateOf(false)

    init {
        setHasOptionsMenu(true)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        subscriptionManager = SubscriptionManager(context.applicationContext)
        transfer = SubscriptionsImportExportHelper(this)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return ComposeView(requireContext()).apply {
            id = R.id.compose_subscriptions_screen
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { PvcAppTheme { SubscriptionDestination() } }
        }
    }

    override fun onViewCreated(rootView: View, savedInstanceState: Bundle?) {
        super.onViewCreated(rootView, savedInstanceState)
        viewModel = ViewModelProvider(this)[SubscriptionViewModel::class.java]
        val settings = SettingsPreferences.get(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.content.collect {
                        content = it
                        it.error?.let { error ->
                            ErrorUtil.showSnackbar(
                                this@SubscriptionFragment,
                                ErrorInfo(error, UserAction.SOMETHING_ELSE, "Reading subscriptions")
                            )
                        }
                    }
                }
                launch {
                    settings.observeDisplay { feedLayoutPreference(requireContext()) }.collect { layout = it }
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        activity.supportActionBar?.setDisplayShowTitleEnabled(true)
        activity.supportActionBar?.setTitle(R.string.tab_subscriptions)
    }

    @Composable
    private fun SubscriptionDestination() {
        var dialog by rememberSaveable { mutableStateOf<String?>(null) }
        var editGroupId by rememberSaveable { mutableStateOf<Long?>(null) }
        val dismiss = { dialog = null }
        val display = content.display
        val grid = when (layout) {
            FeedLayout.List -> false
            FeedLayout.Grid, FeedLayout.Card -> true
            FeedLayout.Auto -> LocalConfiguration.current.screenWidthDp >= 640
        }
        val groupGrid = display.groupGrid ?: grid
        val openGroup: (Long) -> Unit = { id ->
            if (id == GROUP_ALL_ID) {
                NavigationHelper.openFeedFragment(fm)
            } else {
                content.groups.firstOrNull { it.uid == id }?.let { group ->
                    NavigationHelper.openFeedFragment(fm, group.uid, group.name)
                }
            }
        }

        SubscriptionsScreen(
            state = SubscriptionsScreenState(
                groups = listOf(
                    SubscriptionGroup(GROUP_ALL_ID, getString(R.string.all), FeedGroupIcon.WHATS_NEW.drawableResource, false)
                ) + content.groups.map { SubscriptionGroup(it.uid, it.name, it.icon.drawableResource) },
                sections = remember(content.subscriptions, display) { sections() },
                grid = grid,
                groupGrid = groupGrid,
                filtersActive = display.serviceId != null,
                loading = content.loading,
                error = content.error?.let { getString(R.string.subscriptions_load_error) }
            ),
            labels = screenLabels(groupGrid),
            actions = SubscriptionsActions(
                openGroup = openGroup,
                editGroup = { id ->
                    editGroupId = id
                    dialog = GROUP_EDITOR
                },
                addGroup = {
                    editGroupId = null
                    dialog = GROUP_EDITOR
                },
                reorderGroups = { dialog = GROUP_ORDER },
                switchGroupLayout = { viewModel.display.setGroupGrid(!groupGrid) },
                filters = { dialog = DISPLAY_OPTIONS },
                export = transfer::onExportSelected,
                openChannel = { id -> withChannel(id, ::openChannel) },
                channelActions = { id -> withChannel(id, ::showLongTapDialog) }
            ),
            imports = importOptions(),
            avatar = { url, modifier -> FeedArtwork(url, modifier, avatar = true) },
            groupIcon = { Icon(painterResource(it), contentDescription = null) }
        )

        when (dialog) {
            DISPLAY_OPTIONS -> DisplayOptions(dismiss) { dialog = CHANNEL_ORDER }

            CHANNEL_ORDER -> SubscriptionOrderDialog(
                items = orderSubscriptions(content.subscriptions, display.copy(serviceId = null))
                    .map { OrderDialogItem(it.uid, channelName(it)) },
                labels = orderLabels(R.string.subscriptions_reorder_action),
                onSave = {
                    viewModel.display.setManualOrder(it)
                    dismiss()
                },
                onClose = dismiss
            )

            GROUP_ORDER -> SubscriptionOrderDialog(
                items = content.groups.map { OrderDialogItem(it.uid, it.name) },
                labels = orderLabels(R.string.subscriptions_reorder_groups),
                onSave = { ids -> writeGroup(dismiss) { viewModel.reorderGroups(ids) } },
                onClose = dismiss
            )

            GROUP_EDITOR -> {
                val group = content.groups.firstOrNull { it.uid == editGroupId }
                if (!content.loading && (editGroupId == null || group != null)) {
                    key(editGroupId) { GroupEditor(group, dismiss) }
                }
            }
        }
    }

    @Composable
    private fun DisplayOptions(onClose: () -> Unit, onReorder: () -> Unit) {
        val display = content.display
        val serviceIds = content.subscriptions.map { it.serviceId }.distinct().sorted()
        SubscriptionOptionsDialog(
            title = getString(R.string.subscriptions_display_options),
            sortLabel = getString(R.string.subscriptions_sort_order),
            filterLabel = getString(R.string.subscriptions_filter_service),
            sortChoices = SubscriptionOrder.entries.map { order ->
                SubscriptionChoice(getString(orderLabel(order)), display.order == order) {
                    viewModel.display.setOrder(order)
                }
            },
            filterChoices = (listOf(null) + serviceIds + listOfNotNull(display.serviceId)).distinct().map { service ->
                SubscriptionChoice(service?.let(::serviceName) ?: getString(R.string.all), display.serviceId == service) {
                    viewModel.display.setService(service)
                }
            },
            close = getString(R.string.done),
            onClose = onClose,
            reorder = if (content.subscriptions.size > 1) {
                SubscriptionTransferOption(getString(R.string.subscriptions_reorder_action), onReorder)
            } else {
                null
            }
        )
    }

    @Composable
    private fun GroupEditor(group: FeedGroupEntity?, onClose: () -> Unit) {
        val memberships = content.memberships.groupBy { it.subscriptionId }
        val initial = content.memberships.filter { it.feedGroupId == group?.uid }
            .mapTo(mutableSetOf()) { it.subscriptionId }
        SubscriptionGroupEditor(
            initialName = group?.name.orEmpty(),
            initialIcon = group?.icon?.id ?: FeedGroupIcon.ALL.id,
            initialMembers = initial,
            editing = group != null,
            icons = FeedGroupIcon.entries.associate { it.id to getString(it.nameResource) },
            channels = content.subscriptions.map { channel ->
                GroupEditorChannel(
                    channel.uid,
                    channelName(channel),
                    memberships[channel.uid]?.any { it.feedGroupId != group?.uid } == true
                )
            },
            labels = GroupEditorLabels(
                title = getString(if (group == null) R.string.subscriptions_add_group else R.string.subscriptions_edit_group),
                name = getString(R.string.name),
                icon = getString(R.string.feed_group_choose_icon),
                search = getString(R.string.search),
                onlyUngrouped = getString(R.string.feed_group_show_only_ungrouped_subscriptions),
                empty = getString(R.string.feed_group_dialog_empty_selection),
                done = getString(R.string.done),
                cancel = getString(R.string.cancel),
                delete = getString(R.string.feed_group_delete),
                confirmDelete = getString(R.string.feed_group_dialog_delete_message)
            ),
            onSave = { name, icon, members ->
                writeGroup(onClose) {
                    viewModel.saveGroup(group?.uid, name, FeedGroupIcon.entries.first { it.id == icon }, members)
                }
            },
            onDelete = {
                group?.let { writeGroup(onClose) { viewModel.deleteGroup(group.uid) } }
            },
            onClose = onClose,
            busy = groupWriteInProgress
        )
    }

    private fun writeGroup(onComplete: () -> Unit, write: suspend () -> Unit) {
        if (groupWriteInProgress) return
        groupWriteInProgress = true
        lifecycleScope.launch {
            try {
                write()
                onComplete()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ErrorUtil.showSnackbar(this@SubscriptionFragment, ErrorInfo(failure, UserAction.SUBSCRIPTION_CHANGE, "Updating feed groups"))
            } finally {
                groupWriteInProgress = false
            }
        }
    }

    private fun screenLabels(groupGrid: Boolean) = SubscriptionsScreenLabels(
        groups = getString(R.string.feed_groups_header_title),
        subscriptions = getString(R.string.tab_subscriptions),
        newGroup = getString(R.string.subscriptions_add_group),
        reorder = getString(R.string.subscriptions_reorder_groups),
        changeGroupLayout = getString(if (groupGrid) R.string.show_channel_groups_as_list else R.string.show_channel_groups_as_grid),
        filters = getString(R.string.subscriptions_display_options),
        import = getString(R.string.import_from),
        export = getString(R.string.export_subscriptions_title),
        empty = getString(R.string.subscriptions_empty_import),
        noMatches = getString(R.string.subscriptions_no_matches),
        actions = getString(R.string.subscriptions_channel_actions),
        editGroup = getString(R.string.subscriptions_edit_group)
    )

    private fun orderLabels(title: Int) = OrderDialogLabels(
        getString(title),
        getString(R.string.done),
        getString(R.string.cancel),
        getString(R.string.move_up),
        getString(R.string.move_down)
    )

    private fun orderLabel(order: SubscriptionOrder): Int = when (order) {
        SubscriptionOrder.Service -> R.string.subscriptions_order_service
        SubscriptionOrder.Added -> R.string.subscriptions_order_added
        SubscriptionOrder.Manual -> R.string.subscriptions_order_manual
    }

    private fun sections(): List<SubscriptionSection> {
        val ordered = orderSubscriptions(content.subscriptions, content.display)
        if (ordered.isEmpty()) return emptyList()
        val accents = ordered.map { it.serviceId }.distinct().associateWith { feedServiceAccent(requireContext(), it) }
        val toRow: (SubscriptionEntity) -> SubscriptionRow = { subscriptionRow(it, accents[it.serviceId]) }
        return if (content.display.order == SubscriptionOrder.Service) {
            ordered.groupBy { it.serviceId }.map { (serviceId, rows) ->
                SubscriptionSection(serviceId.toString(), serviceName(serviceId), rows.map(toRow))
            }
        } else {
            listOf(SubscriptionSection("all", null, ordered.map(toRow)))
        }
    }

    private fun subscriptionRow(entity: SubscriptionEntity, accent: Color?) = SubscriptionRow(
        entity.uid,
        channelName(entity),
        serviceName(entity.serviceId),
        entity.avatarUrl
    )

    private fun channelName(entity: SubscriptionEntity) = entity.name ?: entity.url ?: getString(R.string.unknown_content)

    private fun serviceName(id: Int): String = if (ServiceHelper.hasService(id)) {
        ServiceHelper.getNameOfServiceById(id)
    } else {
        getString(R.string.subscription_unavailable_service, id)
    }

    private fun importOptions() = buildList {
        add(SubscriptionTransferOption(getString(R.string.previous_export), transfer::onImportPreviousSelected))
        ServiceList.all().forEach { service ->
            if (service.subscriptionExtractor?.supportedSources?.isNotEmpty() == true) {
                add(
                    SubscriptionTransferOption(service.serviceInfo.name) {
                        NavigationHelper.openSubscriptionsImportFragment(fm, service.serviceId)
                    }
                )
            }
        }
    }

    private fun withChannel(id: Long, action: (ChannelInfoItem) -> Unit) {
        content.subscriptions.firstOrNull { it.uid == id && it.url != null }
            ?.toChannelInfoItem()?.let(action)
    }

    private fun openChannel(item: ChannelInfoItem) = NavigationHelper.openChannelFragment(fm, item.serviceId, item.url, item.name)

    private fun showLongTapDialog(selectedItem: ChannelInfoItem) {
        val commands = arrayOf(
            getString(R.string.share),
            getString(R.string.open_in_browser),
            getString(R.string.unsubscribe)
        )

        val actions = DialogInterface.OnClickListener { _, i ->
            when (i) {
                0 -> ShareUtils.shareText(
                    requireContext(),
                    selectedItem.name,
                    selectedItem.url,
                    selectedItem.thumbnails,
                    viewLifecycleOwner,
                    { isResumed }
                )

                1 -> ShareUtils.openUrlInBrowser(requireContext(), selectedItem.url)

                2 -> deleteChannel(selectedItem)
            }
        }

        val dialogTitleBinding = DialogTitleBinding.inflate(LayoutInflater.from(requireContext()))
        dialogTitleBinding.root.isSelected = true
        dialogTitleBinding.itemTitleView.text = selectedItem.name
        dialogTitleBinding.itemAdditionalDetails.visibility = View.GONE

        AlertDialog.Builder(requireContext())
            .setCustomTitle(dialogTitleBinding.root)
            .setItems(commands, actions)
            .show()
    }

    private fun deleteChannel(selectedItem: ChannelInfoItem) {
        val context = requireContext().applicationContext
        subscriptionManager.deleteSubscription(selectedItem.serviceId, selectedItem.url).subscribe(
            { Toast.makeText(context, R.string.channel_unsubscribed, Toast.LENGTH_SHORT).show() },
            { failure ->
                ErrorUtil.reportDetached(context, failure, UserAction.SUBSCRIPTION_CHANGE, "Unsubscribing from a channel")
            }
        )
    }

    companion object {
        private const val DISPLAY_OPTIONS = "display"
        private const val CHANNEL_ORDER = "channel-order"
        private const val GROUP_ORDER = "group-order"
        private const val GROUP_EDITOR = "group-editor"

        val JSON_MIME_TYPE = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension("json") ?: "application/octet-stream"
    }
}
