package org.aptura.player.ui.settings

import android.content.Intent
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
        SectionLabel("Privacy")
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
                        text = "100% offline and private",
                        style = ApturaTypography.titleMedium,
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "No internet permission and no analytics. The build fails if either ever appears.",
                        style = ApturaTypography.bodyMedium,
                        color = ApturaColors.TextMediumEmphasis
                    )
                }
            }
            PanelDivider()
            // Screen Security / Private Mode (audit SEC-11)
            ToggleRow(
                title = "Screen security",
                subtitle = "Block screenshots and hide app preview in Recent Apps",
                checked = settings.isPrivateMode,
                onCheckedChange = onUpdatePrivateMode
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Security,
                title = "Privacy policy",
                subtitle = "Zero data collection, 100% offline guarantee",
                onClick = { onDialog(SettingsDialog.PRIVACY_POLICY) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Share,
                title = "Share diagnostic report",
                subtitle = "Review and export an error log with file names and personal details removed",
                onClick = {
                    onDialog(SettingsDialog.DIAGNOSTIC_REPORT)
                },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            // Delete Diagnostic Data (spec/14 §2): removes the on-device event log and crash reports.
            ActionRow(
                icon = Icons.Default.DeleteForever,
                title = "Delete diagnostic data",
                subtitle = "Erase the error log and crash reports kept on this device",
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
        SectionLabel("Help & about")
        SettingsPanel {
            ActionRow(
                icon = Icons.Default.Info,
                title = "Welcome guide",
                subtitle = "Gestures, tools and what stays private",
                onClick = onReplayOnboardingClick,
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                title = "Help & feedback",
                subtitle = "Questions, suggestions or bug reports directly to the developer",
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
                        chooserTitle = "Contact Developer",
                        errorMessage = "Contact: $SUPPORT_EMAIL"
                    )
                },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Memory,
                title = "Codec support",
                subtitle = "Which video and audio formats this device can decode",
                onClick = { onDialog(SettingsDialog.CODEC_SUPPORT) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Cast,
                title = "Network drives, casting and TV",
                subtitle = "What Aptura leaves out, and what to do instead",
                onClick = { onDialog(SettingsDialog.NOT_INCLUDED) },
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            // LGPL-2.1 section 6: the notice that FFmpeg is used and its licence text, inside the app.
            ActionRow(
                icon = Icons.Default.Description,
                title = "Open-source licences",
                subtitle = "FFmpeg (LGPL), AndroidX Media and the libraries Aptura is built on",
                onClick = onOpenLicensesClick,
                trailing = { NavigationChevron() }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Code,
                title = "Source code",
                subtitle = "Public Apache-2.0 repository on GitHub",
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura"))
                    context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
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
        SectionLabel("Support Aptura")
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
                        text = "Support Independent Development",
                        style = ApturaTypography.titleMedium,
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Aptura is 100% free, offline, and private with zero ads or tracking. Support independent development by starring the repository on GitHub or sharing the app with friends.",
                    style = ApturaTypography.bodyMedium,
                    color = ApturaColors.TextMediumEmphasis
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PillButton(
                        text = "Star on GitHub",
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura"))
                            context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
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
                        text = "Share app",
                        onClick = {
                            val sendIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(Intent.EXTRA_TEXT, "Check out Aptura - a 100% offline, privacy-first Android video player with no internet permission: https://github.com/TejuBoricha/Aptura")
                                type = "text/plain"
                            }
                            context.safeStartActivity(
                                sendIntent,
                                chooserTitle = "Share Aptura",
                                errorMessage = "No app found to share link"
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
