package com.jyotirmoyb.udhaar.ui.sheets

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.jyotirmoyb.udhaar.security.TokenStore
import com.jyotirmoyb.udhaar.ui.sheets.settings.AccountAndWebAccessSection
import com.jyotirmoyb.udhaar.ui.sheets.settings.SparkAuthController
import com.jyotirmoyb.udhaar.ui.sheets.settings.SparkAuthSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakeTokenStore : TokenStore {
    private var authToken: String? = null
    private var userId: String? = null
    private var phoneNumber: String? = null
    private var email: String? = null
    private var cloudSyncEnabled: Boolean = false
    private var lastSyncTimestamp: Long = 0L

    override fun getAuthToken(): String? = authToken
    override fun getUserId(): String? = userId
    override fun getPhoneNumber(): String? = phoneNumber
    override fun getEmail(): String? = email
    override fun getDeviceId(): String = "dev_test_123"
    override fun isCloudSyncEnabled(): Boolean = cloudSyncEnabled
    override fun setCloudSyncEnabled(enabled: Boolean) {
        cloudSyncEnabled = enabled
    }
    override fun saveSession(authToken: String, userId: String, phoneNumber: String?, email: String?) {
        this.authToken = authToken
        this.userId = userId
        this.phoneNumber = phoneNumber
        this.email = email
    }
    override fun updateEmail(email: String) {
        this.email = email
    }
    override fun clearSession() {
        authToken = null
        userId = null
        phoneNumber = null
        email = null
        cloudSyncEnabled = false
        lastSyncTimestamp = 0L
    }
    override fun isSignedIn(): Boolean = !authToken.isNullOrBlank() && !userId.isNullOrBlank()
    override fun getLastSyncTimestamp(): Long = lastSyncTimestamp
    override fun setLastSyncTimestamp(timestamp: Long) {
        lastSyncTimestamp = timestamp
    }
}

private class FakeSparkAuthController(
    var current: SparkAuthSession? = null
) : SparkAuthController {
    var verificationEmailsSent = 0
    var passwordResetEmailsSentTo: String? = null
    var lastReauthEmail: String? = null
    var googleReauthCount = 0
    var deletedCloudDataForUid: String? = null
    var deletedLinkIds: List<String> = emptyList()

    override fun currentSession(): SparkAuthSession? = current

    override suspend fun signInWithGoogle(context: Context): SparkAuthSession {
        val session = SparkAuthSession(
            uid = "uid_google_1",
            email = "lender@gmail.com",
            displayName = "Lender",
            isEmailVerified = true,
            providerId = "google.com",
            idToken = "token_google_1"
        )
        current = session
        return session
    }

    override suspend fun signUpWithEmailPassword(
        email: String,
        password: String,
        contactPhone: String
    ): SparkAuthSession {
        verificationEmailsSent++
        val session = SparkAuthSession(
            uid = "uid_email_1",
            email = email,
            displayName = email.substringBefore("@"),
            phoneNumber = contactPhone,
            isEmailVerified = false,
            providerId = "password",
            idToken = "token_email_1"
        )
        current = session
        return session
    }

    override suspend fun signInWithEmailPassword(email: String, password: String): SparkAuthSession {
        val session = SparkAuthSession(
            uid = "uid_email_1",
            email = email,
            displayName = email.substringBefore("@"),
            isEmailVerified = current?.isEmailVerified ?: false,
            providerId = "password",
            idToken = "token_email_1"
        )
        current = session
        return session
    }

    override suspend fun sendEmailVerification() {
        verificationEmailsSent++
    }

    override suspend fun reloadSession(): SparkAuthSession? = current

    override suspend fun sendPasswordResetEmail(email: String) {
        passwordResetEmailsSentTo = email
    }

    override suspend fun reauthenticateWithPassword(email: String, password: String) {
        lastReauthEmail = email
    }

    override suspend fun reauthenticateWithGoogle(context: Context) {
        googleReauthCount++
    }

    override suspend fun deleteCloudData(uid: String, knownLinkIds: List<String>) {
        deletedCloudDataForUid = uid
        deletedLinkIds = knownLinkIds
    }

    var deletedAccountAndAllDataForUid: String? = null
    var deletedDriveBackups: Boolean = false

    override suspend fun deleteAccountAndAllData(
        context: Context,
        uid: String,
        knownLinkIds: List<String>,
        deleteDriveBackups: Boolean,
        onProgress: (String) -> Unit
    ) {
        deletedAccountAndAllDataForUid = uid
        deletedCloudDataForUid = uid
        deletedLinkIds = knownLinkIds
        this.deletedDriveBackups = deleteDriveBackups
        current = null
    }

    override suspend fun signOut() {
        current = null
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountAndWebAccessSectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun googleSignIn_hidesEmailPasswordUi_andEnablesCloudSync() {
        val fakeAuth = FakeSparkAuthController()
        val tokenStore = FakeTokenStore()
        var consentState = false

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AccountAndWebAccessSection(
                        dao = null,
                        tokenStoreOverride = tokenStore,
                        authControllerOverride = fakeAuth,
                        cloudVerificationConsent = consentState,
                        onCloudVerificationConsentChange = { consentState = it },
                        onOpenReceivedVerificationLink = {}
                    )
                }
            }
        }

        // Live status pill is visible directly on the unified Account & Cloud Sync card header
        composeRule.onNodeWithTag("account_cloud_status_pill", useUnmergedTree = true).assertIsDisplayed()

        // Expand collapsible Account & Cloud Sync section
        composeRule.onNodeWithTag("settings_account_web_section_header").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Unified two-party verification controls are consolidated inside this single section
        composeRule.onNodeWithTag("cloud_verification_consent_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_open_verification_link_input").performScrollTo().assertIsDisplayed()

        // Email/password inputs and toggles are hidden while disabled
        composeRule.onNodeWithTag("btn_toggle_auth_mode").assertDoesNotExist()
        composeRule.onNodeWithTag("account_email_input").assertDoesNotExist()
        composeRule.onNodeWithTag("account_password_input").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_forgot_password").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_submit_email_auth").assertDoesNotExist()

        // Sign in with Google auto-enables Cloud Sync immediately
        composeRule.onNodeWithTag("btn_google_credential_signin").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals("uid_google_1", tokenStore.getUserId())
        assertEquals("lender@gmail.com", tokenStore.getEmail())
        assertTrue("Fresh verified Google sign-in must auto-enable Cloud Sync", tokenStore.isCloudSyncEnabled())

        // Verified Google account can toggle Cloud Sync off and back on
        composeRule.onNodeWithTag("switch_cloud_sync").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag("switch_cloud_sync").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse("Cloud sync switch should turn off when toggled", tokenStore.isCloudSyncEnabled())

        composeRule.onNodeWithTag("switch_cloud_sync").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("Cloud sync switch should turn back on when toggled", tokenStore.isCloudSyncEnabled())
    }

    @Test
    fun verifiedSession_reauthentication_hidesPasswordField_andUsesGoogle() {
        val fakeAuth = FakeSparkAuthController(
            current = SparkAuthSession(
                uid = "uid_verified_2",
                email = "ravi@gmail.com",
                displayName = "Ravi",
                isEmailVerified = true,
                providerId = "google.com",
                idToken = "token_verified_2"
            )
        )
        val tokenStore = FakeTokenStore()

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AccountAndWebAccessSection(
                        dao = null,
                        tokenStoreOverride = tokenStore,
                        authControllerOverride = fakeAuth
                    )
                }
            }
        }

        // Expand collapsible Account & Web Access section
        composeRule.onNodeWithTag("settings_account_web_section_header").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Open re-authenticate panel: password input is hidden, Google re-auth succeeds
        composeRule.onNodeWithTag("btn_open_reauth").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reauth_password_input").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_confirm_reauth").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_reauth_google").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(1, fakeAuth.googleReauthCount)
    }

    @Test
    fun verifiedSession_deleteMyCloudData_deletesSparkCloudData_andTurnsOffSync() {
        val fakeAuth = FakeSparkAuthController(
            current = SparkAuthSession(
                uid = "uid_verified_3",
                email = "meera@example.com",
                displayName = "Meera",
                isEmailVerified = true,
                providerId = "password",
                idToken = "token_verified_3"
            )
        )
        val tokenStore = FakeTokenStore().apply {
            saveSession("token_verified_3", "uid_verified_3", null, "meera@example.com")
            setCloudSyncEnabled(true)
            setLastSyncTimestamp(1700000000000L)
        }
        var callbackInvoked = false

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AccountAndWebAccessSection(
                        dao = null,
                        tokenStoreOverride = tokenStore,
                        authControllerOverride = fakeAuth,
                        onDeleteMyCloudDataCallback = { callbackInvoked = true }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("settings_account_web_section_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_delete_cloud_data").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_confirm_delete_cloud_data").performClick()
        composeRule.waitForIdle()

        assertEquals("uid_verified_3", fakeAuth.deletedCloudDataForUid)
        assertFalse("Cloud sync must be disabled after deleting cloud data", tokenStore.isCloudSyncEnabled())
        assertEquals(0L, tokenStore.getLastSyncTimestamp())
        assertTrue("onDeleteMyCloudDataCallback should be invoked", callbackInvoked)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-port-xxhdpi", fontScale = 2.0f)
    fun helpAndContactSheet_and_accountSection_touchTargetsAtFontScale2_0() {
        val fakeAuth = FakeSparkAuthController(
            current = SparkAuthSession(
                uid = "uid_verified_4",
                email = "kiran@example.com",
                displayName = "Kiran",
                isEmailVerified = true,
                providerId = "password",
                idToken = "token_verified_4"
            )
        )
        val tokenStore = FakeTokenStore().apply {
            setCloudSyncEnabled(true)
        }

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AccountAndWebAccessSection(
                        dao = null,
                        tokenStoreOverride = tokenStore,
                        authControllerOverride = fakeAuth
                    )
                }
                HelpAndContactSheet(onDismiss = {})
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_account_web_section_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        val accountTags = listOf(
            "btn_sync_now",
            "btn_open_reauth",
            "btn_delete_cloud_data",
            "btn_account_signout"
        )
        for (tag in accountTags) {
            val node = composeRule.onNodeWithTag(tag).performScrollTo()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val heightDp = with(composeRule.density) { bounds.height.toDp() }
            assertTrue("Node $tag height ($heightDp) must be >= 47.5.dp at fontScale 2.0", heightDp.value >= 47.5f)
        }

        val helpTags = listOf(
            "close_help_contact_button",
            "help_email_support_button",
            "help_email_grievance_button",
            "help_privacy_policy_button",
            "help_terms_of_service_button"
        )
        for (tag in helpTags) {
            val node = composeRule.onNodeWithTag(tag).performScrollTo()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val heightDp = with(composeRule.density) { bounds.height.toDp() }
            assertTrue("Node $tag height ($heightDp) must be >= 47.5.dp at fontScale 2.0", heightDp.value >= 47.5f)
        }
    }

    @Test
    fun deleteAccountAndData_showsConfirmationDialog_and_clearsAllData() {
        val fakeAuth = FakeSparkAuthController(
            current = SparkAuthSession(
                uid = "uid_verified_delete_all",
                email = "user_delete@example.com",
                displayName = "Delete User",
                isEmailVerified = true,
                providerId = "password",
                idToken = "token_delete"
            )
        )
        val tokenStore = FakeTokenStore().apply {
            saveSession("token_delete", "uid_verified_delete_all", "+919876543210", "user_delete@example.com")
            setCloudSyncEnabled(true)
            setLastSyncTimestamp(1700000000000L)
        }
        var accountDeletedCallbackInvoked = false

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AccountAndWebAccessSection(
                        dao = null,
                        tokenStoreOverride = tokenStore,
                        authControllerOverride = fakeAuth,
                        onAccountAndDataDeletedCallback = { accountDeletedCallbackInvoked = true }
                    )
                }
            }
        }

        // Expand collapsible section and tap Delete My Account and Data button
        composeRule.onNodeWithTag("settings_account_web_section_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_delete_account_and_data").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Confirmation dialog is displayed with Drive backup checkbox
        composeRule.onNodeWithTag("dialog_account_delete_confirmation").assertIsDisplayed()
        composeRule.onNodeWithTag("checkbox_delete_drive_backup").assertIsDisplayed()

        // Confirm permanent deletion
        composeRule.onNodeWithTag("btn_confirm_delete_account_and_data").performClick()
        composeRule.waitForIdle()

        // Assert Controller received deleteAccountAndAllData invocation
        assertEquals("uid_verified_delete_all", fakeAuth.deletedAccountAndAllDataForUid)
        assertTrue("Drive backups deletion should be requested", fakeAuth.deletedDriveBackups)
        assertFalse("Session should be cleared", tokenStore.isSignedIn())
        assertFalse("Cloud sync should be disabled", tokenStore.isCloudSyncEnabled())
        assertTrue("onAccountAndDataDeletedCallback should be invoked", accountDeletedCallbackInvoked)

        // Dismiss final dialog
        composeRule.onNodeWithTag("btn_account_deleted_done").performClick()
        composeRule.waitForIdle()
    }
}


