package com.jyotirmoyb.udhaar

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.jyotirmoyb.udhaar.backup.DriveServiceHelper
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.UdhaarRepository
import com.jyotirmoyb.udhaar.notification.ChatNotificationHelper
import com.jyotirmoyb.udhaar.notification.ReminderReceiver
import com.jyotirmoyb.udhaar.ui.ActiveScreen
import com.jyotirmoyb.udhaar.ui.UdhaarViewModel
import com.jyotirmoyb.udhaar.ui.theme.AppThemeMode
import com.jyotirmoyb.udhaar.ui.theme.UdhaarTheme
import com.jyotirmoyb.udhaar.util.DeviceContactHelper
import com.jyotirmoyb.udhaar.util.ExternalBrowserHelper
import com.jyotirmoyb.udhaar.util.TelemetryManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

@AndroidEntryPoint
open class MainActivity : FragmentActivity() {

    @Inject
    lateinit var injectedRepository: UdhaarRepository

    private var pendingReminderTransactionId by mutableStateOf<Long?>(null)
    private var pendingDeepLinkUrl by mutableStateOf<String?>(null)
    private var pendingChatThreadKey by mutableStateOf<String?>(null)
    private var pendingChatTransactionId by mutableStateOf<Long?>(null)
    private var pendingChatPartyName by mutableStateOf<String?>(null)
    private var pendingRemoteRecordId by mutableStateOf<String?>(null)
    private var pendingShowUpdates by mutableStateOf(false)
    private var pendingOpenAddUdhaar by mutableStateOf(false)
    private var pendingOpenGroupSplit by mutableStateOf(false)
    private var pendingOpenPeopleTab by mutableStateOf(false)

    companion object {
        const val ACTION_SHORTCUT_ADD_UDHAAR = "com.jyotirmoyb.udhaar.action.SHORTCUT_ADD_UDHAAR"
        const val ACTION_SHORTCUT_GROUP_SPLIT = "com.jyotirmoyb.udhaar.action.SHORTCUT_GROUP_SPLIT"
        const val ACTION_SHORTCUT_PEOPLE = "com.jyotirmoyb.udhaar.action.SHORTCUT_PEOPLE"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        disableNavBarContrastScrim()
        // Telemetry starts strictly OFF until user consent is verified
        TelemetryManager.setConsent(applicationContext, enabled = false)
        ReminderReceiver.ensureNotificationChannel(this)
        ChatNotificationHelper.ensureNotificationChannel(this)
        com.jyotirmoyb.udhaar.notification.GuestActionNotificationHelper.ensureNotificationChannel(this)
        com.jyotirmoyb.udhaar.sync.CleanExpiredGuestLinksWorker.enqueueWeekly(this)
        com.jyotirmoyb.udhaar.sync.SyncTriggerManager.init(applicationContext)
        extractIntentPayloads(intent)

        val repo = if (::injectedRepository.isInitialized) {
            injectedRepository
        } else {
            UdhaarRepository(UdhaarDatabase.getInstance(applicationContext).udhaarDao(), applicationContext)
        }

        setContent {
            val viewModel: UdhaarViewModel = viewModel(
                factory = UdhaarViewModel.Factory(repo, applicationContext)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isSystemDark = isSystemInDarkTheme()
            val isDarkTheme = uiState.userSettings.themeMode == AppThemeMode.OBSIDIAN_DARK ||
                (uiState.userSettings.themeMode == AppThemeMode.SYSTEM_DEFAULT && isSystemDark)

            DisposableEffect(isDarkTheme) {
                applySystemBarsEdgeToEdge(isDarkTheme)
                onDispose {}
            }

            LaunchedEffect(uiState.userSettings.analyticsCrashConsent) {
                TelemetryManager.setConsent(
                    context = applicationContext,
                    enabled = uiState.userSettings.analyticsCrashConsent
                )
            }

            UdhaarTheme(
                themeMode = uiState.userSettings.themeMode,
                fontScaleMode = uiState.userSettings.fontScale
            ) {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    containerColor = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize()
                ) { rootPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(rootPadding)
                            .consumeWindowInsets(rootPadding)
                    ) {
                        val targetTxId = pendingReminderTransactionId
                        LaunchedEffect(targetTxId) {
                            if (targetTxId != null && targetTxId > 0L) {
                                viewModel.openWhatsAppReminderModal(targetTxId)
                                pendingReminderTransactionId = null
                            }
                        }

                        val incomingUrl = pendingDeepLinkUrl
                        LaunchedEffect(incomingUrl) {
                            if (!incomingUrl.isNullOrBlank()) {
                                viewModel.handleIncomingDeepLinkOrToken(incomingUrl)
                                pendingDeepLinkUrl = null
                            }
                        }

                        val browserFallbackUrl = uiState.externalBrowserFallbackUrl
                        LaunchedEffect(browserFallbackUrl) {
                            if (!browserFallbackUrl.isNullOrBlank()) {
                                val opened = ExternalBrowserHelper.openInExternalBrowser(applicationContext, browserFallbackUrl)
                                if (!opened) {
                                    Toast.makeText(
                                        applicationContext,
                                        getString(R.string.deeplink_error_no_browser),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                viewModel.consumeExternalBrowserFallbackUrl()
                            }
                        }

                        val incomingChatKey = pendingChatThreadKey
                        val incomingRemoteRecordId = pendingRemoteRecordId
                        LaunchedEffect(incomingChatKey, incomingRemoteRecordId) {
                            if (!incomingChatKey.isNullOrBlank() || !incomingRemoteRecordId.isNullOrBlank()) {
                                viewModel.openChatFromNotification(
                                    threadKey = incomingChatKey.orEmpty(),
                                    transactionId = pendingChatTransactionId,
                                    partyName = pendingChatPartyName.orEmpty(),
                                    remoteRecordId = incomingRemoteRecordId.orEmpty()
                                )
                                pendingChatThreadKey = null
                                pendingChatTransactionId = null
                                pendingChatPartyName = null
                                pendingRemoteRecordId = null
                            }
                        }

                        val shouldShowUpdates = pendingShowUpdates
                        LaunchedEffect(shouldShowUpdates) {
                            if (shouldShowUpdates) {
                                viewModel.openUpdatesScreen()
                                pendingShowUpdates = false
                            }
                        }

                        val shouldOpenAddUdhaar = pendingOpenAddUdhaar
                        LaunchedEffect(shouldOpenAddUdhaar) {
                            if (shouldOpenAddUdhaar) {
                                viewModel.openAddTransaction()
                                pendingOpenAddUdhaar = false
                            }
                        }

                        val shouldOpenPeopleTab = pendingOpenPeopleTab
                        LaunchedEffect(shouldOpenPeopleTab) {
                            if (shouldOpenPeopleTab) {
                                viewModel.switchMainTab(ActiveScreen.PEOPLE_DIRECTORY)
                                pendingOpenPeopleTab = false
                            }
                        }

                        UdhaarApp(
                            viewModel = viewModel,
                            pendingOpenGroupSplit = pendingOpenGroupSplit,
                            onConsumeOpenGroupSplit = { pendingOpenGroupSplit = false }
                        )
                    }
                }
            }
        }
    }

    private fun applySystemBarsEdgeToEdge(isDarkTheme: Boolean) {
        val barStyle = if (isDarkTheme) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle
        )
        disableNavBarContrastScrim()
    }

    private fun disableNavBarContrastScrim() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onStart() {
        super.onStart()
        com.jyotirmoyb.udhaar.sync.ForegroundGuestActionListener.start(this)
        com.jyotirmoyb.udhaar.sync.SyncTriggerManager.onAppForegrounded(this)
    }

    override fun onStop() {
        super.onStop()
        com.jyotirmoyb.udhaar.sync.ForegroundGuestActionListener.stop()
        com.jyotirmoyb.udhaar.sync.SyncTriggerManager.onAppBackgrounded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIntentPayloads(intent)
    }

    private fun extractIntentPayloads(intent: Intent?) {
        if (intent == null) return

        val txId = intent.getLongExtra(ReminderReceiver.EXTRA_TRANSACTION_ID, -1L)
        if (txId > 0L) {
            pendingReminderTransactionId = txId
        }

        val rawChatKey = intent.getStringExtra(ChatNotificationHelper.EXTRA_CHAT_THREAD_KEY)?.trim()
        val rawRemoteRecId = intent.getStringExtra(ChatNotificationHelper.EXTRA_REMOTE_RECORD_ID)?.trim()
        val showUpdates = intent.getBooleanExtra(com.jyotirmoyb.udhaar.notification.GuestActionNotificationHelper.EXTRA_SHOW_UPDATES, false)
        if (showUpdates) {
            pendingShowUpdates = true
        }

        val openAddUdhaar = intent.getBooleanExtra(com.jyotirmoyb.udhaar.widget.UdhaarWidgetProvider.EXTRA_OPEN_ADD_UDHAAR, false)
        if (openAddUdhaar) {
            pendingOpenAddUdhaar = true
        }

        when (intent.action) {
            ACTION_SHORTCUT_ADD_UDHAAR -> pendingOpenAddUdhaar = true
            ACTION_SHORTCUT_GROUP_SPLIT -> pendingOpenGroupSplit = true
            ACTION_SHORTCUT_PEOPLE -> pendingOpenPeopleTab = true
        }

        // Validate chat thread keys and record IDs against max length and safe character set
        val safeChatKey = rawChatKey?.takeIf { it.length in 1..128 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' || c == ':' } }
        val safeRemoteRecId = rawRemoteRecId?.takeIf { it.length in 1..128 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }

        if (!safeChatKey.isNullOrBlank() || !safeRemoteRecId.isNullOrBlank()) {
            pendingChatThreadKey = safeChatKey
            pendingRemoteRecordId = safeRemoteRecId
            val chatTxId = intent.getLongExtra(ChatNotificationHelper.EXTRA_CHAT_TRANSACTION_ID, -1L)
            pendingChatTransactionId = if (chatTxId > 0L) chatTxId else null
            val rawPartyName = intent.getStringExtra(ChatNotificationHelper.EXTRA_CHAT_PARTY_NAME)?.trim()
            pendingChatPartyName = rawPartyName?.takeIf { it.length in 1..100 }
        }

        // Deep link validation: strictly validate scheme, host, and path prefix
        val uri = intent.data
        if (uri != null) {
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            val path = uri.path.orEmpty()

            val isAllowedScheme = scheme == "https" || (BuildConfig.DEBUG && scheme == "http")
            val isAllowedHost = host == "udhaar.jyotirmoyb.com" ||
                (BuildConfig.DEBUG && (host == "localhost" || host == "10.0.2.2" || host == "127.0.0.1"))
            val isAllowedPath = path == "/u" || path.startsWith("/u/") || path == "/v" || path.startsWith("/v/")

            if (isAllowedScheme && isAllowedHost && isAllowedPath) {
                val fullUrl = if (!uri.fragment.isNullOrBlank() && !uri.toString().contains("#")) {
                    "${uri.toString()}#${uri.fragment}"
                } else {
                    uri.toString()
                }
                pendingDeepLinkUrl = fullUrl
            } else {
                com.jyotirmoyb.udhaar.util.SafeLogger.w("MainActivity", "Rejected untrusted or malformed deep link: scheme=$scheme, host=$host, pathPrefix=${path.take(8)}")
            }
        }
    }
}

@Composable
fun UdhaarApp(
    viewModel: UdhaarViewModel,
    pendingOpenGroupSplit: Boolean = false,
    onConsumeOpenGroupSplit: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var pendingJsonToSave by remember { mutableStateOf<String?>(null) }
    var showContactsRationaleDialog by remember { mutableStateOf(false) }
    var isPlanProposalMode by remember { mutableStateOf(false) }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.openInAppContactPicker()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.contact_permission_denied_manual),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val requestContactsFlow: () -> Unit = {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            viewModel.openInAppContactPicker()
        } else {
            showContactsRationaleDialog = true
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val jsonContent = pendingJsonToSave
        if (uri != null && jsonContent != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(jsonContent.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(context, context.getString(R.string.toast_backup_exported_success), Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.toast_backup_write_failed), Toast.LENGTH_SHORT).show()
            }
        }
        pendingJsonToSave = null
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val rawContent = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (!rawContent.isNullOrBlank()) {
                    if (rawContent.trimStart().startsWith("BEGIN:VCARD", ignoreCase = true)) {
                        val vcfContacts = DeviceContactHelper.parseVCardContacts(
                            vcfContent = rawContent,
                            currency = uiState.summaryCurrency
                        )
                        if (vcfContacts.isNotEmpty()) {
                            viewModel.importSelectedContacts(vcfContacts)
                            Toast.makeText(
                                context,
                                context.getString(R.string.contact_imported_count_fmt, vcfContacts.size),
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.contact_error_read_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        viewModel.importLedgerBackupJson(rawContent) { result ->
                            result.onSuccess { count ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_backup_imported_count_fmt, count),
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_backup_invalid_json),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.toast_backup_read_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val signInWithGoogleForVerification: () -> Unit = {
        coroutineScope.launch {
            runCatching {
                val credentialManager = CredentialManager.create(context)
                val googleIdOption = GetSignInWithGoogleOption.Builder(
                    context.getString(R.string.default_web_client_id)
                ).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()
                val result = credentialManager.getCredential(
                    request = request,
                    context = context
                )
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val isFirebaseConfigured = runCatching {
                        com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
                    }.getOrDefault(false)

                    if (!isFirebaseConfigured) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_firebase_not_configured),
                            Toast.LENGTH_LONG
                        ).show()
                        return@launch
                    }
                    val firebaseCred = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
                    val authResult = FirebaseAuth.getInstance().signInWithCredential(firebaseCred).await()
                    val user = authResult.user
                    if (user != null) {
                        viewModel.setCloudAccountState(
                            consentGranted = true,
                            userId = user.uid,
                            email = user.email.orEmpty(),
                            displayName = user.displayName.orEmpty()
                        )
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_signed_in_verification_fmt, user.email ?: user.uid),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }.onFailure {
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_offline_verification_active),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val activity = context as? Activity
    val driveAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode == Activity.RESULT_OK && activity != null) {
            runCatching {
                val authorizationResult = Identity.getAuthorizationClient(activity)
                    .getAuthorizationResultFromIntent(activityResult.data)
                val accessToken = authorizationResult.accessToken
                if (!accessToken.isNullOrBlank()) {
                    val accountEmail = runCatching { authorizationResult.toGoogleSignInAccount()?.email }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: FirebaseAuth.getInstance().currentUser?.email.orEmpty()
                        .ifBlank { uiState.userSettings.cloudUserEmail }
                    viewModel.setDriveAccountState(accountEmail)
                    Toast.makeText(context, context.getString(R.string.toast_drive_connected), Toast.LENGTH_SHORT).show()
                }
            }.onFailure { e ->
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_drive_auth_failed_fmt, e.localizedMessage ?: context.getString(R.string.common_unknown_error)),
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            viewModel.handleDriveNeedsResolution(
                pendingIntent = null,
                message = context.getString(R.string.toast_drive_auth_canceled)
            )
        }
    }

    val signInOrReconnectGoogleDrive: () -> Unit = {
        val pendingResolution = uiState.driveResolutionPendingIntent
        if (pendingResolution != null) {
            runCatching {
                driveAuthLauncher.launch(
                    IntentSenderRequest.Builder(pendingResolution.intentSender).build()
                )
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_drive_consent_launch_failed_fmt, err.localizedMessage ?: context.getString(R.string.common_unknown_error)),
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else if (activity != null) {
            runCatching {
                val driveScope = Scope(DriveServiceHelper.DRIVE_APPDATA_SCOPE)
                val authRequest = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(driveScope))
                    .build()
                Identity.getAuthorizationClient(activity).authorize(authRequest)
                    .addOnSuccessListener { authorizationResult ->
                        if (authorizationResult.hasResolution()) {
                            val pendingIntent = authorizationResult.pendingIntent
                            if (pendingIntent != null) {
                                driveAuthLauncher.launch(
                                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                )
                            }
                        } else {
                            val accessToken = authorizationResult.accessToken
                            if (!accessToken.isNullOrBlank()) {
                                val accountEmail = runCatching { authorizationResult.toGoogleSignInAccount()?.email }
                                    .getOrNull()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: FirebaseAuth.getInstance().currentUser?.email.orEmpty()
                                    .ifBlank { uiState.userSettings.cloudUserEmail }
                                viewModel.setDriveAccountState(accountEmail)
                                Toast.makeText(context, context.getString(R.string.toast_drive_connected), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .addOnFailureListener { e ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_drive_sign_in_failed_fmt, e.localizedMessage ?: context.getString(R.string.common_unknown_error)),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_drive_sign_in_failed_fmt, err.localizedMessage ?: context.getString(R.string.common_unknown_error)),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val signOutFromDrive: () -> Unit = {
        viewModel.clearDriveAccountState()
        Toast.makeText(context, context.getString(R.string.toast_drive_signed_out), Toast.LENGTH_SHORT).show()
    }

    UdhaarScreenRouter(
        viewModel = viewModel,
        uiState = uiState,
        isPlanProposalMode = isPlanProposalMode,
        onPlanProposalModeChange = { isPlanProposalMode = it },
        requestContactsFlow = requestContactsFlow,
        signInWithGoogleForVerification = signInWithGoogleForVerification,
        signInOrReconnectGoogleDrive = signInOrReconnectGoogleDrive,
        signOutFromDrive = signOutFromDrive,
        onLaunchSaveJsonDocument = { fileName, jsonContent ->
            pendingJsonToSave = jsonContent
            createDocumentLauncher.launch(fileName)
        },
        onLaunchOpenDocument = {
            openDocumentLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        },
        pendingOpenGroupSplit = pendingOpenGroupSplit,
        onConsumeOpenGroupSplit = onConsumeOpenGroupSplit
    )

    if (uiState.blockingSqlCipherError == null && uiState.isAuthenticated) {
        UdhaarOverlaysHost(
            viewModel = viewModel,
            uiState = uiState,
            showContactsRationaleDialog = showContactsRationaleDialog,
            onDismissContactsRationaleDialog = { showContactsRationaleDialog = false },
            contactsPermissionLauncher = contactsPermissionLauncher,
            isPlanProposalMode = isPlanProposalMode,
            onPlanProposalModeChange = { isPlanProposalMode = it }
        )
    }
}
