package org.aptura.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

/**
 * The bar over a Settings page: an opaque strip exactly as tall as the back button and title row, so nothing that
 * scrolls beneath shows through them, and a hairline that makes its edge deliberate. Place it last in a [Box] that
 * fills the page.
 *
 * @param statusTop the height of the status bar, which the strip also covers
 * @param sidePadding keeps the row clear of a side navigation bar or a cut-out
 * @param stripModifier for the strip alone, such as fading it in with the scroll
 * @param action an optional second button; align it to the end
 */
@Composable
internal fun SettingsTopBar(
    title: String,
    onBackClick: () -> Unit,
    statusTop: Dp,
    sidePadding: PaddingValues,
    stripModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    backModifier: Modifier = Modifier,
    action: @Composable BoxScope.() -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(statusTop + SETTINGS_TOP_BAR_HEIGHT_DP.dp)
            .then(stripModifier)
            .background(SettingsTopBarBackground)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(ApturaColors.BorderSubtle)
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = statusTop)
            .height(SETTINGS_TOP_BAR_HEIGHT_DP.dp)
            .padding(sidePadding)
            .padding(horizontal = 8.dp)
    ) {
        CircleIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            description = stringResource(R.string.common_back),
            onClick = onBackClick,
            modifier = Modifier.align(Alignment.CenterStart).then(backModifier)
        )
        Text(
            text = title,
            style = ApturaTypography.headlineMedium,
            color = ApturaColors.TextHighEmphasis,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 56.dp)
                .then(titleModifier)
        )
        action()
    }
}
