package com.jyotirmoyb.udhaar.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.util.CalculatedUdhaarSummary
import com.jyotirmoyb.udhaar.util.InterestCalculator
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickRecordPaymentDialog(
    summary: CalculatedUdhaarSummary?,
    isAmountsHidden: Boolean = false,
    onDismiss: () -> Unit,
    onSavePayment: (CalculatedUdhaarSummary, Double, PaymentMode) -> Unit
) {
    if (summary == null) return

    val tx = summary.transaction
    val remaining = summary.netBalanceDue.coerceAtLeast(0.0)
    val remainingInputString = remember(tx.id, remaining) {
        if (remaining % 1.0 == 0.0) {
            remaining.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", remaining)
        }
    }

    var amountInput by rememberSaveable(tx.id) { mutableStateOf(remainingInputString) }
    var selectedMode by rememberSaveable(tx.id) { mutableStateOf(tx.paymentMode) }
    val parsedAmount = amountInput.trim().toDoubleOrNull()
    val isValidAmount = parsedAmount != null && parsedAmount > 0.0

    val formattedRemaining = InterestCalculator.formatCurrencyPrivacy(
        remaining,
        tx.currency,
        isAmountsHidden
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("quick_record_payment_dialog"),
        title = {
            Text(
                text = stringResource(R.string.quick_payment_dialog_title_fmt, tx.partyName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.quick_payment_remaining_fmt, formattedRemaining),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { raw ->
                        val cleaned = raw.filter { it.isDigit() || it == '.' }
                        if (cleaned.count { it == '.' } <= 1) {
                            amountInput = cleaned
                        }
                    },
                    label = {
                        Text(stringResource(R.string.quick_payment_amount_label))
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_payment_amount_input")
                )

                AssistChip(
                    onClick = { amountInput = remainingInputString },
                    label = {
                        Text(
                            text = stringResource(R.string.quick_payment_full_chip),
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_payment_full_chip")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PaymentMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quick_payment_mode_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = parsedAmount ?: return@Button
                    if (amount > 0.0) {
                        onSavePayment(summary, amount, selectedMode)
                        onDismiss()
                    }
                },
                enabled = isValidAmount,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("quick_payment_save_button")
            ) {
                Text(stringResource(R.string.quick_payment_save_btn))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("quick_payment_cancel_button")
            ) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}
