package com.jyotirmoyb.udhaar.data.cloud

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.jyotirmoyb.udhaar.R
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

enum class OperationType {
    CREATE, UPDATE, DELETE, GET, LIST, WRITE
}

data class CloudUserProfile(
    val userId: String = "",
    val displayName: String = "",
    val phoneNumber: String = "",
    val upiId: String = "",
    val photoUri: String = "",
    val fcmToken: String = "",
    val createdAt: Timestamp = Timestamp(Date()),
    val updatedAt: Timestamp = Timestamp(Date())
)

data class CloudSharedRecord(
    val remoteId: String = "",
    val creatorUid: String = "",
    val counterpartyUid: String = "",
    val participantUids: List<String> = emptyList(),
    val lenderName: String = "",
    val borrowerName: String = "",
    val lenderPhone: String = "",
    val borrowerPhone: String = "",
    val creatorRole: String = "GIVEN",
    val currency: String = "INR",
    val principalAmount: Double = 0.0,
    val amountPaid: Double = 0.0,
    val paymentMode: String = "CASH",
    val isInterestEnabled: Boolean = false,
    val interestType: String = "SIMPLE",
    val interestRate: Double = 0.0,
    val interestRatePeriod: String = "PER_ANNUM",
    val compoundFrequency: String = "YEARLY",
    val startDateMillis: Long = 0L,
    val expiryDateMillis: Long = -1L,
    val contentHash: String = "",
    val verificationStatus: String = "PENDING",
    val verifiedAtMillis: Long = -1L,
    val disputeReason: String = "",
    val encryptedNotes: String = "",
    val attachmentRefs: List<String> = emptyList(),
    val isSettled: Boolean = false,
    val createdAt: Timestamp = Timestamp(Date()),
    val updatedAt: Timestamp = Timestamp(Date())
)

data class CloudPartialPayment(
    val paymentId: String = "",
    val remoteId: String = "",
    val recordedByUid: String = "",
    val recordedByName: String = "",
    val participantUids: List<String> = emptyList(),
    val amount: Double = 0.0,
    val paymentMode: String = "CASH",
    val paidAtMillis: Long = 0L,
    val encryptedNote: String = "",
    val isAcknowledged: Boolean = false,
    val acknowledgedByUid: String = "",
    val acknowledgedAtMillis: Long = -1L,
    val createdAt: Timestamp = Timestamp(Date()),
    val updatedAt: Timestamp = Timestamp(Date())
)

data class CloudAuditEvent(
    val eventId: String = "",
    val remoteId: String = "",
    val eventType: String = "CREATED",
    val actorUid: String = "",
    val actorName: String = "",
    val participantUids: List<String> = emptyList(),
    val summaryText: String = "",
    val contentHashSnapshot: String = "",
    val acknowledged: Boolean = false,
    val eventTimeMillis: Long = 0L,
    val createdAt: Timestamp = Timestamp(Date())
)

data class CloudChatThread(
    val threadId: String = "",
    val scope: String = "TRANSACTION",
    val remoteId: String = "",
    val partyName: String = "",
    val creatorUid: String = "",
    val counterpartyUid: String = "",
    val participantUids: List<String> = emptyList(),
    val typingUserId: String = "",
    val typingUserName: String = "",
    val typingUpdatedAtMillis: Long = -1L,
    val mutedByUids: List<String> = emptyList(),
    val blockedByUids: List<String> = emptyList(),
    val reportedByUids: List<String> = emptyList(),
    val reportReason: String = "",
    val lastMessagePreview: String = "",
    val lastMessageAtMillis: Long = 0L,
    val createdAt: Timestamp = Timestamp(Date()),
    val updatedAt: Timestamp = Timestamp(Date())
)

data class CloudChatMessage(
    val messageId: String = "",
    val threadId: String = "",
    val remoteId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val participantUids: List<String> = emptyList(),
    val messageType: String = "TEXT",
    val textContent: String = "",
    val attachmentRef: String = "",
    val attachmentMimeType: String = "",
    val proposedDueDateMillis: Long = -1L,
    val extensionStatus: String = "NONE",
    val deliveryStatus: String = "SENT",
    val sentAtMillis: Long = 0L,
    val deliveredAtMillis: Long = -1L,
    val readAtMillis: Long = -1L,
    val createdAt: Timestamp = Timestamp(Date()),
    val updatedAt: Timestamp = Timestamp(Date())
)

/**
 * Cloud Firestore repository for Phase 3 Two-Party Verification & Phase 4 In-App Communication.
 * - Matches `firestore.rules` schema and security invariants 1:1.
 * - Accepts a constructor-injected [FirebaseFirestore] for unit/emulator testing, with a secondary
 *   [Context] constructor that resolves `R.string.firestore_database_id`.
 * - Implements structured error reporting via [handleFirestoreError].
 */
open class VerificationCloudRepository(
    private val rawDb: FirebaseFirestore?
) {
    open val isAvailable: Boolean get() = rawDb != null

    private val db: FirebaseFirestore
        get() = rawDb ?: throw IllegalStateException("Firebase not configured: verification and chat are off")

    constructor(context: Context) : this(initFirestoreSafely(context))

    companion object {
        private fun initFirestoreSafely(context: Context): FirebaseFirestore? {
            return try {
                com.jyotirmoyb.udhaar.di.FirebaseModule.getFirestore(context)
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun handleFirestoreError(
        exception: Exception,
        operationType: OperationType,
        path: String?
    ) {
        val currentUser = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Exception) {
            null
        }
        val errorJson = JSONObject().apply {
            put("error", exception.message ?: "Unknown Firestore error")
            put("operationType", operationType.name)
            put("path", path ?: JSONObject.NULL)
            put("authInfo", JSONObject().apply {
                put("userId", currentUser?.uid ?: JSONObject.NULL)
                put("hasEmail", !currentUser?.email.isNullOrBlank())
                put("emailVerified", currentUser?.isEmailVerified ?: false)
                put("isAnonymous", currentUser?.isAnonymous ?: false)
                put("tenantId", currentUser?.tenantId ?: JSONObject.NULL)
                val providers = JSONArray()
                currentUser?.providerData?.forEach { p ->
                    providers.put(JSONObject().apply {
                        put("providerId", p.providerId)
                    })
                }
                put("providerInfo", providers)
            })
        }
        com.jyotirmoyb.udhaar.util.SafeLogger.e("FirestoreError", errorJson.toString(), exception)
        com.jyotirmoyb.udhaar.util.SafeLogger.recordNonFatal(
            "FirestoreError",
            "FIRESTORE_WRITE_ERROR",
            exception,
            mapOf("path" to (path ?: "unknown"), "operation" to operationType.name)
        )
        throw exception
    }

    private fun clampBytes(value: String, maxBytes: Int): String =
        com.jyotirmoyb.udhaar.sync.FirestoreSyncTransport.clampUtf8Bytes(value, maxBytes)

    private fun normalizePaymentMode(raw: String): String = when (raw.trim().uppercase()) {
        "CASH", "ONLINE", "UPI", "PARTY_ACCOUNT", "BANK_TRANSFER", "CHEQUE", "OTHER" -> raw.trim().uppercase()
        else -> "OTHER"
    }

    private fun normalizeInterestType(raw: String): String = when (raw.trim().uppercase()) {
        "NONE", "SIMPLE", "COMPOUND" -> raw.trim().uppercase()
        else -> "SIMPLE"
    }

    private fun normalizeInterestRatePeriod(raw: String): String = when (raw.trim().uppercase()) {
        "PER_MONTH", "PER_ANNUM", "PER_YEAR" -> raw.trim().uppercase()
        else -> "PER_ANNUM"
    }

    private fun normalizeCompoundFrequency(raw: String): String = when (raw.trim().uppercase()) {
        "MONTHLY", "QUARTERLY", "HALF_YEARLY", "YEARLY" -> raw.trim().uppercase()
        else -> "YEARLY"
    }

    private fun normalizeCurrency(raw: String): String =
        if (raw.trim().equals("NPR", ignoreCase = true)) "NPR" else "INR"

    suspend fun upsertUserProfile(profile: CloudUserProfile) {
        val path = "user_profiles/${profile.userId}"
        val cleanName = profile.displayName.trim().take(100)
        val cleanPhone = profile.phoneNumber.trim().take(32)
        val cleanUpi = profile.upiId.trim().take(100)
        val cleanPhoto = profile.photoUri.trim().take(512)
        val cleanFcm = profile.fcmToken.trim().take(512)
        try {
            val docRef = db.collection("user_profiles").document(profile.userId)
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val data = mutableMapOf<String, Any>(
                    "userId" to profile.userId.take(128),
                    "displayName" to cleanName,
                    "phoneNumber" to cleanPhone,
                    "upiId" to cleanUpi,
                    "photoUri" to cleanPhoto,
                    "fcmToken" to cleanFcm,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(data).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to cleanName,
                    "phoneNumber" to cleanPhone,
                    "upiId" to cleanUpi,
                    "photoUri" to cleanPhoto,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanFcm.isNotBlank()) {
                    updates["fcmToken"] = cleanFcm
                }
                docRef.update(updates).await()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    suspend fun updateUserFcmToken(userId: String, fcmToken: String) {
        if (userId.isBlank() || fcmToken.isBlank()) return
        val path = "user_profiles/$userId"
        val cleanToken = fcmToken.trim().take(512)
        try {
            val docRef = db.collection("user_profiles").document(userId)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "fcmToken" to cleanToken,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to userId.take(128),
                        "displayName" to "Udhaar User",
                        "phoneNumber" to "",
                        "upiId" to "",
                        "photoUri" to "",
                        "fcmToken" to cleanToken,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    suspend fun getUserProfile(userId: String): CloudUserProfile? {
        val path = "user_profiles/$userId"
        return try {
            val snap = db.collection("user_profiles").document(userId).get().await()
            if (!snap.exists()) return null
            CloudUserProfile(
                userId = snap.getString("userId") ?: userId,
                displayName = snap.getString("displayName") ?: "",
                phoneNumber = snap.getString("phoneNumber") ?: "",
                upiId = snap.getString("upiId") ?: "",
                photoUri = snap.getString("photoUri") ?: "",
                fcmToken = snap.getString("fcmToken") ?: "",
                createdAt = snap.getTimestamp("createdAt") ?: Timestamp.now(),
                updatedAt = snap.getTimestamp("updatedAt") ?: Timestamp.now()
            )
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            null
        }
    }

    suspend fun deleteUserProfile(userId: String) {
        val path = "user_profiles/$userId"
        try {
            db.collection("user_profiles").document(userId).delete().await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    suspend fun createSharedRecord(record: CloudSharedRecord) {
        val path = "shared_records/${record.remoteId}"
        try {
            val normalizedStatus = if (record.verificationStatus == "LOCAL_ONLY" || record.verificationStatus.isBlank()) {
                "PENDING"
            } else {
                record.verificationStatus
            }
            val docRef = db.collection("shared_records").document(record.remoteId)
            val existing = runCatching { docRef.get().await() }.getOrNull()
            if (existing != null && existing.exists()) {
                val updates = buildSharedRecordReshareUpdates(existing, record, normalizedStatus)
                docRef.update(updates).await()
                return
            }
            val data = mapOf(
                "remoteId" to record.remoteId,
                "creatorUid" to record.creatorUid,
                "counterpartyUid" to record.counterpartyUid.take(128),
                "participantUids" to record.participantUids.filter { it.isNotBlank() }.distinct().ifEmpty { listOf(record.creatorUid) },
                "lenderName" to record.lenderName.ifBlank { "Lender" }.take(100),
                "borrowerName" to record.borrowerName.ifBlank { "Borrower" }.take(100),
                "lenderPhone" to clampBytes(record.lenderPhone.trim(), 32),
                "borrowerPhone" to clampBytes(record.borrowerPhone.trim(), 32),
                "creatorRole" to if (record.creatorRole.equals("TAKEN", ignoreCase = true)) "TAKEN" else "GIVEN",
                "currency" to normalizeCurrency(record.currency),
                "principalAmount" to record.principalAmount.coerceAtLeast(0.01),
                "amountPaid" to record.amountPaid.coerceAtLeast(0.0),
                "paymentMode" to normalizePaymentMode(record.paymentMode),
                "isInterestEnabled" to record.isInterestEnabled,
                "interestType" to normalizeInterestType(record.interestType),
                "interestRate" to record.interestRate.coerceAtLeast(0.0),
                "interestRatePeriod" to normalizeInterestRatePeriod(record.interestRatePeriod),
                "compoundFrequency" to normalizeCompoundFrequency(record.compoundFrequency),
                "startDateMillis" to record.startDateMillis.coerceAtLeast(0L),
                "expiryDateMillis" to record.expiryDateMillis.coerceAtLeast(-1L),
                "contentHash" to record.contentHash.take(128),
                "verificationStatus" to normalizedStatus,
                "verifiedAtMillis" to record.verifiedAtMillis.coerceAtLeast(-1L),
                "disputeReason" to record.disputeReason.take(500),
                "encryptedNotes" to record.encryptedNotes.take(2000),
                "attachmentRefs" to record.attachmentRefs.take(10),
                "isSettled" to record.isSettled,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(data).await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
        }
    }

    private fun buildSharedRecordReshareUpdates(
        existing: com.google.firebase.firestore.DocumentSnapshot,
        record: CloudSharedRecord,
        normalizedStatus: String
    ): Map<String, Any> {
        val existingStatus = existing.getString("verificationStatus").orEmpty()
        // Rules require EDITED_AFTER_CONFIRM whenever terms are updated on an already CONFIRMED record,
        // and forbid creator from setting verificationStatus == CONFIRMED.
        val safeStatus = when {
            existingStatus == "CONFIRMED" -> "EDITED_AFTER_CONFIRM"
            normalizedStatus == "CONFIRMED" -> "PENDING"
            else -> normalizedStatus
        }
        return mapOf(
            "lenderName" to record.lenderName.ifBlank { "Lender" }.take(100),
            "borrowerName" to record.borrowerName.ifBlank { "Borrower" }.take(100),
            "lenderPhone" to clampBytes(record.lenderPhone.trim(), 32),
            "borrowerPhone" to clampBytes(record.borrowerPhone.trim(), 32),
            "currency" to normalizeCurrency(record.currency),
            "principalAmount" to record.principalAmount.coerceAtLeast(0.01),
            "amountPaid" to record.amountPaid.coerceAtLeast(0.0),
            "paymentMode" to normalizePaymentMode(record.paymentMode),
            "isInterestEnabled" to record.isInterestEnabled,
            "interestType" to normalizeInterestType(record.interestType),
            "interestRate" to record.interestRate.coerceAtLeast(0.0),
            "interestRatePeriod" to normalizeInterestRatePeriod(record.interestRatePeriod),
            "compoundFrequency" to normalizeCompoundFrequency(record.compoundFrequency),
            "startDateMillis" to record.startDateMillis.coerceAtLeast(0L),
            "expiryDateMillis" to record.expiryDateMillis.coerceAtLeast(-1L),
            "contentHash" to record.contentHash.take(128),
            "verificationStatus" to safeStatus,
            "disputeReason" to record.disputeReason.take(500),
            "encryptedNotes" to record.encryptedNotes.take(2000),
            "attachmentRefs" to record.attachmentRefs.take(10),
            "isSettled" to record.isSettled,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    suspend fun upsertSharedRecordForBackup(record: CloudSharedRecord) {
        val path = "shared_records/${record.remoteId}"
        try {
            val docRef = db.collection("shared_records").document(record.remoteId)
            val existing = try {
                docRef.get().await()
            } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) null
                else throw e
            }
            if (existing == null || !existing.exists()) {
                createSharedRecord(record)
            } else {
                val updates = mutableMapOf<String, Any>(
                    "amountPaid" to record.amountPaid.coerceAtLeast(0.0),
                    "isSettled" to record.isSettled,
                    "encryptedNotes" to record.encryptedNotes.take(2000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (record.lenderPhone.isNotBlank()) {
                    updates["lenderPhone"] = record.lenderPhone.trim().take(32)
                }
                if (record.borrowerPhone.isNotBlank()) {
                    updates["borrowerPhone"] = record.borrowerPhone.trim().take(32)
                }
                docRef.update(updates).await()
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    suspend fun claimAndRespondSharedRecord(
        remoteId: String,
        creatorUid: String,
        counterpartyUid: String,
        verificationStatus: String,
        verifiedAtMillis: Long,
        disputeReason: String = ""
    ) {
        val path = "shared_records/$remoteId"
        try {
            val docRef = db.collection("shared_records").document(remoteId)
            val existing = runCatching { docRef.get().await() }.getOrNull()
            val alreadyLinkedToMe = existing != null &&
                existing.exists() &&
                existing.getString("counterpartyUid") == counterpartyUid
            val updates = if (alreadyLinkedToMe) {
                mapOf(
                    "verificationStatus" to verificationStatus,
                    "verifiedAtMillis" to verifiedAtMillis.coerceAtLeast(-1L),
                    "disputeReason" to disputeReason.take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            } else {
                mapOf(
                    "counterpartyUid" to counterpartyUid,
                    "participantUids" to listOf(creatorUid, counterpartyUid).distinct(),
                    "verificationStatus" to verificationStatus,
                    "verifiedAtMillis" to verifiedAtMillis.coerceAtLeast(-1L),
                    "disputeReason" to disputeReason.take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            }
            docRef.update(updates).await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    suspend fun updateSharedRecordTermsOrStatus(
        remoteId: String,
        updates: Map<String, Any>
    ) {
        val path = "shared_records/$remoteId"
        try {
            val fullUpdates = updates.toMutableMap().apply {
                put("updatedAt", FieldValue.serverTimestamp())
            }
            db.collection("shared_records").document(remoteId).update(fullUpdates).await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    suspend fun getSharedRecord(remoteId: String): CloudSharedRecord? {
        val path = "shared_records/$remoteId"
        return try {
            val snap = db.collection("shared_records").document(remoteId).get().await()
            if (!snap.exists()) return null
            mapToRecord(snap.data.orEmpty(), remoteId)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            null
        }
    }

    suspend fun deleteSharedRecord(remoteId: String) {
        val path = "shared_records/$remoteId"
        try {
            db.collection("shared_records").document(remoteId).delete().await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    open fun observeSharedRecord(remoteId: String): Flow<CloudSharedRecord?> {
        if (!isAvailable) return flowOf(null)
        return callbackFlow {
        val path = "shared_records/$remoteId"
        val registration: ListenerRegistration = db.collection("shared_records")
            .document(remoteId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    try {
                        handleFirestoreError(error, OperationType.GET, path)
                    } catch (_: Exception) {
                    }
                    close(error)
                    return@addSnapshotListener
                }
                if (snapshot != null && snapshot.exists()) {
                    trySend(mapToRecord(snapshot.data.orEmpty(), remoteId))
                } else {
                    trySend(null)
                }
            }
        awaitClose { registration.remove() }
        }
    }

    suspend fun createPartialPayment(payment: CloudPartialPayment) {
        val path = "shared_records/${payment.remoteId}/partial_payments/${payment.paymentId}"
        try {
            val data = mapOf(
                "paymentId" to payment.paymentId.take(128),
                "remoteId" to payment.remoteId.take(128),
                "recordedByUid" to payment.recordedByUid.take(128),
                "recordedByName" to payment.recordedByName.ifBlank { "Party" }.take(100),
                "participantUids" to payment.participantUids.filter { it.isNotBlank() }.distinct().take(2).ifEmpty { listOf(payment.recordedByUid) },
                "amount" to payment.amount.coerceAtLeast(0.01),
                "paymentMode" to normalizePaymentMode(payment.paymentMode),
                "paidAtMillis" to payment.paidAtMillis.coerceAtLeast(1L),
                "encryptedNote" to payment.encryptedNote.take(1024),
                "isAcknowledged" to payment.isAcknowledged,
                "acknowledgedByUid" to payment.acknowledgedByUid.take(128),
                "acknowledgedAtMillis" to payment.acknowledgedAtMillis.coerceAtLeast(-1L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("shared_records")
                .document(payment.remoteId)
                .collection("partial_payments")
                .document(payment.paymentId)
                .set(data)
                .await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
        }
    }

    suspend fun acknowledgePartialPayment(
        remoteId: String,
        paymentId: String,
        acknowledgedByUid: String,
        acknowledgedAtMillis: Long
    ) {
        val path = "shared_records/$remoteId/partial_payments/$paymentId"
        try {
            val updates = mapOf(
                "isAcknowledged" to true,
                "acknowledgedByUid" to acknowledgedByUid,
                "acknowledgedAtMillis" to acknowledgedAtMillis,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("shared_records")
                .document(remoteId)
                .collection("partial_payments")
                .document(paymentId)
                .update(updates)
                .await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    suspend fun listPartialPayments(remoteId: String, participantUid: String): List<CloudPartialPayment> {
        val path = "shared_records/$remoteId/partial_payments"
        return try {
            val snap = db.collection("shared_records")
                .document(remoteId)
                .collection("partial_payments")
                .whereArrayContains("participantUids", participantUid)
                .get()
                .await()
            snap.documents.map { doc ->
                val d = doc.data.orEmpty()
                @Suppress("UNCHECKED_CAST")
                CloudPartialPayment(
                    paymentId = d["paymentId"] as? String ?: doc.id,
                    remoteId = d["remoteId"] as? String ?: remoteId,
                    recordedByUid = d["recordedByUid"] as? String ?: "",
                    recordedByName = d["recordedByName"] as? String ?: "",
                    participantUids = (d["participantUids"] as? List<String>).orEmpty(),
                    amount = (d["amount"] as? Number)?.toDouble() ?: 0.0,
                    paymentMode = d["paymentMode"] as? String ?: "CASH",
                    paidAtMillis = (d["paidAtMillis"] as? Number)?.toLong() ?: 0L,
                    encryptedNote = d["encryptedNote"] as? String ?: "",
                    isAcknowledged = d["isAcknowledged"] as? Boolean ?: false,
                    acknowledgedByUid = d["acknowledgedByUid"] as? String ?: "",
                    acknowledgedAtMillis = (d["acknowledgedAtMillis"] as? Number)?.toLong() ?: -1L
                )
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            emptyList()
        }
    }

    suspend fun appendAuditEvent(event: CloudAuditEvent) {
        val path = "shared_records/${event.remoteId}/audit_trail/${event.eventId}"
        try {
            val data = mapOf(
                "eventId" to event.eventId.take(128),
                "remoteId" to event.remoteId.take(128),
                "eventType" to event.eventType,
                "actorUid" to event.actorUid.take(128),
                "actorName" to event.actorName.take(100),
                "participantUids" to event.participantUids.filter { it.isNotBlank() }.distinct().take(2).ifEmpty { listOf(event.actorUid) },
                "summaryText" to event.summaryText.take(500),
                "contentHashSnapshot" to event.contentHashSnapshot.take(128),
                "acknowledged" to event.acknowledged,
                "eventTimeMillis" to event.eventTimeMillis.coerceAtLeast(1L),
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("shared_records")
                .document(event.remoteId)
                .collection("audit_trail")
                .document(event.eventId)
                .set(data)
                .await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
        }
    }

    suspend fun listAuditEvents(remoteId: String, participantUid: String): List<CloudAuditEvent> {
        val path = "shared_records/$remoteId/audit_trail"
        return try {
            val snap = db.collection("shared_records")
                .document(remoteId)
                .collection("audit_trail")
                .whereArrayContains("participantUids", participantUid)
                .get()
                .await()
            snap.documents.map { doc ->
                val d = doc.data.orEmpty()
                @Suppress("UNCHECKED_CAST")
                CloudAuditEvent(
                    eventId = d["eventId"] as? String ?: doc.id,
                    remoteId = d["remoteId"] as? String ?: remoteId,
                    eventType = d["eventType"] as? String ?: "CREATED",
                    actorUid = d["actorUid"] as? String ?: "",
                    actorName = d["actorName"] as? String ?: "",
                    participantUids = (d["participantUids"] as? List<String>).orEmpty(),
                    summaryText = d["summaryText"] as? String ?: "",
                    contentHashSnapshot = d["contentHashSnapshot"] as? String ?: "",
                    acknowledged = d["acknowledged"] as? Boolean ?: false,
                    eventTimeMillis = (d["eventTimeMillis"] as? Number)?.toLong() ?: 0L
                )
            }.sortedBy { it.eventTimeMillis }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            emptyList()
        }
    }

    /**
     * Phase 4 — In-App Communication (Chat Threads & Messages)
     */
    open suspend fun upsertChatThread(thread: CloudChatThread) {
        val path = "chat_threads/${thread.threadId}"
        val normalizedScope = if (thread.scope == "PARTY_GENERAL" || thread.scope == "PARTY") "PARTY" else "TRANSACTION"
        val createData = mapOf(
            "threadId" to thread.threadId,
            "threadScope" to normalizedScope,
            "remoteRecordId" to thread.remoteId.take(128),
            "partyName" to thread.partyName.ifBlank { "Party" }.take(100),
            "creatorUid" to thread.creatorUid,
            "counterpartyUid" to thread.counterpartyUid.take(128),
            "participantUids" to thread.participantUids.filter { it.isNotBlank() }.distinct().ifEmpty { listOf(thread.creatorUid) },
            "typingUid" to thread.typingUserId.take(128),
            "typingUpdatedAtMillis" to thread.typingUpdatedAtMillis.coerceAtLeast(-1L),
            "mutedByUids" to thread.mutedByUids.filter { it.isNotBlank() }.distinct().take(2),
            "blockedByUid" to thread.blockedByUids.firstOrNull().orEmpty().take(128),
            "reportedByUid" to thread.reportedByUids.firstOrNull().orEmpty().take(128),
            "reportReason" to thread.reportReason.take(300),
            "lastMessagePreview" to thread.lastMessagePreview.take(300),
            "lastMessageAtMillis" to thread.lastMessageAtMillis.coerceAtLeast(-1L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            val docRef = db.collection("chat_threads").document(thread.threadId)
            val existingResult = try {
                docRef.get().await() to false
            } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                null to (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED)
            } catch (_: Exception) {
                null to false
            }
            val existing = existingResult.first
            val likelyExistsUnjoined = existingResult.second

            if (!likelyExistsUnjoined && (existing == null || !existing.exists())) {
                docRef.set(createData).await()
            } else if (likelyExistsUnjoined) {
                val joinUpdates = buildChatThreadJoinUpdates(thread)
                try {
                    docRef.update(joinUpdates).await()
                } catch (updateEx: com.google.firebase.firestore.FirebaseFirestoreException) {
                    if (updateEx.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND) {
                        docRef.set(createData).await()
                    } else {
                        throw updateEx
                    }
                }
            } else {
                val updates = buildChatThreadExistingUpdates(existing, thread)
                docRef.update(updates).await()
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    private fun buildChatThreadJoinUpdates(thread: CloudChatThread): Map<String, Any> {
        val myUid = thread.creatorUid.trim()
        val mergedParticipants = thread.participantUids.filter { it.isNotBlank() }.distinct().ifEmpty {
            listOfNotNull(
                thread.counterpartyUid.trim().takeIf { it.isNotBlank() },
                myUid.takeIf { it.isNotBlank() }
            ).distinct()
        }
        val joinUpdates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
        if (myUid.isNotBlank()) joinUpdates["counterpartyUid"] = myUid
        if (mergedParticipants.isNotEmpty()) joinUpdates["participantUids"] = mergedParticipants
        if (thread.lastMessagePreview.isNotBlank()) joinUpdates["lastMessagePreview"] = thread.lastMessagePreview.take(300)
        if (thread.lastMessageAtMillis > 0L) joinUpdates["lastMessageAtMillis"] = thread.lastMessageAtMillis
        return joinUpdates
    }

    private fun buildChatThreadExistingUpdates(
        existing: com.google.firebase.firestore.DocumentSnapshot?,
        thread: CloudChatThread
    ): Map<String, Any> {
        val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
        if (thread.lastMessagePreview.isNotBlank()) updates["lastMessagePreview"] = thread.lastMessagePreview.take(300)
        if (thread.lastMessageAtMillis > 0L) updates["lastMessageAtMillis"] = thread.lastMessageAtMillis
        val existingCreatorUid = existing?.getString("creatorUid").orEmpty().trim()
        val existingCounterpartyUid = existing?.getString("counterpartyUid").orEmpty().trim()
        val targetCounterpartyUid = thread.counterpartyUid.trim()
        if (existingCounterpartyUid.isEmpty() && targetCounterpartyUid.isNotBlank() && targetCounterpartyUid != existingCreatorUid) {
            updates["counterpartyUid"] = targetCounterpartyUid
            updates["participantUids"] = listOfNotNull(
                existingCreatorUid.takeIf { it.isNotBlank() },
                targetCounterpartyUid
            ).distinct()
        }
        return updates
    }

    suspend fun getChatThread(threadId: String): CloudChatThread? {
        val path = "chat_threads/$threadId"
        return try {
            val snap = db.collection("chat_threads").document(threadId).get().await()
            if (!snap.exists()) return null
            mapToChatThread(snap.data.orEmpty(), threadId)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            null
        }
    }

    open fun observeChatThread(threadId: String): Flow<CloudChatThread?> {
        if (!isAvailable) return flowOf(null)
        return callbackFlow {
            val path = "chat_threads/$threadId"
            val registration: ListenerRegistration = db.collection("chat_threads")
                .document(threadId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        try {
                            handleFirestoreError(error, OperationType.GET, path)
                        } catch (_: Exception) {
                        }
                        close(error)
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        trySend(mapToChatThread(snapshot.data.orEmpty(), threadId))
                    } else {
                        trySend(null)
                    }
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun updateTypingStatus(
        threadId: String,
        typingUserId: String,
        typingUserName: String,
        typingUpdatedAtMillis: Long
    ) {
        val path = "chat_threads/$threadId"
        try {
            val updates = mapOf(
                "typingUid" to typingUserId,
                "typingUpdatedAtMillis" to typingUpdatedAtMillis.coerceAtLeast(-1L),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("chat_threads").document(threadId).update(updates).await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    open suspend fun updateThreadMuteBlockReport(
        threadId: String,
        mutedByUids: List<String>,
        blockedByUids: List<String>,
        reportedByUids: List<String>,
        reportReason: String
    ) {
        val path = "chat_threads/$threadId"
        try {
            val cleanMuted = mutedByUids.filter { it.isNotBlank() }.distinct().take(2)
            val cleanBlocked = blockedByUids.filter { it.isNotBlank() }.distinct().take(2)
            val updates = mapOf(
                "mutedByUids" to cleanMuted,
                "blockedByUid" to cleanBlocked.firstOrNull().orEmpty().take(128),
                "blockedByUids" to cleanBlocked,
                "reportedByUid" to reportedByUids.firstOrNull().orEmpty().take(128),
                "reportReason" to clampBytes(reportReason, 300),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("chat_threads").document(threadId).update(updates).await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    open suspend fun upsertUserSafetyControl(
        ownerUid: String,
        targetUid: String,
        isMuted: Boolean,
        isBlocked: Boolean,
        isReported: Boolean,
        reportReason: String
    ) {
        if (!isAvailable || ownerUid.isBlank() || targetUid.isBlank()) return
        val path = "users/$ownerUid/blocked_users/$targetUid"
        try {
            val data = mapOf(
                "targetUid" to targetUid.take(128),
                "isMuted" to isMuted,
                "isBlocked" to isBlocked,
                "isReported" to isReported,
                "reportReason" to clampBytes(reportReason, 250),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users")
                .document(ownerUid)
                .collection("blocked_users")
                .document(targetUid)
                .set(data)
                .await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    open suspend fun deleteUserSafetyControl(
        ownerUid: String,
        targetUid: String
    ) {
        if (!isAvailable || ownerUid.isBlank() || targetUid.isBlank()) return
        val path = "users/$ownerUid/blocked_users/$targetUid"
        try {
            db.collection("users")
                .document(ownerUid)
                .collection("blocked_users")
                .document(targetUid)
                .delete()
                .await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    open suspend fun sendChatMessage(message: CloudChatMessage) {
        val path = "chat_threads/${message.threadId}/messages/${message.messageId}"
        try {
            val data = mapOf(
                "messageId" to message.messageId.take(128),
                "threadId" to message.threadId.take(128),
                "senderUid" to message.senderUid.take(128),
                "senderName" to clampBytes(message.senderName.ifBlank { "Party" }, 100),
                "participantUids" to message.participantUids.filter { it.isNotBlank() }.distinct().take(2).ifEmpty { listOf(message.senderUid) },
                "messageType" to message.messageType,
                "bodyText" to clampBytes(message.textContent, 1000),
                "attachmentUri" to clampBytes(message.attachmentRef, 512),
                "attachmentMimeType" to clampBytes(message.attachmentMimeType, 100),
                "attachmentName" to "",
                "deliveryStatus" to message.deliveryStatus,
                "proposedDueDateMillis" to message.proposedDueDateMillis.coerceAtLeast(-1L),
                "extensionStatus" to message.extensionStatus,
                "sentAtMillis" to message.sentAtMillis.coerceAtLeast(0L),
                "deliveredAtMillis" to message.deliveredAtMillis.coerceAtLeast(-1L),
                "readAtMillis" to message.readAtMillis.coerceAtLeast(-1L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("chat_threads")
                .document(message.threadId)
                .collection("messages")
                .document(message.messageId)
                .set(data)
                .await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
        }
    }

    open suspend fun updateChatMessageDeliveryOrExtension(
        threadId: String,
        messageId: String,
        deliveryStatus: String,
        deliveredAtMillis: Long,
        readAtMillis: Long,
        extensionStatus: String
    ) {
        val path = "chat_threads/$threadId/messages/$messageId"
        try {
            val updates = mapOf(
                "deliveryStatus" to deliveryStatus,
                "deliveredAtMillis" to deliveredAtMillis,
                "readAtMillis" to readAtMillis,
                "extensionStatus" to extensionStatus,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("chat_threads")
                .document(threadId)
                .collection("messages")
                .document(messageId)
                .update(updates)
                .await()
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
        }
    }

    suspend fun listChatMessages(threadId: String, participantUid: String): List<CloudChatMessage> {
        val path = "chat_threads/$threadId/messages"
        return try {
            val snap = db.collection("chat_threads")
                .document(threadId)
                .collection("messages")
                .whereArrayContains("participantUids", participantUid)
                .get()
                .await()
            snap.documents.map { doc ->
                mapToChatMessage(doc.data.orEmpty(), doc.id, threadId)
            }.sortedBy { it.sentAtMillis }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            emptyList()
        }
    }

    open fun observeChatMessages(threadId: String, participantUid: String): Flow<List<CloudChatMessage>> {
        if (!isAvailable) return flowOf(emptyList())
        return callbackFlow {
            val path = "chat_threads/$threadId/messages"
            val registration: ListenerRegistration = db.collection("chat_threads")
                .document(threadId)
                .collection("messages")
                .whereArrayContains("participantUids", participantUid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        try {
                            handleFirestoreError(error, OperationType.LIST, path)
                        } catch (_: Exception) {
                        }
                        close(error)
                        return@addSnapshotListener
                    }
                    val items = snapshot?.documents.orEmpty().map { doc ->
                        mapToChatMessage(doc.data.orEmpty(), doc.id, threadId)
                    }.sortedBy { it.sentAtMillis }
                    trySend(items)
                }
            awaitClose { registration.remove() }
        }
    }

    /**
     * Deletes all cloud data owned by [userId] (profile + creator shared records + chat threads).
     */
    suspend fun deleteAllMyCloudData(
        userId: String,
        createdRemoteIds: List<String>,
        createdThreadIds: List<String> = emptyList()
    ) {
        for (remoteId in createdRemoteIds) {
            if (remoteId.isNotBlank()) {
                try {
                    val payments = db.collection("shared_records")
                        .document(remoteId)
                        .collection("partial_payments")
                        .whereArrayContains("participantUids", userId)
                        .get()
                        .await()
                    for (doc in payments.documents) {
                        if (doc.getString("recordedByUid") == userId) {
                            doc.reference.delete().await()
                        }
                    }
                    val audits = db.collection("shared_records")
                        .document(remoteId)
                        .collection("audit_trail")
                        .whereArrayContains("participantUids", userId)
                        .get()
                        .await()
                    for (doc in audits.documents) {
                        if (doc.getString("actorUid") == userId) {
                            doc.reference.delete().await()
                        }
                    }
                    deleteSharedRecord(remoteId)
                } catch (e: Exception) {
                    com.jyotirmoyb.udhaar.util.SafeLogger.w("CloudRepo", "Failed deleting shared record during cloud wipe", e)
                }
            }
        }
        for (threadId in createdThreadIds) {
            if (threadId.isNotBlank()) {
                try {
                    val msgs = db.collection("chat_threads")
                        .document(threadId)
                        .collection("messages")
                        .whereArrayContains("participantUids", userId)
                        .get()
                        .await()
                    for (doc in msgs.documents) {
                        if (doc.getString("senderUid") == userId) {
                            doc.reference.delete().await()
                        }
                    }
                    db.collection("chat_threads").document(threadId).delete().await()
                } catch (e: Exception) {
                    com.jyotirmoyb.udhaar.util.SafeLogger.w("CloudRepo", "Failed deleting chat thread during cloud wipe", e)
                }
            }
        }
        try {
            deleteUserProfile(userId)
        } catch (e: Exception) {
            com.jyotirmoyb.udhaar.util.SafeLogger.w("CloudRepo", "Failed deleting user profile during cloud wipe", e)
        }
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().deleteToken().await()
        } catch (e: Exception) {
            com.jyotirmoyb.udhaar.util.SafeLogger.w("CloudRepo", "Failed revoking FCM token during cloud wipe", e)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToChatThread(d: Map<String, Any>, fallbackId: String): CloudChatThread {
        val blockedSingle = (d["blockedByUid"] as? String).orEmpty()
        val reportedSingle = (d["reportedByUid"] as? String).orEmpty()
        return CloudChatThread(
            threadId = d["threadId"] as? String ?: fallbackId,
            scope = d["threadScope"] as? String ?: d["scope"] as? String ?: "TRANSACTION",
            remoteId = d["remoteRecordId"] as? String ?: d["remoteId"] as? String ?: "",
            partyName = d["partyName"] as? String ?: "",
            creatorUid = d["creatorUid"] as? String ?: "",
            counterpartyUid = d["counterpartyUid"] as? String ?: "",
            participantUids = (d["participantUids"] as? List<String>).orEmpty(),
            typingUserId = d["typingUid"] as? String ?: d["typingUserId"] as? String ?: "",
            typingUserName = d["typingUserName"] as? String ?: "",
            typingUpdatedAtMillis = (d["typingUpdatedAtMillis"] as? Number)?.toLong() ?: -1L,
            mutedByUids = (d["mutedByUids"] as? List<String>).orEmpty(),
            blockedByUids = if (blockedSingle.isNotBlank()) listOf(blockedSingle) else (d["blockedByUids"] as? List<String>).orEmpty(),
            reportedByUids = if (reportedSingle.isNotBlank()) listOf(reportedSingle) else (d["reportedByUids"] as? List<String>).orEmpty(),
            reportReason = d["reportReason"] as? String ?: "",
            lastMessagePreview = d["lastMessagePreview"] as? String ?: "",
            lastMessageAtMillis = (d["lastMessageAtMillis"] as? Number)?.toLong() ?: 0L,
            createdAt = d["createdAt"] as? Timestamp ?: Timestamp.now(),
            updatedAt = d["updatedAt"] as? Timestamp ?: Timestamp.now()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToChatMessage(d: Map<String, Any>, fallbackId: String, fallbackThreadId: String): CloudChatMessage {
        return CloudChatMessage(
            messageId = d["messageId"] as? String ?: fallbackId,
            threadId = d["threadId"] as? String ?: fallbackThreadId,
            remoteId = d["remoteId"] as? String ?: "",
            senderUid = d["senderUid"] as? String ?: "",
            senderName = d["senderName"] as? String ?: "",
            participantUids = (d["participantUids"] as? List<String>).orEmpty(),
            messageType = d["messageType"] as? String ?: "TEXT",
            textContent = d["bodyText"] as? String ?: d["textContent"] as? String ?: "",
            attachmentRef = d["attachmentUri"] as? String ?: d["attachmentRef"] as? String ?: "",
            attachmentMimeType = d["attachmentMimeType"] as? String ?: "",
            proposedDueDateMillis = (d["proposedDueDateMillis"] as? Number)?.toLong() ?: -1L,
            extensionStatus = d["extensionStatus"] as? String ?: "NONE",
            deliveryStatus = d["deliveryStatus"] as? String ?: "SENT",
            sentAtMillis = (d["sentAtMillis"] as? Number)?.toLong() ?: 0L,
            deliveredAtMillis = (d["deliveredAtMillis"] as? Number)?.toLong() ?: -1L,
            readAtMillis = (d["readAtMillis"] as? Number)?.toLong() ?: -1L,
            createdAt = d["createdAt"] as? Timestamp ?: Timestamp.now(),
            updatedAt = d["updatedAt"] as? Timestamp ?: Timestamp.now()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToRecord(d: Map<String, Any>, fallbackId: String): CloudSharedRecord {
        return CloudSharedRecord(
            remoteId = d["remoteId"] as? String ?: fallbackId,
            creatorUid = d["creatorUid"] as? String ?: "",
            counterpartyUid = d["counterpartyUid"] as? String ?: "",
            participantUids = (d["participantUids"] as? List<String>).orEmpty(),
            lenderName = d["lenderName"] as? String ?: "",
            borrowerName = d["borrowerName"] as? String ?: "",
            lenderPhone = d["lenderPhone"] as? String ?: "",
            borrowerPhone = d["borrowerPhone"] as? String ?: "",
            creatorRole = d["creatorRole"] as? String ?: "GIVEN",
            currency = d["currency"] as? String ?: "INR",
            principalAmount = (d["principalAmount"] as? Number)?.toDouble() ?: 0.0,
            amountPaid = (d["amountPaid"] as? Number)?.toDouble() ?: 0.0,
            paymentMode = d["paymentMode"] as? String ?: "CASH",
            isInterestEnabled = d["isInterestEnabled"] as? Boolean ?: false,
            interestType = d["interestType"] as? String ?: "SIMPLE",
            interestRate = (d["interestRate"] as? Number)?.toDouble() ?: 0.0,
            interestRatePeriod = d["interestRatePeriod"] as? String ?: "PER_ANNUM",
            compoundFrequency = d["compoundFrequency"] as? String ?: "YEARLY",
            startDateMillis = (d["startDateMillis"] as? Number)?.toLong() ?: 0L,
            expiryDateMillis = (d["expiryDateMillis"] as? Number)?.toLong() ?: -1L,
            contentHash = d["contentHash"] as? String ?: "",
            verificationStatus = d["verificationStatus"] as? String ?: "PENDING",
            verifiedAtMillis = (d["verifiedAtMillis"] as? Number)?.toLong() ?: -1L,
            disputeReason = d["disputeReason"] as? String ?: "",
            encryptedNotes = d["encryptedNotes"] as? String ?: "",
            attachmentRefs = (d["attachmentRefs"] as? List<String>).orEmpty(),
            isSettled = d["isSettled"] as? Boolean ?: false,
            createdAt = d["createdAt"] as? Timestamp ?: Timestamp.now(),
            updatedAt = d["updatedAt"] as? Timestamp ?: Timestamp.now()
        )
    }
}
