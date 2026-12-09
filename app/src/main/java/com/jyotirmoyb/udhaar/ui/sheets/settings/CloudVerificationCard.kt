package com.jyotirmoyb.udhaar.ui.sheets.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.ui.components.UdhaarAnimatedSwitch

@Composable
fun CloudSyncLiveStatusPill(
    isSignedIn: Boolean,
    isEmailVerified: Boolean,
    isCloudSyncEnabled: Boolean,
    waitingCount: Int,
    hasError: Boolean,
    modifier: Modifier = Modifier
) {
    val needsAttention = hasError || (isSignedIn && !isEmailVerified)
    val isSynced = isSignedIn && isEmailVerified && isCloudSyncEnabled && waitingCount <= 0 && !needsAttention
    val isWaiting = isSignedIn && isEmailVerified && isCloudSyncEnabled && waitingCount > 0 && !needsAttention

    val containerColor = when {
        needsAttention -> MaterialTheme.colorScheme.errorContainer
        isWaiting -> MaterialTheme.colorScheme.tertiaryContainer
        isSynced -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        needsAttention -> MaterialTheme.colorScheme.onErrorContainer
        isWaiting -> MaterialTheme.colorScheme.onTertiaryContainer
        isSynced -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        needsAttention -> stringResource(R.string.sync_pill_needs_attention)
        isWaiting -> stringResource(R.string.sync_pill_waiting_fmt, waitingCount)
        isSynced -> stringResource(R.string.sync_pill_synced)
        else -> stringResource(R.string.sync_pill_offline)
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = modifier.testTag("account_cloud_status_pill")
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun UnifiedTwoPartyVerificationPanel(
    cloudVerificationConsent: Boolean,
    onCloudVerificationConsentChange: ((Boolean) -> Unit)?,
    onOpenReceivedVerificationLink: ((String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    if (onCloudVerificationConsentChange == null && onOpenReceivedVerificationLink == null) return
    var incomingLinkInput by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.ui_str_two_party_cloud_verification_privac_8c2a13),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        if (onCloudVerificationConsentChange != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ui_str_explicit_cloud_verification_consent_255a87),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.ui_str_allow_shared_records_e2ee_notes_2689cf),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                UdhaarAnimatedSwitch(
                    checked = cloudVerificationConsent,
                    onCheckedChange = onCloudVerificationConsentChange,
                    modifier = Modifier.testTag("cloud_verification_consent_switch")
                )
            }
        }

        if (onOpenReceivedVerificationLink != null) {
            OutlinedTextField(
                value = incomingLinkInput,
                onValueChange = { incomingLinkInput = it },
                label = { Text(stringResource(R.string.ui_str_open_received_verification_or_payme_e37547)) },
                placeholder = { Text(stringResource(R.string.ui_str_paste_https_jyotirmoyb_com_u_6b00ac)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_open_verification_link_input")
            )

            if (incomingLinkInput.isNotBlank()) {
                Button(
                    onClick = {
                        onOpenReceivedVerificationLink(incomingLinkInput.trim())
                        incomingLinkInput = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("settings_open_verification_link_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        stringResource(R.string.ui_str_inspect_shared_link_022c24),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

