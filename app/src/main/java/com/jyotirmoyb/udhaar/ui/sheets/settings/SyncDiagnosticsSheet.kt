package com.jyotirmoyb.udhaar.ui.sheets.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.sync.SyncDiagnosticsSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncDiagnosticsSheet(
    snapshot: SyncDiagnosticsSnapshot,
    onRefresh: () -> Unit,
    onSyncNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("sync_diagnostics_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = stringResource(R.string.sync_diagnostics_title),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.sync_diagnostics_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("btn_close_sync_diagnostics")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.sync_diagnostics_close)
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_uid_label),
                        value = snapshot.signedInUid ?: stringResource(R.string.sync_diagnostics_not_signed_in),
                        tag = "diag_uid"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_email_verified_label),
                        value = snapshot.emailVerifiedClaim.toString(),
                        tag = "diag_email_verified"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_database_id_label),
                        value = snapshot.databaseId,
                        tag = "diag_database_id"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_sync_enabled_label),
                        value = snapshot.isCloudSyncEnabled.toString(),
                        tag = "diag_sync_enabled"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_outbox_size_label),
                        value = stringResource(
                            R.string.sync_diagnostics_outbox_size_fmt,
                            snapshot.outboxPendingCount,
                            snapshot.outboxTotalCount
                        ),
                        tag = "diag_outbox_size"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_local_only_label),
                        value = snapshot.localOnlyBackfillCount.toString(),
                        tag = "diag_local_only_count"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_last_cursor_label),
                        value = snapshot.lastCursor.toString(),
                        tag = "diag_last_cursor"
                    )
                    HorizontalDivider()
                    DiagnosticRow(
                        label = stringResource(R.string.sync_diagnostics_last_sync_label),
                        value = if (snapshot.lastSyncTimestampMs > 0L) {
                            SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.getDefault())
                                .format(Date(snapshot.lastSyncTimestampMs))
                        } else {
                            stringResource(R.string.sync_diagnostics_never)
                        },
                        tag = "diag_last_sync_time"
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (snapshot.lastError != null || snapshot.recentErrors.isNotEmpty()) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.sync_diagnostics_last_errors_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val lastError = snapshot.lastError
                    if (lastError != null) {
                        Text(
                            text = stringResource(
                                R.string.sync_diagnostics_error_line_fmt,
                                lastError.code,
                                lastError.userMessage
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("diag_last_error_message")
                        )
                        Text(
                            text = stringResource(R.string.sync_diagnostics_fix_fmt, lastError.fixSuggestion),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("diag_last_error_fix")
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.sync_diagnostics_no_errors),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("diag_no_errors")
                        )
                    }

                    if (snapshot.recentErrors.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.sync_diagnostics_retry_queue_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        for (line in snapshot.recentErrors) {
                            Text(
                                text = stringResource(R.string.sync_diagnostics_bullet_fmt, line),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("btn_refresh_diagnostics")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null
                    )
                    Text(
                        text = stringResource(R.string.sync_diagnostics_refresh_btn),
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
                Button(
                    onClick = onSyncNow,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("btn_diagnostics_sync_now")
                ) {
                    Text(stringResource(R.string.account_sync_now))
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    tag: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.testTag(tag)
        )
    }
}
