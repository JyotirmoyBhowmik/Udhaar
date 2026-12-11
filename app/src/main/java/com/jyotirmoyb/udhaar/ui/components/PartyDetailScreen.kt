package com.jyotirmoyb.udhaar.ui.components

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.ui.PartyKhataSummary
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import com.jyotirmoyb.udhaar.ui.theme.BorderGrey
import com.jyotirmoyb.udhaar.ui.theme.CardSurfaceWhite
import com.jyotirmoyb.udhaar.ui.theme.IbmPlexMonoFamily
import com.jyotirmoyb.udhaar.ui.theme.MutedChipGrey
import com.jyotirmoyb.udhaar.ui.theme.PayableCardInk
import com.jyotirmoyb.udhaar.ui.theme.PureBlack
import com.jyotirmoyb.udhaar.ui.theme.PureWhite
import com.jyotirmoyb.udhaar.ui.theme.ReceivableCardInk
import com.jyotirmoyb.udhaar.ui.theme.SecondaryInkGrey
import com.jyotirmoyb.udhaar.ui.theme.SubtleSurfaceGrey
import com.jyotirmoyb.udhaar.ui.theme.UdhaarShapeTokens
import com.jyotirmoyb.udhaar.util.CalculatedUdhaarSummary
import com.jyotirmoyb.udhaar.util.InterestCalculator

/**
 * Full-screen Individual Party Ledger View (`PartyDetailScreen`)
 */
@Composable
fun PartyDetailScreen(
    khata: PartyKhataSummary,
    enabledCurrencies: List<CurrencyType>,
    onBack: () -> Unit,
    onEditParty: () -> Unit,
    onDeleteParty: () -> Unit,
    onAddLoanForParty: () -> Unit,
    onTransactionClick: (CalculatedUdhaarSummary) -> Unit,
    onWhatsAppClick: (CalculatedUdhaarSummary) -> Unit,
    onPayPartyViaUpi: (Double?) -> Unit,
    onShareThermalReceipt: () -> Unit,
    onExportPartyStatement: () -> Unit,
    onSharePartyStatement: () -> Unit,
    onExportPartyPdfStatement: () -> Unit = {},
    onShareMyPaymentDetails: () -> Unit = {},
    onRequestPartyPaymentDetails: () -> Unit = {},
    onRequestVerification: () -> Unit = {},
    onOpenTransactionChat: (CalculatedUdhaarSummary) -> Unit = {},
    onOpenPartyGeneralChat: () -> Unit = {},
    onToggleFavorite: (PartyEntity) -> Unit = {},
    unreadPartyChatCount: Int = 0,
    unreadCountByTx: Map<Long, Int> = emptyMap()
) {
    BackHandler {
        onBack()
    }

    val party = khata.party
    val reducedMotion = rememberReducedMotionEnabled()

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = PureWhite,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PureWhite)
                    .statusBarsPadding()
                    .padding(top = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp)
                    ) {
                        AppIconButton(
                            onClick = onBack,
                            testTag = "party_detail_back_button",
                            modifier = Modifier.pressScaleFeedback()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = PureBlack
                            )
                        }
                        Spacer(modifier = Modifier.width(2.dp))
                        PersonAvatar(
                            name = party.name,
                            photoUri = party.photoUri,
                            size = 32.dp,
                            modifier = Modifier.udhaarSharedElement("party_avatar_${party.partyId}_${party.name}")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = party.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PureBlack,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.udhaarSharedBounds("party_name_${party.partyId}_${party.name}")
                            )
                            Text(
                                text = stringResource(R.string.party_detail_subtitle_compact),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondaryInkGrey,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        AppIconButton(
                            onClick = { onToggleFavorite(party) },
                            testTag = "party_top_favorite_button",
                            modifier = Modifier.pressScaleFeedback()
                        ) {
                            Icon(
                                imageVector = if (party.isFavorite) Icons.Default.Star else UdhaarIcons.StarBorder,
                                contentDescription = stringResource(R.string.cd_favorite_party),
                                tint = PureBlack,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        AppIconButton(
                            onClick = onEditParty,
                            testTag = "edit_party_top_button",
                            modifier = Modifier.pressScaleFeedback()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.ui_str_edit_party_profile_728a8a),
                                tint = PureBlack,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (party.partyId > 0L) {
                            AppIconButton(
                                onClick = onDeleteParty,
                                testTag = "delete_party_top_button",
                                modifier = Modifier.pressScaleFeedback()
                            ) {
                                Icon(
                                    imageVector = UdhaarIcons.DeleteOutline,
                                    contentDescription = stringResource(R.string.ui_str_delete_d6f563),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = BorderGrey, thickness = 1.dp)
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddLoanForParty,
                containerColor = PureBlack,
                contentColor = PureWhite,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .pressScaleFeedback()
                    .border(1.dp, PureWhite, RoundedCornerShape(12.dp))
                    .testTag("party_add_loan_fab")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.ui_str_new_loan_e72467),
                        style = MaterialTheme.typography.labelLarge,
                        color = PureWhite
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 700.dp)
                    .testTag("party_detail_lazy_list"),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 10.dp,
                    bottom = 120.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "party_detail_summary_card") {
                    PartyDetailSummaryCard(
                        khata = khata,
                        enabledCurrencies = enabledCurrencies,
                        unreadCount = unreadPartyChatCount,
                        reducedMotion = reducedMotion,
                        onEditParty = onEditParty,
                        onWhatsAppClick = onWhatsAppClick,
                        onPayPartyViaUpi = onPayPartyViaUpi,
                        onShareThermalReceipt = onShareThermalReceipt,
                        onExportPartyStatement = onExportPartyStatement,
                        onSharePartyStatement = onSharePartyStatement,
                        onExportPartyPdfStatement = onExportPartyPdfStatement,
                        onShareMyPaymentDetails = onShareMyPaymentDetails,
                        onRequestPartyPaymentDetails = onRequestPartyPaymentDetails,
                        onRequestVerification = onRequestVerification,
                        onOpenPartyGeneralChat = onOpenPartyGeneralChat
                    )
                }

                item(key = "party_ledger_records_header") {
                    Text(
                        text = stringResource(R.string.ui_fmt_individual_party_ledger_records_598892, khata.transactions.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondaryInkGrey,
                        modifier = udhaarAnimateItem(reducedMotion)
                            .padding(top = 2.dp, start = 2.dp)
                    )
                }

                if (khata.transactions.isEmpty()) {
                    item(key = "party_ledger_empty_state") {
                        Box(
                            modifier = udhaarAnimateItem(reducedMotion)
                                .fillMaxWidth()
                                .border(1.dp, BorderGrey, RoundedCornerShape(12.dp))
                                .background(SubtleSurfaceGrey, RoundedCornerShape(12.dp))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.ui_fmt_no_transactions_recorded_with_yet_301581, party.name),
                                style = MaterialTheme.typography.bodyMedium,
                                color = SecondaryInkGrey,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(
                        items = khata.transactions,
                        key = { it.transaction.id }
                    ) { summary ->
                        CompactPartyRecordCard(
                            summary = summary,
                            txUnread = unreadCountByTx[summary.transaction.id] ?: 0,
                            modifier = udhaarAnimateItem(reducedMotion),
                            onTransactionClick = { onTransactionClick(summary) },
                            onOpenTransactionChat = { onOpenTransactionChat(summary) },
                            onWhatsAppClick = { onWhatsAppClick(summary) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPartyRecordCard(
    summary: CalculatedUdhaarSummary,
    txUnread: Int,
    modifier: Modifier = Modifier,
    onTransactionClick: () -> Unit,
    onOpenTransactionChat: () -> Unit,
    onWhatsAppClick: () -> Unit
) {
    val tx = summary.transaction
    val isGiven = tx.transactionType == TransactionType.GIVEN
    var isExpanded by rememberSaveable(tx.id) { mutableStateOf(false) }

    val displayPaise = if (tx.isSettled) summary.grossTotalPaise else summary.netBalanceDuePaise
    val amountText = compactCurrencyDisplay(InterestCalculator.formatCurrencyPaise(displayPaise, tx.currency))
    val amountColor = when {
        tx.isSettled -> SecondaryInkGrey
        isGiven -> ReceivableCardInk
        else -> PayableCardInk
    }

    Surface(
        onClick = {
            if (!isExpanded) {
                isExpanded = true
            } else {
                onTransactionClick()
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .udhaarSharedBounds("tx_card_${tx.id}")
            .pressScaleFeedback(pressedScale = 0.98f)
            .semantics { role = Role.Button },
        shape = UdhaarShapeTokens.Corner16,
        color = if (tx.isSettled) SubtleSurfaceGrey else CardSurfaceWhite,
        shadowElevation = 1.dp,
        border = BorderStroke(
            width = if (txUnread > 0) 1.5.dp else 1.dp,
            color = if (txUnread > 0) PureBlack else BorderGrey.copy(alpha = 0.85f)
        )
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
                .padding(horizontal = 12.dp, vertical = if (isExpanded) 10.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Line 1: Badges + Amount + Chevron
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .background(if (isGiven) PureBlack else PureWhite, RoundedCornerShape(6.dp))
                            .border(1.dp, PureBlack, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = if (isGiven) stringResource(R.string.ui_str_given_567b49) else stringResource(R.string.ui_str_taken_7abbf5),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = if (isGiven) PureWhite else PureBlack,
                            maxLines = 1
                        )
                    }
                    Box(
                        modifier = Modifier
                            .background(MutedChipGrey, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.ui_fmt_symbol_00ae54, tx.paymentMode.label, tx.currency.code),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = PureBlack,
                            maxLines = 1
                        )
                    }
                    if (txUnread > 0) {
                        Box(
                            modifier = Modifier
                                .background(PureBlack, RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.ui_fmt_new_6d0cc5, txUnread),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = PureWhite,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = amountText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = amountColor,
                        textDecoration = if (tx.isSettled) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 1,
                        modifier = Modifier.udhaarSharedBounds("tx_amount_${tx.id}")
                    )
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isExpanded) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                        tint = SecondaryInkGrey,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(role = Role.Button) { isExpanded = !isExpanded }
                    )
                }
            }

            // Line 2: Breakdown + Due status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = summary.subtitleBreakdown,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = IbmPlexMonoFamily,
                        fontSize = 11.5.sp
                    ),
                    color = SecondaryInkGrey,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = summary.dueStatusText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = SecondaryInkGrey,
                    maxLines = 1
                )
            }

            // Expandable quick action row
            AnimatedVisibility(visible = isExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = BorderGrey.copy(alpha = 0.7f), thickness = 1.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(
                            onClick = onTransactionClick,
                            modifier = Modifier
                                .weight(1.2f)
                                .heightIn(min = 40.dp)
                                .pressScaleFeedback(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PureBlack,
                                contentColor = PureWhite
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.party_detail_open_record),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenTransactionChat,
                            modifier = Modifier
                                .weight(0.9f)
                                .heightIn(min = 40.dp)
                                .pressScaleFeedback()
                                .testTag("party_tx_chat_button_${tx.id}"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PureBlack),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (txUnread > 0) PureBlack else PureWhite,
                                contentColor = if (txUnread > 0) PureWhite else PureBlack
                            )
                        ) {
                            Text(
                                text = if (txUnread > 0) stringResource(R.string.ui_fmt_chat_12c59c, txUnread) else stringResource(R.string.ui_str_chat_26bc51),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = onWhatsAppClick,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .pressScaleFeedback()
                                .testTag("party_tx_remind_button_${tx.id}"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PureBlack),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.cd_whatsapp_reminder),
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ui_str_remind_ea51a8),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
