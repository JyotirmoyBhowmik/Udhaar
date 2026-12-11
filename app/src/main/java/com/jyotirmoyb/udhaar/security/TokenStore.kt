package com.jyotirmoyb.udhaar.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Lightweight in-process reactive signal emitted whenever EncryptedTokenStore sync/auth
 * metadata changes (lastSyncError, lastSyncTimestamp, cloudSyncEnabled, session),
 * so Home and Settings sync pills update immediately without waiting for outbox count changes.
 */
object TokenStoreStateBus {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1L
    }
}

interface TokenStore {
    fun getAuthToken(): String?
    fun getUserId(): String?
    fun getPhoneNumber(): String?
    fun getEmail(): String?
    fun getDeviceId(): String
    fun isCloudSyncEnabled(): Boolean
    fun setCloudSyncEnabled(enabled: Boolean)
    fun saveSession(authToken: String, userId: String, phoneNumber: String?, email: String?)
    fun updateEmail(email: String)
    fun clearSession()
    fun isSignedIn(): Boolean
    fun getLastSyncTimestamp(): Long
    fun setLastSyncTimestamp(timestamp: Long)

    fun getLastSyncCursor(): Long = 0L
    fun setLastSyncCursor(cursor: Long) {}
    fun isEmailVerifiedClaim(): Boolean = true
    fun setEmailVerifiedClaim(verified: Boolean) {}
    fun getLastSyncErrorCode(): String? = null
    fun getLastSyncErrorMessage(): String? = null
    fun getLastSyncErrorFix(): String? = null
    fun getLastSyncErrorTimestamp(): Long = 0L
    fun setLastSyncError(
        code: String?,
        message: String?,
        fix: String?,
        timestamp: Long = System.currentTimeMillis()
    ) {}
    fun clearLastSyncError() {}
}

class EncryptedTokenStore(
    context: Context,
    prefsName: String = PREFS_NAME
) : TokenStore {

    private val prefs = EncryptedStorageManager.getEncryptedPreferences(context, prefsName)

    companion object {
        private const val PREFS_NAME = "udhaar_token_store_prefs"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_PHONE_NUMBER = "phone_number"
        private const val KEY_EMAIL = "email"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_CLOUD_SYNC_ENABLED = "cloud_sync_enabled"
        private const val KEY_LAST_SYNC_TIMESTAMP = "last_sync_timestamp"
        private const val KEY_LAST_SYNC_CURSOR = "last_sync_cursor"
        private const val KEY_EMAIL_VERIFIED_CLAIM = "email_verified_claim"
        private const val KEY_LAST_SYNC_ERROR_CODE = "last_sync_error_code"
        private const val KEY_LAST_SYNC_ERROR_MESSAGE = "last_sync_error_message"
        private const val KEY_LAST_SYNC_ERROR_FIX = "last_sync_error_fix"
        private const val KEY_LAST_SYNC_ERROR_TIMESTAMP = "last_sync_error_timestamp"
    }

    override fun getAuthToken(): String? = prefs.getString(KEY_AUTH_TOKEN, null)

    override fun getUserId(): String? = prefs.getString(KEY_USER_ID, null)

    override fun getPhoneNumber(): String? = prefs.getString(KEY_PHONE_NUMBER, null)

    override fun getEmail(): String? = prefs.getString(KEY_EMAIL, null)

    @Synchronized
    override fun getDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val newId = "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        prefs.edit().putString(KEY_DEVICE_ID, newId).commit()
        return newId
    }

    override fun isCloudSyncEnabled(): Boolean = prefs.getBoolean(KEY_CLOUD_SYNC_ENABLED, false)

    override fun setCloudSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLOUD_SYNC_ENABLED, enabled).commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun saveSession(authToken: String, userId: String, phoneNumber: String?, email: String?) {
        prefs.edit()
            .putString(KEY_AUTH_TOKEN, authToken)
            .putString(KEY_USER_ID, userId)
            .putString(KEY_PHONE_NUMBER, phoneNumber)
            .putString(KEY_EMAIL, email)
            .commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun updateEmail(email: String) {
        prefs.edit().putString(KEY_EMAIL, email).commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun clearSession() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_PHONE_NUMBER)
            .remove(KEY_EMAIL)
            .putBoolean(KEY_CLOUD_SYNC_ENABLED, false)
            .remove(KEY_LAST_SYNC_TIMESTAMP)
            .remove(KEY_LAST_SYNC_CURSOR)
            .remove(KEY_EMAIL_VERIFIED_CLAIM)
            .remove(KEY_LAST_SYNC_ERROR_CODE)
            .remove(KEY_LAST_SYNC_ERROR_MESSAGE)
            .remove(KEY_LAST_SYNC_ERROR_FIX)
            .remove(KEY_LAST_SYNC_ERROR_TIMESTAMP)
            .commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun isSignedIn(): Boolean {
        return !getAuthToken().isNullOrBlank() && !getUserId().isNullOrBlank()
    }

    override fun getLastSyncTimestamp(): Long = prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)

    override fun setLastSyncTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_TIMESTAMP, timestamp).commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun getLastSyncCursor(): Long = prefs.getLong(KEY_LAST_SYNC_CURSOR, 0L)

    override fun setLastSyncCursor(cursor: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_CURSOR, cursor).commit()
    }

    override fun isEmailVerifiedClaim(): Boolean = prefs.getBoolean(KEY_EMAIL_VERIFIED_CLAIM, true)

    override fun setEmailVerifiedClaim(verified: Boolean) {
        prefs.edit().putBoolean(KEY_EMAIL_VERIFIED_CLAIM, verified).commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun getLastSyncErrorCode(): String? = prefs.getString(KEY_LAST_SYNC_ERROR_CODE, null)

    override fun getLastSyncErrorMessage(): String? = prefs.getString(KEY_LAST_SYNC_ERROR_MESSAGE, null)

    override fun getLastSyncErrorFix(): String? = prefs.getString(KEY_LAST_SYNC_ERROR_FIX, null)

    override fun getLastSyncErrorTimestamp(): Long = prefs.getLong(KEY_LAST_SYNC_ERROR_TIMESTAMP, 0L)

    override fun setLastSyncError(
        code: String?,
        message: String?,
        fix: String?,
        timestamp: Long
    ) {
        if (code.isNullOrBlank()) {
            clearLastSyncError()
            return
        }
        prefs.edit()
            .putString(KEY_LAST_SYNC_ERROR_CODE, code)
            .putString(KEY_LAST_SYNC_ERROR_MESSAGE, message ?: "")
            .putString(KEY_LAST_SYNC_ERROR_FIX, fix ?: "")
            .putLong(KEY_LAST_SYNC_ERROR_TIMESTAMP, timestamp)
            .commit()
        TokenStoreStateBus.notifyChanged()
    }

    override fun clearLastSyncError() {
        prefs.edit()
            .remove(KEY_LAST_SYNC_ERROR_CODE)
            .remove(KEY_LAST_SYNC_ERROR_MESSAGE)
            .remove(KEY_LAST_SYNC_ERROR_FIX)
            .remove(KEY_LAST_SYNC_ERROR_TIMESTAMP)
            .commit()
        TokenStoreStateBus.notifyChanged()
    }
}
