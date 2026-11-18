/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList

class SubscriptionHeadingTest {
    private fun entities(vararg ids: Int) = ids.mapIndexed { index, id ->
        SubscriptionEntity(uid = index + 1L, serviceId = id, url = "https://fixture.invalid/$index", name = "channel-$index")
    }

    private fun displayedServices(entities: List<SubscriptionEntity>) = orderSubscriptions(entities, SubscriptionDisplay()).map { it.serviceId }.distinct()

    @Test
    fun supportedServicesKeepTheirRegisteredOrder() {
        val ids = ServiceList.all().map { it.serviceId }
        assertEquals(ids, displayedServices(entities(*ids.reversed().toIntArray())))
    }

    @Test
    fun retiredAndUnknownServicesRetainTheirOwnIds() {
        assertEquals(
            listOf(-1, 2, 3, 4, 99, Int.MAX_VALUE),
            displayedServices(entities(Int.MAX_VALUE, 4, 3, 2, 99, -1))
        )
    }

    @Test
    fun groupingRetainsAllRowsAndTheirOriginalData() {
        val data = entities(8, 2, 5, 3, 1, 2, 99, 4, 0)
        val snapshot = data.map { it.copy() }
        val grouped = orderSubscriptions(data, SubscriptionDisplay())
        assertEquals(listOf(9L, 5L, 2L, 6L, 4L, 8L, 3L, 1L, 7L), grouped.map { it.uid })
        assertEquals(snapshot, data)
    }

    @Test
    fun removingTheFinalChannelRemovesOnlyThatSection() {
        val data = entities(2, 3, 3)
        assertEquals(listOf(2, 3), displayedServices(data))
        assertEquals(listOf(3), displayedServices(data.drop(1)))
        assertTrue(displayedServices(emptyList()).isEmpty())
    }

    @Test
    fun importedAndManualOrdersAreReversibleDisplayModes() {
        val nameSorted = entities(8, 0, 2, 0).reversed()
        assertEquals(listOf(1L, 2L, 3L, 4L), orderSubscriptions(nameSorted, SubscriptionDisplay(order = SubscriptionOrder.Added)).map { it.uid })
        val manual = SubscriptionDisplay(order = SubscriptionOrder.Manual, manualOrder = listOf(4, 99, 2))
        assertEquals(listOf(4L, 2L, 1L, 3L), orderSubscriptions(nameSorted, manual).map { it.uid })
        assertEquals(listOf(4L, 2L), orderSubscriptions(nameSorted, manual.copy(serviceId = 0)).map { it.uid })
        assertEquals(listOf(4L, 2L, 1L, 3L), orderSubscriptions(nameSorted, manual).map { it.uid })
    }
}
