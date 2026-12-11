package com.jyotirmoyb.udhaar.ui.sheets.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.SyncStatus
import com.jyotirmoyb.udhaar.data.UdhaarDao
import com.jyotirmoyb.udhaar.data.repository.SettingsRepository
import com.jyotirmoyb.udhaar.security.EncryptedTokenStore
import com.jyotirmoyb.udhaar.security.TokenStore
import com.jyotirmoyb.udhaar.security.TokenStoreStateBus
import com.jyotirmoyb.udhaar.sync.GuestActionPollingWorker
import com.jyotirmoyb.udhaar.sync.SyncDiagnosticsSnapshot
import com.jyotirmoyb.udhaar.sync.SyncEnqueuer
import com.jyotirmoyb.udhaar.sync.SyncError
import com.jyotirmoyb.udhaar.sync.SyncTriggerManager
import com.jyotirmoyb.udhaar.sync.SyncWorker
import com.jyotirmoyb.udhaar.ui.common.SettingsSectionCard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun AccountAndWebAccessSection(
    dao: UdhaarDao? = null,
    tokenStoreOverride: TokenStore? = null,
    authControllerOverride: SparkAuthController? = null,
    cloudVerificationConsent: Boolean = false,
    onCloudVerificationConsentChange: ((Boolean) -> Unit)? = null,
    onOpenReceivedVerificationLink: ((String) -> Unit)? = null,
    onDeleteMyCloudDataCallback: () -> Unit = {},
    onAccountAndDataDeletedCallback: () -> Unit = {},
    initiallyExpanded: Boolean = false
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val tokenStore = remember(tokenStoreOverride) { tokenStoreOverride ?: EncryptedTokenStore(context) }
    val authController = remember(authControllerOverride) { authControllerOverride ?: FirebaseSparkAuthController() }
    val databaseId = remember(context) {
        runCatching { context.getString(R.string.firestore_database_id) }.getOrDefault("(default)")
    }

    var session by remember { mutableStateOf(authController.currentSession()) }
    var isSignedIn by remember { mutableStateOf(session != null || tokenStore.isSignedIn()) }
    var isEmailVerified by remember {
        mutableStateOf(session?.isEmailVerified ?: tokenStore.isEmailVerifiedClaim())
    }
    var isCloudSyncEnabled by remember {
        mutableStateOf((session?.isEmailVerified == true || tokenStore.isEmailVerifiedClaim()) && tokenStore.isCloudSyncEnabled())
    }
    var userEmail by remember {
        mutableStateOf(session?.email?.ifBlank { tokenStore.getEmail().orEmpty() } ?: tokenStore.getEmail().orEmpty())
    }
    var userPhone by remember {
        mutableStateOf(
            session?.phoneNumber?.ifBlank { tokenStore.getPhoneNumber().orEmpty() } ?: tokenStore.getPhoneNumber().orEmpty()
        )
    }
    var lastSyncTime by remember { mutableLongStateOf(tokenStore.getLastSyncTimestamp()) }
    var waitingSyncCount by remember { mutableIntStateOf(0) }
    var localOnlyPreviewCount by remember { mutableIntStateOf(0) }
    var lastSyncErrorMessage by remember { mutableStateOf(tokenStore.getLastSyncErrorMessage()) }
    var lastSyncErrorFix by remember { mutableStateOf(tokenStore.getLastSyncErrorFix()) }
    var showDiagnosticsSheet by rememberSaveable { mutableStateOf(false) }
    var diagnosticsSnapshot by remember {
        mutableStateOf(
            SyncDiagnosticsSnapshot(
                signedInUid = session?.uid ?: tokenStore.getUserId(),
                email = userEmail,
                emailVerifiedClaim = isEmailVerified,
                databaseId = databaseId,
                isCloudSyncEnabled = isCloudSyncEnabled,
                outboxPendingCount = 0,
                outboxTotalCount = 0,
                localOnlyBackfillCount = 0,
                lastSyncTimestampMs = lastSyncTime,
                lastCursor = tokenStore.getLastSyncCursor(),
                lastError = null,
                lastErrorTimestampMs = tokenStore.getLastSyncErrorTimestamp(),
                recentErrors = emptyList()
            )
        )
    }

    var authMode by rememberSaveable { mutableStateOf(SparkAuthUiMode.SIGNIN) }
    var emailInput by rememberSaveable { mutableStateOf("") }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var contactPhoneInput by rememberSaveable { mutableStateOf("") }

    var showReauthPanel by rememberSaveable { mutableStateOf(false) }
    var reauthPasswordInput by rememberSaveable { mutableStateOf("") }
    var isReauthenticated by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteCloudData by rememberSaveable { mutableStateOf(false) }

    var showDeleteAccountDialog by rememberSaveable { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var accountDeleteProgress by remember { mutableStateOf("") }
    var accountDeleteError by remember { mutableStateOf<String?>(null) }
    var isAccountDeleteCompleted by rememberSaveable { mutableStateOf(false) }
    var isDeleteAccountReauthNeeded by rememberSaveable { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    suspend fun refreshSyncMetricsAndDiagnostics() {
        lastSyncTime = tokenStore.getLastSyncTimestamp()
        lastSyncErrorMessage = tokenStore.getLastSyncErrorMessage()
        lastSyncErrorFix = tokenStore.getLastSyncErrorFix()
        val activeDao = dao
        if (activeDao != null) {
            val allOutbox = runCatching {
                activeDao.getAllSyncOutboxSnapshot().filter { it.entity != "guest_action_sync" }
            }.getOrDefault(emptyList())
            val pendingOrFailed = allOutbox.count { it.status == "PENDING" || it.status == "FAILED" }
            val enqueuer = SyncEnqueuer(dao = activeDao, deviceId = tokenStore.getDeviceId())
            val localOnlyCount = runCatching { enqueuer.countLocalOnlyBackfillCandidates() }.getOrDefault(0)
            waitingSyncCount = pendingOrFailed
            localOnlyPreviewCount = localOnlyCount

            val errorCode = tokenStore.getLastSyncErrorCode()
            val errorMsg = tokenStore.getLastSyncErrorMessage().orEmpty()
            val typedError = SyncError.fromCode(errorCode, errorMsg)
            val recentErrors = allOutbox
                .filter { it.attempts > 0 || it.status == "FAILED" }
                .take(8)
                .map { "${it.entity}:${it.syncId.take(8)} (status=${it.status}, attempts=${it.attempts})" }

            diagnosticsSnapshot = SyncDiagnosticsSnapshot(
                signedInUid = session?.uid ?: tokenStore.getUserId(),
                email = userEmail,
                emailVerifiedClaim = isEmailVerified,
                databaseId = databaseId,
                isCloudSyncEnabled = isCloudSyncEnabled,
                outboxPendingCount = pendingOrFailed,
                outboxTotalCount = allOutbox.size,
                localOnlyBackfillCount = localOnlyCount,
                lastSyncTimestampMs = lastSyncTime,
                lastCursor = tokenStore.getLastSyncCursor(),
                lastError = typedError,
                lastErrorTimestampMs = tokenStore.getLastSyncErrorTimestamp(),
                recentErrors = recentErrors
            )
        }
    }

    val tokenStoreVersion by TokenStoreStateBus.version.collectAsStateWithLifecycle()

    LaunchedEffect(dao, isSignedIn, isCloudSyncEnabled, isEmailVerified, tokenStoreVersion) {
        if (userPhone.isBlank()) {
            val savedPhone = runCatching { SettingsRepository(context).userSettings.first().phoneNumber }.getOrDefault("")
            if (savedPhone.isNotBlank()) {
                userPhone = savedPhone
            }
        }
        refreshSyncMetricsAndDiagnostics()
    }

    LaunchedEffect(session, isEmailVerified) {
        tokenStore.setEmailVerifiedClaim(isEmailVerified)
        if (!isEmailVerified && tokenStore.isCloudSyncEnabled()) {
            tokenStore.setCloudSyncEnabled(false)
            isCloudSyncEnabled = false
            SyncWorker.cancelSync(context)
        }
    }

    fun applyAuthenticatedSession(authSession: SparkAuthSession, statusNote: String? = null) {
        session = authSession
        isSignedIn = true
        isEmailVerified = authSession.isEmailVerified
        tokenStore.setEmailVerifiedClaim(authSession.isEmailVerified)
        userEmail = authSession.email
        if (authSession.phoneNumber.isNotBlank()) {
            userPhone = authSession.phoneNumber
        }
        tokenStore.saveSession(
            authToken = authSession.idToken.ifBlank { "firebase_${authSession.uid}" },
            userId = authSession.uid,
            phoneNumber = userPhone.ifBlank { null },
            email = authSession.email
        )
        if (!authSession.isEmailVerified) {
            tokenStore.setCloudSyncEnabled(false)
            isCloudSyncEnabled = false
            val err = SyncError.EmailNotVerified
            tokenStore.setLastSyncError(err.code, err.userMessage, err.fixSuggestion)
            SyncWorker.cancelSync(context)
        } else {
            isCloudSyncEnabled = tokenStore.isCloudSyncEnabled()
            if (tokenStore.getLastSyncErrorCode() == "EMAIL_NOT_VERIFIED") {
                tokenStore.clearLastSyncError()
            }
        }
        passwordInput = ""
        errorMessage = null
        statusMessage = statusNote
        scope.launch {
            runCatching {
                val settingsRepo = SettingsRepository(context)
                settingsRepo.setCloudAccountState(
                    consentGranted = authSession.isEmailVerified,
                    userId = authSession.uid,
                    email = authSession.email,
                    displayName = authSession.displayName
                )
                val currentLocal = settingsRepo.userSettings.first()
                if (userPhone.isBlank() && currentLocal.phoneNumber.isNotBlank()) {
                    userPhone = currentLocal.phoneNumber
                    tokenStore.saveSession(
                        authToken = authSession.idToken.ifBlank { "firebase_${authSession.uid}" },
                        userId = authSession.uid,
                        phoneNumber = currentLocal.phoneNumber,
                        email = authSession.email
                    )
                } else if (authSession.phoneNumber.isNotBlank() && currentLocal.phoneNumber.isBlank()) {
                    settingsRepo.applyRemoteUserProfile(
                        displayName = authSession.displayName,
                        phoneNumber = authSession.phoneNumber,
                        upiId = "",
                        defaultCurrency = currentLocal.defaultCurrency.code
                    )
                }
                if (authSession.isEmailVerified) {
                    SyncTriggerManager.syncUserProfileBlocking(context)
                    val refreshedLocal = settingsRepo.userSettings.first()
                    if (userPhone.isBlank() && refreshedLocal.phoneNumber.isNotBlank()) {
                        userPhone = refreshedLocal.phoneNumber
                    }
                }
            }
            refreshSyncMetricsAndDiagnostics()
        }
    }

    // Requirement #5: Refresh user.reload() + getIdToken(true) on app resume too, and show a clear message when email is not verified.
    DisposableEffect(lifecycleOwner, isSignedIn) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && isSignedIn) {
                scope.launch {
                    runCatching {
                        val reloaded = authController.reloadSession()
                        if (reloaded != null) {
                            session = reloaded
                            isEmailVerified = reloaded.isEmailVerified
                            tokenStore.setEmailVerifiedClaim(reloaded.isEmailVerified)
                            if (!reloaded.isEmailVerified) {
                                val err = SyncError.EmailNotVerified
                                tokenStore.setLastSyncError(err.code, err.userMessage, err.fixSuggestion)
                                statusMessage = err.userMessage
                            } else if (tokenStore.getLastSyncErrorCode() == "EMAIL_NOT_VERIFIED") {
                                tokenStore.clearLastSyncError()
                            }
                        }
                        refreshSyncMetricsAndDiagnostics()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun runAuthAction(defaultError: String, block: suspend () -> Unit) {
        isLoading = true
        errorMessage = null
        statusMessage = null
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                errorMessage = e.message ?: defaultError
            } finally {
                isLoading = false
            }
        }
    }

    val totalWaitingForPill = (waitingSyncCount + localOnlyPreviewCount).coerceAtLeast(0)

    SettingsSectionCard(
        sectionNumber = "06",
        title = stringResource(R.string.account_unified_title),
        subtitle = stringResource(R.string.account_unified_subtitle),
        testTag = "settings_account_web_section",
        initiallyExpanded = initiallyExpanded,
        statusBadge = {
            CloudSyncLiveStatusPill(
                isSignedIn = isSignedIn,
                isEmailVerified = isEmailVerified,
                isCloudSyncEnabled = isCloudSyncEnabled,
                waitingCount = totalWaitingForPill,
                hasError = !lastSyncErrorMessage.isNullOrBlank()
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!isSignedIn) {
                AccountSignedOutPanel(
                    authMode = authMode,
                    emailInput = emailInput,
                    passwordInput = passwordInput,
                    contactPhoneInput = contactPhoneInput,
                    isLoading = isLoading,
                    localItemsPreviewCount = localOnlyPreviewCount,
                    onAuthModeChange = { nextMode ->
                        authMode = nextMode
                        errorMessage = null
                        statusMessage = null
                    },
                    onEmailChange = { emailInput = it },
                    onPasswordChange = { passwordInput = it },
                    onContactPhoneChange = { contactPhoneInput = it },
                    onGoogleSignIn = {
                        runAuthAction("Google Sign-In failed") {
                            val googleSession = authController.signInWithGoogle(context)
                            if (googleSession.isEmailVerified) {
                                tokenStore.setCloudSyncEnabled(true)
                                val activeDao = dao
                                val backfilled = if (activeDao != null) {
                                    val enqueuer = SyncEnqueuer(
                                        dao = activeDao,
                                        deviceId = tokenStore.getDeviceId()
                                    )
                                    val preview = enqueuer.countLocalOnlyBackfillCandidates()
                                    val queued = enqueuer.enqueueAllLocalOnlyRows()
                                    maxOf(preview, queued)
                                } else {
                                    0
                                }
                                applyAuthenticatedSession(
                                    googleSession,
                                    statusNote = if (backfilled > 0) {
                                        context.getString(R.string.cloud_gate_auto_sync_enabled_fmt, backfilled)
                                    } else {
                                        context.getString(R.string.cloud_gate_auto_sync_enabled)
                                    }
                                )
                                isCloudSyncEnabled = true
                                SyncWorker.enqueuePeriodic(context)
                                SyncWorker.enqueueImmediate(context)
                                GuestActionPollingWorker.enqueuePeriodic(context)
                                GuestActionPollingWorker.enqueueImmediate(context)
                                SyncTriggerManager.triggerImmediateSync(context)
                                refreshSyncMetricsAndDiagnostics()
                            } else {
                                applyAuthenticatedSession(
                                    googleSession,
                                    statusNote = "Signed in with Google (${googleSession.email})"
                                )
                            }
                        }
                    },
                    onSendPasswordReset = {
                        val cleanEmail = emailInput.trim()
                        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
                            errorMessage = "Please enter a valid email address."
                            return@AccountSignedOutPanel
                        }
                        runAuthAction("Failed to send password reset email") {
                            authController.sendPasswordResetEmail(cleanEmail)
                            statusMessage = "Password reset link sent to $cleanEmail"
                        }
                    },
                    onSubmitEmailAuth = {
                        val cleanEmail = emailInput.trim()
                        if (!cleanEmail.contains("@")) {
                            errorMessage = "Please enter a valid email address."
                            return@AccountSignedOutPanel
                        }
                        if (authMode == SparkAuthUiMode.SIGNUP && passwordInput.length < 10) {
                            errorMessage = "Password must be at least 10 characters."
                            return@AccountSignedOutPanel
                        }
                        if (passwordInput.isEmpty()) {
                            errorMessage = "Please enter your password."
                            return@AccountSignedOutPanel
                        }
                        runAuthAction("Authentication failed") {
                            if (authMode == SparkAuthUiMode.SIGNUP) {
                                val newSession = authController.signUpWithEmailPassword(
                                    email = cleanEmail,
                                    password = passwordInput,
                                    contactPhone = contactPhoneInput
                                )
                                applyAuthenticatedSession(
                                    newSession,
                                    statusNote = "Verification email sent to ${newSession.email}. Verify your email to enable cloud sync."
                                )
                            } else {
                                val existingSession = authController.signInWithEmailPassword(
                                    email = cleanEmail,
                                    password = passwordInput
                                )
                                applyAuthenticatedSession(
                                    existingSession,
                                    statusNote = if (existingSession.isEmailVerified) {
                                        "Signed in as ${existingSession.email}"
                                    } else {
                                        "Signed in. Please verify your email before enabling cloud sync."
                                    }
                                )
                            }
                        }
                    }
                )
            } else {
                AccountSignedInPanel(
                    userEmail = userEmail,
                    userPhone = userPhone,
                    isEmailVerified = isEmailVerified,
                    isCloudSyncEnabled = isCloudSyncEnabled,
                    lastSyncTime = lastSyncTime,
                    waitingSyncCount = waitingSyncCount,
                    localOnlyPreviewCount = localOnlyPreviewCount,
                    lastSyncErrorMessage = lastSyncErrorMessage,
                    lastSyncErrorFix = lastSyncErrorFix,
                    showReauthPanel = showReauthPanel,
                    reauthPasswordInput = reauthPasswordInput,
                    isReauthenticated = isReauthenticated,
                    confirmDeleteCloudData = confirmDeleteCloudData,
                    isLoading = isLoading,
                    isDeletingAccount = isDeletingAccount,
                    onResendVerification = {
                        runAuthAction("Could not resend verification email") {
                            authController.sendEmailVerification()
                            statusMessage = "Verification email resent to $userEmail"
                        }
                    },
                    onRefreshVerification = {
                        runAuthAction("Failed to refresh verification status") {
                            val refreshed = authController.reloadSession()
                            if (refreshed != null) {
                                applyAuthenticatedSession(
                                    refreshed,
                                    statusNote = if (refreshed.isEmailVerified) {
                                        "Email verified! You can now enable Cloud Sync."
                                    } else {
                                        "Email is still not verified yet. Please click the verification link in your inbox."
                                    }
                                )
                            }
                        }
                    },
                    onToggleCloudSync = { enabled ->
                        if (!isEmailVerified) {
                            tokenStore.setCloudSyncEnabled(false)
                            isCloudSyncEnabled = false
                            errorMessage = "Cloud sync stays off until your email is verified."
                            return@AccountSignedInPanel
                        }
                        isCloudSyncEnabled = enabled
                        tokenStore.setCloudSyncEnabled(enabled)
                        if (enabled) {
                            scope.launch {
                                val activeDao = dao
                                val backfilled = if (activeDao != null) {
                                    val enqueuer = SyncEnqueuer(
                                        dao = activeDao,
                                        deviceId = tokenStore.getDeviceId()
                                    )
                                    val previewCount = enqueuer.countLocalOnlyBackfillCandidates()
                                    val enqueuedCount = enqueuer.enqueueAllLocalOnlyRows()
                                    maxOf(previewCount, enqueuedCount)
                                } else {
                                    0
                                }
                                statusMessage = if (backfilled > 0) {
                                    "Cloud Sync enabled — queued $backfilled existing local item(s) for upload."
                                } else {
                                    "Cloud Sync enabled."
                                }
                                SyncWorker.enqueuePeriodic(context)
                                SyncWorker.enqueueImmediate(context)
                                GuestActionPollingWorker.enqueuePeriodic(context)
                                GuestActionPollingWorker.enqueueImmediate(context)
                                SyncTriggerManager.triggerImmediateSync(context)
                                refreshSyncMetricsAndDiagnostics()
                            }
                        } else {
                            SyncWorker.cancelSync(context)
                            GuestActionPollingWorker.cancel(context)
                            scope.launch {
                                refreshSyncMetricsAndDiagnostics()
                            }
                        }
                    },
                    onSyncNow = {
                        scope.launch {
                            val activeDao = dao
                            val backfilled = if (activeDao != null) {
                                val enqueuer = SyncEnqueuer(
                                    dao = activeDao,
                                    deviceId = tokenStore.getDeviceId()
                                )
                                val previewCount = enqueuer.countLocalOnlyBackfillCandidates()
                                val enqueuedCount = enqueuer.enqueueAllLocalOnlyRows()
                                maxOf(previewCount, enqueuedCount)
                            } else {
                                0
                            }
                            SyncWorker.enqueueImmediate(context)
                            GuestActionPollingWorker.enqueueImmediate(context)
                            SyncTriggerManager.triggerImmediateSync(context)
                            lastSyncTime = System.currentTimeMillis()
                            tokenStore.setLastSyncTimestamp(lastSyncTime)
                            statusMessage = if (backfilled > 0) {
                                "Sync started ($backfilled local item(s) queued for upload)."
                            } else {
                                "Sync started."
                            }
                            refreshSyncMetricsAndDiagnostics()
                        }
                    },
                    onOpenSyncDiagnostics = {
                        scope.launch {
                            refreshSyncMetricsAndDiagnostics()
                            showDiagnosticsSheet = true
                        }
                    },
                    onOpenReauthPanel = {
                        showReauthPanel = true
                        errorMessage = null
                        statusMessage = null
                    },
                    onReauthPasswordChange = { reauthPasswordInput = it },
                    onConfirmPasswordReauth = {
                        runAuthAction("Re-authentication failed") {
                            authController.reauthenticateWithPassword(userEmail, reauthPasswordInput)
                            isReauthenticated = true
                            showReauthPanel = false
                            reauthPasswordInput = ""
                            statusMessage = "Re-authentication successful."
                        }
                    },
                    onReauthWithGoogle = {
                        runAuthAction("Google re-authentication failed") {
                            authController.reauthenticateWithGoogle(context)
                            isReauthenticated = true
                            showReauthPanel = false
                            statusMessage = "Re-authenticated with Google."
                        }
                    },
                    onCancelReauth = {
                        showReauthPanel = false
                        reauthPasswordInput = ""
                    },
                    onDeleteCloudDataClick = {
                        if (!confirmDeleteCloudData) {
                            confirmDeleteCloudData = true
                            errorMessage = null
                        } else {
                            confirmDeleteCloudData = false
                            runAuthAction("Failed to delete cloud data") {
                                val uid = session?.uid?.ifBlank { tokenStore.getUserId().orEmpty() }
                                    ?: tokenStore.getUserId().orEmpty()
                                val allTxs = dao?.getAllTransactionsSnapshot().orEmpty()
                                val knownLinkIds = extractKnownGuestLinkIds(allTxs)
                                SyncWorker.cancelSync(context)
                                GuestActionPollingWorker.cancel(context)
                                tokenStore.setCloudSyncEnabled(false)
                                tokenStore.setLastSyncTimestamp(0L)
                                tokenStore.clearLastSyncError()
                                isCloudSyncEnabled = false
                                authController.deleteCloudData(uid, knownLinkIds)
                                for (tx in allTxs) {
                                    if (tx.syncStatus != SyncStatus.LOCAL_ONLY || tx.webLinkStatus == "ACTIVE") {
                                        dao?.updateTransaction(
                                            tx.copy(
                                                syncStatus = SyncStatus.LOCAL_ONLY,
                                                webLinkStatus = if (tx.webLinkStatus == "ACTIVE") "REVOKED" else tx.webLinkStatus
                                            )
                                        )
                                    }
                                }
                                onDeleteMyCloudDataCallback()
                                statusMessage = context.getString(R.string.account_delete_cloud_data_done)
                                refreshSyncMetricsAndDiagnostics()
                            }
                        }
                    },
                    onOpenDeleteAccountDialog = {
                        accountDeleteError = null
                        showDeleteAccountDialog = true
                    },
                    onSignOut = {
                        runAuthAction("Sign-out failed") {
                            SyncWorker.cancelSync(context)
                            GuestActionPollingWorker.cancel(context)
                            authController.signOut()
                            tokenStore.clearSession()
                            runCatching {
                                SettingsRepository(context).setCloudAccountState(
                                    consentGranted = false,
                                    userId = "",
                                    email = ""
                                )
                            }
                            val allTxs = dao?.getAllTransactionsSnapshot().orEmpty()
                            for (tx in allTxs) {
                                if (tx.syncStatus != SyncStatus.LOCAL_ONLY) {
                                    dao?.updateTransaction(tx.copy(syncStatus = SyncStatus.LOCAL_ONLY))
                                }
                            }
                            session = null
                            isSignedIn = false
                            isEmailVerified = false
                            isCloudSyncEnabled = false
                            isReauthenticated = false
                            confirmDeleteCloudData = false
                            userEmail = ""
                            userPhone = ""
                            refreshSyncMetricsAndDiagnostics()
                        }
                    }
                )
            }

            if (onCloudVerificationConsentChange != null || onOpenReceivedVerificationLink != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                UnifiedTwoPartyVerificationPanel(
                    cloudVerificationConsent = cloudVerificationConsent,
                    onCloudVerificationConsentChange = onCloudVerificationConsentChange,
                    onOpenReceivedVerificationLink = onOpenReceivedVerificationLink
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("account_status_message")
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("account_error_message")
                )
            }
        }
    }

    if (showDiagnosticsSheet) {
        SyncDiagnosticsSheet(
            snapshot = diagnosticsSnapshot,
            onRefresh = {
                scope.launch {
                    refreshSyncMetricsAndDiagnostics()
                }
            },
            onSyncNow = {
                scope.launch {
                    val activeDao = dao
                    if (activeDao != null) {
                        val enqueuer = SyncEnqueuer(
                            dao = activeDao,
                            deviceId = tokenStore.getDeviceId()
                        )
                        enqueuer.enqueueAllLocalOnlyRows()
                    }
                    SyncWorker.enqueueImmediate(context)
                    SyncTriggerManager.triggerImmediateSync(context)
                    refreshSyncMetricsAndDiagnostics()
                }
            },
            onDismiss = { showDiagnosticsSheet = false }
        )
    }

    DeleteAccountAndDataDialog(
        isOpen = showDeleteAccountDialog,
        onDismiss = {
            if (!isDeletingAccount) {
                showDeleteAccountDialog = false
                isDeleteAccountReauthNeeded = false
                accountDeleteError = null
            }
        },
        onConfirmDelete = { deleteDriveBackups ->
            scope.launch {
                isDeletingAccount = true
                accountDeleteError = null
                try {
                    val uid = session?.uid?.ifBlank { tokenStore.getUserId().orEmpty() }
                        ?: tokenStore.getUserId().orEmpty()
                    val allTxs = dao?.getAllTransactionsSnapshot().orEmpty()
                    authController.deleteAccountAndAllData(
                        context = context,
                        uid = uid,
                        knownLinkIds = extractKnownGuestLinkIds(allTxs),
                        deleteDriveBackups = deleteDriveBackups,
                        onProgress = { step -> accountDeleteProgress = step }
                    )
                    tokenStore.clearSession()
                    session = null
                    isSignedIn = false
                    isEmailVerified = false
                    isCloudSyncEnabled = false
                    isAccountDeleteCompleted = true
                    onAccountAndDataDeletedCallback()
                } catch (e: Exception) {
                    if (e is FirebaseAuthRecentLoginRequiredException ||
                        e.cause is FirebaseAuthRecentLoginRequiredException
                    ) {
                        isDeleteAccountReauthNeeded = true
                    } else {
                        accountDeleteError = e.message ?: "Failed to delete account and data"
                    }
                } finally {
                    isDeletingAccount = false
                }
            }
        },
        isDeleting = isDeletingAccount,
        progressMessage = accountDeleteProgress,
        errorMessage = accountDeleteError,
        isReauthRequired = isDeleteAccountReauthNeeded,
        onReauthenticate = {
            isDeleteAccountReauthNeeded = false
            showReauthPanel = true
        },
        isCompleted = isAccountDeleteCompleted,
        onCompletedDismiss = {
            isAccountDeleteCompleted = false
            showDeleteAccountDialog = false
        }
    )
}
