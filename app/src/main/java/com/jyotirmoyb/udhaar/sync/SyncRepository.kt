package com.jyotirmoyb.udhaar.sync

import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.InstallmentFrequency
import com.jyotirmoyb.udhaar.data.InstallmentInterestMode
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.InstallmentPlanStatus
import com.jyotirmoyb.udhaar.data.InstallmentStatus
import com.jyotirmoyb.udhaar.data.PartialPayment
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.SyncOutboxDao
import com.jyotirmoyb.udhaar.data.SyncStatus
import com.jyotirmoyb.udhaar.data.UdhaarDao
import com.jyotirmoyb.udhaar.security.TokenStore
import com.jyotirmoyb.udhaar.util.SafeLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min
import kotlin.math.pow

interface SyncCloudTransport {
    suspend fun pushMutations(request: SyncPushRequest): SyncPushResponse
    suspend fun pullDeltas(cursor: Long, limit: Int = 100): SyncPullResponse
}

class SyncRepository(
    private val dao: UdhaarDao,
    private val outboxDao: SyncOutboxDao,
    private val transport: SyncCloudTransport? = null,
    private val tokenStore: TokenStore? = null,
    val syncEnqueuer: SyncEnqueuer = SyncEnqueuer(dao),
    private val retryBaseDelayMs: Long = 1000L,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private var lastPulledCursor: Long = tokenStore?.getLastSyncCursor() ?: 0L

    private val _lastSyncError = MutableStateFlow<SyncError?>(
        SyncError.fromCode(
            tokenStore?.getLastSyncErrorCode(),
            tokenStore?.getLastSyncErrorMessage().orEmpty()
        )
    )
    val lastSyncError: StateFlow<SyncError?> = _lastSyncError.asStateFlow()

    private val recentErrorLog = CopyOnWriteArrayList<String>()

    @Volatile
    private var errorSequence: Long = 0L

    fun getLocalHlc(): Hlc = syncEnqueuer.getLocalHlc()

    fun getLastPulledCursor(): Long = lastPulledCursor

    fun getPendingOutboxCountFlow(): Flow<Int> = outboxDao.getPendingCountFlow()

    fun getRecentErrors(): List<String> = recentErrorLog.toList()

    suspend fun countLocalOnlyBackfillCandidates(): Int = withContext(Dispatchers.IO) {
        syncEnqueuer.countLocalOnlyBackfillCandidates()
    }

    suspend fun enqueueAllLocalOnlyRows(): Int = withContext(Dispatchers.IO) {
        syncEnqueuer.enqueueAllLocalOnlyRows()
    }

    fun recordSyncError(error: SyncError) {
        val now = nowProvider()
        errorSequence += 1L
        _lastSyncError.value = error
        tokenStore?.setLastSyncError(
            code = error.code,
            message = error.userMessage,
            fix = error.fixSuggestion,
            timestamp = now
        )
        val entry = "[$now] ${error.code}: ${error.userMessage}"
        recentErrorLog.add(0, entry)
        while (recentErrorLog.size > 20) {
            recentErrorLog.removeAt(recentErrorLog.size - 1)
        }
    }

    fun clearSyncError() {
        _lastSyncError.value = null
        tokenStore?.clearLastSyncError()
    }

    suspend fun getDiagnosticsSnapshot(
        databaseId: String = "default",
        signedInUidOverride: String? = null,
        emailVerifiedClaimOverride: Boolean? = null
    ): SyncDiagnosticsSnapshot = withContext(Dispatchers.IO) {
        val allOutbox = outboxDao.getAllSnapshot().filter { it.entity != "guest_action_sync" }
        val pendingCount = allOutbox.count { it.status == "PENDING" || it.status == "FAILED" }
        val localOnlyCount = syncEnqueuer.countLocalOnlyBackfillCandidates()
        val storedError = _lastSyncError.value ?: SyncError.fromCode(
            tokenStore?.getLastSyncErrorCode(),
            tokenStore?.getLastSyncErrorMessage().orEmpty()
        )
        SyncDiagnosticsSnapshot(
            signedInUid = signedInUidOverride ?: tokenStore?.getUserId(),
            email = tokenStore?.getEmail(),
            emailVerifiedClaim = emailVerifiedClaimOverride ?: (tokenStore?.isEmailVerifiedClaim() ?: false),
            databaseId = databaseId,
            isCloudSyncEnabled = tokenStore?.isCloudSyncEnabled() ?: false,
            outboxPendingCount = pendingCount,
            outboxTotalCount = allOutbox.size,
            localOnlyBackfillCount = localOnlyCount,
            lastSyncTimestampMs = tokenStore?.getLastSyncTimestamp() ?: 0L,
            lastCursor = lastPulledCursor,
            lastError = storedError,
            lastErrorTimestampMs = tokenStore?.getLastSyncErrorTimestamp() ?: 0L,
            recentErrors = recentErrorLog.toList()
        )
    }

    // -------------------------------------------------------------------------
    // Sync Hub: Drain Outbox & Pull Deltas
    // -------------------------------------------------------------------------
    suspend fun drainOutbox(): Int = withContext(Dispatchers.IO) {
        if (transport == null) return@withContext 0
        if (tokenStore != null && (!tokenStore.isSignedIn() || !tokenStore.isCloudSyncEnabled())) {
            SafeLogger.i("SyncRepository", "Cloud sync disabled or signed out. Skipping outbox drain.")
            return@withContext 0
        }

        val now = nowProvider()
        val pending = outboxDao.getPendingMutations(now = now, limit = 100)
            .filter { it.entity != "guest_action_sync" }
        if (pending.isEmpty()) return@withContext 0

        val dtos = pending.map { entry ->
            val json = JSONObject(entry.payloadJson)
            val fieldsMap = mutableMapOf<String, Any?>()
            json.keys().forEach { k ->
                val v = json.opt(k)
                fieldsMap[k] = if (v == JSONObject.NULL) null else v
            }
            SyncMutationDto(
                entity = entry.entity,
                syncId = entry.syncId,
                op = entry.op,
                fields = fieldsMap,
                clientRev = entry.clientRev,
                hlc = entry.hlc,
                idempotencyKey = entry.idempotencyKey
            )
        }

        try {
            val response = transport.pushMutations(
                SyncPushRequest(
                    deviceId = tokenStore?.getDeviceId() ?: syncEnqueuer.getLocalHlc().deviceId,
                    changes = dtos
                )
            )

            var acceptedCount = 0
            var hadConflict = false

            for (i in response.results.indices) {
                val res = response.results[i]
                val outboxItem = pending.getOrNull(i) ?: continue

                when (res.status) {
                    "ACCEPTED" -> {
                        acceptedCount++
                        outboxDao.deleteById(outboxItem.id)
                        markEntitySyncedAfterPush(outboxItem.entity, outboxItem.syncId, outboxItem.payloadJson, res.serverRev)
                    }
                    "CONFLICT" -> {
                        hadConflict = true
                        outboxDao.deleteById(outboxItem.id)
                        val tx = dao.getTransactionBySyncId(outboxItem.syncId)
                        val details = res.reason ?: res.conflictDetails?.toString().orEmpty()
                        if (tx != null) {
                            dao.updateTransaction(
                                tx.copy(
                                    syncStatus = SyncStatus.CONFLICT,
                                    disputeReason = "Server conflict: $details"
                                )
                            )
                        }
                        recordSyncError(SyncError.Conflict(details))
                    }
                    "REJECTED" -> {
                        outboxDao.deleteById(outboxItem.id)
                        SafeLogger.w("SyncRepository", "Mutation ${outboxItem.syncId} rejected by server: ${res.reason}")
                    }
                }
            }

            if (acceptedCount > 0 && !hadConflict) {
                clearSyncError()
            }
            response.results.size
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val syncError = FirestoreSyncTransport.mapThrowableToSyncError(t)
            recordSyncError(syncError)
            SafeLogger.e("SyncRepository", "Outbox drain failed (${syncError.code}), applying exponential backoff", t)
            val failureNow = nowProvider()
            for (item in pending) {
                val nextAttempt = item.attempts + 1
                val backoffMs = if (retryBaseDelayMs <= 0L) {
                    0L
                } else {
                    val baseDelay = min(retryBaseDelayMs * 2.0.pow((nextAttempt - 1).toDouble()).toLong(), 30000L)
                    val jitter = (Math.random() * 250L).toLong()
                    baseDelay + jitter
                }
                outboxDao.update(
                    item.copy(
                        status = "FAILED",
                        attempts = nextAttempt,
                        nextRetryAtMs = failureNow + backoffMs
                    )
                )
            }
            0
        }
    }

    private suspend fun markEntitySyncedAfterPush(
        entity: String,
        syncId: String,
        payloadJson: String,
        serverRev: Long?
    ) {
        when (entity.lowercase()) {
            "record", "transaction" -> {
                val tx = dao.getTransactionBySyncId(syncId)
                if (tx != null) {
                    dao.updateTransaction(
                        tx.copy(
                            serverRev = serverRev ?: (tx.serverRev + 1L),
                            syncStatus = SyncStatus.SYNCED
                        )
                    )
                }
            }
            "person", "people" -> {
                val party = dao.getPartyBySyncId(syncId)
                if (party != null) {
                    dao.updateParty(
                        party.copy(
                            serverRev = serverRev ?: (party.serverRev + 1L),
                            syncStatus = SyncStatus.SYNCED
                        )
                    )
                }
            }
            "payment", "event" -> {
                val targetPaySyncId = runCatching {
                    JSONObject(payloadJson).optString("paymentId")
                }.getOrDefault("").ifBlank { syncId }
                val pay = dao.getPartialPaymentBySyncId(targetPaySyncId)
                    ?: dao.getPartialPaymentBySyncId(syncId)
                if (pay != null) {
                    dao.updatePartialPayment(
                        pay.copy(
                            serverRev = serverRev ?: (pay.serverRev + 1L),
                            syncStatus = SyncStatus.SYNCED
                        )
                    )
                }
            }
            "plan", "installment_plan" -> {
                val plan = dao.getInstallmentPlanBySyncId(syncId)
                if (plan != null) {
                    dao.updateInstallmentPlan(
                        plan.copy(
                            serverRev = serverRev ?: (plan.serverRev + 1L),
                            syncStatus = SyncStatus.SYNCED
                        )
                    )
                    val installments = dao.getInstallmentsForPlanSnapshot(plan.id)
                    for (inst in installments) {
                        if (inst.syncStatus != SyncStatus.SYNCED) {
                            dao.updateInstallment(inst.copy(syncStatus = SyncStatus.SYNCED))
                        }
                    }
                }
            }
        }
    }

    suspend fun pullDeltas(): Int = withContext(Dispatchers.IO) {
        if (transport == null) return@withContext 0
        if (tokenStore != null && (!tokenStore.isSignedIn() || !tokenStore.isCloudSyncEnabled())) {
            SafeLogger.i("SyncRepository", "Cloud sync disabled or signed out. Skipping delta pull.")
            return@withContext 0
        }
        try {
            val response = transport.pullDeltas(cursor = lastPulledCursor, limit = 100)
            if (response.changes.isEmpty()) {
                return@withContext 0
            }

            val applied = applyRemoteDeltas(response.changes)
            if (response.nextCursor > lastPulledCursor) {
                lastPulledCursor = response.nextCursor
                tokenStore?.setLastSyncCursor(lastPulledCursor)
            }
            applied
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val syncError = FirestoreSyncTransport.mapThrowableToSyncError(t)
            recordSyncError(syncError)
            SafeLogger.e("SyncRepository", "Delta pull failed (${syncError.code})", t)
            0
        }
    }

    suspend fun applyRemoteDeltas(changes: List<SyncDeltaEntryDto>): Int = withContext(Dispatchers.IO) {
        if (changes.isEmpty()) return@withContext 0

        val entityPriority = mapOf(
            "person" to 0,
            "people" to 0,
            "record" to 1,
            "transaction" to 1,
            "plan" to 2,
            "installment_plan" to 2,
            "payment" to 3,
            "event" to 3
        )
        val orderedChanges = changes.sortedWith(
            compareBy<SyncDeltaEntryDto> { entityPriority[it.entity.lowercase()] ?: 4 }
                .thenBy { it.seq }
        )

        var maxSeq = lastPulledCursor
        for (change in orderedChanges) {
            when (change.entity.lowercase()) {
                "person", "people" -> applyRemotePersonDelta(change)
                "record", "transaction" -> applyRemoteRecordDelta(change)
                "plan", "installment_plan" -> applyRemotePlanDelta(change)
                "payment", "event" -> applyRemotePaymentDelta(change)
            }

            if (change.hlc.isNotBlank()) {
                syncEnqueuer.advanceHlc(change.hlc)
            }
            if (change.seq > maxSeq) {
                maxSeq = change.seq
            }
        }

        if (maxSeq > lastPulledCursor) {
            lastPulledCursor = maxSeq
            tokenStore?.setLastSyncCursor(lastPulledCursor)
        }

        orderedChanges.size
    }

    private suspend fun applyRemotePersonDelta(change: SyncDeltaEntryDto) {
        val deletedAtMs = extractDeletedAtMs(change)
        val existingBySyncId = dao.getPartyBySyncId(change.syncId)
        val incomingName = (change.fields["name"] as? String)?.trim()
            ?: (change.fields["displayName"] as? String)?.trim()
            ?: ""
        val existingParty = existingBySyncId
            ?: (if (incomingName.isNotBlank()) dao.getPartyByName(incomingName) else null)

        if (deletedAtMs != null) {
            if (existingParty != null) {
                val localWins = (existingParty.syncStatus == SyncStatus.LOCAL_ONLY ||
                    existingParty.syncStatus == SyncStatus.PENDING_PUSH) &&
                    existingParty.deletedAtMs == null &&
                    Hlc.compare(existingParty.hlc, change.hlc) > 0
                if (!localWins) {
                    dao.deletePartyById(existingParty.partyId)
                }
            }
            return
        }

        if (existingParty != null &&
            Hlc.compare(change.hlc, existingParty.hlc) < 0 &&
            change.serverRev <= existingParty.serverRev
        ) {
            return
        }

        val name = incomingName.ifBlank { existingParty?.name ?: "Party" }
        val phoneNumber = (change.fields["phoneNumber"] as? String) ?: existingParty?.phoneNumber ?: ""
        val alternatePhoneNumber = (change.fields["alternatePhoneNumber"] as? String) ?: existingParty?.alternatePhoneNumber ?: ""
        val upiId = (change.fields["upiId"] as? String) ?: existingParty?.upiId ?: ""
        val email = (change.fields["email"] as? String) ?: existingParty?.email ?: ""
        val tagOrNotes = (change.fields["tagOrNotes"] as? String) ?: existingParty?.tagOrNotes ?: ""
        val notes = (change.fields["note"] as? String)
            ?: (change.fields["notes"] as? String)
            ?: existingParty?.notes
            ?: ""
        val preferredCurrency = (change.fields["preferredCurrency"] as? String)
            ?.takeIf { it.isNotBlank() }
            ?.let { CurrencyType.fromCode(it) }
            ?: existingParty?.preferredCurrency
            ?: CurrencyType.INR
        val language = (change.fields["language"] as? String) ?: existingParty?.language ?: ""
        val isFavorite = (change.fields["isFavorite"] as? Boolean) ?: existingParty?.isFavorite ?: false
        val quietHoursOverride = (change.fields["quietHoursOverride"] as? Boolean) ?: existingParty?.quietHoursOverride ?: false
        val linkedUserId = (change.fields["linkedUserId"] as? String) ?: existingParty?.linkedUserId ?: ""
        val lastInteractionMillis = (change.fields["lastInteractionMs"] as? Number)?.toLong()
            ?: existingParty?.lastInteractionMillis
            ?: System.currentTimeMillis()
        val createdAtMillis = (change.fields["createdAtMs"] as? Number)?.toLong()
            ?: existingParty?.createdAtMillis
            ?: System.currentTimeMillis()

        val rebuilt = PartyEntity(
            partyId = existingParty?.partyId ?: 0L,
            name = name,
            phoneNumber = phoneNumber,
            alternatePhoneNumber = alternatePhoneNumber,
            upiId = upiId,
            email = email,
            tagOrNotes = tagOrNotes,
            notes = notes,
            photoUri = existingParty?.photoUri ?: "",
            linkedUserId = linkedUserId,
            isFavorite = isFavorite,
            preferredCurrency = preferredCurrency,
            language = language,
            quietHoursOverride = quietHoursOverride,
            lastInteractionMillis = lastInteractionMillis,
            createdAtMillis = createdAtMillis,
            syncId = change.syncId,
            serverRev = change.serverRev,
            clientRev = existingParty?.clientRev ?: 1L,
            hlc = change.hlc,
            syncStatus = SyncStatus.SYNCED,
            deletedAtMs = null
        )

        if (existingParty == null) {
            dao.insertParty(rebuilt)
        } else {
            dao.updateParty(rebuilt)
        }
    }

    private suspend fun applyRemoteRecordDelta(change: SyncDeltaEntryDto) {
        val deletedAtMs = extractDeletedAtMs(change)
        val local = dao.getTransactionBySyncId(change.syncId)

        if (deletedAtMs != null) {
            if (local != null) {
                val localActiveEditWins = (local.syncStatus == SyncStatus.LOCAL_ONLY ||
                    local.syncStatus == SyncStatus.PENDING_PUSH) &&
                    local.deletedAtMs == null &&
                    Hlc.compare(local.hlc, change.hlc) > 0
                if (!localActiveEditWins) {
                    dao.deletePartialPaymentsForTransaction(local.id)
                    dao.deleteTransaction(local)
                }
            }
            return
        }

        // Resolve or materialize associated PartyEntity
        val partySyncId = (change.fields["partySyncId"] as? String)?.trim().orEmpty()
        val partyName = (change.fields["partyName"] as? String)?.trim().orEmpty()
        val phoneNumber = (change.fields["phoneNumber"] as? String)?.trim().orEmpty()
        val currency = SyncConflictPolicy.parseCurrency(change.fields, CurrencyType.INR)

        var party = if (partySyncId.isNotBlank()) dao.getPartyBySyncId(partySyncId) else null
        if (party == null && partyName.isNotBlank()) {
            party = dao.getPartyByName(partyName)
        }
        if (party == null && partyName.isNotBlank()) {
            val autoPartySyncId = partySyncId.ifBlank { "per_${change.syncId.take(12)}" }
            val newParty = PartyEntity(
                name = partyName,
                phoneNumber = phoneNumber,
                preferredCurrency = currency,
                syncId = autoPartySyncId,
                serverRev = 1L,
                clientRev = 1L,
                hlc = change.hlc,
                syncStatus = SyncStatus.SYNCED
            )
            val newPartyId = dao.insertParty(newParty)
            party = newParty.copy(partyId = newPartyId)
        } else if (party != null && party.phoneNumber.isBlank() && phoneNumber.isNotBlank()) {
            val enrichedParty = party.copy(phoneNumber = phoneNumber)
            dao.updateParty(enrichedParty)
            party = enrichedParty
        }

        if (local == null) {
            val newTx = SyncConflictPolicy.rebuildTransactionFromRemote(
                syncId = change.syncId,
                remoteFields = change.fields,
                remoteServerRev = change.serverRev,
                remoteHlc = change.hlc,
                remoteDeletedAtMs = null,
                resolvedPartyId = party?.partyId
            )
            dao.insertTransaction(newTx)
        } else {
            val resolution = SyncConflictPolicy.resolveTransactionConflict(
                local = local,
                remoteFields = change.fields,
                remoteServerRev = change.serverRev,
                remoteHlc = change.hlc,
                remoteDeletedAtMs = null,
                resolvedPartyId = party?.partyId ?: local.partyId
            )
            when (resolution) {
                is SyncConflictPolicy.TransactionResolution.ApplyRemote -> {
                    dao.updateTransaction(resolution.merged)
                }
                is SyncConflictPolicy.TransactionResolution.TermConflict -> {
                    dao.updateTransaction(resolution.conflicted)
                    recordSyncError(SyncError.Conflict(resolution.conflictDetails))
                }
                is SyncConflictPolicy.TransactionResolution.IgnoreRemoteOlder -> {
                    // Local is newer; keep local state
                }
            }
        }
    }

    private suspend fun applyRemotePlanDelta(change: SyncDeltaEntryDto) {
        val deletedAtMs = extractDeletedAtMs(change)
        val recSyncId = (change.fields["recordSyncId"] as? String)?.ifBlank { null }
            ?: (change.fields["recordId"] as? String)
        val parentTx = if (!recSyncId.isNullOrBlank()) dao.getTransactionBySyncId(recSyncId) else null
        val existingPlan = dao.getInstallmentPlanBySyncId(change.syncId)
            ?: parentTx?.let { dao.getInstallmentPlanForTransactionSnapshot(it.id) }

        if (deletedAtMs != null) {
            if (existingPlan != null) {
                dao.deleteInstallmentsForPlan(existingPlan.id)
                dao.updateInstallmentPlan(
                    existingPlan.copy(
                        deletedAtMs = deletedAtMs,
                        syncStatus = SyncStatus.SYNCED
                    )
                )
            }
            return
        }

        if (parentTx == null) return

        if (existingPlan != null &&
            Hlc.compare(change.hlc, existingPlan.hlc) < 0 &&
            change.serverRev <= existingPlan.serverRev
        ) {
            return
        }

        val installmentCount = (change.fields["installmentCount"] as? Number)?.toInt()
            ?: existingPlan?.installmentCount
            ?: 1
        val frequency = (change.fields["frequency"] as? String)
            ?.let { runCatching { InstallmentFrequency.valueOf(it.trim().uppercase()) }.getOrNull() }
            ?: existingPlan?.frequency
            ?: InstallmentFrequency.MONTHLY
        val startDate = (change.fields["startDateMs"] as? Number)?.toLong()
            ?: existingPlan?.startDate
            ?: parentTx.startDateMillis
        val interestMode = (change.fields["interestMode"] as? String)
            ?.let { runCatching { InstallmentInterestMode.valueOf(it.trim().uppercase()) }.getOrNull() }
            ?: existingPlan?.interestMode
            ?: InstallmentInterestMode.NONE
        val flatInterestRate = (change.fields["flatInterestRate"] as? Number)?.toDouble()
            ?: existingPlan?.flatInterestRate
            ?: 0.0
        val totalAmountDue = (change.fields["totalAmountPaise"] as? Number)?.toLong()
            ?: (change.fields["totalAmountDuePaise"] as? Number)?.toLong()
            ?: existingPlan?.totalAmountDue
            ?: parentTx.principalAmountPaise
        val createdAt = (change.fields["createdAtMs"] as? Number)?.toLong()
            ?: existingPlan?.createdAt
            ?: System.currentTimeMillis()
        val status = (change.fields["status"] as? String)
            ?.let { runCatching { InstallmentPlanStatus.valueOf(it.trim().uppercase()) }.getOrNull() }
            ?: existingPlan?.status
            ?: InstallmentPlanStatus.ACTIVE
        val remotePlanId = (change.fields["remotePlanId"] as? String)?.ifBlank { change.syncId }
            ?: existingPlan?.remotePlanId
            ?: change.syncId
        val proposedScheduleJson = (change.fields["proposedScheduleJson"] as? String)
            ?: existingPlan?.proposedScheduleJson
            ?: ""
        val scheduleProposalStatus = (change.fields["scheduleProposalStatus"] as? String)
            ?.takeIf { it.isNotBlank() }
            ?: existingPlan?.scheduleProposalStatus
            ?: "NONE"

        val rebuiltPlan = InstallmentPlan(
            id = existingPlan?.id ?: 0L,
            transactionId = parentTx.id,
            installmentCount = installmentCount,
            frequency = frequency,
            startDate = startDate,
            interestMode = interestMode,
            flatInterestRate = flatInterestRate,
            totalAmountDue = totalAmountDue,
            createdAt = createdAt,
            status = status,
            remotePlanId = remotePlanId,
            proposedScheduleJson = proposedScheduleJson,
            scheduleProposalStatus = scheduleProposalStatus,
            syncId = change.syncId,
            serverRev = change.serverRev,
            clientRev = existingPlan?.clientRev ?: 1L,
            hlc = change.hlc,
            syncStatus = SyncStatus.SYNCED,
            deletedAtMs = null
        )

        val planId = if (existingPlan == null) {
            dao.insertInstallmentPlan(rebuiltPlan)
        } else {
            dao.updateInstallmentPlan(rebuiltPlan)
            existingPlan.id
        }

        val installmentsJson = (change.fields["installmentsJson"] as? String).orEmpty()
        if (installmentsJson.isNotBlank()) {
            val rebuiltInstallments = SyncEnqueuer.deserializeInstallmentsJson(
                planId = planId,
                jsonStr = installmentsJson,
                hlc = change.hlc,
                serverRev = change.serverRev
            )
            if (rebuiltInstallments.isNotEmpty()) {
                dao.deleteInstallmentsForPlan(planId)
                dao.insertInstallments(rebuiltInstallments)
            }
        }
    }

    private suspend fun applyRemotePaymentDelta(change: SyncDeltaEntryDto) {
        val eventType = (change.fields["eventType"] as? String)?.trim()?.uppercase() ?: "PAYMENT"
        val deletedAtMs = extractDeletedAtMs(change)
            ?: if (eventType == "PAYMENT_DELETED") (change.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis()) else null

        val targetPaymentSyncId = (change.fields["paymentId"] as? String)?.takeIf { it.isNotBlank() }
            ?: change.syncId
        val recSyncId = (change.fields["recordSyncId"] as? String)?.ifBlank { null }
            ?: (change.fields["recordId"] as? String)
        val parentTx = if (!recSyncId.isNullOrBlank()) dao.getTransactionBySyncId(recSyncId) else null
        val existingPay = dao.getPartialPaymentBySyncId(targetPaymentSyncId)
            ?: dao.getPartialPaymentBySyncId(change.syncId)

        if (deletedAtMs != null) {
            if (existingPay != null) {
                val txId = existingPay.transactionId
                dao.deletePartialPayment(existingPay)
                val tx = dao.getTransactionById(txId)
                if (tx != null) {
                    recalculateParentTransactionBalanceFromPayments(tx.id)
                }
            }
            return
        }

        if (eventType == "CONFIRM") {
            if (existingPay != null) {
                val ackMillis = (change.fields["acknowledgedAtMs"] as? Number)?.toLong()
                    ?: change.timestampMs.takeIf { it > 0L }
                    ?: System.currentTimeMillis()
                dao.updatePartialPayment(
                    existingPay.copy(
                        isAcknowledged = true,
                        acknowledgedAtMillis = ackMillis,
                        needsMyAcknowledgement = false,
                        serverRev = change.serverRev,
                        hlc = change.hlc,
                        syncStatus = SyncStatus.SYNCED
                    )
                )
            }
            return
        }

        val targetTx = parentTx ?: existingPay?.let { dao.getTransactionById(it.transactionId) } ?: return
        val amountPaise = (change.fields["amountPaise"] as? Number)?.toLong()
            ?: existingPay?.amountPaise
            ?: 0L
        val paymentMode = SyncConflictPolicy.parsePaymentMode(
            change.fields,
            existingPay?.paymentMode ?: PaymentMode.CASH
        )
        val paidAtMillis = (change.fields["paidAtMs"] as? Number)?.toLong()
            ?: (change.fields["timestampMs"] as? Number)?.toLong()
            ?: existingPay?.paidAtMillis
            ?: System.currentTimeMillis()
        val note = (change.fields["note"] as? String)
            ?: (change.fields["notes"] as? String)
            ?: existingPay?.note
            ?: ""
        val remotePaymentId = (change.fields["remotePaymentId"] as? String)?.ifBlank { targetPaymentSyncId }
            ?: existingPay?.remotePaymentId?.ifBlank { targetPaymentSyncId }
            ?: targetPaymentSyncId
        val recordedByUserId = (change.fields["recordedByUserId"] as? String)
            ?: existingPay?.recordedByUserId
            ?: ""
        val recordedByName = (change.fields["recordedByName"] as? String)
            ?: existingPay?.recordedByName
            ?: ""
        val isAcknowledged = (change.fields["isAcknowledged"] as? Boolean)
            ?: existingPay?.isAcknowledged
            ?: true
        val acknowledgedAtMillis = ((change.fields["acknowledgedAtMs"] as? Number)?.toLong())
            ?.takeIf { it > 0L }
            ?: existingPay?.acknowledgedAtMillis
        val needsMyAcknowledgement = (change.fields["needsMyAcknowledgement"] as? Boolean)
            ?: existingPay?.needsMyAcknowledgement
            ?: false

        val rebuiltPayment = PartialPayment(
            id = existingPay?.id ?: 0L,
            transactionId = targetTx.id,
            amountPaise = amountPaise,
            paymentMode = paymentMode,
            paidAtMillis = paidAtMillis,
            note = note,
            remotePaymentId = remotePaymentId,
            recordedByUserId = recordedByUserId,
            recordedByName = recordedByName,
            isAcknowledged = isAcknowledged,
            acknowledgedAtMillis = acknowledgedAtMillis,
            needsMyAcknowledgement = needsMyAcknowledgement,
            syncId = targetPaymentSyncId,
            serverRev = change.serverRev,
            clientRev = existingPay?.clientRev ?: 1L,
            hlc = change.hlc,
            syncStatus = SyncStatus.SYNCED,
            deletedAtMs = null
        )

        if (existingPay == null) {
            dao.insertPartialPayment(rebuiltPayment)
        } else {
            dao.updatePartialPayment(rebuiltPayment)
        }

        recalculateParentTransactionBalanceFromPayments(targetTx.id)
    }

    private suspend fun recalculateParentTransactionBalanceFromPayments(transactionId: Long) {
        val freshTx = dao.getTransactionById(transactionId) ?: return
        val allPayments = dao.getPartialPaymentsForTransactionSnapshot(transactionId)
            .filter { it.deletedAtMs == null }
        val totalPaid = allPayments.sumOf { it.amountPaise }
        val isSettled = totalPaid >= freshTx.principalAmountPaise && freshTx.principalAmountPaise > 0L
        dao.updateTransaction(
            freshTx.copy(
                amountPaidPaise = totalPaid,
                isSettled = isSettled,
                settledAtMillis = if (isSettled) (freshTx.settledAtMillis ?: System.currentTimeMillis()) else null
            )
        )

        // Also update local installment waterfall if an active plan exists
        val plan = dao.getInstallmentPlanForTransactionSnapshot(transactionId)
        if (plan != null && plan.deletedAtMs == null) {
            val installments = dao.getInstallmentsForPlanSnapshot(plan.id).sortedBy { it.sequence }
            if (installments.isNotEmpty()) {
                var remainingPool = totalPaid
                val now = System.currentTimeMillis()
                for (inst in installments) {
                    val alloc = minOf(remainingPool, inst.amountDue)
                    remainingPool = (remainingPool - alloc).coerceAtLeast(0L)
                    val newStatus = when {
                        alloc >= inst.amountDue -> InstallmentStatus.PAID
                        alloc > 0L -> InstallmentStatus.PARTIAL
                        inst.dueDate < now -> InstallmentStatus.LATE
                        else -> InstallmentStatus.PENDING
                    }
                    if (inst.amountPaid != alloc || inst.status != newStatus) {
                        dao.updateInstallment(
                            inst.copy(
                                amountPaid = alloc,
                                status = newStatus,
                                paidAtMillis = if (alloc >= inst.amountDue) (inst.paidAtMillis ?: now) else null
                            )
                        )
                    }
                }
            }
        }
    }

    private fun extractDeletedAtMs(change: SyncDeltaEntryDto): Long? {
        val rawDeletedAt = (change.fields["deletedAtMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        if (rawDeletedAt != null) return rawDeletedAt
        val isDeletedFlag = change.op.equals("DELETE", ignoreCase = true) ||
            change.fields["isDeleted"] == true ||
            change.fields["deleted"] == true
        return if (isDeletedFlag) {
            change.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        } else {
            null
        }
    }

    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        if (tokenStore != null && (!tokenStore.isSignedIn() || !tokenStore.isCloudSyncEnabled())) {
            SafeLogger.i("SyncRepository", "Cloud sync disabled or signed out. Zero network calls.")
            return@withContext true
        }
        val errorSeqBefore = errorSequence
        // Backfill any LOCAL_ONLY rows not yet in sync_outbox before draining
        syncEnqueuer.enqueueAllLocalOnlyRows()
        drainOutbox()
        pullDeltas()
        val hadErrorThisRun = errorSequence != errorSeqBefore
        if (!hadErrorThisRun) {
            // Both outbox drain (or empty outbox) and delta pull succeeded cleanly.
            // Clear any stale retryable error (e.g. previous transient NETWORK blip) so UI reflects Synced.
            if (_lastSyncError.value != null && _lastSyncError.value !is SyncError.Conflict) {
                clearSyncError()
            }
            if (_lastSyncError.value == null) {
                tokenStore?.setLastSyncTimestamp(nowProvider())
                true
            } else {
                false
            }
        } else {
            false
        }
    }
}

