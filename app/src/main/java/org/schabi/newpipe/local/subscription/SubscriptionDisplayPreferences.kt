package org.schabi.newpipe.local.subscription

import android.content.Context
import androidx.core.content.edit
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.settings.SettingsPreferences

internal enum class SubscriptionOrder { Service, Added, Manual }

internal data class SubscriptionDisplay(
    val serviceId: Int? = null,
    val order: SubscriptionOrder = SubscriptionOrder.Service,
    val manualOrder: List<Long> = emptyList(),
    val groupGrid: Boolean? = null
)

internal class SubscriptionDisplayPreferences(context: Context) {
    val preferences = SettingsPreferences.get(context)
    private val service = context.getString(R.string.subscriptions_filter_service_key)
    private val sort = context.getString(R.string.subscriptions_sort_order_key)
    private val manual = context.getString(R.string.subscriptions_manual_order_key)
    private val groups = context.getString(R.string.subscriptions_group_grid_key)

    fun read(): SubscriptionDisplay = SubscriptionDisplay(
        serviceId = preferences.getString(service, null)?.toIntOrNull(),
        order = SubscriptionOrder.entries.firstOrNull { it.name == preferences.getString(sort, null) }
            ?: SubscriptionOrder.Service,
        manualOrder = preferences.getString(manual, null).orEmpty().split(',').mapNotNull(String::toLongOrNull),
        groupGrid = preferences.getBoolean(groups, false).takeIf { preferences.contains(groups) }
    )

    fun setService(serviceId: Int?) = preferences.edit { putString(service, serviceId?.toString()) }
    fun setOrder(order: SubscriptionOrder) = preferences.edit { putString(sort, order.name) }
    fun setGroupGrid(grid: Boolean) = preferences.edit { putBoolean(groups, grid) }

    fun setManualOrder(order: List<Long>) = preferences.edit {
        putString(manual, order.joinToString(","))
        putString(sort, SubscriptionOrder.Manual.name)
    }
}

internal fun orderSubscriptions(
    subscriptions: List<SubscriptionEntity>,
    display: SubscriptionDisplay
): List<SubscriptionEntity> {
    val visible = subscriptions.filter { display.serviceId == null || it.serviceId == display.serviceId }
    return when (display.order) {
        SubscriptionOrder.Service -> visible.sortedBy { it.serviceId }

        SubscriptionOrder.Added -> visible.sortedBy { it.uid }

        SubscriptionOrder.Manual -> {
            val ranks = display.manualOrder.withIndex().associate { (index, id) -> id to index }
            visible.sortedWith(compareBy({ ranks[it.uid] ?: Int.MAX_VALUE }, { it.uid }))
        }
    }
}
