package com.jyotirmoyb.udhaar.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jyotirmoyb.udhaar.backup.DriveBackupErrorCode
import com.jyotirmoyb.udhaar.data.AutoBackupFrequency
import com.jyotirmoyb.udhaar.data.CloudBackupState
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.UserSettings
import com.jyotirmoyb.udhaar.data.cloud.CloudUserProfile
import com.jyotirmoyb.udhaar.data.cloud.VerificationCloudRepository
import com.jyotirmoyb.udhaar.security.EncryptedStorageManager
import com.jyotirmoyb.udhaar.security.PinSecurityManager
import com.jyotirmoyb.udhaar.security.PinVerificationResult
import com.jyotirmoyb.udhaar.ui.theme.AppFontScale
import com.jyotirmoyb.udhaar.ui.theme.AppThemeMode
import com.jyotirmoyb.udhaar.util.SafeLogger
import com.jyotirmoyb.udhaar.util.SettingsPreferenceHelper.PrefKeys
import com.jyotirmoyb.udhaar.util.SettingsPreferenceHelper.mapPreferencesToUserSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

private val Context.udhaarDataStore: DataStore<Preferences> by preferencesDataStore(name = "udhaar_settings")

open class SettingsRepository(
    @ApplicationContext private val context: Context? = null,
    private val cloudRepository: VerificationCloudRepository? = null
) {
    val pinSecurityManager: PinSecurityManager? = context?.let { PinSecurityManager(it) }
    private val inMemorySettingsFallback = MutableStateFlow(UserSettings())

    val userSettings: Flow<UserSettings> = context?.udhaarDataStore?.data
        ?.catch { e ->
            SafeLogger.w("SettingsRepository", "Failed reading DataStore preferences", e)
            emit(emptyPreferences())
        }
        ?.map { prefs ->
            mapPreferencesToUserSettings(prefs, pinSecurityManager)
        } ?: inMemorySettingsFallback

    suspend fun updateSettings(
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
        groupRecordsByPerson: Boolean? = null
    ) {
        if (!securityPin.isNullOrBlank()) {
            pinSecurityManager?.setPin(securityPin.trim())
        }
        val hasPinNow = pinSecurityManager?.hasPinConfigured() ?: false

        context?.udhaarDataStore?.edit { prefs ->
            prefs.remove(PrefKeys.LEGACY_SECURITY_PIN)
            prefs[PrefKeys.UPI_ID] = upiId.trim()
            prefs[PrefKeys.PAYEE_NAME] = payeeName.trim()
            if (phoneNumber != null) {
                prefs[PrefKeys.PHONE_NUMBER] = phoneNumber.trim()
            }
            if (profilePhotoUri != null) {
                prefs[PrefKeys.PROFILE_PHOTO_URI] = profilePhotoUri.trim()
            }
            if (cloudVerificationConsent != null) {
                prefs[PrefKeys.CLOUD_CONSENT] = cloudVerificationConsent
            }
            val nextInr = inrEnabled ?: (prefs[PrefKeys.INR_ENABLED] ?: true)
            val nextNpr = nprEnabled ?: (prefs[PrefKeys.NPR_ENABLED] ?: false)
            val finalInr = if (!nextInr && !nextNpr) true else nextInr
            prefs[PrefKeys.INR_ENABLED] = finalInr
            prefs[PrefKeys.NPR_ENABLED] = nextNpr

            val effectiveDefault = when {
                defaultCurrency == CurrencyType.NPR && !nextNpr -> CurrencyType.INR
                defaultCurrency == CurrencyType.INR && !finalInr && nextNpr -> CurrencyType.NPR
                else -> defaultCurrency
            }
            prefs[PrefKeys.DEFAULT_CURRENCY] = effectiveDefault.name

            if (themeMode != null) {
                prefs[PrefKeys.THEME_MODE] = themeMode.name
            }
            if (fontScale != null) {
                prefs[PrefKeys.FONT_SCALE] = fontScale.name
            }
            if (biometricLockEnabled != null) {
                prefs[PrefKeys.BIOMETRIC_LOCK_ENABLED] = biometricLockEnabled && hasPinNow
            }
            if (!securityPin.isNullOrBlank()) {
                prefs[PrefKeys.PIN_CONFIGURED_REVISION] = System.currentTimeMillis().toString()
            }
            if (groupRecordsByPerson != null) {
                prefs[PrefKeys.GROUP_RECORDS_BY_PERSON] = groupRecordsByPerson
            }
        }

        context?.let { ctx ->
            runCatching {
                EncryptedStorageManager.getEncryptedPreferences(ctx)
                    .edit()
                    .putString("upi_id", upiId.trim())
                    .putString("payee_name", payeeName.trim())
                    .apply {
                        if (phoneNumber != null) putString("user_phone_number", phoneNumber.trim())
                    }
                    .apply()
            }
        }

        val currentSettings = userSettings.first()
        val authUser = runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser }.getOrNull()
        val cloudEnabled = currentSettings.cloudVerificationConsent && currentSettings.cloudUserId.isNotBlank()
        val matchesAuthUser = authUser != null && !authUser.isAnonymous && authUser.uid == currentSettings.cloudUserId
        if (cloudEnabled && matchesAuthUser) {
            runCatching {
                val fcmToken = resolveCurrentFcmToken()
                cloudRepository?.upsertUserProfile(
                    CloudUserProfile(
                        userId = currentSettings.cloudUserId,
                        displayName = currentSettings.payeeName.ifBlank { "Udhaar User" },
                        phoneNumber = currentSettings.phoneNumber,
                        upiId = currentSettings.upiId,
                        photoUri = currentSettings.profilePhotoUri,
                        fcmToken = fcmToken
                    )
                )
            }
        }
        context?.let { ctx ->
            com.jyotirmoyb.udhaar.sync.SyncTriggerManager.syncUserProfileNow(ctx)
        }
    }

    suspend fun resolveCurrentFcmToken(): String {
        val ctx = context ?: return ""
        val cached = runCatching {
            EncryptedStorageManager.getEncryptedPreferences(ctx)
                .getString(
                    com.jyotirmoyb.udhaar.notification.UdhaarFirebaseMessagingService.KEY_FCM_TOKEN,
                    ""
                )
                .orEmpty()
        }.getOrDefault("")
        if (cached.isNotBlank()) return cached
        return runCatching {
            val fresh = com.google.firebase.messaging.FirebaseMessaging.getInstance().token
            fresh.await().orEmpty().also { token ->
                if (token.isNotBlank()) {
                    EncryptedStorageManager.getEncryptedPreferences(ctx)
                        .edit()
                        .putString(
                            com.jyotirmoyb.udhaar.notification.UdhaarFirebaseMessagingService.KEY_FCM_TOKEN,
                            token
                        )
                        .apply()
                }
            }
        }.getOrDefault("")
    }

    suspend fun updateReminderSettings(
        quietHoursEnabled: Boolean,
        quietHoursStartHour: Int,
        quietHoursEndHour: Int,
        reminderLevel1DaysBefore: Int,
        reminderLevel2MaxOverdueDays: Int,
        reminderLevel3MaxOverdueDays: Int
    ) {
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.QUIET_HOURS_ENABLED] = quietHoursEnabled
            prefs[PrefKeys.QUIET_HOURS_START_HOUR] = quietHoursStartHour
            prefs[PrefKeys.QUIET_HOURS_END_HOUR] = quietHoursEndHour
            prefs[PrefKeys.REMINDER_L1_DAYS_BEFORE] = reminderLevel1DaysBefore
            prefs[PrefKeys.REMINDER_L2_MAX_OVERDUE] = reminderLevel2MaxOverdueDays
            prefs[PrefKeys.REMINDER_L3_MAX_OVERDUE] = reminderLevel3MaxOverdueDays
        }
    }

    suspend fun completeOnboarding(
        securityPin: String? = null,
        upiId: String? = null,
        payeeName: String? = null,
        phoneNumber: String? = null
    ) {
        if (!securityPin.isNullOrBlank()) {
            pinSecurityManager?.setPin(securityPin.trim())
        }
        val hasPinNow = pinSecurityManager?.hasPinConfigured() ?: false
        val cleanUpi = upiId?.trim().orEmpty()
        val cleanName = payeeName?.trim().orEmpty()
        val cleanPhone = phoneNumber?.trim().orEmpty()

        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            hasCompletedOnboarding = true,
            upiId = cleanUpi.ifBlank { inMemorySettingsFallback.value.upiId },
            payeeName = cleanName.ifBlank { inMemorySettingsFallback.value.payeeName },
            phoneNumber = cleanPhone.ifBlank { inMemorySettingsFallback.value.phoneNumber },
            biometricLockEnabled = if (hasPinNow) true else inMemorySettingsFallback.value.biometricLockEnabled
        )

        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.HAS_COMPLETED_ONBOARDING] = true
            if (cleanUpi.isNotBlank()) {
                prefs[PrefKeys.UPI_ID] = cleanUpi
            }
            if (cleanName.isNotBlank()) {
                prefs[PrefKeys.PAYEE_NAME] = cleanName
            }
            if (cleanPhone.isNotBlank()) {
                prefs[PrefKeys.PHONE_NUMBER] = cleanPhone
            }
            if (hasPinNow) {
                prefs[PrefKeys.BIOMETRIC_LOCK_ENABLED] = true
                prefs[PrefKeys.PIN_CONFIGURED_REVISION] = System.currentTimeMillis().toString()
            }
        }

        context?.let { ctx ->
            runCatching {
                EncryptedStorageManager.getEncryptedPreferences(ctx)
                    .edit()
                    .apply {
                        if (cleanUpi.isNotBlank()) putString("upi_id", cleanUpi)
                        if (cleanName.isNotBlank()) putString("payee_name", cleanName)
                        if (cleanPhone.isNotBlank()) putString("user_phone_number", cleanPhone)
                    }
                    .apply()
            }
            com.jyotirmoyb.udhaar.sync.SyncTriggerManager.syncUserProfileNow(ctx)
        }
    }

    suspend fun applyRemoteUserProfile(
        displayName: String,
        phoneNumber: String,
        upiId: String,
        defaultCurrency: String
    ) {
        val cleanName = displayName.trim()
        val cleanPhone = phoneNumber.trim()
        val cleanUpi = upiId.trim()
        val parsedCurrency = CurrencyType.fromCode(defaultCurrency)

        val currentFallback = inMemorySettingsFallback.value
        val nextFallbackName = if (com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.isPlaceholderSelfName(currentFallback.payeeName) && cleanName.isNotBlank()) {
            cleanName
        } else {
            currentFallback.payeeName
        }
        val nextFallbackPhone = currentFallback.phoneNumber.ifBlank { cleanPhone }
        val nextFallbackUpi = currentFallback.upiId.ifBlank { cleanUpi }
        inMemorySettingsFallback.value = currentFallback.copy(
            payeeName = nextFallbackName,
            phoneNumber = nextFallbackPhone,
            upiId = nextFallbackUpi
        )

        var mergedName = nextFallbackName
        var mergedPhone = nextFallbackPhone
        var mergedUpi = nextFallbackUpi

        context?.udhaarDataStore?.edit { prefs ->
            val existingName = prefs[PrefKeys.PAYEE_NAME].orEmpty()
            val existingPhone = prefs[PrefKeys.PHONE_NUMBER].orEmpty()
            val existingUpi = prefs[PrefKeys.UPI_ID].orEmpty()

            if (com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.isPlaceholderSelfName(existingName) && cleanName.isNotBlank()) {
                prefs[PrefKeys.PAYEE_NAME] = cleanName
                mergedName = cleanName
            } else {
                mergedName = existingName
            }
            if (existingPhone.isBlank() && cleanPhone.isNotBlank()) {
                prefs[PrefKeys.PHONE_NUMBER] = cleanPhone
                mergedPhone = cleanPhone
            } else {
                mergedPhone = existingPhone
            }
            if (existingUpi.isBlank() && cleanUpi.isNotBlank()) {
                prefs[PrefKeys.UPI_ID] = cleanUpi
                mergedUpi = cleanUpi
            } else {
                mergedUpi = existingUpi
            }
            if (prefs[PrefKeys.DEFAULT_CURRENCY].isNullOrBlank()) {
                prefs[PrefKeys.DEFAULT_CURRENCY] = parsedCurrency.name
                if (parsedCurrency == CurrencyType.NPR) {
                    prefs[PrefKeys.NPR_ENABLED] = true
                }
            }
        }

        context?.let { ctx ->
            runCatching {
                EncryptedStorageManager.getEncryptedPreferences(ctx)
                    .edit()
                    .apply {
                        if (mergedName.isNotBlank()) putString("payee_name", mergedName)
                        if (mergedPhone.isNotBlank()) putString("user_phone_number", mergedPhone)
                        if (mergedUpi.isNotBlank()) putString("upi_id", mergedUpi)
                    }
                    .apply()
            }
        }
    }

    suspend fun setCloudAccountState(
        consentGranted: Boolean,
        userId: String,
        email: String,
        displayName: String = ""
    ) {
        val cleanUid = userId.trim()
        val cleanEmail = email.trim()
        val cleanDisplayName = displayName.trim()
        val currentFallback = inMemorySettingsFallback.value
        val resolvedName = com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.resolveUserProfileName(
            payeeName = currentFallback.payeeName,
            googleDisplayName = cleanDisplayName,
            email = cleanEmail,
            fallback = ""
        )
        inMemorySettingsFallback.value = currentFallback.copy(
            cloudVerificationConsent = consentGranted,
            cloudUserId = cleanUid,
            cloudUserEmail = cleanEmail,
            payeeName = if (com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.isPlaceholderSelfName(currentFallback.payeeName) && resolvedName.isNotBlank()) {
                resolvedName
            } else {
                currentFallback.payeeName
            },
            cloudBackupState = if (consentGranted && cleanUid.isNotBlank()) CloudBackupState.BACKING_UP else CloudBackupState.IDLE,
            cloudBackupError = ""
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.CLOUD_CONSENT] = consentGranted
            prefs[PrefKeys.CLOUD_USER_ID] = cleanUid
            prefs[PrefKeys.CLOUD_USER_EMAIL] = cleanEmail
            val existingPayee = prefs[PrefKeys.PAYEE_NAME].orEmpty()
            val candidateName = com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.resolveUserProfileName(
                payeeName = existingPayee,
                googleDisplayName = cleanDisplayName,
                email = cleanEmail,
                fallback = ""
            )
            if (com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.isPlaceholderSelfName(existingPayee) && candidateName.isNotBlank()) {
                prefs[PrefKeys.PAYEE_NAME] = candidateName
            }
            if (consentGranted && cleanUid.isNotBlank()) {
                prefs[PrefKeys.CLOUD_BACKUP_STATE] = CloudBackupState.BACKING_UP.name
                prefs[PrefKeys.CLOUD_BACKUP_ERROR] = ""
            } else if (!consentGranted || cleanUid.isBlank()) {
                prefs[PrefKeys.CLOUD_BACKUP_STATE] = CloudBackupState.IDLE.name
                prefs[PrefKeys.CLOUD_BACKUP_ERROR] = ""
            }
        }
    }

    fun resolveSelfDisplayName(settings: UserSettings): String {
        val authUser = runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser }.getOrNull()
        return com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.resolveUserProfileName(
            payeeName = settings.payeeName,
            googleDisplayName = authUser?.displayName.orEmpty(),
            email = settings.cloudUserEmail.ifBlank { authUser?.email.orEmpty() }
        )
    }

    fun verifyPin(candidatePin: String): PinVerificationResult {
        val manager = pinSecurityManager
            ?: return PinVerificationResult(
                isSuccess = true,
                failedAttempts = 0,
                lockoutRemainingMillis = 0L
            )
        return manager.verifyPin(candidatePin)
    }

    fun resetPinFailedAttempts() {
        pinSecurityManager?.resetFailedAttempts()
    }

    fun getPinLockoutRemainingMillis(): Long =
        pinSecurityManager?.getRemainingLockoutMillis() ?: 0L

    fun getPinFailedAttempts(): Int =
        pinSecurityManager?.getFailedAttempts() ?: 0

    suspend fun setCurrencyEnabled(currency: CurrencyType, enabled: Boolean) {
        context?.udhaarDataStore?.edit { prefs ->
            val currentInr = prefs[PrefKeys.INR_ENABLED] ?: true
            val currentNpr = prefs[PrefKeys.NPR_ENABLED] ?: false
            var nextInr = if (currency == CurrencyType.INR) enabled else currentInr
            var nextNpr = if (currency == CurrencyType.NPR) enabled else currentNpr
            if (!nextInr && !nextNpr) {
                if (currency == CurrencyType.INR) nextNpr = true else nextInr = true
            }
            prefs[PrefKeys.INR_ENABLED] = nextInr
            prefs[PrefKeys.NPR_ENABLED] = nextNpr
        }
    }

    suspend fun setThemeMode(themeMode: AppThemeMode) {
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.THEME_MODE] = themeMode.name
        }
    }

    suspend fun setFontScale(fontScale: AppFontScale) {
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.FONT_SCALE] = fontScale.name
        }
    }

    suspend fun updateDriveAccount(email: String) {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveUserEmail = email.trim(),
            driveNeedsReconnect = false,
            driveLastErrorCode = DriveBackupErrorCode.NONE,
            driveLastErrorMessage = ""
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.DRIVE_USER_EMAIL] = email.trim()
            prefs.remove(PrefKeys.LEGACY_DRIVE_ACCESS_TOKEN)
            prefs[PrefKeys.DRIVE_NEEDS_RECONNECT] = false
            if (prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] == DriveBackupErrorCode.NOT_CONNECTED.name ||
                prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] == DriveBackupErrorCode.AUTH_EXPIRED.name
            ) {
                prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] = DriveBackupErrorCode.NONE.name
                prefs.remove(PrefKeys.DRIVE_LAST_ERROR_MESSAGE)
            }
        }
    }

    suspend fun clearDriveAccount() {
        pinSecurityManager?.clearAutoBackupPassphrase()
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveUserEmail = "",
            driveAutoBackupPassphraseSaved = false,
            driveLastErrorCode = DriveBackupErrorCode.NONE,
            driveLastErrorMessage = "",
            driveConsecutiveFailures = 0,
            driveNeedsReconnect = false
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs.remove(PrefKeys.DRIVE_USER_EMAIL)
            prefs.remove(PrefKeys.LEGACY_DRIVE_ACCESS_TOKEN)
            prefs.remove(PrefKeys.DRIVE_AUTO_BACKUP_KEY_SAVED)
            prefs.remove(PrefKeys.DRIVE_LAST_ERROR_CODE)
            prefs.remove(PrefKeys.DRIVE_LAST_ERROR_MESSAGE)
            prefs.remove(PrefKeys.DRIVE_CONSECUTIVE_FAILURES)
            prefs.remove(PrefKeys.DRIVE_NEEDS_RECONNECT)
        }
    }

    suspend fun updateDriveLastBackup(timeMillis: Long, sizeBytes: Long) {
        recordDriveBackupSuccess(timeMillis, sizeBytes)
    }

    suspend fun clearDriveBackupMetadata() {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveLastBackupTimeMillis = 0L,
            driveLastBackupSizeBytes = 0L,
            driveLastErrorCode = DriveBackupErrorCode.NONE,
            driveLastErrorMessage = "",
            driveConsecutiveFailures = 0
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs.remove(PrefKeys.DRIVE_LAST_BACKUP_TIME)
            prefs.remove(PrefKeys.DRIVE_LAST_BACKUP_SIZE)
            prefs.remove(PrefKeys.DRIVE_LAST_ERROR_CODE)
            prefs.remove(PrefKeys.DRIVE_LAST_ERROR_MESSAGE)
            prefs.remove(PrefKeys.DRIVE_CONSECUTIVE_FAILURES)
        }
    }

    suspend fun recordDriveBackupSuccess(timeMillis: Long, sizeBytes: Long) {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveLastBackupTimeMillis = timeMillis,
            driveLastBackupSizeBytes = sizeBytes,
            driveLastAttemptTimeMillis = timeMillis,
            driveLastErrorCode = DriveBackupErrorCode.NONE,
            driveLastErrorMessage = "",
            driveConsecutiveFailures = 0,
            driveNeedsReconnect = false
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.DRIVE_LAST_BACKUP_TIME] = timeMillis
            prefs[PrefKeys.DRIVE_LAST_BACKUP_SIZE] = sizeBytes
            prefs[PrefKeys.DRIVE_LAST_ATTEMPT_TIME] = timeMillis
            prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] = DriveBackupErrorCode.NONE.name
            prefs[PrefKeys.DRIVE_LAST_ERROR_MESSAGE] = ""
            prefs[PrefKeys.DRIVE_CONSECUTIVE_FAILURES] = 0
            prefs[PrefKeys.DRIVE_NEEDS_RECONNECT] = false
        }
    }

    suspend fun recordDriveBackupFailure(
        errorCode: DriveBackupErrorCode,
        errorMessage: String = "",
        timeMillis: Long = System.currentTimeMillis()
    ): Int {
        val nextFailures = inMemorySettingsFallback.value.driveConsecutiveFailures + 1
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveLastAttemptTimeMillis = timeMillis,
            driveLastErrorCode = errorCode,
            driveLastErrorMessage = errorMessage,
            driveConsecutiveFailures = nextFailures,
            driveNeedsReconnect = errorCode == DriveBackupErrorCode.AUTH_EXPIRED
        )
        var persistedCount = nextFailures
        context?.udhaarDataStore?.edit { prefs ->
            val currentCount = prefs[PrefKeys.DRIVE_CONSECUTIVE_FAILURES] ?: 0
            persistedCount = currentCount + 1
            prefs[PrefKeys.DRIVE_LAST_ATTEMPT_TIME] = timeMillis
            prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] = errorCode.name
            prefs[PrefKeys.DRIVE_LAST_ERROR_MESSAGE] = errorMessage
            prefs[PrefKeys.DRIVE_CONSECUTIVE_FAILURES] = persistedCount
            prefs[PrefKeys.DRIVE_NEEDS_RECONNECT] = (errorCode == DriveBackupErrorCode.AUTH_EXPIRED)
        }
        return persistedCount
    }

    suspend fun setDriveNeedsReconnect(needsReconnect: Boolean, message: String = "") {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveNeedsReconnect = needsReconnect,
            driveLastErrorCode = if (needsReconnect) DriveBackupErrorCode.AUTH_EXPIRED else inMemorySettingsFallback.value.driveLastErrorCode,
            driveLastErrorMessage = if (needsReconnect && message.isNotBlank()) message else inMemorySettingsFallback.value.driveLastErrorMessage
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.DRIVE_NEEDS_RECONNECT] = needsReconnect
            if (needsReconnect) {
                prefs[PrefKeys.DRIVE_LAST_ERROR_CODE] = DriveBackupErrorCode.AUTH_EXPIRED.name
                if (message.isNotBlank()) {
                    prefs[PrefKeys.DRIVE_LAST_ERROR_MESSAGE] = message
                }
            }
        }
    }

    suspend fun updateDriveAutoBackupSettings(
        frequency: AutoBackupFrequency,
        wifiOnly: Boolean,
        passphraseToSave: String? = null
    ) {
        if (!passphraseToSave.isNullOrBlank()) {
            pinSecurityManager?.saveAutoBackupPassphrase(passphraseToSave)
        }
        val isKeySaved = pinSecurityManager?.getAutoBackupPassphrase() != null
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            driveAutoBackupFrequency = frequency,
            driveAutoBackupWifiOnly = wifiOnly,
            driveAutoBackupPassphraseSaved = isKeySaved
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.DRIVE_AUTO_BACKUP_FREQ] = frequency.name
            prefs[PrefKeys.DRIVE_AUTO_BACKUP_WIFI] = wifiOnly
            prefs[PrefKeys.DRIVE_AUTO_BACKUP_KEY_SAVED] = isKeySaved
        }
    }

    suspend fun updateWebLinkDefaults(
        expiryDays: Int,
        trustLevel: String,
        showUpi: Boolean
    ) {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            defaultWebLinkExpiryDays = expiryDays,
            defaultWebTrustLevel = trustLevel,
            defaultWebShowUpi = showUpi
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.DEFAULT_WEB_LINK_EXPIRY] = expiryDays
            prefs[PrefKeys.DEFAULT_WEB_TRUST_LEVEL] = trustLevel
            prefs[PrefKeys.DEFAULT_WEB_SHOW_UPI] = showUpi
        }
    }

    suspend fun setAnalyticsCrashConsent(enabled: Boolean) {
        com.jyotirmoyb.udhaar.util.TelemetryManager.setConsent(context, enabled)
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            analyticsCrashConsent = enabled
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.ANALYTICS_CRASH_CONSENT] = enabled
        }
    }

    suspend fun saveBackupRecoveryKey(recoveryKey: String): String {
        val cleanKey = recoveryKey.trim()
        val keyId = com.jyotirmoyb.udhaar.util.TelemetryManager.extractRecoveryKeyId(cleanKey)
        if (cleanKey.isNotBlank()) {
            pinSecurityManager?.saveAutoBackupPassphrase(cleanKey)
        }
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(
            backupRecoveryKeyId = keyId,
            driveAutoBackupPassphraseSaved = cleanKey.isNotBlank()
        )
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.BACKUP_RECOVERY_KEY_ID] = keyId
            if (cleanKey.isNotBlank()) {
                prefs[PrefKeys.DRIVE_AUTO_BACKUP_KEY_SAVED] = true
            }
        }
        return keyId
    }

    suspend fun setScreenSecurityEnabled(enabled: Boolean) {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(screenSecurityEnabled = enabled)
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.SCREEN_SECURITY_ENABLED] = enabled
        }
    }

    suspend fun setGroupRecordsByPerson(enabled: Boolean) {
        inMemorySettingsFallback.value = inMemorySettingsFallback.value.copy(groupRecordsByPerson = enabled)
        context?.udhaarDataStore?.edit { prefs ->
            prefs[PrefKeys.GROUP_RECORDS_BY_PERSON] = enabled
        }
    }
}
