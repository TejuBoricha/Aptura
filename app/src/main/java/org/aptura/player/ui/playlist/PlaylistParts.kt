package org.aptura.player.ui.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.StableNavigationBars
import org.aptura.player.ui.components.StableStatusBars
import org.aptura.player.ui.settings.CircleIconButton

/** The frame of both playlist pages: Back, the title and the page's actions, above a list as wide as reads well. */
@Composable
internal fun PlaylistPage(
    title: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val direction = LocalLayoutDirection.current
    val bars = StableNavigationBars.asPaddingValues()
    val cutout = WindowInsets.displayCutout.asPaddingValues()
    val start = maxOf(bars.calculateStartPadding(direction), cutout.calculateStartPadding(direction))
    val end = maxOf(bars.calculateEndPadding(direction), cutout.calculateEndPadding(direction))
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ApturaColors.SurfaceBase)
            .padding(start = start, end = end),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = StableStatusBars.asPaddingValues().calculateTopPadding())
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), onBackClick)
                Text(
                    text = title,
                    style = ApturaTypography.headlineMedium,
                    color = ApturaColors.TextHighEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                        .semantics { heading() }
                )
                actions()
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                content(PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bars.calculateBottomPadding() + 24.dp))
            }
        }
    }
}

/** What an empty page says. It scrolls, for large text on a phone held sideways. */
@Composable
internal fun PlaylistEmptyState(icon: ImageVector, title: String, message: String, padding: PaddingValues, action: @Composable () -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = ApturaColors.TextLowEmphasis, modifier = Modifier.size(48.dp))
        Text(
            text = title,
            style = ApturaTypography.titleLarge,
            color = ApturaColors.TextHighEmphasis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp)
        )
        Text(
            text = message,
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextMediumEmphasis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp)
        )
        action()
    }
}

/** Asks for a playlist's name. Two playlists of one name could not be told apart, so a taken one is refused. */
@Composable
internal fun PlaylistNameDialog(
    title: String,
    confirmLabel: String,
    takenNames: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    initialName: String = ""
) {
    var text by rememberSaveable { mutableStateOf(initialName) }
    val name = text.trim()
    val isTaken = name != initialName && takenNames.any { it.equals(name, ignoreCase = true) && it != initialName }
    val isValid = name.isNotEmpty() && name != initialName && !isTaken
    ApturaDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmLabel = confirmLabel,
        confirmEnabled = isValid,
        onConfirm = { if (isValid) onConfirm(name) }
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(MAX_NAME_LENGTH) },
            singleLine = true,
            label = { Text(stringResource(R.string.playlist_playlist_name)) },
            isError = isTaken,
            supportingText = if (isTaken) {
                { Text(AppText.get(R.string.playlist_you_already_have_a_playlist_with), color = ApturaColors.StatusError) }
            } else {
                null
            },
            textStyle = ApturaTypography.bodyLarge,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ApturaColors.AccentPrimary,
                unfocusedBorderColor = ApturaColors.BorderSubtle,
                focusedContainerColor = ApturaColors.SurfaceElevated1,
                unfocusedContainerColor = ApturaColors.SurfaceElevated1,
                focusedTextColor = ApturaColors.TextHighEmphasis,
                unfocusedTextColor = ApturaColors.TextHighEmphasis,
                cursorColor = ApturaColors.AccentPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private const val MAX_NAME_LENGTH = 100
