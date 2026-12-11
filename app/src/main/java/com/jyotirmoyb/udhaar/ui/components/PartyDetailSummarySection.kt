package com.jyotirmoyb.udhaar.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.ui.PartyKhataSummary
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import com.jyotirmoyb.udhaar.ui.theme.BorderGrey
import com.jyotirmoyb.udhaar.ui.theme.CardSurfaceWhite
import com.jyotirmoyb.udhaar.ui.theme.IbmPlexMonoFamily
import com.jyotirmoyb.udhaar.ui.theme.PureBlack
import com.jyotirmoyb.udhaar.ui.theme.PureWhite
import com.jyotirmoyb.udhaar.ui.theme.SecondaryInkGrey
import com.jyotirmoyb.udhaar.ui.theme.SubtleSurfaceGrey
import com.jyotirmoyb.udhaar.ui.theme.UdhaarShapeTokens
import com.jyotirmoyb.udhaar.util.CalculatedUdhaarSummary
import com.jyotirmoyb.udhaar.util.InterestCalculator

@Composable
fun PartyDetailSummaryCard(
    khata: PartyKhataSummary,
    enabledCurrencies: List<CurrencyType>,
    unreadCount: Int,
    reducedMotion: Boolean,
    onEditParty: () -> Unit,
    onWhatsAppClick: (CalculatedUdhaarSummary) -> Unit,
    onPayPartyViaUpi: (Double?) -> Unit,
    onShareThermalReceipt: () -> Unit,
    onExportPartyStatement: () -> Unit,
    onSharePartyStatement: () -> Unit,
    onExportPartyPdfStatement: () -> Unit,
    onShareMyPaymentDetails: () -> Unit,
    onRequestPartyPaymentDetails: () -> Unit,
    onRequestVerification: () -> Unit,
    onOpenPartyGeneralChat: () -> Unit
) {
    val context = LocalContext.current
    val party = khata.party
    val inrEnabled = CurrencyType.INR in enabledCurrencies
    val nprEnabled = CurrencyType.NPR in enabledCurrencies

    var showTrustAndProfileDetails by rememberSaveable(party.partyId, party.name) { mutableStateOf(false) }
    var showMoreActions by rememberSaveable(party.partyId, party.name) { mutableStateOf(false) }

    val meta = buildString {
        if (party.phoneNumber.isNotBlank()) append(InterestCalculator.maskPhoneNumber(party.phoneNumber))
        if (party.tagOrNotes.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append(party.tagOrNotes)
        }
        if (party.upiId.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append("UPI: ${InterestCalculator.maskUpiId(party.upiId)}")
        }
        if (party.email.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append(party.email)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .udhaarSharedBounds("party_card_${party.partyId}_${party.name}"),
        shape = UdhaarShapeTokens.Corner16,
        color = CardSurfaceWhite,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, BorderGrey)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    )
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. Compact Net Position Hero + Clickable Trust Pill
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PureBlack)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (inrEnabled) {
                            stringResource(R.string.ui_str_inr_net_position_02ba82)
                        } else {
                            stringResource(R.string.ui_str_npr_net_position_d959f5)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = BorderGrey,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(PureWhite.copy(alpha = 0.14f))
                            .clickable(role = Role.Button) {
                                showTrustAndProfileDetails = !showTrustAndProfileDetails
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                            .testTag("party_trust_toggle_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "★ ${khata.trustScorePercent}% ${khata.trustBadge}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = if (showTrustAndProfileDetails) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (showTrustAndProfileDetails) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                            tint = PureWhite,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                if (inrEnabled) {
                    val inrLabel = when {
                        khata.inrNetPaise > 0L -> "RECEIVE ${compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.inrNetPaise, CurrencyType.INR))}"
                        khata.inrNetPaise < 0L -> "PAY ${compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(-khata.inrNetPaise, CurrencyType.INR))}"
                        else -> "₹0 (SETTLED)"
                    }
                    Text(
                        text = inrLabel,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            R.string.ui_fmt_given_taken_5521ec,
                            compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.inrToReceivePaise, CurrencyType.INR)),
                            compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.inrToPayPaise, CurrencyType.INR))
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = BorderGrey,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (nprEnabled) {
                    if (inrEnabled) {
                        HorizontalDivider(
                            color = PureWhite.copy(alpha = 0.16f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    val nprLabel = when {
                        khata.nprNetPaise > 0L -> "RECEIVE ${compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.nprNetPaise, CurrencyType.NPR))}"
                        khata.nprNetPaise < 0L -> "PAY ${compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(-khata.nprNetPaise, CurrencyType.NPR))}"
                        else -> "रू0 (SETTLED)"
                    }
                    Text(
                        text = if (inrEnabled) "NPR: $nprLabel" else nprLabel,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = if (inrEnabled) 13.5.sp else 18.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            R.string.ui_fmt_given_taken_962d59,
                            compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.nprToReceivePaise, CurrencyType.NPR)),
                            compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(khata.nprToPayPaise, CurrencyType.NPR))
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = BorderGrey,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Expandable Trust & Contact Details (collapsed by default)
            AnimatedVisibility(visible = showTrustAndProfileDetails) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderGrey, RoundedCornerShape(10.dp))
                        .background(SubtleSurfaceGrey, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                        .testTag("party_trust_profile_card"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = PureBlack
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ui_str_oldest_overdue_14e0f2),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = SecondaryInkGrey
                            )
                            Text(
                                text = if (khata.oldestOverdueDays > 0) {
                                    stringResource(R.string.ui_fmt_days_3773dd, khata.oldestOverdueDays)
                                } else {
                                    stringResource(R.string.ui_str_none_on_time_b96c7f)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = PureBlack
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ui_str_avg_repayment_time_433a7d),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = SecondaryInkGrey
                            )
                            Text(
                                text = if (khata.averageRepaymentDays > 0) {
                                    stringResource(R.string.ui_fmt_days_75db18, khata.averageRepaymentDays.toInt())
                                } else {
                                    stringResource(R.string.ui_str_no_settlements_0c38ad)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = PureBlack
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.ui_str_trust_rating_visible_only_to_32c545),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = SecondaryInkGrey
                    )
                }
            }

            // 2. Single-Row Primary Quick Actions (Call, WhatsApp, Chat, Verify)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (party.phoneNumber.isNotBlank()) {
                    CompactPartyQuickActionChip(
                        label = stringResource(R.string.ui_str_call_1b3cb4),
                        icon = Icons.Default.Call,
                        onClick = {
                            val dialIntent = Intent(
                                Intent.ACTION_DIAL,
                                Uri.parse("tel:${party.phoneNumber.filter { it.isDigit() || it == '+' }}")
                            )
                            runCatching { context.startActivity(dialIntent) }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("party_call_quick_action_button")
                    )
                    CompactPartyQuickActionChip(
                        label = stringResource(R.string.ui_str_whatsapp_5c39d5),
                        icon = Icons.AutoMirrored.Filled.Send,
                        onClick = {
                            val firstUnsettled = khata.transactions.firstOrNull { !it.transaction.isSettled }
                                ?: khata.transactions.firstOrNull()
                            if (firstUnsettled != null) {
                                onWhatsAppClick(firstUnsettled)
                            } else {
                                val msg = "Hello ${party.name}, sharing our current Udhaar ledger summary."
                                com.jyotirmoyb.udhaar.util.WhatsAppReminderLauncher.launchReminder(
                                    context = context,
                                    rawPhoneNumber = party.phoneNumber,
                                    currency = party.preferredCurrency,
                                    message = msg
                                )
                            }
                        },
                        modifier = Modifier
                            .weight(1.15f)
                            .testTag("party_whatsapp_quick_action_button")
                    )
                }

                CompactPartyQuickActionChip(
                    label = if (unreadCount > 0) stringResource(R.string.ui_fmt_chat_12c59c, unreadCount) else stringResource(R.string.ui_str_chat_26bc51),
                    icon = UdhaarIcons.Message,
                    emphasized = unreadCount > 0,
                    onClick = onOpenPartyGeneralChat,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("party_open_general_chat_button")
                )

                CompactPartyQuickActionChip(
                    label = if (party.linkedUserId.isNotBlank()) {
                        stringResource(R.string.party_detail_action_verified)
                    } else {
                        stringResource(R.string.party_detail_action_verify)
                    },
                    icon = UdhaarIcons.VerifiedUser,
                    onClick = onRequestVerification,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("party_request_verification_button")
                )
            }

            // 3. Collapsible "Statements, UPI & more actions" Accordion
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SubtleSurfaceGrey)
                    .border(1.dp, BorderGrey, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { showMoreActions = !showMoreActions }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("party_toggle_more_actions_button"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.party_detail_more_actions_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PureBlack,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.party_detail_more_actions_subtitle),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = SecondaryInkGrey,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (showMoreActions) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (showMoreActions) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                    tint = PureBlack,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(visible = showMoreActions) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onShareThermalReceipt,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .testTag("party_share_thermal_receipt_button"),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PureBlack,
                            contentColor = PureWhite
                        )
                    ) {
                        Icon(
                            imageVector = UdhaarIcons.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.ui_str_share_receipt_statement_image_pdf_f07d4e),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = onExportPartyPdfStatement,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("party_export_pdf_statement_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PureBlack),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Icon(
                                imageVector = UdhaarIcons.ReceiptLong,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ui_str_export_pdf_statement_audit_trail_c9613d),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (inrEnabled) {
                            val amountWeOweInr = khata.inrToPay.takeIf { it > 0.0 }
                            OutlinedButton(
                                onClick = {
                                    if (party.upiId.isNotBlank()) {
                                        onPayPartyViaUpi(amountWeOweInr)
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "Add ${party.name}'s UPI ID to generate their Payback QR.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        onEditParty()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .testTag("pay_party_via_upi_button"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, PureBlack),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                            ) {
                                Icon(UdhaarIcons.QrCode2, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (party.upiId.isNotBlank()) {
                                        stringResource(R.string.ui_fmt_pay_party_via_upi_27379b, InterestCalculator.maskUpiId(party.upiId))
                                    } else {
                                        stringResource(R.string.ui_str_set_party_upi_id_to_58d127)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = onShareMyPaymentDetails,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("party_share_my_payment_details_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderGrey),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Icon(UdhaarIcons.QrCode2, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ui_str_share_my_payment_details_c9cc51),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onRequestPartyPaymentDetails,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("party_request_payment_details_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderGrey),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ui_str_request_their_details_03e3b9),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (party.phoneNumber.isNotBlank() || party.email.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (party.phoneNumber.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        val smsIntent = Intent(
                                            Intent.ACTION_SENDTO,
                                            Uri.parse("smsto:${party.phoneNumber.filter { it.isDigit() || it == '+' }}")
                                        )
                                        runCatching { context.startActivity(smsIntent) }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, BorderGrey),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp)
                                        .testTag("party_sms_quick_action_button")
                                ) {
                                    Icon(UdhaarIcons.Message, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.ui_str_sms_9e10d4), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (party.email.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                            data = Uri.parse("mailto:${party.email.trim()}")
                                            putExtra(Intent.EXTRA_SUBJECT, "Udhaar Ledger Statement — ${party.name}")
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(mailIntent, "Email ${party.name}"))
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, BorderGrey),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                                ) {
                                    Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.ui_str_email_564269), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = onExportPartyStatement,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("export_party_statement_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderGrey),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Text(
                                text = stringResource(R.string.ui_str_save_statement_json_d2f264),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onSharePartyStatement,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("share_party_statement_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderGrey),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ui_str_share_backup_json_525a50),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPartyQuickActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 44.dp)
            .pressScaleFeedback(),
        shape = RoundedCornerShape(10.dp),
        color = if (emphasized) PureBlack else SubtleSurfaceGrey,
        border = BorderStroke(1.dp, if (emphasized) PureBlack else BorderGrey)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) PureWhite else PureBlack,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                fontWeight = FontWeight.SemiBold,
                color = if (emphasized) PureWhite else PureBlack,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
