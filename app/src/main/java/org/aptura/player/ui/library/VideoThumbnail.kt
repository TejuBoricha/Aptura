package org.aptura.player.ui.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import org.aptura.player.core.media.ThumbnailBitmapCache
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.theme.ApturaColors
import kotlin.coroutines.CoroutineContext

// Fast disk-cache JPEG decodes run on their own bounded pool so 3 slow MediaMetadataRetriever
// extractions (inside ThumbnailRepository.defaultExtractionDispatcher) never starve cached tiles (audit DAT-16).
@OptIn(ExperimentalCoroutinesApi::class)
private val DefaultThumbnailDecodeDispatcher: CoroutineDispatcher =
    Dispatchers.IO.limitedParallelism(8)

/** Where thumbnails are read and decoded. Replaced in tests whose graphics layer cannot decode off the main thread. */
internal val LocalThumbnailDecodeContext = staticCompositionLocalOf<CoroutineContext> { DefaultThumbnailDecodeDispatcher }

private const val THUMBNAIL_FADE_IN_MS = 120

/**
 * The cached frame for a video, generated on first use. While it loads (or when a frame cannot be read) a film glyph
 * on the elevated surface stands in, so an unreadable file never looks like a black hole in the grid.
 *
 * A picture that is already decoded in [ThumbnailBitmapCache] is drawn in the first frame, with no animation, so a grid
 * that returns to the screen does not flicker. A picture that has to be read first fades in instead of popping.
 */
@Composable
internal fun VideoThumbnail(
    card: VideoCardUiModel,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current,
    decodeContext: CoroutineContext = LocalThumbnailDecodeContext.current
) = VideoThumbnail(card.uri, card.rawItem.dateModifiedSec, card.title, modifier, context, decodeContext)

@Composable
internal fun VideoThumbnail(
    uri: String,
    dateModifiedSec: Long,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current,
    decodeContext: CoroutineContext = LocalThumbnailDecodeContext.current
) {
    val key = remember(uri, dateModifiedSec) { ThumbnailRepository.getThumbnailFileName(uri, dateModifiedSec) }
    var bitmap by remember(key) { mutableStateOf(ThumbnailBitmapCache[key]) }
    val initialBitmap = remember(key) { bitmap }
    // Fully visible at once without allocation when the picture was already in memory; otherwise it fades in when it arrives.
    val alpha = remember(key) { if (initialBitmap == null) Animatable(0f) else null }

    // Launch a decode job only when the picture was not already in memory on first composition,
    // avoiding coroutine allocations on memory-cached cards while keeping the fade animation alive until completion.
    if (initialBitmap == null) {
        LaunchedEffect(key) {
            val inMemory = ThumbnailBitmapCache[key]
            if (inMemory != null) {
                alpha?.snapTo(1f)
                bitmap = inMemory
                return@LaunchedEffect
            }
            val decoded = withContext(decodeContext) {
                val file = ThumbnailRepository.getCachedThumbnailFile(context, uri, dateModifiedSec)
                    ?: ThumbnailRepository.getOrCreateThumbnail(context, uri, dateModifiedSec)
                file?.let {
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeFile(it.path, opts)?.asImageBitmap()
                }
            }
            if (decoded != null) {
                ThumbnailBitmapCache.put(key, decoded)
                bitmap = decoded
                alpha?.animateTo(1f, tween(THUMBNAIL_FADE_IN_MS))
            }
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val shown = bitmap
        if (shown == null) {
            Icon(
                imageVector = Icons.Outlined.Movie,
                contentDescription = null,
                tint = ApturaColors.TextLowEmphasis,
                modifier = Modifier.size(28.dp)
            )
        } else {
            val imageModifier = if (alpha != null) {
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha.value }
            } else {
                Modifier.fillMaxSize()
            }
            Image(
                bitmap = shown,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = imageModifier
            )
        }
    }
}
