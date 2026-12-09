package com.jyotirmoyb.udhaar.data

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface UdhaarDao {
    // --- Party Directory Queries ---
    @Query("SELECT * FROM parties ORDER BY name COLLATE NOCASE ASC")
    fun getAllParties(): Flow<List<PartyEntity>>

    @Query("SELECT * FROM parties ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllPartiesSnapshot(): List<PartyEntity>

    @Query("SELECT * FROM parties WHERE partyId = :partyId LIMIT 1")
    suspend fun getPartyById(partyId: Long): PartyEntity?

    @Query("SELECT * FROM parties WHERE syncId = :syncId LIMIT 1")
    suspend fun getPartyBySyncId(syncId: String): PartyEntity?

    @Query("SELECT * FROM parties WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun getPartyByName(name: String): PartyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertParty(party: PartyEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertParties(parties: List<PartyEntity>): List<Long>

    @Update
    suspend fun updateParty(party: PartyEntity)

    @Delete
    suspend fun deleteParty(party: PartyEntity)

    @Query("DELETE FROM parties WHERE partyId = :partyId")
    suspend fun deletePartyById(partyId: Long)

    @Query("UPDATE udhaar_transactions SET partyId = :targetPartyId, partyName = :targetPartyName WHERE partyId = :sourcePartyId")
    suspend fun relinkTransactionsForPartyId(sourcePartyId: Long, targetPartyId: Long, targetPartyName: String)

    @Query("UPDATE chat_messages SET partyId = :targetPartyId, partyName = :targetPartyName WHERE partyId = :sourcePartyId")
    suspend fun relinkChatMessagesForPartyId(sourcePartyId: Long, targetPartyId: Long, targetPartyName: String)

    @Query("UPDATE chat_thread_metadata SET partyId = :targetPartyId, partyName = :targetPartyName WHERE partyId = :sourcePartyId")
    suspend fun relinkChatThreadsForPartyId(sourcePartyId: Long, targetPartyId: Long, targetPartyName: String)

    @Query("UPDATE parties SET isFavorite = :isFavorite WHERE partyId = :partyId")
    suspend fun setPartyFavorite(partyId: Long, isFavorite: Boolean)

    @Query("UPDATE parties SET lastInteractionMillis = :millis WHERE partyId = :partyId")
    suspend fun updatePartyLastInteraction(partyId: Long, millis: Long)

    // --- Udhaar Transaction Queries ---
    @Query("SELECT * FROM udhaar_transactions ORDER BY isSettled ASC, createdAtMillis DESC")
    fun getAllTransactions(): Flow<List<UdhaarTransaction>>

    @Query("SELECT * FROM udhaar_transactions ORDER BY createdAtMillis DESC")
    suspend fun getAllTransactionsSnapshot(): List<UdhaarTransaction>

    @Query("SELECT * FROM udhaar_transactions WHERE id = :id LIMIT 1")
    suspend fun getTransactionById(id: Long): UdhaarTransaction?

    @Query("SELECT * FROM udhaar_transactions WHERE syncId = :syncId LIMIT 1")
    suspend fun getTransactionBySyncId(syncId: String): UdhaarTransaction?

    @Query("SELECT * FROM udhaar_transactions WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getTransactionByRemoteId(remoteId: String): UdhaarTransaction?

    @Query("SELECT * FROM udhaar_transactions WHERE pendingPaymentClaim != '' OR pendingDateProposal != '' OR lastGuestAction != '' ORDER BY createdAtMillis DESC")
    fun getTransactionsWithGuestUpdates(): Flow<List<UdhaarTransaction>>

    @Query("SELECT * FROM udhaar_transactions WHERE syncStatus = 'CONFLICT' ORDER BY createdAtMillis DESC")
    fun getConflictedTransactions(): Flow<List<UdhaarTransaction>>

    @Query("SELECT * FROM udhaar_transactions WHERE syncStatus = 'CONFLICT' ORDER BY createdAtMillis DESC")
    suspend fun getConflictedTransactionsSnapshot(): List<UdhaarTransaction>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: UdhaarTransaction): Long

    @Update
    suspend fun updateTransaction(transaction: UdhaarTransaction)

    @Delete
    suspend fun deleteTransaction(transaction: UdhaarTransaction)

    @Query("DELETE FROM udhaar_transactions WHERE id = :id")
    suspend fun deleteTransactionById(id: Long)

    // --- Paging 3 Projection Queries (No SELECT *) ---
    @Query(
        """
        SELECT id, partyId, transactionType, partyName, phoneNumber, currency,
               principalAmountPaise, amountPaidPaise, paymentMode, startDateMillis,
               expiryDateMillis, isSettled, settledAtMillis, verificationStatus, createdAtMillis
        FROM udhaar_transactions
        WHERE isSettled = 1
        ORDER BY COALESCE(settledAtMillis, createdAtMillis) DESC, id DESC
        """
    )
    fun getSettledHistoryPaged(): PagingSource<Int, TransactionHistoryProjection>

    @Query(
        """
        SELECT id, partyId, transactionType, partyName, phoneNumber, currency,
               principalAmountPaise, amountPaidPaise, paymentMode, startDateMillis,
               expiryDateMillis, isSettled, settledAtMillis, verificationStatus, createdAtMillis
        FROM udhaar_transactions
        WHERE (:settledOnly = 0 OR isSettled = 1)
          AND (
              :query = ''
              OR LOWER(partyName) LIKE '%' || LOWER(:query) || '%'
              OR LOWER(phoneNumber) LIKE '%' || LOWER(:query) || '%'
              OR LOWER(notes) LIKE '%' || LOWER(:query) || '%'
              OR LOWER(paymentMode) LIKE '%' || LOWER(:query) || '%'
              OR LOWER(verificationStatus) LIKE '%' || LOWER(:query) || '%'
          )
        ORDER BY isSettled ASC, createdAtMillis DESC, id DESC
        """
    )
    fun searchTransactionsPaged(query: String, settledOnly: Int = 0): PagingSource<Int, TransactionHistoryProjection>

    @Query(
        """
        SELECT partyId, name, phoneNumber, preferredCurrency, isFavorite, lastInteractionMillis
        FROM parties
        WHERE :query = ''
           OR LOWER(name) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(phoneNumber) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(upiId) LIKE '%' || LOWER(:query) || '%'
        ORDER BY isFavorite DESC, name COLLATE NOCASE ASC
        """
    )
    fun searchPartiesPaged(query: String): PagingSource<Int, PartySearchProjection>

    // --- Partial Payment Queries ---
    @Query("SELECT * FROM partial_payments WHERE transactionId = :transactionId ORDER BY paidAtMillis DESC")
    fun getPartialPaymentsForTransaction(transactionId: Long): Flow<List<PartialPayment>>

    @Query("SELECT * FROM partial_payments WHERE transactionId = :transactionId ORDER BY paidAtMillis DESC")
    suspend fun getPartialPaymentsForTransactionSnapshot(transactionId: Long): List<PartialPayment>

    @Query("SELECT * FROM partial_payments WHERE syncId = :syncId LIMIT 1")
    suspend fun getPartialPaymentBySyncId(syncId: String): PartialPayment?

    @Query("SELECT * FROM partial_payments ORDER BY paidAtMillis DESC")
    fun getAllPartialPayments(): Flow<List<PartialPayment>>

    @Query("SELECT * FROM partial_payments ORDER BY paidAtMillis DESC")
    suspend fun getAllPartialPaymentsSnapshot(): List<PartialPayment>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPartialPayment(payment: PartialPayment): Long

    @Update
    suspend fun updatePartialPayment(payment: PartialPayment)

    @Delete
    suspend fun deletePartialPayment(payment: PartialPayment)

    // --- Audit Trail Queries ---
    @Query("SELECT * FROM audit_trail_entries WHERE transactionId = :transactionId ORDER BY eventTimeMillis ASC")
    fun getAuditTrailForTransaction(transactionId: Long): Flow<List<AuditTrailEntry>>

    @Query("SELECT * FROM audit_trail_entries WHERE transactionId = :transactionId ORDER BY eventTimeMillis ASC")
    suspend fun getAuditTrailForTransactionSnapshot(transactionId: Long): List<AuditTrailEntry>

    @Query("SELECT * FROM audit_trail_entries ORDER BY eventTimeMillis ASC")
    fun getAllAuditTrailEntries(): Flow<List<AuditTrailEntry>>

    @Query("SELECT * FROM audit_trail_entries ORDER BY eventTimeMillis ASC")
    suspend fun getAllAuditTrailEntriesSnapshot(): List<AuditTrailEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditTrailEntry(entry: AuditTrailEntry): Long

    // --- Phase 4: In-App Communication Queries (Threads & Messages) ---
    @Query("SELECT * FROM chat_thread_metadata")
    fun getAllChatThreadMetadata(): Flow<List<ChatThreadMetadata>>

    fun getAllChatThreads(): Flow<List<ChatThreadMetadata>> = getAllChatThreadMetadata()

    @Query("SELECT * FROM chat_thread_metadata ORDER BY updatedAtMillis DESC")
    suspend fun getAllChatThreadsSnapshot(): List<ChatThreadMetadata>

    @Query("SELECT * FROM chat_thread_metadata WHERE threadKey = :threadKey LIMIT 1")
    suspend fun getChatThreadMetadata(threadKey: String): ChatThreadMetadata?

    suspend fun getChatThreadByKey(threadKey: String): ChatThreadMetadata? = getChatThreadMetadata(threadKey)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChatThreadMetadata(metadata: ChatThreadMetadata)

    @Query("SELECT * FROM chat_messages ORDER BY sentAtMillis ASC")
    fun getAllChatMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE threadKey = :threadKey ORDER BY sentAtMillis ASC")
    fun getChatMessagesForThread(threadKey: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE threadKey = :threadKey ORDER BY sentAtMillis ASC")
    suspend fun getChatMessagesForThreadSnapshot(threadKey: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id LIMIT 1")
    suspend fun getChatMessageById(id: Long): ChatMessageEntity?

    @Query("SELECT * FROM chat_messages WHERE remoteMessageId = :remoteMessageId AND remoteMessageId != '' LIMIT 1")
    suspend fun getChatMessageByRemoteId(remoteMessageId: String): ChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChatMessage(message: ChatMessageEntity): Long

    @Update
    suspend fun updateChatMessage(message: ChatMessageEntity)

    @Query("UPDATE chat_messages SET isUnreadForMe = 0, deliveryStatus = 'READ', readAtMillis = :readAtMillis WHERE threadKey = :threadKey AND isUnreadForMe = 1")
    suspend fun markThreadMessagesReadForMe(threadKey: String, readAtMillis: Long)

    suspend fun markThreadMessagesRead(threadKey: String, readAtMillis: Long) =
        markThreadMessagesReadForMe(threadKey, readAtMillis)

    @Query("SELECT * FROM chat_messages ORDER BY sentAtMillis ASC")
    suspend fun getAllChatMessagesSnapshot(): List<ChatMessageEntity>

    // --- User-Level Chat Safety (Mute / Block / Report) ---
    @Query("SELECT * FROM user_chat_safety ORDER BY updatedAtMillis DESC")
    fun getAllUserChatSafety(): Flow<List<UserChatSafetyEntity>>

    @Query("SELECT * FROM user_chat_safety ORDER BY updatedAtMillis DESC")
    suspend fun getAllUserChatSafetySnapshot(): List<UserChatSafetyEntity>

    @Query("SELECT * FROM user_chat_safety WHERE userKey = :userKey LIMIT 1")
    suspend fun getUserChatSafety(userKey: String): UserChatSafetyEntity?

    @Query("SELECT * FROM user_chat_safety WHERE counterpartyUid = :uid AND counterpartyUid != '' LIMIT 1")
    suspend fun getUserChatSafetyByUid(uid: String): UserChatSafetyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserChatSafety(safety: UserChatSafetyEntity)

    @Query("DELETE FROM user_chat_safety")
    suspend fun deleteAllUserChatSafety()

    // --- Phase 6: Documents & Attachments ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachment(attachment: Attachment): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachments(attachments: List<Attachment>): List<Long>

    @Delete
    suspend fun deleteAttachment(attachment: Attachment)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteAttachmentById(id: Long)

    @Query("SELECT * FROM attachments WHERE id = :id LIMIT 1")
    suspend fun getAttachmentById(id: Long): Attachment?

    @Update
    suspend fun updateAttachment(attachment: Attachment)

    @Query("SELECT * FROM attachments WHERE transactionId = :transactionId ORDER BY addedAtMillis ASC")
    fun getAttachmentsForTransaction(transactionId: Long): Flow<List<Attachment>>

    @Query("SELECT * FROM attachments WHERE transactionId = :transactionId ORDER BY addedAtMillis ASC")
    suspend fun getAttachmentsForTransactionSnapshot(transactionId: Long): List<Attachment>

    @Query("SELECT * FROM attachments WHERE paymentId = :paymentId ORDER BY addedAtMillis ASC")
    fun getAttachmentsForPayment(paymentId: Long): Flow<List<Attachment>>

    @Query("SELECT * FROM attachments WHERE paymentId = :paymentId ORDER BY addedAtMillis ASC")
    suspend fun getAttachmentsForPaymentSnapshot(paymentId: Long): List<Attachment>

    @Query("SELECT * FROM attachments ORDER BY addedAtMillis ASC")
    fun getAllAttachmentsFlow(): Flow<List<Attachment>>

    @Query("SELECT * FROM attachments ORDER BY addedAtMillis ASC")
    suspend fun getAllAttachmentsSnapshot(): List<Attachment>

    @Query("DELETE FROM attachments WHERE transactionId = :transactionId")
    suspend fun deleteAttachmentsForTransaction(transactionId: Long)

    @Query("DELETE FROM partial_payments WHERE transactionId = :transactionId")
    suspend fun deletePartialPaymentsForTransaction(transactionId: Long)

    @Query("DELETE FROM audit_trail_entries WHERE transactionId = :transactionId")
    suspend fun deleteAuditTrailForTransaction(transactionId: Long)

    @Query("DELETE FROM chat_messages WHERE transactionId = :transactionId")
    suspend fun deleteChatMessagesForTransaction(transactionId: Long)

    @Query("DELETE FROM chat_thread_metadata WHERE transactionId = :transactionId")
    suspend fun deleteChatThreadsForTransaction(transactionId: Long)

    @Query("DELETE FROM attachments")
    suspend fun deleteAllAttachments()

    @Query("DELETE FROM udhaar_transactions")
    suspend fun deleteAllTransactions()

    @Query("DELETE FROM parties")
    suspend fun deleteAllParties()

    @Query("DELETE FROM partial_payments")
    suspend fun deleteAllPartialPayments()

    @Query("DELETE FROM audit_trail_entries")
    suspend fun deleteAllAuditTrail()

    @Query("DELETE FROM chat_thread_metadata")
    suspend fun deleteAllChatThreads()

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllChatMessages()

    // --- Reminder Event & Snooze Queries ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminderEvent(event: ReminderEvent): Long

    @Query("SELECT * FROM reminder_events WHERE recordId = :recordId ORDER BY sentTimeMillis DESC")
    fun getReminderEventsForRecord(recordId: Long): Flow<List<ReminderEvent>>

    @Query("SELECT * FROM reminder_events WHERE recordId = :recordId ORDER BY sentTimeMillis DESC")
    suspend fun getReminderEventsForRecordSnapshot(recordId: Long): List<ReminderEvent>

    @Query("UPDATE udhaar_transactions SET snoozedUntilMillis = :snoozedUntilMillis WHERE id = :id")
    suspend fun updateTransactionSnooze(id: Long, snoozedUntilMillis: Long?)

    @Query("UPDATE udhaar_transactions SET remindersDisabled = :disabled WHERE id = :id")
    suspend fun updateTransactionRemindersDisabled(id: Long, disabled: Boolean)

    @Query("UPDATE udhaar_transactions SET lastReminderSentMillis = :sentMillis, lastReminderLevel = :level WHERE id = :id")
    suspend fun updateTransactionLastReminder(id: Long, sentMillis: Long, level: Int)

    @Query("UPDATE parties SET language = :language WHERE partyId = :partyId")
    suspend fun updatePartyLanguage(partyId: Long, language: String)

    @Query("UPDATE parties SET quietHoursOverride = :override WHERE partyId = :partyId")
    suspend fun updatePartyQuietHoursOverride(partyId: Long, override: Boolean)

    @Query("DELETE FROM reminder_events")
    suspend fun deleteAllReminderEvents()

    // --- Installment Plans & Installments ---
    @Query("SELECT * FROM installment_plans WHERE transactionId = :transactionId LIMIT 1")
    fun getInstallmentPlanForTransaction(transactionId: Long): Flow<InstallmentPlan?>

    @Query("SELECT * FROM installment_plans WHERE transactionId = :transactionId LIMIT 1")
    suspend fun getInstallmentPlanForTransactionSnapshot(transactionId: Long): InstallmentPlan?

    @Query("SELECT * FROM installment_plans WHERE id = :planId LIMIT 1")
    suspend fun getInstallmentPlanById(planId: Long): InstallmentPlan?

    @Query("SELECT * FROM installment_plans WHERE syncId = :syncId LIMIT 1")
    suspend fun getInstallmentPlanBySyncId(syncId: String): InstallmentPlan?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncOutbox(entry: SyncOutboxEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncOutboxAll(entries: List<SyncOutboxEntity>): List<Long>

    @Update
    suspend fun updateSyncOutbox(entry: SyncOutboxEntity)

    @Query("SELECT * FROM sync_outbox ORDER BY id ASC")
    suspend fun getAllSyncOutboxSnapshot(): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE entity = :entity AND syncId = :syncId ORDER BY id DESC LIMIT 1")
    suspend fun getSyncOutboxByEntityAndSyncId(entity: String, syncId: String): SyncOutboxEntity?

    @Query("DELETE FROM sync_outbox WHERE entity = :entity AND syncId = :syncId AND status = 'PENDING'")
    suspend fun deletePendingOutboxForEntity(entity: String, syncId: String)

    @Transaction
    suspend fun updateTransactionWithAuditAndOutboxAtomic(
        transaction: UdhaarTransaction,
        auditEntry: AuditTrailEntry? = null,
        recordOutbox: SyncOutboxEntity
    ) {
        updateTransaction(transaction)
        if (auditEntry != null) {
            insertAuditTrailEntry(auditEntry.copy(transactionId = transaction.id))
        }
        deletePendingOutboxForEntity("record", recordOutbox.syncId)
        insertSyncOutbox(recordOutbox)
    }

    @Query("SELECT * FROM installment_plans")
    fun getAllInstallmentPlans(): Flow<List<InstallmentPlan>>

    @Query("SELECT * FROM installment_plans")
    suspend fun getAllInstallmentPlansSnapshot(): List<InstallmentPlan>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInstallmentPlan(plan: InstallmentPlan): Long

    @Update
    suspend fun updateInstallmentPlan(plan: InstallmentPlan)

    @Delete
    suspend fun deleteInstallmentPlan(plan: InstallmentPlan)

    @Query("DELETE FROM installment_plans WHERE transactionId = :transactionId")
    suspend fun deleteInstallmentPlanForTransaction(transactionId: Long)

    @Query("DELETE FROM installment_plans WHERE id = :planId")
    suspend fun deleteInstallmentPlanById(planId: Long)

    @Query("SELECT * FROM installments WHERE planId = :planId ORDER BY sequence ASC")
    fun getInstallmentsForPlan(planId: Long): Flow<List<Installment>>

    @Query("SELECT * FROM installments WHERE planId = :planId ORDER BY sequence ASC")
    suspend fun getInstallmentsForPlanSnapshot(planId: Long): List<Installment>

    @Query("SELECT * FROM installments ORDER BY planId ASC, sequence ASC")
    fun getAllInstallments(): Flow<List<Installment>>

    @Query("SELECT * FROM installments ORDER BY planId ASC, sequence ASC")
    suspend fun getAllInstallmentsSnapshot(): List<Installment>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInstallment(installment: Installment): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInstallments(installments: List<Installment>): List<Long>

    @Update
    suspend fun updateInstallment(installment: Installment)

    @Update
    suspend fun updateInstallments(installments: List<Installment>)

    @Delete
    suspend fun deleteInstallment(installment: Installment)

    @Query("DELETE FROM installments WHERE planId = :planId")
    suspend fun deleteInstallmentsForPlan(planId: Long)

    @Query("DELETE FROM installment_plans")
    suspend fun deleteAllInstallmentPlans()

    @Query("DELETE FROM installments")
    suspend fun deleteAllInstallments()

    @Transaction
    suspend fun clearAllLedgerData() {
        deleteAllAttachments()
        deleteAllPartialPayments()
        deleteAllAuditTrail()
        deleteAllChatMessages()
        deleteAllChatThreads()
        deleteAllUserChatSafety()
        deleteAllReminderEvents()
        deleteAllInstallments()
        deleteAllInstallmentPlans()
        deleteAllTransactions()
        deleteAllParties()
    }

    @Transaction
    suspend fun applyGuestPaymentClaimAtomic(
        transactionId: Long,
        payment: PartialPayment,
        proofAttachmentId: Long? = null,
        auditEntry: AuditTrailEntry,
        paymentOutbox: SyncOutboxEntity? = null,
        recordOutbox: SyncOutboxEntity? = null
    ): Long {
        val tx = getTransactionById(transactionId)
            ?: throw IllegalStateException("Transaction not found for ID: $transactionId")

        // Idempotency: never double-apply
        val existing = getPartialPaymentsForTransactionSnapshot(transactionId)
        val alreadyApplied = existing.firstOrNull {
            (payment.remotePaymentId.isNotBlank() && it.remotePaymentId == payment.remotePaymentId) ||
            (payment.syncId.isNotBlank() && it.syncId == payment.syncId)
        }
        if (alreadyApplied != null) {
            return alreadyApplied.id
        }

        val insertedPaymentId = insertPartialPayment(payment.copy(transactionId = transactionId))

        if (proofAttachmentId != null && proofAttachmentId > 0L) {
            val attachment = getAttachmentById(proofAttachmentId)
            if (attachment != null) {
                updateAttachment(attachment.copy(paymentId = insertedPaymentId))
            }
        }

        val allPayments = getPartialPaymentsForTransactionSnapshot(transactionId)
        val totalPaidPaise = allPayments.sumOf { it.amountPaise }
        val isSettled = totalPaidPaise >= tx.principalAmountPaise && tx.principalAmountPaise > 0L
        val updatedTx = tx.copy(
            amountPaidPaise = totalPaidPaise,
            isSettled = isSettled,
            settledAtMillis = if (isSettled) System.currentTimeMillis() else tx.settledAtMillis,
            pendingPaymentClaim = "",
            lastGuestAction = "PAYMENT_CONFIRMED",
            clientRev = tx.clientRev + 1L,
            hlc = recordOutbox?.hlc?.ifBlank { tx.hlc } ?: tx.hlc,
            syncStatus = if (recordOutbox != null) SyncStatus.PENDING_PUSH else tx.syncStatus
        )
        updateTransaction(updatedTx)

        insertAuditTrailEntry(auditEntry.copy(transactionId = transactionId))
        if (paymentOutbox != null) {
            insertSyncOutbox(paymentOutbox)
        }
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", updatedTx.syncId)
            insertSyncOutbox(recordOutbox)
        }

        return insertedPaymentId
    }

    @Transaction
    suspend fun recordPartialPaymentAtomic(
        payment: PartialPayment,
        proofAttachment: Attachment?,
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry,
        settledAuditEntry: AuditTrailEntry? = null,
        paymentOutbox: SyncOutboxEntity? = null,
        recordOutbox: SyncOutboxEntity? = null
    ): Long {
        if (payment.remotePaymentId.isNotBlank()) {
            val existing = getPartialPaymentsForTransactionSnapshot(payment.transactionId)
            val duplicate = existing.firstOrNull { it.remotePaymentId == payment.remotePaymentId }
            if (duplicate != null) return duplicate.id
        }
        val insertedPaymentId = insertPartialPayment(payment)
        if (proofAttachment != null) {
            insertAttachment(
                proofAttachment.copy(
                    id = 0L,
                    transactionId = payment.transactionId,
                    paymentId = insertedPaymentId
                )
            )
        }
        updateTransaction(updatedTx)
        insertAuditTrailEntry(auditEntry.copy(transactionId = payment.transactionId))
        if (settledAuditEntry != null) {
            insertAuditTrailEntry(settledAuditEntry.copy(transactionId = payment.transactionId))
        }
        if (paymentOutbox != null) {
            insertSyncOutbox(paymentOutbox)
        }
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", updatedTx.syncId)
            insertSyncOutbox(recordOutbox)
        }
        return insertedPaymentId
    }

    @Transaction
    suspend fun acknowledgePartialPaymentAtomic(
        updatedPayment: PartialPayment,
        auditEntry: AuditTrailEntry,
        paymentOutbox: SyncOutboxEntity
    ) {
        updatePartialPayment(updatedPayment)
        insertAuditTrailEntry(auditEntry)
        insertSyncOutbox(paymentOutbox)
    }

    @Transaction
    suspend fun deletePartialPaymentAtomic(
        payment: PartialPayment,
        updatedTx: UdhaarTransaction,
        paymentTombstoneOutbox: SyncOutboxEntity? = null,
        recordOutbox: SyncOutboxEntity? = null
    ) {
        deletePartialPayment(payment)
        updateTransaction(updatedTx)
        if (paymentTombstoneOutbox != null) {
            insertSyncOutbox(paymentTombstoneOutbox)
        }
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", updatedTx.syncId)
            insertSyncOutbox(recordOutbox)
        }
    }

    @Transaction
    suspend fun deleteTransactionAtomic(
        transactionId: Long,
        recordTombstoneOutbox: SyncOutboxEntity? = null,
        planTombstoneOutbox: SyncOutboxEntity? = null
    ) {
        deleteAttachmentsForTransaction(transactionId)
        deletePartialPaymentsForTransaction(transactionId)
        deleteAuditTrailForTransaction(transactionId)
        deleteChatMessagesForTransaction(transactionId)
        deleteChatThreadsForTransaction(transactionId)
        deleteInstallmentPlanForTransaction(transactionId)
        deleteTransactionById(transactionId)
        if (planTombstoneOutbox != null) {
            deletePendingOutboxForEntity("plan", planTombstoneOutbox.syncId)
            insertSyncOutbox(planTombstoneOutbox)
        }
        if (recordTombstoneOutbox != null) {
            deletePendingOutboxForEntity("record", recordTombstoneOutbox.syncId)
            insertSyncOutbox(recordTombstoneOutbox)
        }
    }

    @Transaction
    suspend fun saveTransactionWithAuditAtomic(
        transaction: UdhaarTransaction,
        auditEntry: AuditTrailEntry?,
        isUpdate: Boolean = false,
        partyToInsert: PartyEntity? = null,
        partyToUpdate: PartyEntity? = null,
        partyOutbox: SyncOutboxEntity? = null,
        recordOutbox: SyncOutboxEntity? = null
    ): Long {
        val resolvedPartyId = when {
            partyToInsert != null -> insertParty(partyToInsert)
            partyToUpdate != null -> {
                updateParty(partyToUpdate)
                partyToUpdate.partyId
            }
            else -> transaction.partyId
        }
        if (partyOutbox != null) {
            deletePendingOutboxForEntity("person", partyOutbox.syncId)
            insertSyncOutbox(partyOutbox)
        }
        val txWithParty = if (resolvedPartyId != null && resolvedPartyId > 0L) {
            transaction.copy(partyId = resolvedPartyId)
        } else {
            transaction
        }
        val savedId = if (isUpdate && txWithParty.id > 0L) {
            updateTransaction(txWithParty)
            txWithParty.id
        } else {
            insertTransaction(txWithParty)
        }
        if (auditEntry != null) {
            insertAuditTrailEntry(auditEntry.copy(transactionId = savedId))
        }
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", recordOutbox.syncId)
            insertSyncOutbox(recordOutbox)
        }
        return savedId
    }

    @Transaction
    suspend fun updateTransactionAndOutboxAtomic(
        transaction: UdhaarTransaction,
        recordOutbox: SyncOutboxEntity
    ) {
        updateTransaction(transaction)
        deletePendingOutboxForEntity("record", recordOutbox.syncId)
        insertSyncOutbox(recordOutbox)
    }

    @Transaction
    suspend fun toggleSettlementAtomic(
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry,
        recordOutbox: SyncOutboxEntity? = null
    ) {
        updateTransaction(updatedTx)
        insertAuditTrailEntry(auditEntry.copy(transactionId = updatedTx.id))
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", recordOutbox.syncId)
            insertSyncOutbox(recordOutbox)
        }
    }

    @Transaction
    suspend fun savePartyAndOutboxAtomic(
        party: PartyEntity,
        outbox: SyncOutboxEntity
    ): Long {
        val id = insertParty(party)
        deletePendingOutboxForEntity("person", outbox.syncId)
        insertSyncOutbox(outbox)
        return id
    }

    @Transaction
    suspend fun savePartiesAndOutboxAtomic(
        parties: List<PartyEntity>,
        outboxes: List<SyncOutboxEntity>
    ): List<Long> {
        val ids = insertParties(parties)
        for (outbox in outboxes) {
            deletePendingOutboxForEntity("person", outbox.syncId)
            insertSyncOutbox(outbox)
        }
        return ids
    }

    @Transaction
    suspend fun updatePartyAndOutboxAtomic(
        party: PartyEntity,
        outbox: SyncOutboxEntity
    ) {
        updateParty(party)
        deletePendingOutboxForEntity("person", outbox.syncId)
        insertSyncOutbox(outbox)
    }

    @Transaction
    suspend fun deletePartyAndOutboxAtomic(
        partyId: Long,
        tombstoneOutbox: SyncOutboxEntity?
    ) {
        deletePartyById(partyId)
        if (tombstoneOutbox != null) {
            deletePendingOutboxForEntity("person", tombstoneOutbox.syncId)
            insertSyncOutbox(tombstoneOutbox)
        }
    }

    @Transaction
    suspend fun mergePartiesAndOutboxAtomic(
        mergedPrimary: PartyEntity,
        secondaryPartyId: Long,
        primaryOutbox: SyncOutboxEntity,
        secondaryTombstoneOutbox: SyncOutboxEntity?
    ) {
        insertParty(mergedPrimary)
        deletePendingOutboxForEntity("person", primaryOutbox.syncId)
        insertSyncOutbox(primaryOutbox)
        if (secondaryPartyId > 0L && mergedPrimary.partyId > 0L) {
            relinkTransactionsForPartyId(secondaryPartyId, mergedPrimary.partyId, mergedPrimary.name)
            relinkChatMessagesForPartyId(secondaryPartyId, mergedPrimary.partyId, mergedPrimary.name)
            relinkChatThreadsForPartyId(secondaryPartyId, mergedPrimary.partyId, mergedPrimary.name)
            deletePartyById(secondaryPartyId)
            if (secondaryTombstoneOutbox != null) {
                deletePendingOutboxForEntity("person", secondaryTombstoneOutbox.syncId)
                insertSyncOutbox(secondaryTombstoneOutbox)
            }
        }
    }

    @Transaction
    suspend fun saveInstallmentPlanAndOutboxAtomic(
        existingPlanIdToDelete: Long?,
        planToInsert: InstallmentPlan,
        baseInstallments: List<Installment>,
        markCompleted: Boolean,
        updatedTx: UdhaarTransaction,
        auditEntry: AuditTrailEntry,
        planOutbox: SyncOutboxEntity,
        recordOutbox: SyncOutboxEntity
    ): Long {
        if (existingPlanIdToDelete != null && existingPlanIdToDelete > 0L) {
            deleteInstallmentsForPlan(existingPlanIdToDelete)
            deleteInstallmentPlanById(existingPlanIdToDelete)
        }
        val planId = insertInstallmentPlan(planToInsert)
        val installmentsWithPlanId = baseInstallments.map { it.copy(planId = planId) }
        insertInstallments(installmentsWithPlanId)
        if (markCompleted) {
            updateInstallmentPlan(planToInsert.copy(id = planId, status = InstallmentPlanStatus.COMPLETED))
        }
        updateTransaction(updatedTx)
        insertAuditTrailEntry(auditEntry.copy(transactionId = updatedTx.id))
        deletePendingOutboxForEntity("plan", planOutbox.syncId)
        insertSyncOutbox(planOutbox)
        deletePendingOutboxForEntity("record", recordOutbox.syncId)
        insertSyncOutbox(recordOutbox)
        return planId
    }

    @Transaction
    suspend fun updateInstallmentPlanAndOutboxAtomic(
        updatedPlan: InstallmentPlan?,
        updatedInstallments: List<Installment>,
        replaceInstallmentsForPlanId: Long? = null,
        updatedTx: UdhaarTransaction? = null,
        auditEntry: AuditTrailEntry? = null,
        planOutbox: SyncOutboxEntity,
        recordOutbox: SyncOutboxEntity? = null
    ) {
        if (replaceInstallmentsForPlanId != null && replaceInstallmentsForPlanId > 0L) {
            deleteInstallmentsForPlan(replaceInstallmentsForPlanId)
            insertInstallments(updatedInstallments.map { it.copy(planId = replaceInstallmentsForPlanId) })
        } else if (updatedInstallments.isNotEmpty()) {
            updateInstallments(updatedInstallments)
        }
        if (updatedPlan != null) {
            updateInstallmentPlan(updatedPlan)
        }
        if (updatedTx != null) {
            updateTransaction(updatedTx)
        }
        if (auditEntry != null) {
            insertAuditTrailEntry(auditEntry)
        }
        deletePendingOutboxForEntity("plan", planOutbox.syncId)
        insertSyncOutbox(planOutbox)
        if (recordOutbox != null) {
            deletePendingOutboxForEntity("record", recordOutbox.syncId)
            insertSyncOutbox(recordOutbox)
        }
    }

    @Transaction
    suspend fun backfillLocalOnlyOutboxAtomic(
        partiesToUpdate: List<PartyEntity>,
        txsToUpdate: List<UdhaarTransaction>,
        paymentsToUpdate: List<PartialPayment>,
        plansToUpdate: List<InstallmentPlan>,
        outboxes: List<SyncOutboxEntity>
    ): Int {
        for (party in partiesToUpdate) {
            updateParty(party)
        }
        for (tx in txsToUpdate) {
            updateTransaction(tx)
        }
        for (pay in paymentsToUpdate) {
            updatePartialPayment(pay)
        }
        for (plan in plansToUpdate) {
            updateInstallmentPlan(plan)
        }
        for (outbox in outboxes) {
            deletePendingOutboxForEntity(outbox.entity, outbox.syncId)
            insertSyncOutbox(outbox)
        }
        return outboxes.size
    }

    @Transaction
    suspend fun restoreLedgerDataAtomic(
        replaceExisting: Boolean,
        parties: List<PartyEntity>,
        transactions: List<UdhaarTransaction>,
        partialPayments: List<PartialPayment>,
        attachments: List<Attachment> = emptyList(),
        installmentPlans: List<InstallmentPlan> = emptyList(),
        installments: List<Installment> = emptyList(),
        chatThreads: List<ChatThreadMetadata> = emptyList(),
        chatMessages: List<ChatMessageEntity> = emptyList()
    ): Int {
        if (replaceExisting) {
            clearAllLedgerData()
        }
        val partyIdMap = mutableMapOf<Long, Long>()
        for (party in parties) {
            val existing = getPartyByName(party.name)
            val newId = if (existing != null) {
                updateParty(
                    existing.copy(
                        phoneNumber = party.phoneNumber.ifBlank { existing.phoneNumber },
                        upiId = party.upiId.ifBlank { existing.upiId },
                        email = party.email.ifBlank { existing.email },
                        tagOrNotes = party.tagOrNotes.ifBlank { existing.tagOrNotes }
                    )
                )
                existing.partyId
            } else {
                insertParty(party.copy(partyId = 0L))
            }
            if (party.partyId > 0L) {
                partyIdMap[party.partyId] = newId
            }
        }

        val txIdMap = mutableMapOf<Long, Long>()
        var importedTxCount = 0
        for (tx in transactions) {
            val mappedPartyId = tx.partyId?.let { partyIdMap[it] }
                ?: getPartyByName(tx.partyName)?.partyId
            val insertedTxId = insertTransaction(
                tx.copy(
                    id = 0L,
                    partyId = mappedPartyId
                )
            )
            if (tx.id > 0L) {
                txIdMap[tx.id] = insertedTxId
            }
            importedTxCount++
        }

        val paymentIdMap = mutableMapOf<Long, Long>()
        for (payment in partialPayments) {
            val targetTxId = txIdMap[payment.transactionId]
            if (targetTxId != null) {
                val insertedPaymentId = insertPartialPayment(
                    payment.copy(
                        id = 0L,
                        transactionId = targetTxId
                    )
                )
                if (payment.id > 0L) {
                    paymentIdMap[payment.id] = insertedPaymentId
                }
            }
        }

        for (att in attachments) {
            val targetTxId = txIdMap[att.transactionId]
            if (targetTxId != null) {
                val targetPaymentId = att.paymentId?.let { paymentIdMap[it] }
                insertAttachment(
                    att.copy(
                        id = 0L,
                        transactionId = targetTxId,
                        paymentId = targetPaymentId
                    )
                )
            }
        }

        val planIdMap = mutableMapOf<Long, Long>()
        for (plan in installmentPlans) {
            val targetTxId = txIdMap[plan.transactionId]
            if (targetTxId != null) {
                val insertedPlanId = insertInstallmentPlan(
                    plan.copy(
                        id = 0L,
                        transactionId = targetTxId
                    )
                )
                if (plan.id > 0L) {
                    planIdMap[plan.id] = insertedPlanId
                }
            }
        }

        for (inst in installments) {
            val targetPlanId = planIdMap[inst.planId]
            if (targetPlanId != null) {
                val targetPaymentId = inst.paymentId?.let { paymentIdMap[it] }
                insertInstallment(
                    inst.copy(
                        id = 0L,
                        planId = targetPlanId,
                        paymentId = targetPaymentId
                    )
                )
            }
        }

        for (th in chatThreads) {
            val mappedTxId = th.transactionId?.let { txIdMap[it] }
            val mappedPartyId = th.partyId?.let { partyIdMap[it] }
            upsertChatThreadMetadata(
                th.copy(
                    transactionId = mappedTxId,
                    partyId = mappedPartyId
                )
            )
        }

        for (msg in chatMessages) {
            val mappedTxId = msg.transactionId?.let { txIdMap[it] }
            val mappedPartyId = msg.partyId?.let { partyIdMap[it] }
            insertChatMessage(
                msg.copy(
                    id = 0L,
                    transactionId = mappedTxId,
                    partyId = mappedPartyId
                )
            )
        }

        return importedTxCount
    }
}

