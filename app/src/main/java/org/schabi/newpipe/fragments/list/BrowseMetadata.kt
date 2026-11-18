package org.schabi.newpipe.fragments.list

import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.util.CoilUtils
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.util.image.CoilHelper

@Composable
internal fun BrowseArtwork(
    images: List<Image>,
    modifier: Modifier = Modifier,
    banner: Boolean = false
) {
    AndroidView(
        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        modifier = modifier,
        onReset = null,
        onRelease = CoilUtils::dispose,
        update = { view ->
            if (banner) CoilHelper.loadBanner(view, images) else CoilHelper.loadAvatar(view, images)
        }
    )
}
