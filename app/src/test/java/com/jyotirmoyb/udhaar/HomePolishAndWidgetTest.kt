package com.jyotirmoyb.udhaar

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.InterestType
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.ui.components.HomeSyncBadgeState
import com.jyotirmoyb.udhaar.ui.components.HomeSyncStatusPill
import com.jyotirmoyb.udhaar.ui.theme.UdhaarTheme
import com.jyotirmoyb.udhaar.widget.UdhaarWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomePolishAndWidgetTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeSyncStatusPill_rendersAllFourStates_andFiresClickCallback() {
        var clickCount = 0
        composeRule.setContent {
            UdhaarTheme {
                HomeSyncStatusPill(
                    state = HomeSyncBadgeState(
                        isSignedIn = true,
                        isEmailVerified = true,
                        isCloudSyncEnabled = true,
                        waitingCount = 3,
                        hasError = false
                    ),
                    onClick = { clickCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("home_sync_status_pill").assertIsDisplayed()
        composeRule.onNodeWithText("3 waiting", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_sync_status_pill").performClick()
        assertEquals(1, clickCount)
    }

    @Test
    fun homeSyncStatusPill_showsOfflineWhenSignedOut() {
        composeRule.setContent {
            UdhaarTheme {
                HomeSyncStatusPill(
                    state = HomeSyncBadgeState(isSignedIn = false),
                    onClick = {}
                )
            }
        }
        composeRule.onNodeWithText("Offline", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun homeSyncStatusPill_showsSyncedWhenUpToDate() {
        composeRule.setContent {
            UdhaarTheme {
                HomeSyncStatusPill(
                    state = HomeSyncBadgeState(
                        isSignedIn = true,
                        isEmailVerified = true,
                        isCloudSyncEnabled = true,
                        waitingCount = 0,
                        hasError = false
                    ),
                    onClick = {}
                )
            }
        }
        composeRule.onNodeWithText("Synced", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun homeSyncStatusPill_showsNeedsAttentionOnError() {
        composeRule.setContent {
            UdhaarTheme {
                HomeSyncStatusPill(
                    state = HomeSyncBadgeState(
                        isSignedIn = true,
                        isEmailVerified = true,
                        isCloudSyncEnabled = true,
                        waitingCount = 0,
                        hasError = true
                    ),
                    onClick = {}
                )
            }
        }
        composeRule.onNodeWithText("Needs attention", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun widgetSnapshot_computesDefaultCurrencyTotalsAndExcludesSettled() {
        val now = 1_750_000_000_000L
        val pastDue = now - 86_400_000L
        val futureDue = now + 86_400_000L

        val txs = listOf(
            UdhaarTransaction(
                id = 1L,
                partyName = "Aarav",
                principalAmountPaise = 1500_00L,
                transactionType = TransactionType.GIVEN,
                currency = CurrencyType.NPR,
                isInterestEnabled = false,
                interestType = InterestType.SIMPLE,
                interestRate = 0.0,
                startDateMillis = pastDue - 86_400_000L,
                expiryDateMillis = pastDue,
                isSettled = false
            ),
            UdhaarTransaction(
                id = 2L,
                partyName = "Bikash",
                principalAmountPaise = 400_00L,
                transactionType = TransactionType.TAKEN,
                currency = CurrencyType.NPR,
                isInterestEnabled = false,
                interestType = InterestType.SIMPLE,
                interestRate = 0.0,
                startDateMillis = now,
                expiryDateMillis = futureDue,
                isSettled = false
            ),
            UdhaarTransaction(
                id = 3L,
                partyName = "Settled Person",
                principalAmountPaise = 9999_00L,
                transactionType = TransactionType.GIVEN,
                currency = CurrencyType.NPR,
                isInterestEnabled = false,
                interestType = InterestType.SIMPLE,
                interestRate = 0.0,
                startDateMillis = pastDue - 86_400_000L,
                expiryDateMillis = pastDue,
                isSettled = true
            ),
            UdhaarTransaction(
                id = 4L,
                partyName = "INR Friend",
                principalAmountPaise = 2000_00L,
                transactionType = TransactionType.GIVEN,
                currency = CurrencyType.INR,
                isInterestEnabled = false,
                interestType = InterestType.SIMPLE,
                interestRate = 0.0,
                startDateMillis = pastDue - 86_400_000L,
                expiryDateMillis = pastDue,
                isSettled = false
            )
        )

        val nprSnapshot = UdhaarWidgetProvider.computeWidgetSnapshot(
            transactions = txs,
            defaultCurrency = CurrencyType.NPR,
            nowMillis = now
        )
        assertEquals(CurrencyType.NPR, nprSnapshot.currency)
        assertEquals(1500.0, nprSnapshot.toReceive, 0.01)
        assertEquals(400.0, nprSnapshot.toPay, 0.01)
        assertEquals(2, nprSnapshot.overdueCount)

        // When default currency has no active items, fall back to the active currency present
        val fallbackSnapshot = UdhaarWidgetProvider.computeWidgetSnapshot(
            transactions = listOf(txs[3]),
            defaultCurrency = CurrencyType.NPR,
            nowMillis = now
        )
        assertEquals(CurrencyType.INR, fallbackSnapshot.currency)
        assertTrue(fallbackSnapshot.toReceive > 1999.0)
        assertEquals(1, fallbackSnapshot.overdueCount)
    }
}
