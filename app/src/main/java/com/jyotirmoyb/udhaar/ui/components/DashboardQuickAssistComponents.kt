package com.jyotirmoyb.udhaar.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.ui.PartyKhataSummary
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import com.jyotirmoyb.udhaar.ui.theme.BorderGrey
import com.jyotirmoyb.udhaar.ui.theme.CardSurfaceWhite
import com.jyotirmoyb.udhaar.ui.theme.MutedInkGrey
import com.jyotirmoyb.udhaar.ui.theme.PureBlack
import com.jyotirmoyb.udhaar.ui.theme.PureWhite
import com.jyotirmoyb.udhaar.ui.theme.SecondaryInkGrey
import com.jyotirmoyb.udhaar.ui.theme.SubtleSurfaceGrey
import com.jyotirmoyb.udhaar.ui.theme.UdhaarShapeTokens

internal const val PREFS_UI_TIPS = "udhaar_ui_tips"
internal const val KEY_QUICK_TIP_DISMISSED = "quick_tip_dismissed_v1"

/**
 * Compact, single-strip dismissible gesture & shortcut hint banner on Home.
 */
@Composable
internal fun DashboardQuickTipBanner(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(UdhaarShapeTokens.Corner12)
            .background(SubtleSurfaceGrey)
            .border(1.dp, BorderGrey, UdhaarShapeTokens.Corner12)
            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
            .testTag("home_quick_tip_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = PureBlack,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = stringResource(R.string.home_quick_tip_text),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium
            ),
            color = SecondaryInkGrey,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onDismiss)
                .testTag("dismiss_quick_tip_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.cd_dismiss_quick_tip),
                tint = MutedInkGrey,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

/**
 * Inline 1-tap jump chips when searching on Active or History, surfacing matching People Khata
 * profiles and matching entries on the opposite tab (History <-> Active).
 */
@Composable
internal fun UnifiedSearchQuickJumpStrip(
    matchingPeople: List<PartyKhataSummary>,
    isHistoryMode: Boolean,
    crossTabMatchCount: Int,
    onPartyClick: (PartyKhataSummary) -> Unit,
    onCrossTabJump: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (matchingPeople.isEmpty() && crossTabMatchCount <= 0) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("unified_search_quick_jump_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.search_jump_section_label),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = MutedInkGrey,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(end = 2.dp)
        )

        if (crossTabMatchCount > 0) {
            val crossTabLabel = if (isHistoryMode) {
                stringResource(R.string.search_jump_active_fmt, crossTabMatchCount)
            } else {
                stringResource(R.string.search_jump_history_fmt, crossTabMatchCount)
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onCrossTabJump)
                    .testTag("search_jump_cross_tab_chip"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(UdhaarShapeTokens.Corner8)
                        .background(PureBlack)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = UdhaarIcons.History,
                        contentDescription = null,
                        tint = PureWhite,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = crossTabLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = PureWhite,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        matchingPeople.take(4).forEach { khata ->
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { onPartyClick(khata) }
                    .testTag("search_jump_party_${khata.party.partyId}"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(UdhaarShapeTokens.Corner8)
                        .background(CardSurfaceWhite)
                        .border(1.dp, BorderGrey, UdhaarShapeTokens.Corner8)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = stringResource(R.string.search_jump_khata_fmt, khata.party.name),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = PureBlack,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Compact 1-tap jump pill on the People tab when the user's search query also matches Udhaar records.
 */
@Composable
internal fun PeopleSearchRecordsJumpPill(
    matchingRecordsCount: Int,
    onJumpToRecords: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (matchingRecordsCount <= 0) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("people_search_records_jump_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.search_jump_section_label),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = MutedInkGrey,
            maxLines = 1,
            softWrap = false
        )
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onJumpToRecords)
                .testTag("people_search_jump_records_chip"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(UdhaarShapeTokens.Corner8)
                    .background(PureBlack)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = UdhaarIcons.ReceiptLong,
                    contentDescription = null,
                    tint = PureWhite,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(R.string.search_jump_records_fmt, matchingRecordsCount),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = PureWhite,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
