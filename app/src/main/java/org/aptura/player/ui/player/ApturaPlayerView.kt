@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.ui.player

import android.content.Context
import android.util.AttributeSet
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * A [PlayerView] that keeps a fixed picture shape (16:9 or 4:3).
 *
 * [PlayerView] sets its frame to the video's own shape every time the video size arrives, which is after the saved
 * choice was applied. A video reopened with 4:3 chosen was therefore drawn in its own shape, with 4:3 still marked.
 */
class ApturaPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : PlayerView(context, attrs, defStyleAttr) {

    /** The shape to keep whatever the video's own is, or null to follow the video. */
    var fixedAspectRatio: Float? = null

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        super.onContentAspectRatioChanged(contentFrame, fixedAspectRatio ?: aspectRatio)
    }
}
