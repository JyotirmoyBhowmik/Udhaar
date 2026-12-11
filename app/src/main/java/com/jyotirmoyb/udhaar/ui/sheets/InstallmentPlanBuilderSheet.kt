package com.jyotirmoyb.udhaar.ui.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.InstallmentFrequency
import com.jyotirmoyb.udhaar.data.InstallmentInterestMode
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import com.jyotirmoyb.udhaar.ui.theme.IbmPlexMonoFamily
import com.jyotirmoyb.udhaar.util.InstallmentCalculator
import com.jyotirmoyb.udhaar.util.InstallmentDraft
import com.jyotirmoyb.udhaar.util.InterestCalculator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallmentPlanBuilderSheet(
    tx: UdhaarTransaction,
    existingPlan: InstallmentPlan? = null,
    existingInstallments: List<com.jyotirmoyb.udhaar.data.Installment> = emptyList(),
    isProposalMode: Boolean = false,
    onProposeNewDates: ((List<InstallmentDraft>) -> Unit)? = null,
    onSavePlan: (plan: InstallmentPlan, drafts: List<InstallmentDraft>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var count by remember { mutableIntStateOf(existingPlan?.installmentCount ?: 3) }
    var frequency by remember { mutableStateOf(existingPlan?.frequency ?: InstallmentFrequency.MONTHLY) }
    var interestMode by remember { mutableStateOf(existingPlan?.interestMode ?: InstallmentInterestMode.NONE) }
    var flatRateText by remember { mutableStateOf(if ((existingPlan?.flatInterestRate ?: 0.0) > 0.0) existingPlan!!.flatInterestRate.toString() else "0") }
    var startDateMillis by remember { mutableStateOf(existingPlan?.startDate ?: (tx.startDateMillis.takeIf { it > 0 } ?: System.currentTimeMillis())) }

    var showInterestSection by rememberSaveable { mutableStateOf(false) }
    var showScheduleSection by rememberSaveable { mutableStateOf(isProposalMode) }

    val principalPaise = remember(tx.principalAmountPaise) { tx.principalAmountPaise }
    val flatRate = flatRateText.toDoubleOrNull() ?: 0.0

    val totalExpectedPaise = remember(principalPaise, interestMode, flatRate) {
        InstallmentCalculator.calculateTotalAmountWithInterest(principalPaise, interestMode, flatRate)
    }

    val drafts = remember { mutableStateListOf<InstallmentDraft>() }
    var initializedFromExisting by remember { mutableStateOf(false) }

    fun recalculateEqualSplit() {
        val generated = InstallmentCalculator.generateEqualSplit(
            totalPaise = totalExpectedPaise,
            count = count,
            startDateMillis = startDateMillis,
            frequency = frequency
        )
        drafts.clear()
        drafts.addAll(generated)
    }

    LaunchedEffect(count, frequency, totalExpectedPaise, startDateMillis) {
        if (!initializedFromExisting && existingPlan != null && existingInstallments.isNotEmpty() &&
            count == existingPlan.installmentCount &&
            frequency == existingPlan.frequency &&
            totalExpectedPaise == existingPlan.totalAmountDue &&
            startDateMillis == existingPlan.startDate
        ) {
            drafts.clear()
            drafts.addAll(
                existingInstallments.sortedBy { it.sequence }.map {
                    InstallmentDraft(
                        sequence = it.sequence,
                        dueDateMillis = it.dueDate,
                        amountDuePaise = it.amountDue
                    )
                }
            )
            initializedFromExisting = true
        } else {
            initializedFromExisting = true
            recalculateEqualSplit()
        }
    }

    var showDatePickerForIndex by remember { mutableStateOf<Int?>(null) }

    val sdf = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val sumPaise = drafts.sumOf { it.amountDuePaise }
    val isMismatch = sumPaise != totalExpectedPaise
    val isValid = drafts.isNotEmpty() && !isMismatch

    val totalFormatted = "${tx.currency.symbol}${InterestCalculator.formatAmount(InstallmentCalculator.paiseToDouble(totalExpectedPaise))}"
    val firstInstallmentPaise = drafts.firstOrNull()?.amountDuePaise ?: if (count > 0) totalExpectedPaise / count else totalExpectedPaise
    val perInstallmentFormatted = "${tx.currency.symbol}${InterestCalculator.formatAmount(InstallmentCalculator.paiseToDouble(firstInstallmentPaise))}"
    val firstDueFormatted = drafts.firstOrNull()?.let { sdf.format(Date(it.dueDateMillis)) } ?: sdf.format(Date(startDateMillis))

    val interestSummary = if (interestMode == InstallmentInterestMode.NONE) {
        stringResource(R.string.interest_none)
    } else {
        "${stringResource(R.string.interest_flat)} ${flatRateText.ifBlank { "0" }}%"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets.navigationBars.union(WindowInsets.ime) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .imePadding()
                .navigationBarsPadding()
        ) {
            // Compact Sticky Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        if (isProposalMode) R.string.propose_schedule_title else R.string.split_into_installments
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close))
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)

            // Compact Scrollable Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Live Calculated Plan Summary Card (Upfront!)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.installment_per_payment_fmt, count, perInstallmentFormatted),
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = IbmPlexMonoFamily),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${stringResource(R.string.installment_total_label)} $totalFormatted",
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = IbmPlexMonoFamily),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = stringResource(R.string.installment_manual_caption),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 2. Count & Start Date Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = count.toString(),
                        onValueChange = { str ->
                            val parsed = str.filter { it.isDigit() }.toIntOrNull()
                            if (parsed != null && parsed in 1..48) {
                                count = parsed
                            }
                        },
                        label = { Text(stringResource(R.string.installment_count_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )

                    OutlinedButton(
                        onClick = { showDatePickerForIndex = -1 },
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .padding(top = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(UdhaarIcons.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(sdf.format(Date(startDateMillis)), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }

                // 3. Single-Row Horizontally Scrollable Frequency Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InstallmentFrequency.entries.forEach { freq ->
                        val freqLabelRes = when (freq) {
                            InstallmentFrequency.WEEKLY -> R.string.frequency_weekly
                            InstallmentFrequency.EVERY_2_WEEKS -> R.string.frequency_every_2_weeks
                            InstallmentFrequency.MONTHLY -> R.string.frequency_monthly
                            InstallmentFrequency.CUSTOM -> R.string.frequency_custom
                        }
                        FilterChip(
                            selected = frequency == freq,
                            onClick = { frequency = freq },
                            label = { Text(stringResource(freqLabelRes), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                            colors = FilterChipDefaults.filterChipColors()
                        )
                    }
                }

                // 4. Collapsible "Interest options" Accordion
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 46.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { showInterestSection = !showInterestSection }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("toggle_installment_interest_button"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.installment_interest_section_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = interestSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showInterestSection) UdhaarIcons.ExpandLess else UdhaarIcons.ExpandMore,
                        contentDescription = if (showInterestSection) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                AnimatedVisibility(visible = showInterestSection) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = interestMode == InstallmentInterestMode.NONE,
                                onClick = { interestMode = InstallmentInterestMode.NONE },
                                label = { Text(stringResource(R.string.interest_none), maxLines = 1, softWrap = false) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = interestMode == InstallmentInterestMode.FLAT,
                                onClick = { interestMode = InstallmentInterestMode.FLAT },
                                label = { Text(stringResource(R.string.interest_flat), maxLines = 1, softWrap = false) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (interestMode == InstallmentInterestMode.FLAT) {
                            OutlinedTextField(
                                value = flatRateText,
                                onValueChange = { flatRateText = it },
                                label = { Text(stringResource(R.string.flat_interest_rate_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // 5. Collapsible "Edit schedule & dates (N)" Accordion
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 46.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .border(
                            1.dp,
                            if (isMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable(role = Role.Button) { showScheduleSection = !showScheduleSection }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("toggle_installment_schedule_button"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.installment_schedule_section_fmt, drafts.size),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.installment_schedule_summary_fmt, firstDueFormatted),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showScheduleSection || isMismatch) UdhaarIcons.ExpandLess else UdhaarIcons.ExpandMore,
                        contentDescription = if (showScheduleSection || isMismatch) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                AnimatedVisibility(visible = showScheduleSection || isMismatch) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        drafts.toList().forEach { draft ->
                            val idx = draft.sequence - 1
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(R.string.installment_seq_fmt, draft.sequence),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(28.dp)
                                )

                                Box(
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .clickable(role = Role.Button) { showDatePickerForIndex = idx }
                                        .padding(vertical = 6.dp)
                                ) {
                                    Text(sdf.format(Date(draft.dueDateMillis)), style = MaterialTheme.typography.bodySmall)
                                }

                                var amountInput by remember(draft.amountDuePaise) {
                                    mutableStateOf(InterestCalculator.formatPlainAmount(InstallmentCalculator.paiseToDouble(draft.amountDuePaise)))
                                }
                                OutlinedTextField(
                                    value = amountInput,
                                    onValueChange = { newVal ->
                                        amountInput = newVal
                                        val parsed = newVal.toDoubleOrNull()
                                        if (parsed != null && parsed >= 0) {
                                            draft.amountDuePaise = InstallmentCalculator.toPaise(parsed)
                                        }
                                    },
                                    prefix = { Text(tx.currency.symbol) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                            }
                        }

                        if (isMismatch) {
                            val sumFormatted = "${tx.currency.symbol}${InterestCalculator.formatAmount(InstallmentCalculator.paiseToDouble(sumPaise))}"
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                    Text(
                                        text = stringResource(R.string.installment_sum_mismatch_warning, sumFormatted, totalFormatted),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Pinned Sticky Action Bar
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.cancel_installment_plan))
                }

                Button(
                    onClick = {
                        if (isProposalMode && onProposeNewDates != null) {
                            onProposeNewDates(drafts.toList())
                            onDismiss()
                        } else {
                            val plan = InstallmentPlan(
                                transactionId = tx.id,
                                installmentCount = drafts.size,
                                frequency = frequency,
                                startDate = startDateMillis,
                                interestMode = interestMode,
                                flatInterestRate = flatRate,
                                totalAmountDue = totalExpectedPaise
                            )
                            onSavePlan(plan, drafts.toList())
                        }
                    },
                    enabled = isValid,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("save_installment_plan_button")
                ) {
                    Text(
                        stringResource(
                            if (isProposalMode) R.string.propose_schedule_btn else R.string.save_installment_plan
                        )
                    )
                }
            }
        }
    }

    // Date picker dialog
    showDatePickerForIndex?.let { targetIdx ->
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = if (targetIdx == -1) startDateMillis else drafts.getOrNull(targetIdx)?.dueDateMillis ?: System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePickerForIndex = null },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { selected ->
                        if (targetIdx == -1) {
                            startDateMillis = selected
                        } else if (targetIdx in drafts.indices) {
                            drafts[targetIdx].dueDateMillis = selected
                        }
                    }
                    showDatePickerForIndex = null
                }) {
                    Text(stringResource(R.string.ui_str_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePickerForIndex = null }) {
                    Text(stringResource(R.string.ui_str_cancel_1507c4))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
