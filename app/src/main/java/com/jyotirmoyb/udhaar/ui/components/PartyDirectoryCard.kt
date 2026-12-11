package com.jyotirmoyb.udhaar.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Star
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.ui.PartyKhataSummary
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
import com.jyotirmoyb.udhaar.util.InterestCalculator

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyDirectoryCard(
    khata: PartyKhataSummary,
    enabledCurrencies: List<CurrencyType>,
    isAmountsHidden: Boolean = false,
    unreadCount: Int = 0,
    onClick: () -> Unit,
    onChatClick: () -> Unit = {},
    onAddLoanClick: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onQuickPayClick: (() -> Unit)? = null,
    onRemindClick: (() -> Unit)? = null,
    onVerifyLinkClick: (() -> Unit)? = null
) {
    val party = khata.party
    val inrEnabled = CurrencyType.INR in enabledCurrencies
    val nprEnabled = CurrencyType.NPR in enabledCurrencies
    var isCardExpanded by rememberSaveable(party.partyId, party.name) { mutableStateOf(false) }

    val primaryIsNpr = !inrEnabled || (party.preferredCurrency == CurrencyType.NPR && khata.inrNetPaise == 0L && khata.nprNetPaise != 0L)
    val primaryCurrency = if (primaryIsNpr && nprEnabled) CurrencyType.NPR else CurrencyType.INR
    val primaryNetPaise = if (primaryCurrency == CurrencyType.NPR) khata.nprNetPaise else khata.inrNetPaise
    val primaryPrefix = when {
        primaryNetPaise > 0L -> "RECEIVE "
        primaryNetPaise < 0L -> "PAY "
        else -> "SETTLED "
    }
    val primaryAmountText = compactCurrencyDisplay(
        rememberAnimatedCurrencyText(
            targetAmount = InterestCalculator.paiseToRupees(kotlin.math.abs(primaryNetPaise)),
            currency = primaryCurrency,
            isAmountsHidden = isAmountsHidden,
            durationMillis = 240
        )
    )
    val primaryBalanceLabel = if (primaryNetPaise == 0L) {
        stringResource(R.string.status_badge_settled)
    } else {
        "$primaryPrefix$primaryAmountText"
    }
    val primaryBalanceColor = when {
        primaryNetPaise > 0L -> ReceivableCardInk
        primaryNetPaise < 0L -> PayableCardInk
        else -> SecondaryInkGrey
    }

    val contactSub = buildString {
        if (party.phoneNumber.isNotBlank()) append(InterestCalculator.maskPhoneNumber(party.phoneNumber))
        if (party.alternatePhoneNumber.isNotBlank()) {
            if (isNotEmpty()) append(" • Alt: ") else append("Alt: ")
            append(InterestCalculator.maskPhoneNumber(party.alternatePhoneNumber))
        }
        if (party.email.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append(party.email)
        }
    }

    Surface(
        onClick = {
            if (!isCardExpanded) {
                isCardExpanded = true
            } else {
                onClick()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .udhaarSharedBounds("party_card_${party.partyId}_${party.name}")
            .pressScaleFeedback(pressedScale = 0.98f)
            .semantics { role = Role.Button }
            .testTag("party_card_${party.name}"),
        shape = UdhaarShapeTokens.Corner16,
        color = CardSurfaceWhite,
        shadowElevation = 2.dp,
        border = BorderStroke(
            width = if (unreadCount > 0) 1.5.dp else 1.dp,
            color = BorderGrey.copy(alpha = 0.8f)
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
                .padding(horizontal = 12.dp, vertical = if (isCardExpanded) 10.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCardExpanded) 5.dp else 4.dp)
        ) {
            if (!isCardExpanded) {
                // Collapsed View (Active-style 3-line layout)
                // Line 1: [Avatar] [Full Name...] [Fav indicator?] [v]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PersonAvatar(
                            name = party.name,
                            photoUri = party.photoUri,
                            size = 28.dp,
                            modifier = Modifier.udhaarSharedElement("party_avatar_${party.partyId}_${party.name}")
                        )
                        Text(
                            text = party.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 13.5.sp,
                                letterSpacing = (-0.2).sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = PureBlack,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    repeatDelayMillis = 700,
                                    initialDelayMillis = 300,
                                    velocity = 34.dp
                                )
                                .udhaarSharedBounds("party_name_${party.partyId}_${party.name}")
                        )
                        if (party.isFavorite) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = stringResource(R.string.cd_favorite_party),
                                tint = PureBlack,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.card_expand_details),
                        tint = SecondaryInkGrey,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Line 2: [Currency] [Trust badge] [Unread?] ... [Compact Net Balance]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(PureBlack, UdhaarShapeTokens.Pill)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = party.preferredCurrency.code,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = PureWhite,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Box(
                            modifier = Modifier
                                .background(SubtleSurfaceGrey, UdhaarShapeTokens.Pill)
                                .border(0.5.dp, BorderGrey, UdhaarShapeTokens.Pill)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.ui_fmt_symbol_df7ffb, khata.trustScorePercent, khata.trustBadge),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = PureBlack,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (unreadCount > 0) {
                            Box(
                                modifier = Modifier
                                    .background(PureBlack, UdhaarShapeTokens.Pill)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("party_unread_badge_${party.name}")
                            ) {
                                Text(
                                    text = stringResource(R.string.ui_fmt_new_8caadb, unreadCount),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = PureWhite,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Text(
                        text = primaryBalanceLabel,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = 11.5.sp,
                            letterSpacing = (-0.3).sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = primaryBalanceColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                // Line 3: [Phone / Records summary] ... [Show details]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val leftSubtitle = buildString {
                        if (party.phoneNumber.isNotBlank()) {
                            append(InterestCalculator.maskPhoneNumber(party.phoneNumber))
                            append(" · ")
                        }
                        append(stringResource(R.string.ui_fmt_records_b09e18, khata.transactions.size))
                    }
                    Text(
                        text = leftSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = 11.5.sp
                        ),
                        color = SecondaryInkGrey,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Text(
                        text = stringResource(R.string.card_expand_details),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = PureBlack,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { isCardExpanded = true }
                            .padding(vertical = 2.dp)
                            .testTag("party_card_expand_toggle_${party.name}")
                    )
                }
            } else {
                // Expanded View (Matching Active expanded card layout & compact spacing)
                // Row 1: Single-line compact badges
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .background(PureBlack, UdhaarShapeTokens.Corner8)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = party.preferredCurrency.code,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                            color = PureWhite,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .background(SubtleSurfaceGrey, UdhaarShapeTokens.Corner8)
                            .border(0.5.dp, BorderGrey, UdhaarShapeTokens.Corner8)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.ui_fmt_symbol_df7ffb, khata.trustScorePercent, khata.trustBadge),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                            color = PureBlack,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (party.tagOrNotes.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .background(MutedChipGrey, UdhaarShapeTokens.Corner8)
                                .border(0.5.dp, BorderGrey, UdhaarShapeTokens.Corner8)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = party.tagOrNotes,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = PureBlack,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (party.upiId.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .background(MutedChipGrey, UdhaarShapeTokens.Corner8)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.ui_fmt_vpa_12c694, InterestCalculator.maskUpiId(party.upiId)),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = SecondaryInkGrey,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (unreadCount > 0) {
                        Box(
                            modifier = Modifier
                                .background(PureBlack, UdhaarShapeTokens.Corner8)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("party_unread_badge_${party.name}")
                        ) {
                            Text(
                                text = stringResource(R.string.ui_fmt_new_8caadb, unreadCount),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                color = PureWhite,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                // Row 2: Record count on left + Favorite & Collapse buttons on right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.ui_fmt_records_b09e18, khata.transactions.size),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = IbmPlexMonoFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = SecondaryInkGrey,
                        maxLines = 1,
                        softWrap = false
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton(
                            onClick = onToggleFavorite,
                            testTag = "party_fav_button_${party.name}",
                            modifier = Modifier.pressScaleFeedback()
                        ) {
                            Icon(
                                imageVector = if (party.isFavorite) Icons.Default.Star else UdhaarIcons.StarBorder,
                                contentDescription = stringResource(R.string.cd_favorite_party),
                                tint = PureBlack,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        AppIconButton(
                            onClick = { isCardExpanded = false },
                            testTag = "party_card_expand_toggle_${party.name}"
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.card_collapse_details),
                                tint = SecondaryInkGrey,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Row 3: Avatar + Party info on left, Net Balance(s) on right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PersonAvatar(
                            name = party.name,
                            photoUri = party.photoUri,
                            size = 34.dp,
                            modifier = Modifier.udhaarSharedElement("party_avatar_${party.partyId}_${party.name}")
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = party.name,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 13.5.sp,
                                    letterSpacing = (-0.2).sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = PureBlack,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .basicMarquee(
                                        iterations = Int.MAX_VALUE,
                                        repeatDelayMillis = 700,
                                        initialDelayMillis = 300,
                                        velocity = 34.dp
                                    )
                                    .udhaarSharedBounds("party_name_${party.partyId}_${party.name}")
                            )
                            if (contactSub.isNotBlank()) {
                                Text(
                                    text = contactSub,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = IbmPlexMonoFamily,
                                        fontSize = 11.5.sp
                                    ),
                                    color = SecondaryInkGrey,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        val inrNetPaise = khata.inrNetPaise
                        val nprNetPaise = khata.nprNetPaise
                        if (inrEnabled) {
                            val prefix = when {
                                inrNetPaise > 0L -> "RECEIVE "
                                inrNetPaise < 0L -> "PAY "
                                else -> "SETTLED "
                            }
                            val animatedInrAbs = compactCurrencyDisplay(
                                rememberAnimatedCurrencyText(
                                    targetAmount = InterestCalculator.paiseToRupees(kotlin.math.abs(inrNetPaise)),
                                    currency = CurrencyType.INR,
                                    isAmountsHidden = isAmountsHidden,
                                    durationMillis = 240
                                )
                            )
                            Text(
                                text = stringResource(R.string.ui_fmt_symbol_3d2c34, prefix, animatedInrAbs),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = IbmPlexMonoFamily,
                                    fontSize = 12.5.sp,
                                    letterSpacing = (-0.4).sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = when {
                                    inrNetPaise > 0L -> ReceivableCardInk
                                    inrNetPaise < 0L -> PayableCardInk
                                    else -> SecondaryInkGrey
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (nprEnabled && (kotlin.math.abs(nprNetPaise) > 0L || !inrEnabled || party.preferredCurrency == CurrencyType.NPR)) {
                            val prefix = when {
                                nprNetPaise > 0L -> "RECEIVE "
                                nprNetPaise < 0L -> "PAY "
                                else -> "SETTLED "
                            }
                            val animatedNprAbs = compactCurrencyDisplay(
                                rememberAnimatedCurrencyText(
                                    targetAmount = InterestCalculator.paiseToRupees(kotlin.math.abs(nprNetPaise)),
                                    currency = CurrencyType.NPR,
                                    isAmountsHidden = isAmountsHidden,
                                    durationMillis = 240
                                )
                            )
                            Text(
                                text = stringResource(R.string.ui_fmt_symbol_808375, prefix, animatedNprAbs),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = IbmPlexMonoFamily,
                                    fontSize = 11.5.sp,
                                    letterSpacing = (-0.3).sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = SecondaryInkGrey,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                HorizontalDivider(color = BorderGrey.copy(alpha = 0.6f), thickness = 1.dp)

                // Row 4: Tap for party ledger + Chat icon
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.ui_str_tap_for_party_ledger_024e09),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = SecondaryInkGrey,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .pressScaleFeedback()
                            .clip(UdhaarShapeTokens.Corner8)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onChatClick)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("party_card_chat_${party.name}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = UdhaarIcons.ChatBubbleOutline,
                            contentDescription = stringResource(R.string.cd_open_chat_for_fmt, party.name),
                            tint = if (unreadCount > 0) PureBlack else SecondaryInkGrey,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (unreadCount > 0) {
                                stringResource(R.string.ui_fmt_chat_d40839, unreadCount)
                            } else {
                                stringResource(R.string.ui_str_chat_26bc51)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = PureBlack
                        )
                    }
                }

                // Row 5: Uniform 3 quick actions (only when unsettled records exist)
                val hasActiveUnsettled = khata.transactions.any { !it.transaction.isSettled }
                if (hasActiveUnsettled && (onQuickPayClick != null || onRemindClick != null || onVerifyLinkClick != null)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onQuickPayClick != null) {
                            OutlinedButton(
                                onClick = onQuickPayClick,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .pressScaleFeedback()
                                    .testTag("party_quick_pay_${party.name}"),
                                shape = UdhaarShapeTokens.Corner12,
                                border = BorderStroke(1.dp, BorderGrey),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                            ) {
                                Icon(
                                    imageVector = UdhaarIcons.Payments,
                                    contentDescription = stringResource(R.string.quick_action_record_payment),
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = stringResource(R.string.quick_action_record_payment),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (onRemindClick != null) {
                            OutlinedButton(
                                onClick = onRemindClick,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .pressScaleFeedback()
                                    .testTag("party_quick_remind_${party.name}"),
                                shape = UdhaarShapeTokens.Corner12,
                                border = BorderStroke(1.dp, BorderGrey),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = stringResource(R.string.quick_action_remind),
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = stringResource(R.string.quick_action_remind),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (onVerifyLinkClick != null) {
                            OutlinedButton(
                                onClick = onVerifyLinkClick,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .pressScaleFeedback()
                                    .testTag("party_quick_verify_${party.name}"),
                                shape = UdhaarShapeTokens.Corner12,
                                border = BorderStroke(1.dp, BorderGrey),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                            ) {
                                Icon(
                                    imageVector = UdhaarIcons.Verified,
                                    contentDescription = stringResource(R.string.quick_action_verify_link),
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = stringResource(R.string.quick_action_verify_link),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Row 6: Primary bottom action pair matching Active expanded card
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onClick,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .pressScaleFeedback()
                            .testTag("party_card_view_ledger_${party.name}"),
                        shape = UdhaarShapeTokens.Corner12,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MutedChipGrey,
                            contentColor = PureBlack
                        ),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.party_action_view_ledger),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = onAddLoanClick,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .pressScaleFeedback()
                            .testTag("party_card_new_record_${party.name}"),
                        shape = UdhaarShapeTokens.Corner12,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PureBlack,
                            contentColor = CardSurfaceWhite
                        ),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.ui_str_new_loan_e72467),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = CardSurfaceWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
