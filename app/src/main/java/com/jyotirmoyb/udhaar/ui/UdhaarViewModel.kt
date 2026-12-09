package com.jyotirmoyb.udhaar.ui

import android.app.PendingIntent
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.jyotirmoyb.udhaar.BuildConfig
import com.jyotirmoyb.udhaar.backup.DriveConnectionTestReport
import com.jyotirmoyb.udhaar.backup.DriveRemoteBackup
import com.jyotirmoyb.udhaar.backup.DriveResult
import com.jyotirmoyb.udhaar.data.Attachment
import com.jyotirmoyb.udhaar.data.AutoBackupFrequency
import com.jyotirmoyb.udhaar.data.ChatMessageEntity
import com.jyotirmoyb.udhaar.data.ChatMessageType
import com.jyotirmoyb.udhaar.data.ChatThreadScope
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.DateRangeFilter
import com.jyotirmoyb.udhaar.data.LedgerFilter
import com.jyotirmoyb.udhaar.data.PartialPayment
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.ReminderChannel
import com.jyotirmoyb.udhaar.data.TransactionSortOption
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarRepository
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.security.EncryptedStorageManager
import com.jyotirmoyb.udhaar.security.PinVerificationResult
import com.jyotirmoyb.udhaar.ui.sheets.settings.FirebaseSparkAuthController
import com.jyotirmoyb.udhaar.ui.sheets.settings.SparkAuthSession
import com.jyotirmoyb.udhaar.ui.state.AppStateHolder
import com.jyotirmoyb.udhaar.ui.theme.AppFontScale
import com.jyotirmoyb.udhaar.ui.theme.AppThemeMode
import com.jyotirmoyb.udhaar.ui.viewmodel.BackupUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.BackupViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.ChatUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.ChatViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.DashboardUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.DashboardViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.PeopleUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.PeopleViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.RecordUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.RecordViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.SettingsViewModel
import com.jyotirmoyb.udhaar.ui.viewmodel.VerificationUiState
import com.jyotirmoyb.udhaar.ui.viewmodel.VerificationViewModel
import com.jyotirmoyb.udhaar.util.AppSigningInfo
import com.jyotirmoyb.udhaar.util.CalculatedUdhaarSummary
import com.jyotirmoyb.udhaar.util.DeviceContact
import com.jyotirmoyb.udhaar.util.ParsedLedgerBackup
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

class UdhaarViewModel(
    private val repository: UdhaarRepository,
    private val appContext: Context?,
    val appStateHolder: AppStateHolder,
    val dashboardViewModel: DashboardViewModel,
    val recordViewModel: RecordViewModel,
    val peopleViewModel: PeopleViewModel,
    val verificationViewModel: VerificationViewModel,
    val chatViewModel: ChatViewModel,
    val backupViewModel: BackupViewModel,
    val settingsViewModel: SettingsViewModel
) : ViewModel() {

    constructor(
        repository: UdhaarRepository,
        appContext: Context? = null
    ) : this(
        repository = repository,
        appContext = appContext,
        stateHolder = AppStateHolder().apply { initSecurityState(appContext) }
    )

    private constructor(
        repository: UdhaarRepository,
        appContext: Context?,
        stateHolder: AppStateHolder
    ) : this(
        repository = repository,
        appContext = appContext,
        appStateHolder = stateHolder,
        dashboardViewModel = DashboardViewModel(repository.ledgerRepository, repository.settingsRepository, stateHolder),
        recordViewModel = RecordViewModel(
            repository.ledgerRepository,
            repository.paymentRepository,
            repository.attachmentRepository,
            repository.settingsRepository,
            repository.installmentRepository,
            stateHolder,
            appContext
        ),
        peopleViewModel = PeopleViewModel(
            repository.partyRepository,
            repository.ledgerRepository,
            repository.settingsRepository,
            stateHolder,
            appContext
        ),
        verificationViewModel = VerificationViewModel(
            repository.verificationRepository,
            repository.guestWebRepository,
            repository.paymentRepository,
            repository.settingsRepository,
            stateHolder
        ),
        chatViewModel = ChatViewModel(repository.chatRepository, repository.ledgerRepository, stateHolder, appContext),
        backupViewModel = BackupViewModel(repository.backupRepository, stateHolder, appContext),
        settingsViewModel = SettingsViewModel(repository.settingsRepository, stateHolder, appContext)
    )

    private val sparkAuthController = FirebaseSparkAuthController()
    private val isFirebaseConfiguredFlag: Boolean = appContext?.let { ctx ->
        runCatching { FirebaseApp.getApps(ctx).isNotEmpty() }.getOrDefault(false)
    } ?: false
    private val cloudAuthSessionFlow = MutableStateFlow(
        if (isFirebaseConfiguredFlag) sparkAuthController.currentSession() else null
    )
    private var authStateListener: FirebaseAuth.AuthStateListener? = null

    init {
        appStateHolder.initSecurityState(appContext)
        if (isFirebaseConfiguredFlag) {
            runCatching {
                val auth = FirebaseAuth.getInstance()
                val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                    val current = firebaseAuth.currentUser
                    val mapped = if (current == null || current.isAnonymous) {
                        null
                    } else {
                        val provider = current.providerData.firstOrNull { it.providerId != "firebase" }?.providerId ?: "password"
                        SparkAuthSession(
                            uid = current.uid,
                            email = current.email.orEmpty(),
                            displayName = current.displayName.orEmpty(),
                            phoneNumber = current.phoneNumber.orEmpty(),
                            isEmailVerified = current.isEmailVerified || provider == "google.com",
                            providerId = provider
                        )
                    }
                    cloudAuthSessionFlow.value = mapped
                    viewModelScope.launch {
                        val settings = repository.settingsRepository.userSettings.first()
                        if (mapped != null && mapped.isEmailVerified) {
                            if (!settings.cloudVerificationConsent ||
                                settings.cloudUserId != mapped.uid ||
                                com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.isPlaceholderSelfName(settings.payeeName)
                            ) {
                                repository.settingsRepository.setCloudAccountState(
                                    consentGranted = true,
                                    userId = mapped.uid,
                                    email = mapped.email,
                                    displayName = mapped.displayName
                                )
                            }
                        } else if (mapped == null && settings.cloudUserId.isNotBlank()) {
                            repository.settingsRepository.setCloudAccountState(
                                consentGranted = false,
                                userId = "",
                                email = "",
                                displayName = ""
                            )
                        }
                    }
                }
                authStateListener = listener
                auth.addAuthStateListener(listener)
            }
        }
        viewModelScope.launch {
            EncryptedStorageManager.encryptionStateFlow.collect { encState ->
                appStateHolder.setDbEncryptionState(encState)
            }
        }
        viewModelScope.launch {
            EncryptedStorageManager.blockingStartupErrorFlow.collect { err ->
                appStateHolder.setBlockingSqlCipherError(err)
            }
        }
    }

    override fun onCleared() {
        authStateListener?.let { listener ->
            runCatching { FirebaseAuth.getInstance().removeAuthStateListener(listener) }
        }
        authStateListener = null
        super.onCleared()
    }

    private val sharedNavFlow = combine(
        appStateHolder.activeScreen,
        appStateHolder.summaryCurrency,
        appStateHolder.selectedPartyIdForSheet,
        appStateHolder.editingTransaction,
        appStateHolder.preselectedPartyDraft
    ) { activeScreen, summaryCurrency, partySheetId, editTx, draft ->
        NavFirstHalf(activeScreen, summaryCurrency, partySheetId, editTx, draft)
    }

    private val sharedNavSecondFlow = combine(
        appStateHolder.isAmountsHidden,
        appStateHolder.undoSnackbarMessage,
        appStateHolder.successAnimationEvent,
        appStateHolder.hasUnlockedThisSession,
        combine(
            appStateHolder.manualLockRequested,
            appStateHolder.dbEncryptionState,
            appStateHolder.blockingSqlCipherError,
            appStateHolder.deepLinkStatusMessage,
            combine(
                appStateHolder.externalBrowserFallbackUrl,
                cloudAuthSessionFlow,
                appStateHolder.cloudGateSkipped
            ) { browserUrl, cloudSession, cloudGateSkipped ->
                Triple(browserUrl, cloudSession, cloudGateSkipped)
            }
        ) { lockReq, encState, sqlErr, deepLinkMsg, extraTriple ->
            NavExtraState(
                lockReq,
                encState,
                sqlErr,
                deepLinkMsg,
                extraTriple.first,
                extraTriple.second,
                extraTriple.third
            )
        }
    ) { amountsHidden, undoMsg, animEvent, unlocked, extra ->
        NavSecondHalf(
            isAmountsHidden = amountsHidden,
            undoSnackbarMessage = undoMsg,
            successAnimationEvent = animEvent,
            hasUnlockedThisSession = unlocked,
            manualLockRequested = extra.manualLockRequested,
            dbEncryptionState = extra.dbEncryptionState,
            blockingSqlCipherError = extra.blockingSqlCipherError,
            deepLinkStatusMessage = extra.deepLinkStatusMessage,
            externalBrowserFallbackUrl = extra.externalBrowserFallbackUrl,
            cloudAuthSession = extra.cloudAuthSession,
            cloudGateSkipped = extra.cloudGateSkipped
        )
    }

    private data class NavExtraState(
        val manualLockRequested: Boolean,
        val dbEncryptionState: EncryptedStorageManager.DbEncryptionState,
        val blockingSqlCipherError: String?,
        val deepLinkStatusMessage: String?,
        val externalBrowserFallbackUrl: String?,
        val cloudAuthSession: SparkAuthSession?,
        val cloudGateSkipped: Boolean
    )

    private data class NavFirstHalf(
        val activeScreen: ActiveScreen,
        val summaryCurrency: CurrencyType?,
        val selectedPartyIdForSheet: Long?,
        val editingTransaction: UdhaarTransaction?,
        val preselectedPartyDraft: PreselectedPartyDraft?
    )

    private data class NavSecondHalf(
        val isAmountsHidden: Boolean,
        val undoSnackbarMessage: String?,
        val successAnimationEvent: com.jyotirmoyb.udhaar.ui.components.SuccessAnimationEvent?,
        val hasUnlockedThisSession: Boolean,
        val manualLockRequested: Boolean,
        val dbEncryptionState: EncryptedStorageManager.DbEncryptionState,
        val blockingSqlCipherError: String?,
        val deepLinkStatusMessage: String?,
        val externalBrowserFallbackUrl: String?,
        val cloudAuthSession: SparkAuthSession?,
        val cloudGateSkipped: Boolean
    )

    private data class CoreDomainBundle(
        val dState: DashboardUiState,
        val rState: RecordUiState,
        val pState: PeopleUiState
    )

    private data class CommsDomainBundle(
        val vState: VerificationUiState,
        val cState: ChatUiState,
        val bState: BackupUiState
    )

    private val coreDomainFlow = combine(
        dashboardViewModel.uiState,
        recordViewModel.uiState,
        peopleViewModel.uiState
    ) { d, r, p -> CoreDomainBundle(d, r, p) }

    private val commsDomainFlow = combine(
        verificationViewModel.uiState,
        chatViewModel.uiState,
        backupViewModel.uiState
    ) { v, c, b -> CommsDomainBundle(v, c, b) }

    val uiState: StateFlow<UdhaarUiState> = combine(
        coreDomainFlow,
        commsDomainFlow,
        settingsViewModel.uiState,
        sharedNavFlow,
        sharedNavSecondFlow
    ) { core, comms, sState, nav1, nav2 ->
        val dState = core.dState
        val rState = core.rState
        val pState = core.pState
        val vState = comms.vState
        val cState = comms.cState
        val bState = comms.bState
        val enabledCurrencySet = sState.userSettings.enabledCurrencies.toSet()
        val rawSummaryCurrency = nav1.summaryCurrency ?: sState.userSettings.defaultCurrency
        val effectiveSummaryCurrency = if (rawSummaryCurrency in enabledCurrencySet) {
            rawSummaryCurrency
        } else {
            sState.userSettings.enabledCurrencies.firstOrNull() ?: CurrencyType.INR
        }

        val requiresAuth = (sState.userSettings.biometricLockEnabled && !nav2.hasUnlockedThisSession) || nav2.manualLockRequested
        val unlocked = !requiresAuth

        val cloudSession = nav2.cloudAuthSession
        val hasVerifiedFirebaseSession = cloudSession != null && cloudSession.isEmailVerified
        val isUnverifiedFirebaseSession = cloudSession != null && !cloudSession.isEmailVerified
        val needsVerification = if (isFirebaseConfiguredFlag) {
            !hasVerifiedFirebaseSession
        } else {
            !sState.userSettings.cloudVerificationConsent || sState.userSettings.cloudUserId.isBlank()
        }
        val requiresGate = if (BuildConfig.REQUIRE_CLOUD_VERIFICATION) {
            needsVerification
        } else {
            needsVerification && !nav2.cloudGateSkipped
        }

        UdhaarUiState(
            isAuthenticated = unlocked,
            activeScreen = nav1.activeScreen,
            summaryCurrency = effectiveSummaryCurrency,
            inrTotals = dState.inrTotals,
            nprTotals = dState.nprTotals,
            selectedFilter = dState.selectedFilter,
            searchQuery = dState.searchQuery,
            peopleSearchQuery = pState.peopleSearchQuery,
            allCalculatedItems = dState.allCalculatedItems,
            filteredItems = dState.filteredItems,
            allParties = pState.allParties,
            partyKhataList = pState.partyKhataList,
            filteredPartyKhataList = pState.filteredPartyKhataList,
            partialPaymentsByTx = rState.partialPaymentsByTx,
            installmentPlansByTx = rState.installmentPlansByTx,
            installmentsByPlan = rState.installmentsByPlan,
            showPlanBuilderTxId = rState.showPlanBuilderTxId,
            auditTrailByTx = emptyMap(),
            userSettings = sState.userSettings,
            editingTransaction = nav1.editingTransaction,
            preselectedPartyDraft = nav1.preselectedPartyDraft,
            detailTransactionId = rState.detailTransactionId,
            whatsAppPreviewTransactionId = rState.whatsAppPreviewTransactionId,
            qrModalState = sState.qrModalState,
            showSettingsModal = sState.showSettingsModal,
            showShareAppModal = sState.showShareAppModal,
            selectedPartyIdForSheet = nav1.selectedPartyIdForSheet,
            editingParty = pState.editingParty,
            showAddEditPartyModal = pState.showAddEditPartyModal,
            receiptModalTransactionId = rState.receiptModalTransactionId,
            receiptModalPartyId = pState.receiptModalPartyId,
            verificationShareTransactionId = vState.verificationShareTransactionId,
            verificationShareLink = vState.verificationShareLink,
            incomingVerificationPayload = vState.incomingVerificationPayload,
            incomingPaymentProfilePayload = vState.incomingPaymentProfilePayload,
            incomingPaymentProfileTargetPartyId = vState.incomingPaymentProfileTargetPartyId,
            showShareMyPaymentDetailsModal = vState.showShareMyPaymentDetailsModal,
            shareMyPaymentDetailsTargetParty = vState.shareMyPaymentDetailsTargetParty,
            requestPaymentDetailsParty = vState.requestPaymentDetailsParty,
            webShareTransactionId = vState.webShareTransactionId,
            webShareResult = vState.webShareResult,
            isGeneratingWebLink = vState.isGeneratingWebLink,
            showUpdatesScreen = vState.showUpdatesScreen,
            chatThreadsByKey = cState.chatThreadsByKey,
            userChatSafetyByKey = cState.userChatSafetyByKey,
            chatMessagesByThreadKey = cState.chatMessagesByThreadKey,
            unreadCountByTx = cState.unreadCountByTx,
            unreadCountByPartyName = cState.unreadCountByPartyName,
            activeChatThreadKey = cState.activeChatThreadKey,
            activeChatScope = cState.activeChatScope,
            activeChatTransactionId = cState.activeChatTransactionId,
            activeChatPartyId = cState.activeChatPartyId,
            activeChatPartyName = cState.activeChatPartyName,
            driveRemoteBackups = bState.driveRemoteBackups,
            isDriveOperationInProgress = bState.isDriveOperationInProgress,
            driveOperationStatusMessage = bState.driveOperationStatusMessage,
            driveOperationError = bState.driveOperationError,
            driveResolutionPendingIntent = bState.driveResolutionPendingIntent,
            driveConnectionTestReport = bState.driveConnectionTestReport,
            pendingRestoreBackup = bState.pendingRestoreBackup,
            pendingRestoreParsed = bState.pendingRestoreParsed,
            showRestorePreviewDialog = bState.showRestorePreviewDialog,
            showBackupPassphraseDialog = bState.showBackupPassphraseDialog,
            showRestorePassphraseDialog = bState.showRestorePassphraseDialog,
            restoreSelectedBackup = bState.restoreSelectedBackup,
            attachmentsByTx = rState.attachmentsByTx,
            attachmentsByPayment = rState.attachmentsByPayment,
            activeViewerAttachment = rState.activeViewerAttachment,
            draftAttachments = rState.draftAttachments,
            partySortOption = pState.partySortOption,
            duplicatePartyPairs = pState.duplicatePartyPairs,
            showMergeDuplicatesModal = pState.showMergeDuplicatesModal,
            showInAppContactPicker = pState.showInAppContactPicker,
            deviceContacts = pState.deviceContacts,
            isLoadingContacts = pState.isLoadingContacts,
            transactionSortOption = dState.transactionSortOption,
            dateRangeFilter = dState.dateRangeFilter,
            showOnboardingModal = sState.showOnboardingModal,
            isInitialLoading = dState.isInitialLoading,
            isAmountsHidden = nav2.isAmountsHidden,
            showCoachMarks = dState.showCoachMarks,
            isNeedsAttentionDismissed = dState.isNeedsAttentionDismissed,
            undoSnackbarMessage = nav2.undoSnackbarMessage,
            deepLinkStatusMessage = nav2.deepLinkStatusMessage,
            externalBrowserFallbackUrl = nav2.externalBrowserFallbackUrl,
            requiresCloudVerificationGate = requiresGate,
            cloudVerificationEmailUnverified = isUnverifiedFirebaseSession,
            cloudVerificationPendingEmail = cloudSession?.email.orEmpty(),
            isFirebaseConfigured = isFirebaseConfiguredFlag,
            successAnimationEvent = nav2.successAnimationEvent,
            dbEncryptionState = nav2.dbEncryptionState,
            blockingSqlCipherError = nav2.blockingSqlCipherError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UdhaarUiState(isInitialLoading = true)
    )

    val historyAndSearchPagingFlow: kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<com.jyotirmoyb.udhaar.data.TransactionHistoryProjection>>
        get() = dashboardViewModel.historyAndSearchPagingFlow

    fun retryDatabaseEncryption(onComplete: ((Boolean) -> Unit)? = null) {
        val ctx = appContext
        if (ctx == null) {
            onComplete?.invoke(false)
            return
        }
        viewModelScope.launch {
            val ok = com.jyotirmoyb.udhaar.data.UdhaarDatabase.retryDatabaseEncryption(ctx)
            val newState = EncryptedStorageManager.getDatabaseEncryptionState(ctx)
            val err = EncryptedStorageManager.blockingStartupErrorFlow.value
            appStateHolder.setDbEncryptionState(newState)
            appStateHolder.setBlockingSqlCipherError(err)
            onComplete?.invoke(ok)
        }
    }

    fun resetAppDataAfterKeystoreInvalidation(onComplete: ((Boolean) -> Unit)? = null) {
        val ctx = appContext
        if (ctx == null) {
            onComplete?.invoke(false)
            return
        }
        viewModelScope.launch {
            val ok = runCatching {
                com.jyotirmoyb.udhaar.security.EncryptedStorageManager.resetAppDataSecurely(ctx)
                com.jyotirmoyb.udhaar.data.UdhaarDatabase.resetInstance()
                true
            }.getOrDefault(false)
            val newState = EncryptedStorageManager.getDatabaseEncryptionState(ctx)
            val err = EncryptedStorageManager.blockingStartupErrorFlow.value
            appStateHolder.setDbEncryptionState(newState)
            appStateHolder.setBlockingSqlCipherError(err)
            appStateHolder.setCloudGateSkipped(false, ctx)
            onComplete?.invoke(ok)
        }
    }

    fun markAuthenticated() = settingsViewModel.markAuthenticated()
    fun verifyPin(candidatePin: String): PinVerificationResult = settingsViewModel.verifyPin(candidatePin)
    fun getPinLockoutRemainingMillis(): Long = settingsViewModel.getPinLockoutRemainingMillis()
    fun getPinFailedAttempts(): Int = settingsViewModel.getPinFailedAttempts()
    fun lockApplicationNow() = settingsViewModel.lockApplicationNow()

    fun switchMainTab(screen: ActiveScreen) = appStateHolder.switchMainTab(screen)
    fun setSummaryCurrency(currency: CurrencyType) = settingsViewModel.setSummaryCurrency(currency)
    fun toggleCurrencyEnabled(currency: CurrencyType, enabled: Boolean) = settingsViewModel.toggleCurrencyEnabled(currency, enabled)
    fun cycleOrSelectTheme(themeMode: AppThemeMode) = settingsViewModel.cycleOrSelectTheme(themeMode)
    fun selectFontScale(fontScale: AppFontScale) = settingsViewModel.selectFontScale(fontScale)
    fun setFilter(filter: LedgerFilter) = dashboardViewModel.setFilter(filter)
    fun setSearchQuery(query: String) = dashboardViewModel.setSearchQuery(query)
    fun setPeopleSearchQuery(query: String) = peopleViewModel.setPeopleSearchQuery(query)
    fun setTransactionSortOption(option: TransactionSortOption) = dashboardViewModel.setTransactionSortOption(option)
    fun setDateRangeFilter(filter: DateRangeFilter) = dashboardViewModel.setDateRangeFilter(filter)
    fun completeOnboarding(pin: String, upiId: String, name: String, phoneNumber: String = "") =
        settingsViewModel.completeOnboarding(pin, upiId, name, phoneNumber)
    fun dismissCoachMarks() = dashboardViewModel.dismissCoachMarks()
    fun toggleHideAmounts() = settingsViewModel.toggleHideAmounts()
    fun dismissNeedsAttentionStrip() = dashboardViewModel.dismissNeedsAttentionStrip()
    fun dismissUndoSnackbar() = appStateHolder.dismissUndoSnackbar()
    fun dismissDeepLinkStatusMessage() = appStateHolder.dismissDeepLinkStatusMessage()
    fun consumeExternalBrowserFallbackUrl() = appStateHolder.consumeExternalBrowserFallback()
    fun clearSuccessAnimation() = appStateHolder.clearSuccessAnimation()
    fun performUndoAction() = dashboardViewModel.performUndoAction()

    fun generatePartyStatementPdf(khata: PartyKhataSummary, onReady: (File) -> Unit) =
        peopleViewModel.generatePartyStatementPdf(
            khata = khata,
            installmentPlansByTx = uiState.value.installmentPlansByTx,
            installmentsByPlan = uiState.value.installmentsByPlan,
            onReady = onReady
        )
    fun generateFullLedgerPdf(onReady: (File) -> Unit) = peopleViewModel.generateFullLedgerPdf(onReady)

    fun openAddTransaction() = appStateHolder.openAddTransaction()
    fun openAddTransactionWithType(transactionType: TransactionType) =
        appStateHolder.openAddTransactionWithType(transactionType, uiState.value.summaryCurrency)
    fun openAddTransactionForParty(party: PartyEntity) = appStateHolder.openAddTransactionForParty(party)
    fun openEditTransaction(transaction: UdhaarTransaction) = appStateHolder.openEditTransaction(transaction)
    fun navigateBackToDashboard() = appStateHolder.navigateBackToDashboard()

    fun openPartyLedgerScreen(partyId: Long) = appStateHolder.openPartyLedgerScreen(partyId)
    fun closePartyLedgerScreen() = appStateHolder.closePartyLedgerScreen()

    fun openAddPartyModal() = peopleViewModel.openAddPartyModal()
    fun openEditPartyModal(party: PartyEntity) = peopleViewModel.openEditPartyModal(party)
    fun closeAddEditPartyModal() = peopleViewModel.closeAddEditPartyModal()

    fun setPartySortOption(option: PartySortOption) = peopleViewModel.setPartySortOption(option)
    fun togglePartyFavorite(party: PartyEntity) = peopleViewModel.togglePartyFavorite(party)
    fun openMergeDuplicatesModal() = peopleViewModel.openMergeDuplicatesModal()
    fun closeMergeDuplicatesModal() = peopleViewModel.closeMergeDuplicatesModal()
    fun mergeDuplicatePair(pair: DuplicatePartyPair) = peopleViewModel.mergeDuplicatePair(pair)

    fun openInAppContactPicker() = peopleViewModel.openInAppContactPicker()
    fun closeInAppContactPicker() = peopleViewModel.closeInAppContactPicker()
    fun loadDeviceContacts() = peopleViewModel.loadDeviceContacts()
    fun importSelectedContacts(selectedContacts: List<DeviceContact>) = peopleViewModel.importSelectedContacts(selectedContacts)

    fun openReceiptModal(transactionId: Long) = recordViewModel.openReceiptModal(transactionId)
    fun openTransactionReceiptModal(transactionId: Long) = openReceiptModal(transactionId)
    fun openReceiptModalForParty(partyId: Long) = peopleViewModel.openReceiptModalForParty(partyId)
    fun openPartyStatementReceiptModal(partyId: Long) = openReceiptModalForParty(partyId)
    fun closeReceiptModal() {
        recordViewModel.closeReceiptModal()
        peopleViewModel.closeReceiptModal()
    }

    fun openTransactionDetail(transactionId: Long) = appStateHolder.openTransactionDetail(transactionId)
    fun closeTransactionDetail() = appStateHolder.closeTransactionDetail()

    fun openWhatsAppReminderModal(transactionId: Long) = recordViewModel.openWhatsAppReminderModal(transactionId)
    fun closeWhatsAppReminderModal() = recordViewModel.closeWhatsAppReminderModal()

    fun recordReminderSent(recordId: Long, level: Int, channel: ReminderChannel) =
        recordViewModel.recordReminderSent(recordId, level, channel)

    fun snoozeTransaction(recordId: Long, days: Int) = recordViewModel.snoozeTransaction(recordId, days)
    fun clearTransactionSnooze(recordId: Long) = recordViewModel.clearTransactionSnooze(recordId)
    fun stopTransactionReminders(recordId: Long) = recordViewModel.stopTransactionReminders(recordId)
    fun enableTransactionReminders(recordId: Long) = recordViewModel.enableTransactionReminders(recordId)

    fun updatePartyQuietHoursOverride(partyId: Long, override: Boolean) {
        viewModelScope.launch {
            repository.updatePartyQuietHoursOverride(partyId, override)
        }
    }

    fun updateReminderSettings(
        quietHoursEnabled: Boolean,
        quietHoursStartHour: Int,
        quietHoursEndHour: Int,
        reminderLevel1DaysBefore: Int,
        reminderLevel2MaxOverdueDays: Int,
        reminderLevel3MaxOverdueDays: Int
    ) = settingsViewModel.updateReminderSettings(
        quietHoursEnabled, quietHoursStartHour, quietHoursEndHour,
        reminderLevel1DaysBefore, reminderLevel2MaxOverdueDays, reminderLevel3MaxOverdueDays
    )

    fun openGlobalQrModal() = settingsViewModel.openGlobalQrModal()
    fun openTransactionQrModal(summary: CalculatedUdhaarSummary) = settingsViewModel.openTransactionQrModal(summary)
    fun openPayToPartyQrModal(partyName: String, upiId: String, amountInr: Double? = null) =
        settingsViewModel.openPayToPartyQrModal(partyName, upiId, amountInr)
    fun openPayPartyViaUpiModal(partyName: String, partyUpiId: String, amountInr: Double? = null) =
        settingsViewModel.openPayToPartyQrModal(partyName, partyUpiId, amountInr)
    fun closeQrModal() = settingsViewModel.closeQrModal()

    fun openSettingsModal() = settingsViewModel.openSettingsModal()
    fun closeSettingsModal() = settingsViewModel.closeSettingsModal()
    fun openShareAppModal() = settingsViewModel.openShareAppModal()
    fun closeShareAppModal() = settingsViewModel.closeShareAppModal()

    val transactionsWithUpdates = verificationViewModel.transactionsWithUpdates

    fun openWebShareModal(transactionId: Long) =
        verificationViewModel.openWebShareModal(transactionId)
    fun closeWebShareModal() =
        verificationViewModel.closeWebShareModal()
    fun generateWebLink(
        transactionId: Long,
        expiryDays: Int = 30,
        trustLevel: String = "PRIVATE_LINK",
        allowNote: Boolean = true,
        allowAttachments: Boolean = false,
        showUpi: Boolean = true,
        allowedActions: List<String> = listOf("view", "confirm", "dispute", "pay_claim", "propose_date", "set_upi", "show_pay_qr"),
        expectedGuestEmail: String = ""
    ) = verificationViewModel.generateWebLink(transactionId, expiryDays, trustLevel, allowNote, allowAttachments, showUpi, allowedActions, expectedGuestEmail)
    fun revokeWebLink(transactionId: Long) =
        verificationViewModel.revokeWebLink(transactionId)
    fun openUpdatesScreen() =
        verificationViewModel.openUpdatesScreen()
    fun closeUpdatesScreen() =
        verificationViewModel.closeUpdatesScreen()
    fun confirmPaymentClaim(transactionId: Long) =
        verificationViewModel.confirmPaymentClaim(transactionId)
    fun rejectPaymentClaim(transactionId: Long, reason: String = "Not received") =
        verificationViewModel.rejectPaymentClaim(transactionId, reason)
    fun acceptDateProposal(transactionId: Long) =
        verificationViewModel.acceptDateProposal(transactionId)
    fun declineDateProposal(transactionId: Long, reason: String = "Declined") =
        verificationViewModel.declineDateProposal(transactionId, reason)
    fun suggestCounterDate(transactionId: Long, newDateMillis: Long) =
        verificationViewModel.suggestCounterDate(transactionId, newDateMillis)
    fun acceptConfirmation(transactionId: Long) =
        verificationViewModel.acceptConfirmation(transactionId)
    fun rejectDispute(transactionId: Long, reason: String = "Dispute rejected") =
        verificationViewModel.rejectDispute(transactionId, reason)
    fun revokeAllWebLinks() =
        verificationViewModel.revokeAllGuestLinks()

    fun requestVerificationForTransaction(transaction: UdhaarTransaction) =
        verificationViewModel.requestVerificationForTransaction(transaction)
    fun closeVerificationShareModal() = verificationViewModel.closeVerificationShareModal()

    fun handleIncomingDeepLinkOrToken(urlOrToken: String, targetPartyId: Long? = null): Boolean =
        verificationViewModel.handleIncomingDeepLinkOrToken(urlOrToken, targetPartyId)

    fun confirmOrDisputeIncomingVerification(
        confirm: Boolean,
        disputeReason: String = "",
        counterpartyNameOverride: String = ""
    ) = verificationViewModel.confirmOrDisputeIncomingVerification(confirm, disputeReason, counterpartyNameOverride)

    fun dismissIncomingVerification() = verificationViewModel.dismissIncomingVerification()

    fun confirmOrDisputeExistingRecord(transaction: UdhaarTransaction, confirm: Boolean, disputeReason: String = "") =
        verificationViewModel.confirmOrDisputeExistingRecord(transaction, confirm, disputeReason)

    fun acknowledgePartialPayment(transaction: UdhaarTransaction, payment: PartialPayment) {
        verificationViewModel.acknowledgePartialPayment(
            transaction,
            payment,
            ""
        )
    }

    fun openShareMyPaymentDetailsModal(targetParty: PartyEntity? = null) =
        verificationViewModel.openShareMyPaymentDetailsModal(targetParty)
    fun closeShareMyPaymentDetailsModal() = verificationViewModel.closeShareMyPaymentDetailsModal()
    fun openRequestPartyPaymentDetailsModal(party: PartyEntity) =
        verificationViewModel.openRequestPartyPaymentDetailsModal(party)
    fun closeRequestPartyPaymentDetailsModal() = verificationViewModel.closeRequestPartyPaymentDetailsModal()
    fun acceptIncomingPaymentProfile() = verificationViewModel.acceptIncomingPaymentProfile()
    fun dismissIncomingPaymentProfile() = verificationViewModel.dismissIncomingPaymentProfile()

    fun setCloudAccountState(
        consentGranted: Boolean,
        userId: String,
        email: String,
        displayName: String = ""
    ) {
        if (consentGranted && userId.isNotBlank()) {
            cloudAuthSessionFlow.value = SparkAuthSession(
                uid = userId,
                email = email,
                displayName = displayName,
                isEmailVerified = true
            )
            appContext?.let { ctx ->
                com.jyotirmoyb.udhaar.sync.ForegroundGuestActionListener.start(ctx)
            }
        } else {
            cloudAuthSessionFlow.value = null
            com.jyotirmoyb.udhaar.sync.ForegroundGuestActionListener.stop()
        }
        viewModelScope.launch {
            repository.settingsRepository.setCloudAccountState(consentGranted, userId, email, displayName)
        }
    }

    fun handleCloudSignOut() {
        cloudAuthSessionFlow.value = null
        com.jyotirmoyb.udhaar.sync.ForegroundGuestActionListener.stop()
        viewModelScope.launch {
            repository.settingsRepository.setCloudAccountState(false, "", "", "")
        }
    }

    fun skipCloudVerificationForLocalOnly() {
        appStateHolder.setCloudGateSkipped(true, appContext)
    }

    fun saveParty(party: PartyEntity) = peopleViewModel.saveParty(party)
    fun deleteParty(party: PartyEntity) = peopleViewModel.deleteParty(party)

    fun saveTransaction(transaction: UdhaarTransaction, attachments: List<Attachment> = emptyList()) =
        recordViewModel.saveTransaction(transaction, attachments)
    fun saveUdhaarTransaction(transaction: UdhaarTransaction) = saveTransaction(transaction)
    fun saveGroupSplitTransactions(transactions: List<UdhaarTransaction>) =
        recordViewModel.saveGroupSplitTransactions(transactions)

    fun retryCloudBackup(onComplete: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val res = repository.syncProfileAndRecordsToCloud()
            onComplete?.invoke(res.isSuccess)
        }
    }

    fun deleteMyCloudData(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteMyCloudData()
            onComplete()
        }
    }

    fun deleteTransaction(transaction: UdhaarTransaction) = recordViewModel.deleteTransaction(transaction)

    fun recordPartialPayment(
        summary: CalculatedUdhaarSummary,
        amount: Double,
        paymentMode: PaymentMode = PaymentMode.CASH,
        note: String,
        recordedByCounterparty: Boolean = false,
        proofAttachment: Attachment? = null
    ) = recordViewModel.recordPartialPayment(summary, amount, paymentMode, note, recordedByCounterparty, proofAttachment)

    fun deletePartialPayment(summary: CalculatedUdhaarSummary, payment: PartialPayment) =
        recordViewModel.deletePartialPayment(summary, payment)

    fun openAttachmentViewer(attachment: Attachment) = recordViewModel.openAttachmentViewer(attachment)
    fun closeAttachmentViewer() = recordViewModel.closeAttachmentViewer()
    fun stageDraftAttachment(attachment: Attachment) = recordViewModel.stageDraftAttachment(attachment)
    fun removeDraftAttachment(attachment: Attachment) = recordViewModel.removeDraftAttachment(attachment)
    fun clearDraftAttachments() = recordViewModel.clearDraftAttachments()
    fun addAttachmentToTransaction(transactionId: Long, attachment: Attachment) =
        recordViewModel.addAttachmentToTransaction(transactionId, attachment)
    fun addAttachmentToPayment(transactionId: Long, paymentId: Long, attachment: Attachment) =
        recordViewModel.addAttachmentToPayment(transactionId, paymentId, attachment)
    fun deleteAttachment(attachment: Attachment) = recordViewModel.deleteAttachment(attachment)

    fun toggleSettled(summary: CalculatedUdhaarSummary) = recordViewModel.toggleSettled(summary)

    fun saveUserSettings(
        upiId: String,
        payeeName: String,
        defaultCurrency: CurrencyType,
        inrEnabled: Boolean? = null,
        nprEnabled: Boolean? = null,
        themeMode: AppThemeMode? = null,
        fontScale: AppFontScale? = null,
        biometricLockEnabled: Boolean? = null,
        securityPin: String? = null,
        phoneNumber: String? = null,
        profilePhotoUri: String? = null,
        cloudVerificationConsent: Boolean? = null,
        groupRecordsByPerson: Boolean? = null,
        closeModal: Boolean = true
    ) = settingsViewModel.saveUserSettings(
        upiId, payeeName, defaultCurrency, inrEnabled, nprEnabled, themeMode,
        fontScale, biometricLockEnabled, securityPin, phoneNumber, profilePhotoUri,
        cloudVerificationConsent, groupRecordsByPerson, closeModal
    )

    fun setGroupRecordsByPerson(enabled: Boolean) = settingsViewModel.setGroupRecordsByPerson(enabled)

    fun openTransactionChat(transactionId: Long) {
        val tx = uiState.value.allCalculatedItems.firstOrNull { it.transaction.id == transactionId }?.transaction
        chatViewModel.openTransactionChat(
            transactionId = transactionId,
            partyName = tx?.partyName.orEmpty(),
            partyId = tx?.partyId,
            remoteId = tx?.remoteId.orEmpty()
        )
    }

    fun openPartyGeneralChat(party: PartyEntity) = chatViewModel.openPartyGeneralChat(party)

    fun openChatFromNotification(
        threadKey: String,
        transactionId: Long?,
        partyName: String,
        remoteRecordId: String = ""
    ) = chatViewModel.openChatFromNotification(threadKey, transactionId, partyName, remoteRecordId)

    fun closeChatSheet() = chatViewModel.closeChatSheet()

    fun sendChatMessage(
        threadKey: String,
        scope: ChatThreadScope,
        transaction: UdhaarTransaction? = null,
        partyId: Long? = null,
        partyName: String,
        messageType: ChatMessageType = ChatMessageType.TEXT,
        textContent: String,
        attachmentUri: String = "",
        attachmentMimeType: String = "",
        fromCounterparty: Boolean = false
    ) = chatViewModel.sendChatMessage(
        threadKey, scope, transaction, partyId, partyName, messageType,
        textContent, attachmentUri, attachmentMimeType, fromCounterparty
    )

    fun requestDueDateExtension(
        transaction: UdhaarTransaction,
        proposedDueDateMillis: Long,
        note: String = "",
        requestedByCounterparty: Boolean = false
    ) = chatViewModel.requestDueDateExtension(transaction, proposedDueDateMillis, note, requestedByCounterparty)

    fun respondToExtensionRequest(
        transaction: UdhaarTransaction,
        message: ChatMessageEntity,
        accept: Boolean
    ) = chatViewModel.respondToExtensionRequest(transaction, message, accept)

    fun markThreadRead(threadKey: String) = chatViewModel.markThreadRead(threadKey)

    fun setTypingIndicator(
        threadKey: String,
        scope: ChatThreadScope,
        transactionId: Long? = null,
        remoteId: String = "",
        partyId: Long? = null,
        partyName: String,
        isCounterpartyTyping: Boolean
    ) = chatViewModel.setTypingIndicator(threadKey, scope, transactionId, remoteId, partyId, partyName, isCounterpartyTyping)

    fun toggleThreadMute(
        threadKey: String,
        scope: ChatThreadScope,
        transactionId: Long? = null,
        remoteId: String = "",
        partyId: Long? = null,
        partyName: String
    ) = chatViewModel.toggleThreadMute(threadKey, scope, transactionId, remoteId, partyId, partyName)

    fun toggleThreadBlock(
        threadKey: String,
        scope: ChatThreadScope,
        transactionId: Long? = null,
        remoteId: String = "",
        partyId: Long? = null,
        partyName: String
    ) = chatViewModel.toggleThreadBlock(threadKey, scope, transactionId, remoteId, partyId, partyName)

    fun reportThread(
        threadKey: String,
        scope: ChatThreadScope,
        transactionId: Long? = null,
        remoteId: String = "",
        partyId: Long? = null,
        partyName: String,
        reason: String
    ) = chatViewModel.reportThread(threadKey, scope, transactionId, remoteId, partyId, partyName, reason)

    fun toggleUserMute(
        counterpartyUid: String = "",
        partyId: Long? = null,
        partyName: String
    ) = chatViewModel.toggleUserMute(counterpartyUid, partyId, partyName)

    fun toggleUserBlock(
        counterpartyUid: String = "",
        partyId: Long? = null,
        partyName: String
    ) = chatViewModel.toggleUserBlock(counterpartyUid, partyId, partyName)

    fun reportUser(
        counterpartyUid: String = "",
        partyId: Long? = null,
        partyName: String,
        reason: String
    ) = chatViewModel.reportUser(counterpartyUid, partyId, partyName, reason)

    fun reportAbusiveUserInThread(
        threadKey: String,
        scope: ChatThreadScope,
        transactionId: Long? = null,
        remoteId: String = "",
        partyId: Long? = null,
        partyName: String,
        reason: String
    ) = chatViewModel.reportAbusiveUserInThread(threadKey, scope, transactionId, remoteId, partyId, partyName, reason)

    fun generateFullLedgerBackupJson(onReady: (String) -> Unit) =
        backupViewModel.generateFullLedgerBackupJson(onReady)

    fun generateLocalEncryptedUdhaarBackup(passphrase: String, onReady: (Result<ByteArray>) -> Unit) =
        backupViewModel.generateLocalEncryptedUdhaarBackup(passphrase, onReady)

    fun generateSinglePartyStatementJson(khata: PartyKhataSummary, onReady: (String) -> Unit) =
        backupViewModel.generateSinglePartyStatementJson(khata, onReady)

    fun importLedgerBackupJson(rawJson: String, onComplete: (Result<Int>) -> Unit) =
        backupViewModel.importLedgerBackupJson(rawJson, onComplete)

    fun setDriveAccountState(initialEmail: String = "") = backupViewModel.setDriveAccountState(initialEmail)
    fun handleDriveNeedsResolution(pendingIntent: PendingIntent?, message: String) =
        backupViewModel.handleDriveNeedsResolution(pendingIntent, message)
    fun clearDriveAccountState() = backupViewModel.clearDriveAccountState()

    fun openBackupPassphraseDialog() = backupViewModel.openBackupPassphraseDialog()
    fun closeBackupPassphraseDialog() = backupViewModel.closeBackupPassphraseDialog()
    fun openRestorePassphraseDialog(backup: DriveRemoteBackup) = backupViewModel.openRestorePassphraseDialog(backup)
    fun closeRestorePassphraseDialog() = backupViewModel.closeRestorePassphraseDialog()
    fun closeRestorePreviewDialog() = backupViewModel.closeRestorePreviewDialog()

    fun clearDriveOperationState() = backupViewModel.clearDriveOperationState()
    fun clearDriveOperationError() = backupViewModel.clearDriveOperationError()
    fun refreshDriveBackups() = backupViewModel.refreshDriveBackups()
    fun runDriveConnectionTest() = backupViewModel.runDriveConnectionTest()
    fun clearDriveConnectionTestReport() = backupViewModel.clearDriveConnectionTestReport()
    fun getAppSigningInfo(): AppSigningInfo = backupViewModel.getAppSigningInfo()

    fun deleteAllDriveBackups(onComplete: ((Result<Int>) -> Unit)? = null) =
        backupViewModel.deleteAllDriveBackups(onComplete)

    fun uploadDriveBackup(
        passphrase: String,
        savePassphraseForAutoBackup: Boolean = false,
        onComplete: ((Result<DriveRemoteBackup>) -> Unit)? = null
    ) = backupViewModel.uploadDriveBackup(passphrase, savePassphraseForAutoBackup, onComplete)

    fun downloadAndDecryptDriveBackup(
        backup: DriveRemoteBackup,
        passphrase: String,
        onPreviewReady: ((Result<ParsedLedgerBackup>) -> Unit)? = null
    ) = backupViewModel.downloadAndDecryptDriveBackup(backup, passphrase, onPreviewReady)

    fun executeDriveRestore(replaceExisting: Boolean, onComplete: ((Result<Int>) -> Unit)? = null) =
        backupViewModel.executeDriveRestore(replaceExisting, onComplete)

    fun deleteDriveBackup(backup: DriveRemoteBackup) = backupViewModel.deleteDriveBackup(backup)

    fun updateDriveAutoBackupSettings(
        frequency: AutoBackupFrequency,
        wifiOnly: Boolean,
        passphraseToSave: String? = null
    ) = backupViewModel.updateDriveAutoBackupSettings(frequency, wifiOnly, passphraseToSave)

    fun setAnalyticsCrashConsent(consent: Boolean) =
        settingsViewModel.setAnalyticsCrashConsent(consent)

    fun setScreenSecurityEnabled(enabled: Boolean) =
        settingsViewModel.setScreenSecurityEnabled(enabled)

    fun saveBackupRecoveryKey(recoveryKey: String) =
        settingsViewModel.saveBackupRecoveryKey(recoveryKey)

    fun generateAndSaveBackupRecoveryKey(onGenerated: ((String) -> Unit)? = null) =
        backupViewModel.generateAndSaveBackupRecoveryKey(onGenerated)

    fun testMyBackup(
        passphraseOrRecoveryKey: String? = null,
        onResult: ((Result<String>) -> Unit)? = null
    ) = backupViewModel.testMyBackup(passphraseOrRecoveryKey.orEmpty(), onResult)

    fun openInstallmentPlanBuilder(transactionId: Long) = recordViewModel.openPlanBuilder(transactionId)
    fun closeInstallmentPlanBuilder() = recordViewModel.closePlanBuilder()
    fun saveInstallmentPlan(
        tx: com.jyotirmoyb.udhaar.data.UdhaarTransaction,
        plan: com.jyotirmoyb.udhaar.data.InstallmentPlan,
        drafts: List<com.jyotirmoyb.udhaar.util.InstallmentDraft>
    ) = recordViewModel.saveInstallmentPlan(tx, plan, drafts)
    fun proposeNewInstallmentSchedule(
        planId: Long,
        txId: Long,
        proposals: List<com.jyotirmoyb.udhaar.util.InstallmentDraft>
    ) = recordViewModel.proposeNewInstallmentSchedule(planId, txId, proposals)
    fun acceptProposedInstallmentSchedule(
        planId: Long,
        tx: com.jyotirmoyb.udhaar.data.UdhaarTransaction
    ) = recordViewModel.acceptProposedInstallmentSchedule(planId, tx)
    fun declineProposedInstallmentSchedule(
        planId: Long,
        txId: Long
    ) = recordViewModel.declineProposedInstallmentSchedule(planId, txId)

    fun moveInstallmentPayment(
        planId: Long,
        fromSequence: Int,
        toSequence: Int
    ) = recordViewModel.moveInstallmentPayment(planId, fromSequence, toSequence)

    class Factory(
        private val repository: UdhaarRepository,
        private val appContext: Context? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return UdhaarViewModel(repository, appContext) as T
        }
    }
}
