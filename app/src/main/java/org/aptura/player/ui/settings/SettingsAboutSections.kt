package org.aptura.player.ui.settings

import android.content.Intent
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.safeStartActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

private const val SOURCE_CODE_URL = "https://github.com/TejuBoricha/Aptura"

/** The one public support address: here, in the privacy policy and on the store listing. */
internal const val SUPPORT_EMAIL = "tejasboricha225@gmail.com"

/** The offline guarantee, screen security and the diagnostic data (SCR-015, SCR-016). */
@Composable
internal fun PrivacySection(
    settings: ApturaSettings,
    onUpdatePrivateMode: (Boolean) -> Unit,
    onDialog: (SettingsDialog) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.settings_privacy))
        SettingsPanel {
            // The one place the offline guarantee is stated. The build enforces it: the merged-manifest and
            // dependency invariant tests fail if INTERNET or a telemetry SDK ever appears.
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = ApturaColors.StatusSuccess,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_100_offline_and_private),
                        style = ApturaTypography.titleMedium,
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.settings_no_internet_permission_and_no_analytics),
                        style = ApturaTypography.bodyMedium,
                        color = ApturaColors.TextMediumEmphasis
                    )
                }
            }
            PanelDivider()
            // Screen Security / Private Mode (audit SEC-11)
            ToggleRow(
                title = stringResource(R.string.settings_screen_security),
                subtitle = stringResource(R.string.settings_block_screenshots_and_hide_app_preview),
                checked = settings.isPrivateMode,
                onCheckedChange = onUpdatePrivateMode
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Security,
                title = stringResource(R.string.settings_privacy_policy),
                subtitle = stringResource(R.string.settings_zero_data_collection_100_offline_guarantee),
                onClick = { onDialog(SettingsDialog.PRIVACY_POLICY) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Share,
                title = stringResource(R.string.settings_share_diagnostic_report),
                subtitle = stringResource(R.string.settings_review_and_export_an_error_log),
                onClick = {
                    onDialog(SettingsDialog.DIAGNOSTIC_REPORT)
                },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            // Delete Diagnostic Data (spec/14 §2): removes the on-device event log and crash reports.
            ActionRow(
                icon = Icons.Default.DeleteForever,
                title = stringResource(R.string.settings_delete_diagnostic_data),
                subtitle = stringResource(R.string.settings_erase_the_error_log_and_crash),
                tint = ApturaColors.StatusError,
                onClick = { onDialog(SettingsDialog.DELETE_DIAGNOSTICS) }
            )
        }
    }
}

/** Help and facts about the app; none of these is a privacy setting (launch audit IMP-10). */
@Composable
internal fun AboutSection(
    onReplayOnboardingClick: () -> Unit,
    onOpenLicensesClick: () -> Unit,
    onDialog: (SettingsDialog) -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.settings_help_about))
        SettingsPanel {
            ActionRow(
                icon = Icons.Default.Info,
                title = stringResource(R.string.settings_welcome_guide),
                subtitle = stringResource(R.string.settings_gestures_tools_and_what_stays_private),
                onClick = onReplayOnboardingClick,
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                title = stringResource(R.string.settings_help_feedback),
                subtitle = stringResource(R.string.settings_questions_suggestions_or_bug_reports_directly),
                onClick = {
                    val subject = "[Aptura Feedback] Query / Report - v${AppVersion.versionName(context)} (build ${AppVersion.versionCode(context)})"
                    val body = """
                        [Please describe your issue, question, or suggestion here]


                        ---------------------------------------------
                        Category: [ Bug Report / Feature Request / General Question ]
                        Video Format (if playback issue): [ e.g. MKV, MP4, 4K, Subtitles ]

                        --- Diagnostic Info (Please do not edit) ---
                        App: ${AppVersion.label(context)}
                        Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}
                        Android OS: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})
                        ---------------------------------------------
                    """.trimIndent()
                    val encodedSubject = android.net.Uri.encode(subject)
                    val encodedBody = android.net.Uri.encode(body)
                    val mailtoUri = android.net.Uri.parse("mailto:$SUPPORT_EMAIL?subject=$encodedSubject&body=$encodedBody")
                    val mailIntent = Intent(Intent.ACTION_SENDTO, mailtoUri).apply {
                        putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                        putExtra(Intent.EXTRA_SUBJECT, subject)
                        putExtra(Intent.EXTRA_TEXT, body)
                    }
                    context.safeStartActivity(
                        mailIntent,
                        chooserTitle = AppText.get(R.string.settings_contact_developer),
                        errorMessage = AppText.get(R.string.settings_contact, SUPPORT_EMAIL)
                    )
                },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Memory,
                title = stringResource(R.string.settings_codec_support),
                subtitle = stringResource(R.string.settings_which_video_and_audio_formats_this),
                onClick = { onDialog(SettingsDialog.CODEC_SUPPORT) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Cast,
                title = stringResource(R.string.settings_network_drives_casting_and_tv),
                subtitle = stringResource(R.string.settings_what_aptura_leaves_out_and_what),
                onClick = { onDialog(SettingsDialog.NOT_INCLUDED) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            // LGPL-2.1 section 6: the notice that FFmpeg is used and its licence text, inside the app.
            ActionRow(
                icon = Icons.Default.Description,
                title = stringResource(R.string.settings_open_source_licences),
                subtitle = stringResource(R.string.settings_ffmpeg_lgpl_androidx_media_and_the),
                onClick = onOpenLicensesClick,
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Code,
                title = stringResource(R.string.settings_source_code),
                subtitle = stringResource(R.string.settings_public_apache_2_0_repository_on),
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(SOURCE_CODE_URL))
                    context.safeStartActivity(intent, errorMessage = AppText.get(R.string.common_no_web_browser_found_to_open))
                },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = ApturaColors.TextLowEmphasis,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )
        }
    }
}

/** Ways to support the project that cost nothing. */
@Composable
internal fun SupportSection() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.settings_support_aptura))
        SettingsPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = null,
                        tint = ApturaColors.StatusError,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.settings_support_independent_development),
                        style = ApturaTypography.titleMedium,
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_aptura_is_100_free_offline_and),
                    style = ApturaTypography.bodyMedium,
                    color = ApturaColors.TextMediumEmphasis
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PillButton(
                        text = stringResource(R.string.settings_star_on_github),
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(SOURCE_CODE_URL))
                            context.safeStartActivity(intent, errorMessage = AppText.get(R.string.common_no_web_browser_found_to_open))
                        },
                        leading = {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                    PillButton(
                        text = stringResource(R.string.settings_share_app),
                        onClick = {
                            val sendIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(Intent.EXTRA_TEXT, AppText.get(R.string.settings_share_message, SOURCE_CODE_URL))
                                type = "text/plain"
                            }
                            context.safeStartActivity(
                                sendIntent,
                                chooserTitle = AppText.get(R.string.settings_share_aptura),
                                errorMessage = AppText.get(R.string.settings_no_app_found_to_share_link)
                            )
                        },
                        leading = {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}
