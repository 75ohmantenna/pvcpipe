package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.schabi.newpipe.player.ui.MainPlayerUi

/** Hosts the service-owned video surface and controls while detail content migrates to Compose. */
class LegacyVideoControlSlot(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    @OptIn(UnstableApi::class)
    fun attach(ui: MainPlayerUi) {
        ui.attachTo(this)
    }
}
