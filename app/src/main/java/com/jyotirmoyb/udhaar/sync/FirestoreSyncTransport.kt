package com.jyotirmoyb.udhaar.sync

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.jyotirmoyb.udhaar.security.TokenStore
import com.jyotirmoyb.udhaar.util.SafeLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Direct Cloud Firestore Sync Transport (Spark Mode)
 *
 * Implements SyncCloudTransport directly against the Cloud Firestore Android SDK:
 * - Operates 100% serverless on the Firebase Spark tier (zero Cloud Functions calls).
 * - Enforces owner-only scoping (/users/{uid}/records, /people, /events, /plans).
 * - Enforces monotonic revision increments: rev = existing.rev + 1.
 * - Calls user.reload() and getIdToken(true) before sync so email_verified claim is current.
 * - Maps failures to typed SyncError values (never misclassifying exceptions as CONFLICT).
 */
class FirestoreSyncTransport(
    private val firestoreOverride: FirebaseFirestore? = null,
    private val authOverride: FirebaseAuth? = null,
    private val tokenStore: TokenStore? = null
) : SyncCloudTransport {

    private val firestore: FirebaseFirestore
        get() = firestoreOverride ?: com.jyotirmoyb.udhaar.di.FirebaseModule.getFirestore()
            ?: throw SyncTransportException(SyncError.Unknown("Firestore unavailable"))

    private val auth: FirebaseAuth
        get() = authOverride ?: runCatching { FirebaseAuth.getInstance() }.getOrNull()
            ?: throw SyncTransportException(SyncError.Unauthenticated)

    companion object {
        private const val TAG = "FirestoreSyncTransport"

        private val ALLOWED_RECORD_KEYS = setOf(
            "id", "recordId", "syncId", "ownerUid", "uid", "partyId", "partySyncId",
            "partyName", "phoneNumber", "lenderName", "borrowerName",
            "principalAmountPaise", "amountPaise", "amountPaidPaise",
            "remainingAmountPaise", "interestAmountPaise", "currency", "direction",
            "transactionType", "paymentMode", "isInterestEnabled", "interestType",
            "interestRate", "interestRatePeriod", "compoundFrequency",
            "status", "verificationStatus", "remoteId", "contentHash",
            "note", "notes", "dueDateMs", "startDateMs",
            "settledAtMs", "deletedAtMs", "isSettled", "isDeleted", "deleted",
            "hlc", "deviceId", "rev", "clientRev", "createdAtMs", "updatedAtMs",
            "schemaVersion"
        )

        private val ALLOWED_PERSON_KEYS = setOf(
            "id", "personId", "syncId", "ownerUid", "uid", "name", "displayName",
            "phoneNumber", "contactPhone", "alternatePhoneNumber", "email", "upiId",
            "tagOrNotes", "note", "notes", "preferredCurrency", "language", "preferredLanguage",
            "linkedUserId", "isFavorite", "quietHoursOverride", "lastInteractionMs",
            "isArchived", "isDeleted", "deletedAtMs", "hlc", "deviceId",
            "rev", "clientRev", "createdAtMs", "updatedAtMs", "schemaVersion"
        )

        private val ALLOWED_EVENT_KEYS = setOf(
            "id", "eventId", "paymentId", "syncId", "ownerUid", "uid",
            "recordId", "recordSyncId", "transactionSyncId", "remotePaymentId", "eventType",
            "amountPaise", "paymentMode", "referenceNumber",
            "recordedByUserId", "recordedByName", "isAcknowledged", "acknowledgedBy", "acknowledgedAtMs",
            "note", "notes", "timestampMs", "paidAtMs", "createdAtMs", "updatedAtMs",
            "isDeleted", "deletedAtMs", "hlc", "deviceId", "rev", "clientRev", "schemaVersion"
        )

        private val ALLOWED_PLAN_KEYS = setOf(
            "id", "planId", "remotePlanId", "syncId", "ownerUid", "uid", "recordId", "recordSyncId", "transactionSyncId",
            "frequency", "installmentCount", "installmentAmountPaise", "totalAmountPaise", "totalAmountDuePaise",
            "interestMode", "flatInterestRate", "startDateMs", "nextDueDateMs", "isActive", "status",
            "installmentsJson", "proposedScheduleJson", "proposedInstallmentsJson", "scheduleProposalStatus",
            "note", "notes", "isDeleted", "deletedAtMs", "hlc", "deviceId", "rev", "clientRev",
            "createdAtMs", "updatedAtMs", "schemaVersion"
        )

        /**
         * Clamps a string to at most [maxBytes] UTF-8 bytes without splitting surrogate pairs
         * or multi-byte characters (critical for Hindi, Bengali, Assamese, Nepali scripts
         * against Firestore rules `.toUtf8().size()` limits).
         */
        fun clampUtf8Bytes(input: String, maxBytes: Int): String {
            if (maxBytes <= 0 || input.isEmpty()) return ""
            val bytes = input.toByteArray(Charsets.UTF_8)
            if (bytes.size <= maxBytes) return input
            var byteCount = 0
            var endIdx = 0
            while (endIdx < input.length) {
                val cp = input.codePointAt(endIdx)
                val cpLen = Character.charCount(cp)
                val cpBytes = when {
                    cp <= 0x7F -> 1
                    cp <= 0x7FF -> 2
                    cp <= 0xFFFF -> 3
                    else -> 4
                }
                if (byteCount + cpBytes > maxBytes) break
                byteCount += cpBytes
                endIdx += cpLen
            }
            return input.substring(0, endIdx)
        }

        suspend fun reloadAndVerifyAuthUser(
            auth: FirebaseAuth?,
            tokenStore: TokenStore? = null
        ): String {
            val user = auth?.currentUser ?: run {
                tokenStore?.setEmailVerifiedClaim(false)
                throw SyncTransportException(SyncError.Unauthenticated)
            }

            try {
                user.reload().await()
            } catch (e: Exception) {
                val mapped = mapThrowableToSyncError(e)
                if (mapped is SyncError.Unauthenticated) {
                    throw SyncTransportException(mapped, e)
                }
                if (mapped is SyncError.Network) {
                    throw SyncTransportException(mapped, e)
                }
            }

            val refreshedUser = auth.currentUser ?: throw SyncTransportException(SyncError.Unauthenticated)
            val tokenResult = try {
                refreshedUser.getIdToken(true).await()
            } catch (e: Exception) {
                val mapped = mapThrowableToSyncError(e)
                throw SyncTransportException(mapped, e)
            }

            val isGoogleProvider = refreshedUser.providerData.any {
                it.providerId.equals("google.com", ignoreCase = true)
            }
            val tokenClaimVerified = (tokenResult?.claims?.get("email_verified") as? Boolean) == true
            val isVerified = refreshedUser.isEmailVerified || tokenClaimVerified || isGoogleProvider
            tokenStore?.setEmailVerifiedClaim(isVerified)

            if (!isVerified) {
                SafeLogger.w(TAG, "Sync blocked: User email is not verified after reload/getIdToken(true).")
                throw SyncTransportException(SyncError.EmailNotVerified)
            }

            return refreshedUser.uid
        }

        fun mapThrowableToSyncError(t: Throwable): SyncError {
            if (t is SyncTransportException) return t.syncError
            if (t is FirebaseFirestoreException) {
                return when (t.code) {
                    FirebaseFirestoreException.Code.UNAUTHENTICATED -> SyncError.Unauthenticated
                    FirebaseFirestoreException.Code.PERMISSION_DENIED -> SyncError.PermissionDenied
                    FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED -> SyncError.ResourceExhausted
                    FirebaseFirestoreException.Code.UNAVAILABLE,
                    FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                    FirebaseFirestoreException.Code.ABORTED,
                    FirebaseFirestoreException.Code.CANCELLED -> SyncError.Network
                    else -> SyncError.Unknown("${t.code}: ${t.message ?: ""}".trim())
                }
            }
            if (t is SocketTimeoutException || t is UnknownHostException || t is IOException) {
                return SyncError.Network
            }
            val msg = t.message.orEmpty()
            return when {
                msg.contains("UNAUTHENTICATED", ignoreCase = true) ||
                    msg.contains("Authentication required", ignoreCase = true) ||
                    msg.contains("not signed in", ignoreCase = true) -> SyncError.Unauthenticated
                msg.contains("EMAIL_NOT_VERIFIED", ignoreCase = true) ||
                    msg.contains("Email verification required", ignoreCase = true) ||
                    msg.contains("email is not verified", ignoreCase = true) -> SyncError.EmailNotVerified
                msg.contains("PERMISSION_DENIED", ignoreCase = true) ||
                    msg.contains("Missing or insufficient permissions", ignoreCase = true) -> SyncError.PermissionDenied
                msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                    msg.contains("quota", ignoreCase = true) -> SyncError.ResourceExhausted
                msg.contains("UNAVAILABLE", ignoreCase = true) ||
                    msg.contains("network", ignoreCase = true) ||
                    msg.contains("Unable to resolve host", ignoreCase = true) -> SyncError.Network
                else -> SyncError.Unknown(msg.ifBlank { t.javaClass.simpleName })
            }
        }

        fun documentToDeltaEntry(
            entity: String,
            doc: DocumentSnapshot,
            fallbackCursor: Long
        ): SyncDeltaEntryDto? {
            val data = doc.data ?: return null
            val updatedAt = doc.getLong("updatedAtMs")
                ?: doc.getLong("createdAtMs")
                ?: (data["timestampMs"] as? Number)?.toLong()
                ?: fallbackCursor
            val deletedAtMs = (data["deletedAtMs"] as? Number)?.toLong()
            val isDeleted = data["isDeleted"] == true ||
                data["deleted"] == true ||
                (deletedAtMs != null && deletedAtMs > 0L) ||
                (data["eventType"] as? String) == "PAYMENT_DELETED"

            return SyncDeltaEntryDto(
                seq = updatedAt,
                entity = entity,
                syncId = doc.id,
                op = if (isDeleted) "DELETE" else "UPSERT",
                fields = data,
                serverRev = doc.getLong("rev") ?: 1L,
                hlc = data["hlc"]?.toString() ?: "",
                deviceId = data["deviceId"]?.toString() ?: "cloud",
                timestampMs = updatedAt
            )
        }
    }

    override suspend fun pushMutations(request: SyncPushRequest): SyncPushResponse = withContext(Dispatchers.IO) {
        val uid = reloadAndVerifyAuthUser(auth, tokenStore)
        val results = mutableListOf<SyncPushResultDto>()

        try {
            for (change in request.changes) {
                results.add(applySingleMutation(uid, change, request.deviceId))
            }
            SyncPushResponse(results = results)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val syncError = mapThrowableToSyncError(t)
            SafeLogger.w(TAG, "Sync push failed with ${syncError.code}: ${syncError.userMessage}")
            throw SyncTransportException(syncError, t)
        }
    }

    private suspend fun applySingleMutation(
        uid: String,
        change: SyncMutationDto,
        deviceId: String
    ): SyncPushResultDto {
        return when (change.entity.lowercase()) {
            "record", "transaction" -> pushRecordMutation(uid, change, deviceId)
            "person", "people" -> pushPersonMutation(uid, change, deviceId)
            "payment", "event" -> pushEventMutation(uid, change, deviceId)
            "plan", "installment_plan" -> pushPlanMutation(uid, change, deviceId)
            else -> {
                SafeLogger.w(TAG, "Unknown sync entity: ${change.entity}")
                SyncPushResultDto(
                    syncId = change.syncId,
                    status = "REJECTED",
                    reason = "Unsupported entity type: ${change.entity}"
                )
            }
        }
    }

    private suspend fun setWithMonotonicRevRetry(
        docRef: com.google.firebase.firestore.DocumentReference,
        buildFields: (DocumentSnapshot, Long) -> Map<String, Any?>
    ): Long {
        suspend fun attempt(snap: DocumentSnapshot): Long {
            val existingRev = if (snap.exists()) snap.getLong("rev") ?: 0L else 0L
            val nextRev = existingRev + 1L
            val payload = buildFields(snap, nextRev)
            docRef.set(payload, SetOptions.merge()).await()
            return nextRev
        }

        val initialSnap = docRef.get().await()
        return try {
            attempt(initialSnap)
        } catch (e: FirebaseFirestoreException) {
            // If local Firestore cache held a stale `rev` (another device incremented it),
            // rules reject with PERMISSION_DENIED (or transaction ABORTED). Re-fetch from server once.
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                e.code == FirebaseFirestoreException.Code.ABORTED
            ) {
                val freshSnap = try {
                    docRef.get(Source.SERVER).await()
                } catch (_: Exception) {
                    throw e
                }
                val initialRev = if (initialSnap.exists()) initialSnap.getLong("rev") ?: 0L else 0L
                val freshRev = if (freshSnap.exists()) freshSnap.getLong("rev") ?: 0L else 0L
                if (freshSnap.exists() != initialSnap.exists() || freshRev != initialRev) {
                    SafeLogger.i(TAG, "Retrying monotonic rev write after server refresh ($initialRev -> $freshRev)")
                    attempt(freshSnap)
                } else {
                    throw e
                }
            } else {
                throw e
            }
        }
    }

    private suspend fun pushRecordMutation(
        uid: String,
        change: SyncMutationDto,
        deviceId: String
    ): SyncPushResultDto {
        val docRef = firestore.collection("users").document(uid).collection("records").document(change.syncId)
        val nextRev = setWithMonotonicRevRetry(docRef) { snap, rev ->
            val now = System.currentTimeMillis()
            val fields = sanitizeFirestoreMap(change.fields)
            fields["schemaVersion"] = SYNC_SCHEMA_VERSION
            fields["id"] = change.syncId
            fields["recordId"] = change.syncId
            fields["ownerUid"] = uid
            fields["uid"] = uid
            fields["rev"] = rev
            fields["hlc"] = clampUtf8Bytes(change.hlc, 128)
            fields["deviceId"] = clampUtf8Bytes(deviceId, 128)
            fields["updatedAtMs"] = now
            if (!snap.exists()) {
                fields["createdAtMs"] = ((fields["createdAtMs"] as? Number)?.toLong() ?: now).coerceAtLeast(0L)
            } else {
                val existingCreatedAt = snap.getLong("createdAtMs")
                if (existingCreatedAt != null && existingCreatedAt >= 0L) {
                    fields["createdAtMs"] = existingCreatedAt
                }
            }

            clampStringField(fields, "id", 128)
            clampStringField(fields, "recordId", 128)
            clampStringField(fields, "syncId", 128)
            clampStringField(fields, "partyId", 128)
            clampStringField(fields, "partySyncId", 128)
            clampStringField(fields, "partyName", 200)
            clampStringField(fields, "phoneNumber", 32)
            clampStringField(fields, "lenderName", 120)
            clampStringField(fields, "borrowerName", 120)
            clampStringField(fields, "note", 1000)
            clampStringField(fields, "notes", 1000)
            clampStringField(fields, "remoteId", 128)
            clampStringField(fields, "contentHash", 128)

            fields.keys.retainAll(ALLOWED_RECORD_KEYS)
            fields
        }
        return SyncPushResultDto(syncId = change.syncId, status = "ACCEPTED", serverRev = nextRev)
    }

    private suspend fun pushPersonMutation(
        uid: String,
        change: SyncMutationDto,
        deviceId: String
    ): SyncPushResultDto {
        val docRef = firestore.collection("users").document(uid).collection("people").document(change.syncId)
        val nextRev = setWithMonotonicRevRetry(docRef) { snap, rev ->
            val now = System.currentTimeMillis()
            val fields = sanitizeFirestoreMap(change.fields)
            fields["schemaVersion"] = SYNC_SCHEMA_VERSION
            fields["id"] = change.syncId
            fields["personId"] = change.syncId
            fields["ownerUid"] = uid
            fields["uid"] = uid
            fields["rev"] = rev
            fields["hlc"] = clampUtf8Bytes(change.hlc, 128)
            fields["deviceId"] = clampUtf8Bytes(deviceId, 128)
            fields["updatedAtMs"] = now
            if (!snap.exists()) {
                fields["createdAtMs"] = ((fields["createdAtMs"] as? Number)?.toLong() ?: now).coerceAtLeast(0L)
            } else {
                val existingCreatedAt = snap.getLong("createdAtMs")
                if (existingCreatedAt != null && existingCreatedAt >= 0L) {
                    fields["createdAtMs"] = existingCreatedAt
                }
            }

            val rawName = (fields["name"] as? String).orEmpty().trim().ifBlank { "Party" }
            fields["name"] = clampUtf8Bytes(rawName, 120).ifBlank { "Party" }
            clampStringField(fields, "id", 128)
            clampStringField(fields, "personId", 128)
            clampStringField(fields, "syncId", 128)
            clampStringField(fields, "displayName", 120)
            clampStringField(fields, "phoneNumber", 32)
            clampStringField(fields, "contactPhone", 32)
            clampStringField(fields, "alternatePhoneNumber", 32)
            clampStringField(fields, "upiId", 128)
            clampStringField(fields, "email", 254)
            clampStringField(fields, "tagOrNotes", 250)
            clampStringField(fields, "note", 500)
            clampStringField(fields, "notes", 500)
            clampStringField(fields, "language", 16)
            clampStringField(fields, "preferredLanguage", 16)
            clampStringField(fields, "linkedUserId", 128)
            (fields["preferredCurrency"] as? String)?.let { cur ->
                fields["preferredCurrency"] = if (cur.equals("NPR", ignoreCase = true)) "NPR" else "INR"
            }

            fields.keys.retainAll(ALLOWED_PERSON_KEYS)
            fields
        }
        return SyncPushResultDto(syncId = change.syncId, status = "ACCEPTED", serverRev = nextRev)
    }

    private suspend fun pushEventMutation(
        uid: String,
        change: SyncMutationDto,
        deviceId: String
    ): SyncPushResultDto {
        // Events are strictly append-only in Spark Mode (/users/{uid}/events/{eventId}: create only)
        val docRef = firestore.collection("users").document(uid).collection("events").document(change.syncId)
        val existingSnap = docRef.get().await()
        if (existingSnap.exists()) {
            return SyncPushResultDto(
                syncId = change.syncId,
                status = "ACCEPTED",
                serverRev = existingSnap.getLong("rev") ?: 1L
            )
        }

        val now = System.currentTimeMillis()
        val fields = sanitizeFirestoreMap(change.fields)
        fields["schemaVersion"] = SYNC_SCHEMA_VERSION
        fields["id"] = change.syncId
        fields["eventId"] = change.syncId
        fields["ownerUid"] = uid
        fields["uid"] = uid
        fields["hlc"] = clampUtf8Bytes(change.hlc, 128)
        fields["deviceId"] = clampUtf8Bytes(deviceId, 128)
        fields.putIfAbsent("eventType", "PAYMENT")
        (fields["paymentMode"] as? String)?.let { rawMode ->
            fields["paymentMode"] = normalizeEventPaymentMode(rawMode)
        }
        clampStringField(fields, "id", 128)
        clampStringField(fields, "eventId", 128)
        clampStringField(fields, "paymentId", 128)
        clampStringField(fields, "syncId", 128)
        clampStringField(fields, "recordId", 128)
        clampStringField(fields, "recordSyncId", 128)
        clampStringField(fields, "transactionSyncId", 128)
        clampStringField(fields, "remotePaymentId", 128)
        clampStringField(fields, "recordedByUserId", 128)
        clampStringField(fields, "recordedByName", 120)
        clampStringField(fields, "acknowledgedBy", 120)
        clampStringField(fields, "note", 500)
        clampStringField(fields, "notes", 500)
        clampStringField(fields, "referenceNumber", 64)
        fields["rev"] = 1L
        fields["createdAtMs"] = ((fields["createdAtMs"] as? Number)?.toLong() ?: now).coerceAtLeast(0L)
        fields["updatedAtMs"] = now
        fields.keys.retainAll(ALLOWED_EVENT_KEYS)

        try {
            docRef.set(fields).await()
        } catch (e: FirebaseFirestoreException) {
            // If event already existed on server (stale local cache missed it), treat append-only duplicate as ACCEPTED
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
            ) {
                val serverSnap = runCatching { docRef.get(Source.SERVER).await() }.getOrNull()
                if (serverSnap != null && serverSnap.exists()) {
                    return SyncPushResultDto(
                        syncId = change.syncId,
                        status = "ACCEPTED",
                        serverRev = serverSnap.getLong("rev") ?: 1L
                    )
                }
            }
            throw e
        }
        return SyncPushResultDto(syncId = change.syncId, status = "ACCEPTED", serverRev = 1L)
    }

    private suspend fun pushPlanMutation(
        uid: String,
        change: SyncMutationDto,
        deviceId: String
    ): SyncPushResultDto {
        val docRef = firestore.collection("users").document(uid).collection("plans").document(change.syncId)
        val nextRev = setWithMonotonicRevRetry(docRef) { snap, rev ->
            val now = System.currentTimeMillis()
            val fields = sanitizeFirestoreMap(change.fields)
            fields["schemaVersion"] = SYNC_SCHEMA_VERSION
            fields["id"] = change.syncId
            fields["planId"] = change.syncId
            fields["ownerUid"] = uid
            fields["uid"] = uid
            fields["rev"] = rev
            fields["hlc"] = clampUtf8Bytes(change.hlc, 128)
            fields["deviceId"] = clampUtf8Bytes(deviceId, 128)
            fields["updatedAtMs"] = now
            if (!snap.exists()) {
                fields["createdAtMs"] = ((fields["createdAtMs"] as? Number)?.toLong() ?: now).coerceAtLeast(0L)
            } else {
                val existingCreatedAt = snap.getLong("createdAtMs")
                if (existingCreatedAt != null && existingCreatedAt >= 0L) {
                    fields["createdAtMs"] = existingCreatedAt
                }
            }

            clampStringField(fields, "id", 128)
            clampStringField(fields, "planId", 128)
            clampStringField(fields, "syncId", 128)
            clampStringField(fields, "recordId", 128)
            clampStringField(fields, "recordSyncId", 128)
            clampStringField(fields, "transactionSyncId", 128)
            clampStringField(fields, "frequency", 32)
            clampStringField(fields, "interestMode", 32)
            clampStringField(fields, "status", 32)
            clampStringField(fields, "remotePlanId", 128)
            clampStringField(fields, "scheduleProposalStatus", 32)
            clampStringField(fields, "proposedScheduleJson", 8000)
            clampStringField(fields, "proposedInstallmentsJson", 8000)
            clampStringField(fields, "installmentsJson", 8000)
            clampStringField(fields, "note", 500)
            clampStringField(fields, "notes", 500)

            fields.keys.retainAll(ALLOWED_PLAN_KEYS)
            fields
        }
        return SyncPushResultDto(syncId = change.syncId, status = "ACCEPTED", serverRev = nextRev)
    }

    private fun normalizeEventPaymentMode(rawMode: String): String = when (rawMode.trim().uppercase()) {
        "CASH", "ONLINE", "UPI", "PARTY_ACCOUNT", "BANK_TRANSFER", "CHEQUE", "OTHER" -> rawMode.trim().uppercase()
        else -> "OTHER"
    }

    private fun sanitizeFirestoreMap(raw: Map<String, Any?>): MutableMap<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        for ((k, v) in raw) {
            if (v == org.json.JSONObject.NULL) {
                map[k] = null
            } else {
                map[k] = v
            }
        }
        return map
    }

    private fun clampStringField(fields: MutableMap<String, Any?>, key: String, maxBytes: Int) {
        (fields[key] as? String)?.let { fields[key] = clampUtf8Bytes(it, maxBytes) }
    }

    override suspend fun pullDeltas(cursor: Long, limit: Int): SyncPullResponse = withContext(Dispatchers.IO) {
        val uid = reloadAndVerifyAuthUser(auth, tokenStore)
        val deltas = mutableListOf<SyncDeltaEntryDto>()
        var maxCursor = cursor
        var anyHasMore = false

        try {
            val userDoc = firestore.collection("users").document(uid)
            val collectionMappings = listOf(
                "people" to "person",
                "records" to "record",
                "plans" to "plan",
                "events" to "payment"
            )

            for ((collectionName, entityName) in collectionMappings) {
                val querySnap = userDoc.collection(collectionName)
                    .whereGreaterThan("updatedAtMs", cursor)
                    .orderBy("updatedAtMs", Query.Direction.ASCENDING)
                    .limit(limit.toLong())
                    .get()
                    .await()

                if (querySnap.size() >= limit) {
                    anyHasMore = true
                }

                for (doc in querySnap.documents) {
                    val delta = documentToDeltaEntry(entityName, doc, cursor) ?: continue
                    if (delta.seq > maxCursor) {
                        maxCursor = delta.seq
                    }
                    deltas.add(delta)
                }
            }

            SyncPullResponse(
                changes = deltas,
                nextCursor = maxCursor,
                hasMore = anyHasMore
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val syncError = mapThrowableToSyncError(t)
            SafeLogger.w(TAG, "Sync pull failed with ${syncError.code}: ${syncError.userMessage}")
            throw SyncTransportException(syncError, t)
        }
    }

    /**
     * Pushes the signed-in user's own profile (name, phone number, UPI ID, currency) to `/users/{uid}`
     * following the strict Spark rules schema (`validUser(uid)` with monotonic `rev`).
     */
    suspend fun pushUserProfile(profile: CloudUserSyncProfile): Boolean = withContext(Dispatchers.IO) {
        val uid = reloadAndVerifyAuthUser(auth, tokenStore)
        val docRef = firestore.collection("users").document(uid)

        val cleanPhone = clampUtf8Bytes(profile.phoneNumber.trim(), 32)
        val cleanName = clampUtf8Bytes(profile.displayName.trim(), 256)
        val cleanEmail = clampUtf8Bytes(profile.email.trim(), 254)
        val cleanUpi = clampUtf8Bytes(profile.upiId.trim(), 128)
        val cleanCurrency = if (profile.defaultCurrency == "NPR") "NPR" else "INR"
        val cleanDeviceId = clampUtf8Bytes(profile.deviceId.trim(), 128)

        setWithMonotonicRevRetry(docRef) { snap, nextRev ->
            val now = System.currentTimeMillis()
            val payload = mutableMapOf<String, Any>(
                "uid" to uid,
                "ownerUid" to uid,
                "rev" to nextRev,
                "updatedAtMs" to now,
                "cloudSyncEnabled" to profile.cloudSyncEnabled,
                "currency" to cleanCurrency,
                "defaultCurrency" to cleanCurrency,
                "schemaVersion" to SYNC_SCHEMA_VERSION
            )
            if (!snap.exists()) {
                payload["createdAtMs"] = now
            } else {
                val existingCreatedAt = snap.getLong("createdAtMs")
                if (existingCreatedAt != null && existingCreatedAt > 0L) {
                    payload["createdAtMs"] = existingCreatedAt
                }
            }
            if (cleanEmail.isNotBlank()) payload["email"] = cleanEmail
            if (cleanName.isNotBlank()) payload["displayName"] = cleanName
            if (cleanPhone.isNotBlank()) {
                payload["phoneNumber"] = cleanPhone
                payload["contactPhone"] = cleanPhone
            }
            if (cleanUpi.isNotBlank()) payload["upiId"] = cleanUpi
            if (cleanDeviceId.isNotBlank()) payload["deviceId"] = cleanDeviceId
            payload
        }
        true
    }

    /**
     * Pulls the signed-in user's own profile (name, phone number, UPI ID, currency) from `/users/{uid}`.
     */
    suspend fun pullUserProfile(): CloudUserSyncProfile? = withContext(Dispatchers.IO) {
        val uid = reloadAndVerifyAuthUser(auth, tokenStore)
        val snap = firestore.collection("users").document(uid).get().await()
        if (!snap.exists()) return@withContext null
        val phone = snap.getString("phoneNumber").orEmpty()
            .ifBlank { snap.getString("contactPhone").orEmpty() }
            .trim()
        CloudUserSyncProfile(
            uid = uid,
            displayName = snap.getString("displayName").orEmpty().trim(),
            email = snap.getString("email").orEmpty().trim(),
            phoneNumber = phone,
            upiId = snap.getString("upiId").orEmpty().trim(),
            defaultCurrency = snap.getString("defaultCurrency").orEmpty()
                .ifBlank { snap.getString("currency").orEmpty() }
                .ifBlank { "INR" },
            cloudSyncEnabled = snap.getBoolean("cloudSyncEnabled") ?: false,
            deviceId = snap.getString("deviceId").orEmpty(),
            updatedAtMs = snap.getLong("updatedAtMs") ?: 0L
        )
    }
}

data class CloudUserSyncProfile(
    val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val phoneNumber: String = "",
    val upiId: String = "",
    val defaultCurrency: String = "INR",
    val cloudSyncEnabled: Boolean = false,
    val deviceId: String = "",
    val updatedAtMs: Long = 0L
)


