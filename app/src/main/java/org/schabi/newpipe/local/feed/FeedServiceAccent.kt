package org.schabi.newpipe.local.feed

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.compose.ui.graphics.Color
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper

internal fun feedServiceAccent(context: Context, serviceId: Int): Color? {
    if (!ServiceHelper.hasService(serviceId)) return null
    val themed = ContextThemeWrapper(context, ThemeHelper.getThemeForService(context, serviceId))
    return Color(ThemeHelper.resolveColorFromAttr(themed, androidx.appcompat.R.attr.colorPrimaryDark))
}
