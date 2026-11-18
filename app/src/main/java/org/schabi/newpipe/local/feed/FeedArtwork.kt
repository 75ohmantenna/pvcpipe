package org.schabi.newpipe.local.feed

import android.view.View
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.schabi.newpipe.util.image.CoilHelper

@Composable
internal fun FeedArtwork(url: String?, modifier: Modifier, avatar: Boolean = false) {
    // The existing loader enforces the user's image-loading policy and provides fallbacks.
    AndroidView(
        factory = {
            ImageView(it).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        modifier = modifier,
        update = { image ->
            if (image.tag != (url ?: MissingImage)) {
                if (avatar) CoilHelper.loadAvatar(image, url) else CoilHelper.loadThumbnail(image, url)
                image.tag = url ?: MissingImage
            }
        }
    )
}

private object MissingImage
