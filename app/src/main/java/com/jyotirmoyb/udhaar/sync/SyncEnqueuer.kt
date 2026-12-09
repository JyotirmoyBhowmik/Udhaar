package com.jyotirmoyb.udhaar.sync

import com.jyotirmoyb.udhaar.data.Attachment
import com.jyotirmoyb.udhaar.data.AuditTrailEntry
import com.jyotirmoyb.udhaar.data.Installment
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.InstallmentPlanStatus
import com.jyotirmoyb.udhaar.data.InstallmentStatus
import com.jyotirmoyb.udhaar.data.PartialPayment
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.SyncOutboxEntity
import com.jyotirmoyb.udhaar.data.SyncStatus
import com.jyotirmoyb.udhaar.data.UdhaarDao
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

const val SYNC_SCHEMA_VERSION = 2

@Singleton
class SyncEnqueuer @Inject constructor(
    private val dao: UdhaarDao
) {
    constructor(dao: UdhaarDao, deviceId: String) : this(dao) {
        if (deviceId.isNotBlank()) {
            localHlc = Hlc.create(deviceId)
        }
    }

    @Volatile
    private var localHlc: Hlc = Hlc.create("android_${UUID.randomUUID().toString().replace("-", "").take(8)}")

    @Volatile
    private var mutationListener: (() -> Unit)? = null

    fun setOnMutationEnqueuedListener(listener: (() -> Unit)?) {
        mutationListener = listener
    }

    fun getLocalHlc(): Hlc = localHlc

    @Synchronized
    fun tickHlc(): String {
        localHlc = Hlc.increment(localHlc)
        return localHlc.pack()
    }

    @Synchronized
    fun advanceHlc(remoteHlcStr: String) {
        if (remoteHlcStr.isNotBlank()) {
            localHlc = Hlc.update(localHlc, remoteHlcStr)
        }
    }

    private fun notifyMutationEnqueued() {
        mutationListener?.invoke()
        SyncTriggerRegistry.notifyLocalWrite()
    }

    companion object {
        fun ensureSyncId(existing: String, prefix: String): String {
            val cleaned = existing.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            if (cleaned.isNotBlank()) return cleaned.take(128)
            return "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        }

        fun buildRecordPayloadJson(
            tx: UdhaarTransaction,
            partySyncId: String = "",
            isDeleted: Boolean = false,
            partyPhoneFallback: String = ""
        ): String {
            val syncId = ensureSyncId(tx.syncId, "rec")
            val effectivePhone = tx.phoneNumber.ifBlank { partyPhoneFallback }.trim()
            val remainingPaise = (tx.principalAmountPaise - tx.amountPaidPaise).coerceAtLeast(0L)
            val statusStr = when {
                isDeleted || tx.deletedAtMs != null -> "DELETED"
                tx.isSettled -> "SETTLED"
                tx.amountPaidPaise > 0L -> "PARTIALLY_PAID"
                else -> "PENDING"
            }
            return JSONObject().apply {
                put("id", syncId)
                put("recordId", tx.remoteId.ifBlank { syncId }.take(128))
                if (tx.remoteId.isNotBlank()) {
                    put("remoteId", tx.remoteId.take(128))
                }
                put("syncId", syncId)
                if (partySyncId.isNotBlank()) {
                    put("partySyncId", partySyncId.take(128))
                    put("partyId", partySyncId.take(128))
                }
                put("partyName", tx.partyName.ifBlank { "Party" }.take(200))
                put("phoneNumber", effectivePhone.take(32))
                put("lenderName", tx.lenderName.take(120))
                put("borrowerName", tx.borrowerName.take(120))
                put("direction", tx.transactionType.name)
                put("transactionType", tx.transactionType.name)
                put("currency", tx.currency.code)
                put("principalAmountPaise", tx.principalAmountPaise.coerceAtLeast(0L))
                put("amountPaise", tx.principalAmountPaise.coerceAtLeast(0L))
                put("amountPaidPaise", tx.amountPaidPaise.coerceAtLeast(0L))
                put("remainingAmountPaise", remainingPaise)
                put("paymentMode", tx.paymentMode.name)
                put("isInterestEnabled", tx.isInterestEnabled)
                put("interestType", tx.interestType.name)
                put("interestRate", tx.interestRate.coerceIn(0.0, 1000.0))
                put("interestRatePeriod", tx.interestRatePeriod.name)
                put("compoundFrequency", tx.compoundFrequency.name)
                put("startDateMs", tx.startDateMillis.coerceAtLeast(1L))
                put("dueDateMs", tx.expiryDateMillis ?: 0L)
                put("isSettled", tx.isSettled)
                if (tx.settledAtMillis != null && tx.settledAtMillis > 0L) {
                    put("settledAtMs", tx.settledAtMillis)
                }
                put("status", statusStr)
                put("verificationStatus", tx.verificationStatus.name)
                if (tx.contentHash.isNotBlank()) {
                    put("contentHash", tx.contentHash.take(128))
                }
                put("note", tx.notes.take(1000))
                put("isDeleted", isDeleted || tx.deletedAtMs != null)
                if (isDeleted || tx.deletedAtMs != null) {
                    put("deletedAtMs", tx.deletedAtMs ?: System.currentTimeMillis())
                }
                put("clientRev", tx.clientRev.coerceAtLeast(1L))
                put("hlc", tx.hlc)
                put("schemaVersion", SYNC_SCHEMA_VERSION)
            }.toString()
        }

        fun buildPersonPayloadJson(
            party: PartyEntity,
            isDeleted: Boolean = false
        ): String {
            val syncId = ensureSyncId(party.syncId, "per")
            val combinedNote = when {
                party.notes.isNotBlank() -> party.notes
                party.tagOrNotes.isNotBlank() -> party.tagOrNotes
                else -> ""
            }
            return JSONObject().apply {
                put("id", syncId)
                put("personId", syncId)
                put("syncId", syncId)
                put("name", party.name.ifBlank { "Party" }.take(120))
                put("displayName", party.name.ifBlank { "Party" }.take(120))
                put("phoneNumber", party.phoneNumber.take(32))
                put("alternatePhoneNumber", party.alternatePhoneNumber.take(32))
                put("upiId", party.upiId.take(128))
                put("email", party.email.take(254))
                put("tagOrNotes", party.tagOrNotes.take(250))
                put("note", combinedNote.take(500))
                put("preferredCurrency", party.preferredCurrency.code)
                put("language", party.language.take(16))
                if (party.linkedUserId.isNotBlank()) {
                    put("linkedUserId", party.linkedUserId.take(128))
                }
                put("isFavorite", party.isFavorite)
                put("quietHoursOverride", party.quietHoursOverride)
                put("lastInteractionMs", party.lastInteractionMillis.coerceAtLeast(0L))
                put("isDeleted", isDeleted || party.deletedAtMs != null)
                if (isDeleted || party.deletedAtMs != null) {
                    put("deletedAtMs", party.deletedAtMs ?: System.currentTimeMillis())
                }
                put("clientRev", party.clientRev.coerceAtLeast(1L))
                put("hlc", party.hlc)
                put("schemaVersion", SYNC_SCHEMA_VERSION)
            }.toString()
        }

        fun buildPaymentPayloadJson(
            payment: PartialPayment,
            recordSyncId: String,
            eventSyncId: String = ensureSyncId(payment.syncId, "pay"),
            eventType: String = "PAYMENT",
            isDeleted: Boolean = false
        ): String {
            val canonicalPaymentId = ensureSyncId(payment.syncId, "pay")
            val paidTimestamp = payment.paidAtMillis.coerceAtLeast(1L)
            return JSONObject().apply {
                put("id", eventSyncId)
                put("eventId", eventSyncId)
                put("paymentId", canonicalPaymentId)
                put("syncId", canonicalPaymentId)
                put("recordId", recordSyncId.take(128))
                put("recordSyncId", recordSyncId.take(128))
                put("eventType", eventType)
                put("amountPaise", payment.amountPaise.coerceAtLeast(0L))
                put("paymentMode", payment.paymentMode.name)
                put("timestampMs", paidTimestamp)
                put("paidAtMs", paidTimestamp)
                put("note", payment.note.take(500))
                if (payment.remotePaymentId.isNotBlank()) {
                    put("remotePaymentId", payment.remotePaymentId.take(128))
                }
                if (payment.recordedByUserId.isNotBlank()) {
                    put("recordedByUserId", payment.recordedByUserId.take(128))
                }
                put("recordedByName", payment.recordedByName.take(120))
                put("isAcknowledged", payment.isAcknowledged)
                if (payment.acknowledgedAtMillis != null && payment.acknowledgedAtMillis > 0L) {
                    put("acknowledgedAtMs", payment.acknowledgedAtMillis)
                }
                put("isDeleted", isDeleted || payment.deletedAtMs != null)
                if (isDeleted || payment.deletedAtMs != null) {
                    put("deletedAtMs", payment.deletedAtMs ?: System.currentTimeMillis())
                }
                put("clientRev", payment.clientRev.coerceAtLeast(1L))
                put("hlc", payment.hlc)
                put("schemaVersion", SYNC_SCHEMA_VERSION)
            }.toString()
        }

        fun serializeInstallmentsJson(installments: List<Installment>): String {
            val arr = JSONArray()
            for (inst in installments.sortedBy { it.sequence }) {
                val obj = JSONObject().apply {
                    put("seq", inst.sequence)
                    put("due", inst.dueDate)
                    put("amt", inst.amountDue)
                    put("paid", inst.amountPaid)
                    put("st", inst.status.name)
                    if (inst.paidAtMillis != null && inst.paidAtMillis > 0L) {
                        put("paidAt", inst.paidAtMillis)
                    }
                    if (inst.syncId.isNotBlank()) {
                        put("sid", inst.syncId.take(64))
                    }
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        fun deserializeInstallmentsJson(planId: Long, jsonStr: String, hlc: String, serverRev: Long): List<Installment> {
            if (jsonStr.isBlank()) return emptyList()
            val arr = runCatching { JSONArray(jsonStr) }.getOrNull() ?: return emptyList()
            val list = mutableListOf<Installment>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val seq = obj.optInt("seq", i + 1)
                val due = obj.optLong("due", System.currentTimeMillis())
                val amt = obj.optLong("amt", 0L)
                val paid = obj.optLong("paid", 0L)
                val stStr = obj.optString("st", InstallmentStatus.PENDING.name)
                val status = runCatching { InstallmentStatus.valueOf(stStr) }.getOrDefault(InstallmentStatus.PENDING)
                val paidAt = obj.optLong("paidAt", -1L).takeIf { it > 0L }
                val sid = obj.optString("sid", "").ifBlank { "inst_${planId}_$seq" }
                list.add(
                    Installment(
                        id = 0L,
                        planId = planId,
                        sequence = seq,
                        dueDate = due,
                        amountDue = amt,
                        amountPaid = paid,
                        status = status,
                        paidAtMillis = paidAt,
                        syncId = sid,
                        serverRev = serverRev,
                        clientRev = 1L,
                        hlc = hlc,
                        syncStatus = SyncStatus.SYNCED
                    )
                )
            }
            return list
        }

        fun buildPlanPayloadJson(
            plan: InstallmentPlan,
            installments: List<Installment>,
            recordSyncId: String,
            isDeleted: Boolean = false
        ): String {
            val syncId = ensureSyncId(plan.syncId.ifBlank { plan.remotePlanId }, "plan")
            val perInstallmentAmount = installments.firstOrNull()?.amountDue
                ?: if (plan.installmentCount > 0) plan.totalAmountDue / plan.installmentCount else 0L
            val nextDue = installments
                .sortedBy { it.sequence }
                .firstOrNull { it.status != InstallmentStatus.PAID }
                ?.dueDate
                ?: plan.startDate
            return JSONObject().apply {
                put("id", syncId)
                put("planId", plan.remotePlanId.ifBlank { syncId }.take(128))
                put("syncId", syncId)
                put("recordId", recordSyncId.take(128))
                put("recordSyncId", recordSyncId.take(128))
                put("frequency", plan.frequency.name)
                put("installmentCount", plan.installmentCount.coerceIn(1, 360))
                put("installmentAmountPaise", perInstallmentAmount.coerceAtLeast(0L))
                put("totalAmountPaise", plan.totalAmountDue.coerceAtLeast(0L))
                put("interestMode", plan.interestMode.name)
                put("flatInterestRate", plan.flatInterestRate.coerceIn(0.0, 1000.0))
                put("startDateMs", plan.startDate.coerceAtLeast(0L))
                put("nextDueDateMs", nextDue.coerceAtLeast(0L))
                put("status", plan.status.name)
                put("installmentsJson", serializeInstallmentsJson(installments).take(3000))
                if (plan.proposedScheduleJson.isNotBlank()) {
                    put("proposedScheduleJson", plan.proposedScheduleJson.take(2000))
                }
                put("scheduleProposalStatus", plan.scheduleProposalStatus.take(32))
                put("isDeleted", isDeleted || plan.deletedAtMs != null)
                if (isDeleted || plan.deletedAtMs != null) {
                    put("deletedAtMs", plan.deletedAtMs ?: System.currentTimeMillis())
                }
                put("clientRev", plan.clientRev.coerceAtLeast(1L))
                put("hlc", plan.hlc)
                put("schemaVersion", SYNC_SCHEMA_VERSION)
            }.toString()
        }
    }

    // -------------------------------------------------------------------------
    // Record (Transaction) Write Paths
    // -------------------------------------------------------------------------
    suspend fun saveRecordAtomic(
        preparedTx: UdhaarTransaction,
        existingTx: UdhaarTransaction?,
        auditEntry: AuditTrailEntry?,
        partyToInsert: PartyEntity? = null,
        partyToUpdate: PartyEntity? = null,
        existingPartySyncId: String = ""
    ): Long {
        val hlcStr = tickHlc()

        var resolvedPartySyncId = existingPartySyncId
        var preparedPartyInsert: PartyEntity? = null
        var preparedPartyUpdate: PartyEntity? = null
        var partyOutbox: SyncOutboxEntity? = null

        if (partyToInsert != null) {
            val pSyncId = ensureSyncId(partyToInsert.syncId, "per")
            resolvedPartySyncId = pSyncId
            val pWithSync = partyToInsert.copy(
                syncId = pSyncId,
                clientRev = 1L,
                serverRev = 0L,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH,
                deletedAtMs = null
            )
            preparedPartyInsert = pWithSync
            partyOutbox = SyncOutboxEntity(
                entity = "person",
                syncId = pSyncId,
                op = "CREATE",
                payloadJson = buildPersonPayloadJson(pWithSync),
                clientRev = 1L,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        } else if (partyToUpdate != null) {
            val pSyncId = ensureSyncId(partyToUpdate.syncId, "per")
            resolvedPartySyncId = pSyncId
            val nextRev = partyToUpdate.clientRev + 1L
            val pWithSync = partyToUpdate.copy(
                syncId = pSyncId,
                clientRev = nextRev,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH,
                deletedAtMs = null
            )
            preparedPartyUpdate = pWithSync
            partyOutbox = SyncOutboxEntity(
                entity = "person",
                syncId = pSyncId,
                op = "UPDATE",
                payloadJson = buildPersonPayloadJson(pWithSync),
                clientRev = nextRev,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        }

        val txSyncId = ensureSyncId(
            preparedTx.syncId.ifBlank { existingTx?.syncId.orEmpty() },
            "rec"
        )
        val isUpdate = existingTx != null
        val nextClientRev = if (existingTx != null) existingTx.clientRev + 1L else 1L
        val txWithSync = preparedTx.copy(
            syncId = txSyncId,
            clientRev = nextClientRev,
            serverRev = existingTx?.serverRev ?: preparedTx.serverRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH,
            deletedAtMs = null
        )

        val partyPhoneFallback = preparedPartyInsert?.phoneNumber
            ?: preparedPartyUpdate?.phoneNumber
            ?: preparedTx.partyId?.let { dao.getPartyById(it)?.phoneNumber }.orEmpty()
        val effectiveTxPhone = txWithSync.phoneNumber.ifBlank { partyPhoneFallback }
        val finalTxWithSync = if (effectiveTxPhone != txWithSync.phoneNumber) {
            txWithSync.copy(phoneNumber = effectiveTxPhone)
        } else {
            txWithSync
        }

        val recordOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = txSyncId,
            op = if (isUpdate) "UPDATE" else "CREATE",
            payloadJson = buildRecordPayloadJson(
                tx = finalTxWithSync,
                partySyncId = resolvedPartySyncId,
                partyPhoneFallback = partyPhoneFallback
            ),
            clientRev = nextClientRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val savedId = dao.saveTransactionWithAuditAtomic(
            transaction = finalTxWithSync,
            auditEntry = auditEntry,
            isUpdate = isUpdate,
            partyToInsert = preparedPartyInsert,
            partyToUpdate = preparedPartyUpdate,
            partyOutbox = partyOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
        return savedId
    }

    suspend fun updateRecordAtomic(transaction: UdhaarTransaction) {
        updateTransactionAndEnqueueOutbox(transaction = transaction, auditEntry = null)
    }

    suspend fun updateTransactionAndEnqueueOutbox(
        transaction: UdhaarTransaction,
        auditEntry: AuditTrailEntry? = null
    ): UdhaarTransaction {
        val hlcStr = tickHlc()
        val syncId = ensureSyncId(transaction.syncId, "rec")
        val nextRev = transaction.clientRev + 1L
        val linkedParty = transaction.partyId?.let { dao.getPartyById(it) }
        val partySyncId = linkedParty?.syncId.orEmpty()
        val partyPhoneFallback = linkedParty?.phoneNumber.orEmpty()
        val txWithSync = transaction.copy(
            syncId = syncId,
            phoneNumber = transaction.phoneNumber.ifBlank { partyPhoneFallback },
            clientRev = nextRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val outbox = SyncOutboxEntity(
            entity = "record",
            syncId = syncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(
                tx = txWithSync,
                partySyncId = partySyncId,
                partyPhoneFallback = partyPhoneFallback
            ),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        dao.updateTransactionWithAuditAndOutboxAtomic(
            transaction = txWithSync,
            auditEntry = auditEntry,
            recordOutbox = outbox
        )
        notifyMutationEnqueued()
        return txWithSync
    }

    suspend fun applyGuestPaymentClaimAndEnqueueOutbox(
        transactionId: Long,
        payment: PartialPayment,
        proofAttachmentId: Long?,
        auditEntry: AuditTrailEntry
    ): Long {
        val tx = dao.getTransactionById(transactionId)
            ?: throw IllegalStateException("Transaction not found for ID: $transactionId")
        return applyGuestPaymentClaimAtomic(
            tx = tx,
            payment = payment,
            proofAttachmentId = proofAttachmentId,
            auditEntry = auditEntry
        )
    }

    suspend fun toggleSettlementAtomic(
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry
    ) {
        val hlcStr = tickHlc()
        val syncId = ensureSyncId(updatedTx.syncId, "rec")
        val nextRev = updatedTx.clientRev + 1L
        val partySyncId = updatedTx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()
        val txWithSync = updatedTx.copy(
            syncId = syncId,
            clientRev = nextRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val outbox = SyncOutboxEntity(
            entity = "record",
            syncId = syncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(txWithSync, partySyncId = partySyncId),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        dao.toggleSettlementAtomic(txWithSync, auditEntry, outbox)
        notifyMutationEnqueued()
    }

    suspend fun deleteRecordAtomic(transaction: UdhaarTransaction) {
        val now = System.currentTimeMillis()
        val hlcStr = tickHlc()
        val syncId = ensureSyncId(transaction.syncId, "rec")
        val nextRev = transaction.clientRev + 1L
        val partySyncId = transaction.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()
        val tombstoneTx = transaction.copy(
            syncId = syncId,
            clientRev = nextRev,
            hlc = hlcStr,
            deletedAtMs = now
        )
        val recordTombstoneOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = syncId,
            op = "DELETE",
            payloadJson = buildRecordPayloadJson(tombstoneTx, partySyncId = partySyncId, isDeleted = true),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val existingPlan = if (transaction.id > 0L) {
            dao.getInstallmentPlanForTransactionSnapshot(transaction.id)
        } else null

        val planTombstoneOutbox = existingPlan?.let { plan ->
            val planSyncId = ensureSyncId(plan.syncId.ifBlank { plan.remotePlanId }, "plan")
            val tombstonePlan = plan.copy(
                syncId = planSyncId,
                clientRev = plan.clientRev + 1L,
                hlc = hlcStr,
                deletedAtMs = now
            )
            SyncOutboxEntity(
                entity = "plan",
                syncId = planSyncId,
                op = "DELETE",
                payloadJson = buildPlanPayloadJson(
                    plan = tombstonePlan,
                    installments = emptyList(),
                    recordSyncId = syncId,
                    isDeleted = true
                ),
                clientRev = tombstonePlan.clientRev,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        }

        if (transaction.id > 0L) {
            dao.deleteTransactionAtomic(
                transactionId = transaction.id,
                recordTombstoneOutbox = recordTombstoneOutbox,
                planTombstoneOutbox = planTombstoneOutbox
            )
        } else {
            dao.deleteTransaction(transaction)
            dao.insertSyncOutbox(recordTombstoneOutbox)
        }
        notifyMutationEnqueued()
    }

    // -------------------------------------------------------------------------
    // Partial Payment Write Paths
    // -------------------------------------------------------------------------
    suspend fun recordPaymentAtomic(
        payment: PartialPayment,
        proofAttachment: Attachment?,
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry,
        settledAuditEntry: AuditTrailEntry?
    ): Long {
        val hlcStr = tickHlc()
        val paymentSyncId = ensureSyncId(payment.syncId.ifBlank { payment.remotePaymentId }, "pay")
        val txSyncId = ensureSyncId(updatedTx.syncId, "rec")
        val nextTxRev = updatedTx.clientRev + 1L
        val partySyncId = updatedTx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()

        val paymentWithSync = payment.copy(
            syncId = paymentSyncId,
            clientRev = 1L,
            serverRev = 0L,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH,
            deletedAtMs = null
        )
        val txWithSync = updatedTx.copy(
            syncId = txSyncId,
            clientRev = nextTxRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )

        val paymentOutbox = SyncOutboxEntity(
            entity = "payment",
            syncId = paymentSyncId,
            op = "CREATE",
            payloadJson = buildPaymentPayloadJson(
                payment = paymentWithSync,
                recordSyncId = txSyncId,
                eventSyncId = paymentSyncId,
                eventType = "PAYMENT"
            ),
            clientRev = 1L,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val recordOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = txSyncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(txWithSync, partySyncId = partySyncId),
            clientRev = nextTxRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val insertedId = dao.recordPartialPaymentAtomic(
            payment = paymentWithSync,
            proofAttachment = proofAttachment,
            updatedTx = txWithSync,
            auditEntry = auditEntry,
            settledAuditEntry = settledAuditEntry,
            paymentOutbox = paymentOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
        return insertedId
    }

    suspend fun acknowledgePaymentAtomic(
        transaction: UdhaarTransaction,
        updatedPayment: PartialPayment,
        auditEntry: AuditTrailEntry
    ) {
        val hlcStr = tickHlc()
        val paySyncId = ensureSyncId(updatedPayment.syncId.ifBlank { updatedPayment.remotePaymentId }, "pay")
        val txSyncId = ensureSyncId(transaction.syncId, "rec")
        val nextRev = updatedPayment.clientRev + 1L
        val ackEventSyncId = "${paySyncId}_ack_$nextRev".take(128)
        val payWithSync = updatedPayment.copy(
            syncId = paySyncId,
            clientRev = nextRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val paymentOutbox = SyncOutboxEntity(
            entity = "payment",
            syncId = ackEventSyncId,
            op = "UPDATE",
            payloadJson = buildPaymentPayloadJson(
                payment = payWithSync,
                recordSyncId = txSyncId,
                eventSyncId = ackEventSyncId,
                eventType = "CONFIRM"
            ),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        dao.acknowledgePartialPaymentAtomic(payWithSync, auditEntry, paymentOutbox)
        notifyMutationEnqueued()
    }

    suspend fun deletePaymentAtomic(
        payment: PartialPayment,
        updatedTx: UdhaarTransaction
    ) {
        val now = System.currentTimeMillis()
        val hlcStr = tickHlc()
        val paySyncId = ensureSyncId(payment.syncId.ifBlank { payment.remotePaymentId }, "pay")
        val txSyncId = ensureSyncId(updatedTx.syncId, "rec")
        val nextPayRev = payment.clientRev + 1L
        val nextTxRev = updatedTx.clientRev + 1L
        val partySyncId = updatedTx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()
        val delEventSyncId = "${paySyncId}_del_$nextPayRev".take(128)

        val tombstonePayment = payment.copy(
            syncId = paySyncId,
            clientRev = nextPayRev,
            hlc = hlcStr,
            deletedAtMs = now
        )
        val txWithSync = updatedTx.copy(
            syncId = txSyncId,
            clientRev = nextTxRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )

        val paymentTombstoneOutbox = SyncOutboxEntity(
            entity = "payment",
            syncId = delEventSyncId,
            op = "DELETE",
            payloadJson = buildPaymentPayloadJson(
                payment = tombstonePayment,
                recordSyncId = txSyncId,
                eventSyncId = delEventSyncId,
                eventType = "PAYMENT_DELETED",
                isDeleted = true
            ),
            clientRev = nextPayRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val recordOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = txSyncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(txWithSync, partySyncId = partySyncId),
            clientRev = nextTxRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        dao.deletePartialPaymentAtomic(
            payment = payment,
            updatedTx = txWithSync,
            paymentTombstoneOutbox = paymentTombstoneOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
    }

    suspend fun applyGuestPaymentClaimAtomic(
        tx: UdhaarTransaction,
        payment: PartialPayment,
        proofAttachmentId: Long?,
        auditEntry: AuditTrailEntry
    ): Long {
        val hlcStr = tickHlc()
        val paySyncId = ensureSyncId(payment.syncId.ifBlank { payment.remotePaymentId }, "pay")
        val txSyncId = ensureSyncId(tx.syncId, "rec")
        val partySyncId = tx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()
        val payWithSync = payment.copy(
            syncId = paySyncId,
            clientRev = 1L,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val projectedPaid = tx.amountPaidPaise + payment.amountPaise
        val projectedSettled = projectedPaid >= tx.principalAmountPaise && tx.principalAmountPaise > 0L
        val projectedTx = tx.copy(
            syncId = txSyncId,
            amountPaidPaise = projectedPaid,
            isSettled = projectedSettled,
            settledAtMillis = if (projectedSettled) System.currentTimeMillis() else tx.settledAtMillis,
            clientRev = tx.clientRev + 1L,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val paymentOutbox = SyncOutboxEntity(
            entity = "payment",
            syncId = paySyncId,
            op = "CREATE",
            payloadJson = buildPaymentPayloadJson(payWithSync, txSyncId, paySyncId, "PAYMENT"),
            clientRev = 1L,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val recordOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = txSyncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(projectedTx, partySyncId = partySyncId),
            clientRev = projectedTx.clientRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val id = dao.applyGuestPaymentClaimAtomic(
            transactionId = tx.id,
            payment = payWithSync,
            proofAttachmentId = proofAttachmentId,
            auditEntry = auditEntry,
            paymentOutbox = paymentOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
        return id
    }

    // -------------------------------------------------------------------------
    // Party (People) Write Paths
    // -------------------------------------------------------------------------
    suspend fun savePartyAtomic(party: PartyEntity): Long {
        val existing = if (party.partyId > 0L) dao.getPartyById(party.partyId) else null
        val hlcStr = tickHlc()
        val syncId = ensureSyncId(party.syncId.ifBlank { existing?.syncId.orEmpty() }, "per")
        val isUpdate = existing != null
        val nextRev = if (existing != null) existing.clientRev + 1L else 1L
        val partyWithSync = party.copy(
            syncId = syncId,
            clientRev = nextRev,
            serverRev = existing?.serverRev ?: party.serverRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH,
            deletedAtMs = null
        )
        val outbox = SyncOutboxEntity(
            entity = "person",
            syncId = syncId,
            op = if (isUpdate) "UPDATE" else "CREATE",
            payloadJson = buildPersonPayloadJson(partyWithSync),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val id = dao.savePartyAndOutboxAtomic(partyWithSync, outbox)
        notifyMutationEnqueued()
        return id
    }

    suspend fun savePartiesAtomic(parties: List<PartyEntity>): List<Long> {
        if (parties.isEmpty()) return emptyList()
        val preparedParties = mutableListOf<PartyEntity>()
        val outboxes = mutableListOf<SyncOutboxEntity>()
        for (p in parties) {
            val hlcStr = tickHlc()
            val syncId = ensureSyncId(p.syncId, "per")
            val partyWithSync = p.copy(
                syncId = syncId,
                clientRev = 1L,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH,
                deletedAtMs = null
            )
            preparedParties.add(partyWithSync)
            outboxes.add(
                SyncOutboxEntity(
                    entity = "person",
                    syncId = syncId,
                    op = "CREATE",
                    payloadJson = buildPersonPayloadJson(partyWithSync),
                    clientRev = 1L,
                    hlc = hlcStr,
                    idempotencyKey = UUID.randomUUID().toString()
                )
            )
        }
        val ids = dao.savePartiesAndOutboxAtomic(preparedParties, outboxes)
        notifyMutationEnqueued()
        return ids
    }

    suspend fun updatePartyFieldAtomic(partyId: Long, transform: (PartyEntity) -> PartyEntity) {
        val existing = dao.getPartyById(partyId) ?: return
        val hlcStr = tickHlc()
        val syncId = ensureSyncId(existing.syncId, "per")
        val nextRev = existing.clientRev + 1L
        val updated = transform(existing).copy(
            syncId = syncId,
            clientRev = nextRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val outbox = SyncOutboxEntity(
            entity = "person",
            syncId = syncId,
            op = "UPDATE",
            payloadJson = buildPersonPayloadJson(updated),
            clientRev = nextRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        dao.updatePartyAndOutboxAtomic(updated, outbox)
        notifyMutationEnqueued()
    }

    suspend fun mergePartiesAtomic(primary: PartyEntity, secondary: PartyEntity): PartyEntity {
        val now = System.currentTimeMillis()
        val hlcStr = tickHlc()
        val primarySyncId = ensureSyncId(primary.syncId, "per")
        val nextPrimaryRev = primary.clientRev + 1L
        val mergedWithSync = primary.copy(
            syncId = primarySyncId,
            clientRev = nextPrimaryRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH,
            deletedAtMs = null
        )
        val primaryOutbox = SyncOutboxEntity(
            entity = "person",
            syncId = primarySyncId,
            op = "UPDATE",
            payloadJson = buildPersonPayloadJson(mergedWithSync),
            clientRev = nextPrimaryRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val secondaryTombstoneOutbox = if (secondary.partyId > 0L) {
            val secSyncId = ensureSyncId(secondary.syncId, "per")
            val tombstoneSec = secondary.copy(
                syncId = secSyncId,
                clientRev = secondary.clientRev + 1L,
                hlc = hlcStr,
                deletedAtMs = now
            )
            SyncOutboxEntity(
                entity = "person",
                syncId = secSyncId,
                op = "DELETE",
                payloadJson = buildPersonPayloadJson(tombstoneSec, isDeleted = true),
                clientRev = tombstoneSec.clientRev,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        } else null

        dao.mergePartiesAndOutboxAtomic(
            mergedPrimary = mergedWithSync,
            secondaryPartyId = secondary.partyId,
            primaryOutbox = primaryOutbox,
            secondaryTombstoneOutbox = secondaryTombstoneOutbox
        )
        notifyMutationEnqueued()
        return mergedWithSync
    }

    suspend fun deletePartyAtomic(party: PartyEntity) {
        deletePartyByIdAtomic(party.partyId, party)
    }

    suspend fun deletePartyByIdAtomic(partyId: Long, existingParty: PartyEntity? = null) {
        val target = existingParty ?: dao.getPartyById(partyId)
        val tombstoneOutbox = target?.let { party ->
            val now = System.currentTimeMillis()
            val hlcStr = tickHlc()
            val syncId = ensureSyncId(party.syncId, "per")
            val nextRev = party.clientRev + 1L
            val tombstone = party.copy(
                syncId = syncId,
                clientRev = nextRev,
                hlc = hlcStr,
                deletedAtMs = now
            )
            SyncOutboxEntity(
                entity = "person",
                syncId = syncId,
                op = "DELETE",
                payloadJson = buildPersonPayloadJson(tombstone, isDeleted = true),
                clientRev = nextRev,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        }
        dao.deletePartyAndOutboxAtomic(partyId, tombstoneOutbox)
        if (tombstoneOutbox != null) {
            notifyMutationEnqueued()
        }
    }

    // -------------------------------------------------------------------------
    // Installment Plan & Installments Write Paths
    // -------------------------------------------------------------------------
    suspend fun saveInstallmentPlanAtomic(
        existingPlan: InstallmentPlan?,
        planToInsert: InstallmentPlan,
        installmentsToInsert: List<Installment>,
        markCompleted: Boolean,
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry
    ): Long {
        val hlcStr = tickHlc()
        val planSyncId = ensureSyncId(
            planToInsert.syncId.ifBlank { existingPlan?.syncId.orEmpty().ifBlank { planToInsert.remotePlanId } },
            "plan"
        )
        val txSyncId = ensureSyncId(updatedTx.syncId, "rec")
        val nextPlanRev = (existingPlan?.clientRev ?: 0L) + 1L
        val nextTxRev = updatedTx.clientRev + 1L
        val partySyncId = updatedTx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()

        val planWithSync = planToInsert.copy(
            syncId = planSyncId,
            remotePlanId = planToInsert.remotePlanId.ifBlank { planSyncId },
            status = if (markCompleted) InstallmentPlanStatus.COMPLETED else planToInsert.status,
            clientRev = nextPlanRev,
            serverRev = existingPlan?.serverRev ?: 0L,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH,
            deletedAtMs = null
        )
        val installmentsWithSync = installmentsToInsert.map { inst ->
            inst.copy(
                syncId = ensureSyncId(inst.syncId, "inst_${planSyncId.take(12)}_${inst.sequence}"),
                clientRev = 1L,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH
            )
        }
        val txWithSync = updatedTx.copy(
            syncId = txSyncId,
            clientRev = nextTxRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )

        val planOutbox = SyncOutboxEntity(
            entity = "plan",
            syncId = planSyncId,
            op = if (existingPlan != null) "UPDATE" else "CREATE",
            payloadJson = buildPlanPayloadJson(planWithSync, installmentsWithSync, txSyncId),
            clientRev = nextPlanRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )
        val recordOutbox = SyncOutboxEntity(
            entity = "record",
            syncId = txSyncId,
            op = "UPDATE",
            payloadJson = buildRecordPayloadJson(txWithSync, partySyncId = partySyncId),
            clientRev = nextTxRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val planId = dao.saveInstallmentPlanAndOutboxAtomic(
            existingPlanIdToDelete = existingPlan?.id,
            planToInsert = planWithSync,
            baseInstallments = installmentsWithSync,
            markCompleted = markCompleted,
            updatedTx = txWithSync,
            auditEntry = auditEntry,
            planOutbox = planOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
        return planId
    }

    suspend fun updateInstallmentPlanAtomic(
        plan: InstallmentPlan,
        installments: List<Installment>,
        replaceInstallmentsForPlanId: Long? = null,
        updatedTx: UdhaarTransaction? = null,
        auditEntry: AuditTrailEntry? = null
    ) {
        val hlcStr = tickHlc()
        val parentTx = updatedTx ?: dao.getTransactionById(plan.transactionId)
        val txSyncId = parentTx?.let { ensureSyncId(it.syncId, "rec") }.orEmpty()
        val planSyncId = ensureSyncId(plan.syncId.ifBlank { plan.remotePlanId }, "plan")
        val nextPlanRev = plan.clientRev + 1L

        val planWithSync = plan.copy(
            syncId = planSyncId,
            clientRev = nextPlanRev,
            hlc = hlcStr,
            syncStatus = SyncStatus.PENDING_PUSH
        )
        val installmentsWithSync = installments.map { inst ->
            inst.copy(
                syncId = ensureSyncId(inst.syncId, "inst_${planSyncId.take(12)}_${inst.sequence}"),
                clientRev = inst.clientRev + 1L,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH
            )
        }
        val planOutbox = SyncOutboxEntity(
            entity = "plan",
            syncId = planSyncId,
            op = "UPDATE",
            payloadJson = buildPlanPayloadJson(planWithSync, installmentsWithSync, txSyncId),
            clientRev = nextPlanRev,
            hlc = hlcStr,
            idempotencyKey = UUID.randomUUID().toString()
        )

        val txWithSync = updatedTx?.let { tx ->
            tx.copy(
                syncId = txSyncId,
                clientRev = tx.clientRev + 1L,
                hlc = hlcStr,
                syncStatus = SyncStatus.PENDING_PUSH
            )
        }
        val recordOutbox = txWithSync?.let { tx ->
            val partySyncId = tx.partyId?.let { dao.getPartyById(it)?.syncId }.orEmpty()
            SyncOutboxEntity(
                entity = "record",
                syncId = tx.syncId,
                op = "UPDATE",
                payloadJson = buildRecordPayloadJson(tx, partySyncId = partySyncId),
                clientRev = tx.clientRev,
                hlc = hlcStr,
                idempotencyKey = UUID.randomUUID().toString()
            )
        }

        dao.updateInstallmentPlanAndOutboxAtomic(
            updatedPlan = planWithSync,
            updatedInstallments = installmentsWithSync,
            replaceInstallmentsForPlanId = replaceInstallmentsForPlanId,
            updatedTx = txWithSync,
            auditEntry = auditEntry,
            planOutbox = planOutbox,
            recordOutbox = recordOutbox
        )
        notifyMutationEnqueued()
    }

    // -------------------------------------------------------------------------
    // Initial Backfill of LOCAL_ONLY Rows (When Sync Is Turned On / Sync Now)
    // -------------------------------------------------------------------------
    suspend fun countLocalOnlyBackfillCandidates(): Int {
        val parties = dao.getAllPartiesSnapshot().count {
            it.deletedAtMs == null && it.syncStatus == SyncStatus.LOCAL_ONLY
        }
        val txs = dao.getAllTransactionsSnapshot().count {
            it.deletedAtMs == null && it.syncStatus == SyncStatus.LOCAL_ONLY
        }
        val payments = dao.getAllPartialPaymentsSnapshot().count {
            it.deletedAtMs == null && it.syncStatus == SyncStatus.LOCAL_ONLY
        }
        val plans = dao.getAllInstallmentPlansSnapshot().count {
            it.deletedAtMs == null && it.syncStatus == SyncStatus.LOCAL_ONLY
        }
        return parties + txs + payments + plans
    }

    suspend fun enqueueAllLocalOnlyRows(): Int {
        val allParties = dao.getAllPartiesSnapshot()
        val allTxs = dao.getAllTransactionsSnapshot()
        val allPayments = dao.getAllPartialPaymentsSnapshot()
        val allPlans = dao.getAllInstallmentPlansSnapshot()

        val partyById = mutableMapOf<Long, PartyEntity>()
        val partiesToUpdate = mutableListOf<PartyEntity>()
        val txsToUpdate = mutableListOf<UdhaarTransaction>()
        val paymentsToUpdate = mutableListOf<PartialPayment>()
        val plansToUpdate = mutableListOf<InstallmentPlan>()
        val outboxes = mutableListOf<SyncOutboxEntity>()

        for (party in allParties) {
            if (party.deletedAtMs != null) continue
            val syncId = ensureSyncId(party.syncId, "per")
            if (party.syncStatus == SyncStatus.LOCAL_ONLY || party.syncId.isBlank()) {
                val hlcStr = if (party.hlc.isNotBlank()) party.hlc else tickHlc()
                val updated = party.copy(
                    syncId = syncId,
                    hlc = hlcStr,
                    syncStatus = SyncStatus.PENDING_PUSH
                )
                partiesToUpdate.add(updated)
                partyById[party.partyId] = updated
                outboxes.add(
                    SyncOutboxEntity(
                        entity = "person",
                        syncId = syncId,
                        op = if (party.serverRev > 0L) "UPDATE" else "CREATE",
                        payloadJson = buildPersonPayloadJson(updated),
                        clientRev = updated.clientRev.coerceAtLeast(1L),
                        hlc = hlcStr,
                        idempotencyKey = UUID.randomUUID().toString()
                    )
                )
            } else {
                partyById[party.partyId] = party
            }
        }

        val txById = mutableMapOf<Long, UdhaarTransaction>()
        for (tx in allTxs) {
            if (tx.deletedAtMs != null) continue
            val syncId = ensureSyncId(tx.syncId, "rec")
            if (tx.syncStatus == SyncStatus.LOCAL_ONLY || tx.syncId.isBlank()) {
                val hlcStr = if (tx.hlc.isNotBlank()) tx.hlc else tickHlc()
                val updated = tx.copy(
                    syncId = syncId,
                    hlc = hlcStr,
                    syncStatus = SyncStatus.PENDING_PUSH
                )
                txsToUpdate.add(updated)
                txById[tx.id] = updated
                val linkedParty = tx.partyId?.let { partyById[it] }
                val partySyncId = linkedParty?.syncId.orEmpty()
                val partyPhoneFallback = linkedParty?.phoneNumber.orEmpty()
                val updatedWithPhone = if (updated.phoneNumber.isBlank() && partyPhoneFallback.isNotBlank()) {
                    updated.copy(phoneNumber = partyPhoneFallback)
                } else {
                    updated
                }
                if (updatedWithPhone !== updated) {
                    txsToUpdate[txsToUpdate.lastIndex] = updatedWithPhone
                    txById[tx.id] = updatedWithPhone
                }
                outboxes.add(
                    SyncOutboxEntity(
                        entity = "record",
                        syncId = syncId,
                        op = if (tx.serverRev > 0L) "UPDATE" else "CREATE",
                        payloadJson = buildRecordPayloadJson(
                            tx = updatedWithPhone,
                            partySyncId = partySyncId,
                            partyPhoneFallback = partyPhoneFallback
                        ),
                        clientRev = updatedWithPhone.clientRev.coerceAtLeast(1L),
                        hlc = hlcStr,
                        idempotencyKey = UUID.randomUUID().toString()
                    )
                )
            } else {
                txById[tx.id] = tx
            }
        }

        for (plan in allPlans) {
            if (plan.deletedAtMs != null) continue
            val parentTx = txById[plan.transactionId] ?: continue
            val syncId = ensureSyncId(plan.syncId.ifBlank { plan.remotePlanId }, "plan")
            if (plan.syncStatus == SyncStatus.LOCAL_ONLY || plan.syncId.isBlank()) {
                val hlcStr = if (plan.hlc.isNotBlank()) plan.hlc else tickHlc()
                val updated = plan.copy(
                    syncId = syncId,
                    hlc = hlcStr,
                    syncStatus = SyncStatus.PENDING_PUSH
                )
                plansToUpdate.add(updated)
                val installments = dao.getInstallmentsForPlanSnapshot(plan.id)
                outboxes.add(
                    SyncOutboxEntity(
                        entity = "plan",
                        syncId = syncId,
                        op = if (plan.serverRev > 0L) "UPDATE" else "CREATE",
                        payloadJson = buildPlanPayloadJson(updated, installments, parentTx.syncId),
                        clientRev = updated.clientRev.coerceAtLeast(1L),
                        hlc = hlcStr,
                        idempotencyKey = UUID.randomUUID().toString()
                    )
                )
            }
        }

        for (pay in allPayments) {
            if (pay.deletedAtMs != null) continue
            val parentTx = txById[pay.transactionId] ?: continue
            val syncId = ensureSyncId(pay.syncId.ifBlank { pay.remotePaymentId }, "pay")
            if (pay.syncStatus == SyncStatus.LOCAL_ONLY || pay.syncId.isBlank()) {
                val hlcStr = if (pay.hlc.isNotBlank()) pay.hlc else tickHlc()
                val updated = pay.copy(
                    syncId = syncId,
                    hlc = hlcStr,
                    syncStatus = SyncStatus.PENDING_PUSH
                )
                paymentsToUpdate.add(updated)
                outboxes.add(
                    SyncOutboxEntity(
                        entity = "payment",
                        syncId = syncId,
                        op = "CREATE",
                        payloadJson = buildPaymentPayloadJson(updated, parentTx.syncId, syncId, "PAYMENT"),
                        clientRev = updated.clientRev.coerceAtLeast(1L),
                        hlc = hlcStr,
                        idempotencyKey = UUID.randomUUID().toString()
                    )
                )
            }
        }

        if (outboxes.isEmpty()) return 0
        val count = dao.backfillLocalOnlyOutboxAtomic(
            partiesToUpdate = partiesToUpdate,
            txsToUpdate = txsToUpdate,
            paymentsToUpdate = paymentsToUpdate,
            plansToUpdate = plansToUpdate,
            outboxes = outboxes
        )
        notifyMutationEnqueued()
        return count
    }
}
