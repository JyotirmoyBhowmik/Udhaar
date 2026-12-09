package com.jyotirmoyb.udhaar.sync

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

object AnyMapSerializer : KSerializer<Map<String, Any?>> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun serialize(encoder: Encoder, value: Map<String, Any?>) {
        val jsonEncoder = encoder as? JsonEncoder ?: error("Only JsonEncoder supported")
        val jsonObject = JsonObject(value.mapValues { (_, v) -> toElement(v) })
        jsonEncoder.encodeJsonElement(jsonObject)
    }

    override fun deserialize(decoder: Decoder): Map<String, Any?> {
        val jsonDecoder = decoder as? JsonDecoder ?: error("Only JsonDecoder supported")
        val jsonObject = jsonDecoder.decodeJsonElement() as? JsonObject ?: return emptyMap()
        return jsonObject.mapValues { (_, v) -> fromElement(v) }
    }

    private fun toElement(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { (k, item) -> k.toString() to toElement(item) })
        is List<*> -> JsonArray(v.map { toElement(it) })
        else -> JsonPrimitive(v.toString())
    }

    private fun fromElement(v: JsonElement): Any? = when (v) {
        is JsonNull -> null
        is JsonPrimitive -> {
            if (v.isString) {
                v.content
            } else {
                v.booleanOrNull
                    ?: v.longOrNull
                    ?: v.doubleOrNull
                    ?: v.content
            }
        }
        is JsonArray -> v.map { fromElement(it) }
        is JsonObject -> v.mapValues { (_, child) -> fromElement(child) }
    }
}

@Serializable
data class SyncPushRequest(
    val deviceId: String,
    val changes: List<SyncMutationDto>
)

@Serializable
data class SyncMutationDto(
    val entity: String,
    val syncId: String,
    val op: String,
    @Serializable(with = AnyMapSerializer::class)
    val fields: Map<String, Any?> = emptyMap(),
    val clientRev: Long = 1L,
    val hlc: String = "",
    val idempotencyKey: String
)

@Serializable
data class SyncPushResultDto(
    val syncId: String,
    val status: String, // "ACCEPTED", "CONFLICT", "REJECTED"
    val serverRev: Long? = null,
    @Serializable(with = AnyMapSerializer::class)
    val conflictDetails: Map<String, Any?>? = null,
    val reason: String? = null
)

@Serializable
data class SyncPushResponse(
    val results: List<SyncPushResultDto> = emptyList()
)

@Serializable
data class SyncDeltaEntryDto(
    val seq: Long,
    val entity: String,
    val syncId: String,
    val op: String,
    @Serializable(with = AnyMapSerializer::class)
    val fields: Map<String, Any?> = emptyMap(),
    val serverRev: Long,
    val hlc: String,
    val deviceId: String,
    val timestampMs: Long
)

@Serializable
data class SyncPullResponse(
    val changes: List<SyncDeltaEntryDto> = emptyList(),
    val nextCursor: Long = 0L,
    val hasMore: Boolean = false
)

// Auth & Device Models
@Serializable
data class AuthOtpStartRequest(
    val phone: String,
    val channel: String = "WHATSAPP"
)

@Serializable
data class AuthOtpStartResponse(
    val flowId: String,
    val resendAfterSeconds: Int = 30,
    val destinationMasked: String = "",
    val channel: String = "WHATSAPP"
)

@Serializable
data class AuthPhoneVerifyRequest(
    val flowId: String,
    val code: String
)

@Serializable
data class AuthPhoneVerifyResponse(
    val flowId: String,
    val phoneVerified: Boolean,
    val nextStep: String = ""
)

@Serializable
data class AuthEmailSendRequest(
    val flowId: String,
    val email: String
)

@Serializable
data class AuthEmailSendResponse(
    val flowId: String,
    val resendAfterSeconds: Int = 30,
    val destinationMasked: String = ""
)

@Serializable
data class AuthEmailVerifyRequest(
    val flowId: String,
    val code: String
)

@Serializable
data class AuthSigninVerifyRequest(
    val flowId: String,
    val code: String
)

@Serializable
data class UserProfileDto(
    val uid: String,
    val phoneMasked: String? = null,
    val emailMasked: String? = null
)

@Serializable
data class AuthSessionResponse(
    val token: String? = null,
    val customToken: String? = null,
    val uid: String,
    val user: UserProfileDto? = null
)

@Serializable
data class DeviceDto(
    val deviceId: String,
    val userAgent: String = "",
    val ipAddress: String = "",
    val lastActiveAt: Long = 0L,
    val current: Boolean = false
)

@Serializable
data class DeviceListResponse(
    val devices: List<DeviceDto> = emptyList()
)

object SyncTriggerRegistry {
    @Volatile
    private var localWriteListener: (() -> Unit)? = null

    fun setLocalWriteListener(listener: (() -> Unit)?) {
        localWriteListener = listener
    }

    fun notifyLocalWrite() {
        localWriteListener?.invoke()
    }
}

sealed class SyncError(
    val code: String,
    val userMessage: String,
    val fixSuggestion: String,
    val isRetryable: Boolean
) {
    object Unauthenticated : SyncError(
        code = "UNAUTHENTICATED",
        userMessage = "You are not signed in to your cloud sync account.",
        fixSuggestion = "Sign in again in Settings > Account & Cloud Sync to resume syncing.",
        isRetryable = true
    )

    object EmailNotVerified : SyncError(
        code = "EMAIL_NOT_VERIFIED",
        userMessage = "Your email address is not verified yet.",
        fixSuggestion = "Open your inbox and click the verification link, then tap 'Sync now' or reopen the app.",
        isRetryable = true
    )

    object PermissionDenied : SyncError(
        code = "PERMISSION_DENIED",
        userMessage = "Cloud database rejected the sync request due to security rules or missing email verification.",
        fixSuggestion = "Verify your email address or sign out and sign back in to refresh your credentials.",
        isRetryable = true
    )

    object ResourceExhausted : SyncError(
        code = "RESOURCE_EXHAUSTED",
        userMessage = "Free daily cloud sync quota reached. Your records are safe on this device.",
        fixSuggestion = "Sync will resume automatically when the daily quota resets.",
        isRetryable = true
    )

    object Network : SyncError(
        code = "NETWORK",
        userMessage = "No internet connection or cloud server is temporarily unreachable.",
        fixSuggestion = "Check your internet connection. Queued changes will sync automatically once online.",
        isRetryable = true
    )

    data class Conflict(val details: String = "") : SyncError(
        code = "CONFLICT",
        userMessage = if (details.isNotBlank()) {
            "Record terms were edited on two devices at the same time ($details)."
        } else {
            "Record terms were edited on two devices at the same time."
        },
        fixSuggestion = "Open the conflicted record to review and save the final amount or due date.",
        isRetryable = false
    )

    data class Unknown(val rawMessage: String = "") : SyncError(
        code = "UNKNOWN",
        userMessage = if (rawMessage.isNotBlank()) {
            "Cloud sync encountered an unexpected error: $rawMessage"
        } else {
            "Cloud sync encountered an unexpected error."
        },
        fixSuggestion = "Tap 'Sync now' to retry. Your data remains safe locally.",
        isRetryable = true
    )

    companion object {
        fun fromCode(code: String?, details: String = ""): SyncError? = when (code?.uppercase()) {
            null, "" -> null
            "UNAUTHENTICATED" -> Unauthenticated
            "EMAIL_NOT_VERIFIED" -> EmailNotVerified
            "PERMISSION_DENIED" -> PermissionDenied
            "RESOURCE_EXHAUSTED" -> ResourceExhausted
            "NETWORK" -> Network
            "CONFLICT" -> Conflict(details)
            else -> Unknown(details)
        }
    }
}

class SyncTransportException(
    val syncError: SyncError,
    cause: Throwable? = null
) : Exception(syncError.userMessage, cause)

data class SyncDiagnosticsSnapshot(
    val signedInUid: String?,
    val email: String?,
    val emailVerifiedClaim: Boolean,
    val databaseId: String,
    val isCloudSyncEnabled: Boolean,
    val outboxPendingCount: Int,
    val outboxTotalCount: Int,
    val localOnlyBackfillCount: Int,
    val lastSyncTimestampMs: Long,
    val lastCursor: Long,
    val lastError: SyncError?,
    val lastErrorTimestampMs: Long,
    val recentErrors: List<String> = emptyList()
)

