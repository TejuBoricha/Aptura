package org.aptura.player.core.media

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import java.nio.charset.Charset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/**
 * Coordinates external subtitle file validation and importation.
 * Guarantees that hostile file parsing, archive decompression, and charset normalization
 * execute strictly off the main thread on an IO dispatcher (complying with audit SEC-02).
 */
interface SubtitleImportCoordinator {
    suspend fun importSubtitle(
        context: Context,
        uri: Uri,
        overrideCharset: Charset? = null,
        preferredVideoTitle: String? = null,
        onExternalSubtitleSelected: (Uri, String, String) -> Unit,
        showToast: (String, Int) -> Unit,
        performHaptic: (HapticFeedbackType) -> Unit
    ): SubtitleValidationResult
}

class DefaultSubtitleImportCoordinator(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val validatorWithTitle: (Context, Uri, Charset?, String?) -> SubtitleValidationResult = { ctx, uri, charset, title ->
        SubtitleFileValidator.validate(ctx, uri, charset, title)
    }
) : SubtitleImportCoordinator {

    constructor(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        validator: (Context, Uri, Charset?) -> SubtitleValidationResult
    ) : this(
        ioDispatcher = ioDispatcher,
        validatorWithTitle = { ctx, uri, charset, _ -> validator(ctx, uri, charset) }
    )

    constructor(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        validator: (Context, Uri) -> SubtitleValidationResult
    ) : this(
        ioDispatcher = ioDispatcher,
        validatorWithTitle = { ctx, uri, _, _ -> validator(ctx, uri) }
    )

    override suspend fun importSubtitle(
        context: Context,
        uri: Uri,
        overrideCharset: Charset?,
        preferredVideoTitle: String?,
        onExternalSubtitleSelected: (Uri, String, String) -> Unit,
        showToast: (String, Int) -> Unit,
        performHaptic: (HapticFeedbackType) -> Unit
    ): SubtitleValidationResult {
        val validation = withContext(ioDispatcher) {
            validatorWithTitle(context, uri, overrideCharset, preferredVideoTitle)
        }
        when (validation) {
            is SubtitleValidationResult.Valid -> {
                val targetUri = validation.validatedUri ?: uri
                onExternalSubtitleSelected(targetUri, validation.mimeType, validation.displayName)
                performHaptic(HapticFeedbackType.TextHandleMove)
                showToast(AppText.get(R.string.subtitle_loaded_subtitle, validation.displayName), android.widget.Toast.LENGTH_SHORT)
            }
            is SubtitleValidationResult.Invalid -> {
                performHaptic(HapticFeedbackType.LongPress)
                showToast(validation.reason, android.widget.Toast.LENGTH_LONG)
            }
        }
        return validation
    }
}

val LocalSubtitleImportCoordinator = staticCompositionLocalOf<SubtitleImportCoordinator> {
    DefaultSubtitleImportCoordinator()
}
