@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.ui.player

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.TextureView
import android.view.ViewGroup
import android.view.accessibility.CaptioningManager
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import org.aptura.player.R
import org.aptura.player.domain.model.PictureAdjustmentState

/**
 * Isolated Video Surface Composable (SCR-010).
 * Hoisted outside the 4 Hz playback position tick so it never recomposes during normal playback.
 * Automatically swaps between SurfaceView (zero copy, lowest power) and TextureView (color filtering).
 */
@Composable
fun PlayerVideoSurface(
    player: Player?,
    resizeMode: AspectRatioMode,
    pictureAdjustment: PictureAdjustmentState,
    isAudioOnly: Boolean,
    subtitleTextColorHex: String,
    subtitleBackgroundEnabled: Boolean,
    subtitleBackgroundOpacityPercent: Int = 70,
    subtitleBottomOffsetPercent: Int = 9,
    subtitleFontSizeSp: Int,
    subtitleUseSystemStyle: Boolean = true,
    isControlsVisible: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (isAudioOnly) return

    val context = LocalContext.current
    var captionConfigRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(context, subtitleUseSystemStyle) {
        val manager = if (subtitleUseSystemStyle) {
            context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
        } else null
        if (manager == null) {
            onDispose { }
        } else {
            val listener = object : CaptioningManager.CaptioningChangeListener() {
                override fun onEnabledChanged(enabled: Boolean) {
                    captionConfigRevision++
                }

                override fun onUserStyleChanged(userStyle: CaptioningManager.CaptionStyle) {
                    captionConfigRevision++
                }

                override fun onFontScaleChanged(fontScale: Float) {
                    captionConfigRevision++
                }
            }
            manager.addCaptioningChangeListener(listener)
            onDispose {
                manager.removeCaptioningChangeListener(listener)
            }
        }
    }

    val useColorFilterSurface = pictureAdjustment.isModified
    key(useColorFilterSurface) {
        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = { ctx ->
                val layout = if (useColorFilterSurface) {
                    R.layout.aptura_player_view_texture
                } else {
                    R.layout.aptura_player_view_surface
                }
                (LayoutInflater.from(ctx).inflate(layout, null, false) as ApturaPlayerView).apply {
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    this.player = player
                }
            },
            update = { playerView ->
                if (playerView.player != player) {
                    playerView.player = player
                }
                val contentFrame = playerView.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                val videoSize = player?.videoSize
                val sar = if (videoSize != null && videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
                val nativeAspectRatio = if (videoSize != null && videoSize.width > 0 && videoSize.height > 0) {
                    (videoSize.width.toFloat() * sar) / videoSize.height.toFloat()
                } else 16f / 9f

                // Set before the frame below: the view reapplies it when the video size arrives later.
                playerView.fixedAspectRatio = when (resizeMode) {
                    AspectRatioMode.FIXED_16_9 -> 16f / 9f
                    AspectRatioMode.FIXED_4_3 -> 4f / 3f
                    else -> null
                }
                when (resizeMode) {
                    AspectRatioMode.FIT -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        contentFrame?.setAspectRatio(nativeAspectRatio)
                    }
                    AspectRatioMode.FIXED_16_9 -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        contentFrame?.setAspectRatio(16f / 9f)
                    }
                    AspectRatioMode.FIXED_4_3 -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        contentFrame?.setAspectRatio(4f / 3f)
                    }
                    AspectRatioMode.FILL -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                        contentFrame?.setAspectRatio(nativeAspectRatio)
                    }
                    AspectRatioMode.ZOOM -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        contentFrame?.setAspectRatio(nativeAspectRatio)
                    }
                }

                val captioningManager = if (subtitleUseSystemStyle) {
                    playerView.context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
                } else null
                val isSystemCaptionsActive = captioningManager?.isEnabled == true
                val systemFontScale = if (isSystemCaptionsActive) captioningManager.fontScale else 1f
                val systemUserStyle = if (isSystemCaptionsActive) captioningManager.userStyle else null
                val systemStyleSignature = captionStyleSignature(systemUserStyle)

                val styleKey = "$captionConfigRevision|$subtitleUseSystemStyle|$isSystemCaptionsActive|$systemStyleSignature|$systemFontScale|$subtitleTextColorHex|$subtitleBackgroundEnabled|$subtitleBackgroundOpacityPercent|$subtitleBottomOffsetPercent|$subtitleFontSizeSp|$isControlsVisible"
                if (playerView.tag != styleKey) {
                    playerView.tag = styleKey
                    val style: CaptionStyleCompat
                    val (textSizeUnit, effectiveSize) = resolveCaptionTextSize(
                        subtitleFontSizeSp = subtitleFontSizeSp,
                        useSystemStyle = subtitleUseSystemStyle,
                        systemCaptionsEnabled = isSystemCaptionsActive && systemUserStyle != null,
                        systemFontScale = systemFontScale
                    )
                    if (subtitleUseSystemStyle && isSystemCaptionsActive && systemUserStyle != null) {
                        style = CaptionStyleCompat.createFromCaptionStyle(systemUserStyle)
                    } else {
                        val fgColor = try {
                            Color.parseColor(subtitleTextColorHex)
                        } catch (_: Throwable) {
                            Color.WHITE
                        }
                        val bgColor = resolveSubtitleBoxColor(subtitleBackgroundEnabled, subtitleBackgroundOpacityPercent)
                        val edgeType = if (subtitleBackgroundEnabled) {
                            CaptionStyleCompat.EDGE_TYPE_NONE
                        } else {
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE
                        }
                        style = CaptionStyleCompat(fgColor, bgColor, Color.TRANSPARENT, edgeType, Color.BLACK, null)
                    }
                    playerView.subtitleView?.apply {
                        setFixedTextSize(textSizeUnit, effectiveSize)
                        setStyle(style)
                        setApplyEmbeddedStyles(subtitleUseSystemStyle)
                        setBottomPaddingFraction(
                            resolveSubtitleBottomPaddingFraction(subtitleBottomOffsetPercent, isControlsVisible)
                        )
                    }
                }

                if (useColorFilterSurface) {
                    PictureFilter.apply(playerView.videoSurfaceView as? TextureView, pictureAdjustment)
                }
            },
            onRelease = { playerView ->
                playerView.player = null
            }
        )
    }
}

/**
 * Resolves the `(TypedValue unit, size)` pair for [androidx.media3.ui.SubtitleView.setFixedTextSize].
 * When Android's system CaptioningManager is active, `CaptioningManager.fontScale` already encodes the user's
 * chosen caption scale factor, so we pass `COMPLEX_UNIT_DIP` instead of `COMPLEX_UNIT_SP` to avoid multiplying
 * system `fontScale` twice (audit A11Y-8).
 */
@VisibleForTesting
internal fun resolveSubtitleBottomPaddingFraction(
    bottomOffsetPercent: Int,
    isControlsVisible: Boolean
): Float {
    val base = bottomOffsetPercent.coerceIn(2, 25) / 100f
    return if (isControlsVisible) maxOf(base, 0.16f) else base
}

@VisibleForTesting
internal fun resolveSubtitleBoxColor(
    backgroundEnabled: Boolean,
    opacityPercent: Int
): Int {
    if (!backgroundEnabled) return Color.TRANSPARENT
    val alpha = (opacityPercent.coerceIn(25, 100) * 255) / 100
    return Color.argb(alpha, 0, 0, 0)
}

@VisibleForTesting
internal fun resolveCaptionTextSize(
    subtitleFontSizeSp: Int,
    useSystemStyle: Boolean,
    systemCaptionsEnabled: Boolean,
    systemFontScale: Float
): Pair<Int, Float> {
    return if (useSystemStyle && systemCaptionsEnabled) {
        TypedValue.COMPLEX_UNIT_DIP to (subtitleFontSizeSp.toFloat() * systemFontScale.coerceAtLeast(0.25f))
    } else {
        TypedValue.COMPLEX_UNIT_SP to subtitleFontSizeSp.toFloat()
    }
}

/**
 * Value-based signature for [CaptioningManager.CaptionStyle] because Android's CaptionStyle does not override
 * `hashCode()`, so identity hashing caused unnecessary SubtitleView re-styling (audit SHT-28).
 */
@VisibleForTesting
internal fun captionStyleSignature(style: CaptioningManager.CaptionStyle?): String {
    if (style == null) return "none"
    val fg = if (style.hasForegroundColor()) style.foregroundColor else 0
    val bg = if (style.hasBackgroundColor()) style.backgroundColor else 0
    val win = if (style.hasWindowColor()) style.windowColor else 0
    val edgeType = if (style.hasEdgeType()) style.edgeType else 0
    val edgeColor = if (style.hasEdgeColor()) style.edgeColor else 0
    val typefaceStyle = style.typeface?.style ?: -1
    return "$fg:$bg:$win:$edgeType:$edgeColor:$typefaceStyle"
}
