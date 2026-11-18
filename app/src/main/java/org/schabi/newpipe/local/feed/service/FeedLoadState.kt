package org.schabi.newpipe.local.feed.service

import java.util.UUID

data class FeedLoadState(
    val updateDescription: String,
    val maxProgress: Int,
    val currentProgress: Int,
    val workId: UUID? = null
)
