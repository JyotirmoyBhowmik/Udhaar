package com.jyotirmoyb.udhaar.data.repository

import android.content.Context
import android.util.Base64
import com.jyotirmoyb.udhaar.data.Attachment
import com.jyotirmoyb.udhaar.data.AuditEventType
import com.jyotirmoyb.udhaar.data.Installment
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.SyncOutboxDao
import com.jyotirmoyb.udhaar.data.SyncOutboxEntity
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarDao
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.cloud.GuestWebCloudRepository
import com.jyotirmoyb.udhaar.data.cloud.GuestWebLinkCreateResult
import com.jyotirmoyb.udhaar.data.getParsedDateProposal
import com.jyotirmoyb.udhaar.data.getParsedPaymentClaim
import com.jyotirmoyb.udhaar.di.FirebaseModule
import com.jyotirmoyb.udhaar.notification.ReminderScheduler
import com.jyotirmoyb.udhaar.sync.GuestActionPollingWorker
import com.jyotirmoyb.udhaar.sync.SyncEnqueuer
import com.jyotirmoyb.udhaar.util.AttachmentManager
import com.jyotirmoyb.udhaar.util.AuditTrailHelper
import com.jyotirmoyb.udhaar.util.InterestCalculator
import com.jyotirmoyb.udhaar.util.SafeLogger
import com.google.firebase.firestore.FirebaseFirestoreException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
open class GuestWebRepository @Inject constructor(
    private val dao: UdhaarDao,
    private val settingsRepository: SettingsRepository,
    private val paymentRepository: PaymentRepository,
    private val installmentRepository: InstallmentRepository,
    private val guestWebCloudRepository: GuestWebCloudRepository,
    @ApplicationContext private val context: Context?,
    private val syncOutboxDao: SyncOutboxDao? = null,
    private val firestoreInstance: com.google.firebase.firestore.FirebaseFirestore? = null,
    private val syncEnqueuer: SyncEnqueuer = SyncEnqueuer(dao)
) {
    protected open fun getFirestore(): com.google.firebase.firestore.FirebaseFirestore? =
        firestoreInstance ?: FirebaseModule.getFirestore(context)

    fun getTransactionsWithGuestUpdates(): Flow<List<UdhaarTransaction>> {
        return dao.getTransactionsWithGuestUpdates()
    }

    suspend fun createGuestWebLink(
        transactionId: Long,
        expiryDays: Int = 30,
        trustLevelRequired: String = "PRIVATE_LINK",
        allowNote: Boolean = true,
        allowAttachments: Boolean = false,
        showUpiQr: Boolean = true,
        allowedActions: List<String> = listOf("view", "confirm", "dispute", "pay_claim", "propose_date", "set_upi", "show_pay_qr"),
        expectedGuestEmail: String = ""
    ): GuestWebLinkCreateResult {
        val tx = dao.getTransactionById(transactionId) ?: return GuestWebLinkCreateResult(
            success = false,
            errorMessage = "Record not found"
        )
        val settings = settingsRepository.userSettings.first()
        val myName = settingsRepository.resolveSelfDisplayName(settings)
        val remoteId = tx.remoteId.ifBlank { com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.generateShortId(10) }
        val role = if (tx.transactionType == TransactionType.GIVEN) "BORROWER" else "LENDER"
        val (lenderName, borrowerName) = com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.resolveLenderAndBorrowerNames(
            type = tx.transactionType,
            partyName = tx.partyName,
            myProfileName = myName,
            explicitLenderName = tx.lenderName,
            explicitBorrowerName = tx.borrowerName
        )
        val computedHash = tx.contentHash.ifBlank {
            com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.computeTransactionContentHash(
                tx = tx,
                myProfileName = myName
            )
        }

        val partyPhone = tx.phoneNumber.ifBlank {
            tx.partyId?.let { dao.getPartyById(it)?.phoneNumber }.orEmpty()
        }.trim()

        // Ensure remoteId and canonical names/hash/phone are saved locally
        val preparedTx = if (tx.remoteId != remoteId || tx.contentHash != computedHash || tx.phoneNumber != partyPhone) {
            val updated = tx.copy(
                remoteId = remoteId,
                phoneNumber = partyPhone,
                lenderName = lenderName,
                borrowerName = borrowerName,
                contentHash = computedHash
            )
            syncEnqueuer.updateRecordAtomic(updated)
            updated
        } else tx

        val result = guestWebCloudRepository.createGuestWebLink(
            recordId = remoteId,
            counterpartyRole = role,
            intendedPhone = partyPhone,
            expiryDays = expiryDays,
            trustLevelRequired = trustLevelRequired,
            allowedActions = allowedActions,
            allowNote = allowNote,
            allowAttachments = allowAttachments,
            showUpiQr = showUpiQr,
            lenderName = lenderName,
            borrowerName = borrowerName,
            principalAmountPaise = preparedTx.principalAmountPaise,
            amountPaidPaise = preparedTx.amountPaidPaise,
            currency = preparedTx.currency.code,
            startDateMillis = preparedTx.startDateMillis,
            expiryDateMillis = preparedTx.expiryDateMillis,
            note = if (allowNote) preparedTx.notes else "",
            contentHash = computedHash,
            lenderUpiId = if (showUpiQr) settings.upiId else "",
            creatorPhone = settings.phoneNumber,
            expectedGuestEmail = expectedGuestEmail
        )

        if (result.success) {
            val nextStatus = if (preparedTx.verificationStatus == com.jyotirmoyb.udhaar.data.VerificationStatus.LOCAL_ONLY) {
                com.jyotirmoyb.udhaar.data.VerificationStatus.PENDING
            } else {
                preparedTx.verificationStatus
            }
            val updatedTx = preparedTx.copy(
                webLinkStatus = "ACTIVE",
                trustLevel = result.trustLevel.ifBlank { trustLevelRequired },
                shareToken = if (result.secret.isNotBlank()) result.secret else preparedTx.shareToken,
                verificationStatus = nextStatus
            )
            syncEnqueuer.updateRecordAtomic(updatedTx)

            syncWebLinkSharedRecordBestEffort(
                settings = settings,
                updatedTx = updatedTx,
                remoteId = remoteId,
                lenderName = lenderName,
                borrowerName = borrowerName,
                computedHash = computedHash,
                nextStatus = nextStatus
            )

            AuditTrailHelper.appendLocalAuditEvent(
                dao = dao,
                transactionId = tx.id,
                eventType = AuditEventType.SHARED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = "Web link created (${result.trustLevel}, expires in $expiryDays days)"
            )
        }

        return result
    }

    suspend fun revokeGuestWebLink(transactionId: Long): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val targetTokenOrId = tx.shareToken.ifBlank { tx.remoteId }
        val ok = if (targetTokenOrId.isNotBlank()) {
            guestWebCloudRepository.revokeGuestWebLink(targetTokenOrId)
        } else true

        if (ok) {
            val updatedTx = tx.copy(webLinkStatus = "REVOKED")
            syncEnqueuer.updateRecordAtomic(updatedTx)

            val settings = settingsRepository.userSettings.first()
            AuditTrailHelper.appendLocalAuditEvent(
                dao = dao,
                transactionId = tx.id,
                eventType = AuditEventType.EDITED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = "Web link revoked"
            )
        }
        return ok
    }

    suspend fun acceptPaymentClaim(transactionId: Long): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val claim = tx.getParsedPaymentClaim() ?: return false
        val settings = settingsRepository.userSettings.first()

        val cleanPaymentPaise = claim.amountPaise.coerceAtLeast(0L)
        if (cleanPaymentPaise <= 0L) return false

        val remoteActionId = claim.actionId.ifBlank { "claim_${System.currentTimeMillis()}" }
        val createdAtMs = if (claim.dateMillis > 0L) claim.dateMillis else System.currentTimeMillis()
        val uniqueKey = "${remoteActionId}_$createdAtMs"

        // Check if proof attachment was saved locally
        val attachments = dao.getAttachmentsForTransactionSnapshot(transactionId)
        val proofAttachment = attachments.firstOrNull { it.addedBy.contains("Guest") }

        val payment = com.jyotirmoyb.udhaar.data.PartialPayment(
            id = 0L,
            transactionId = transactionId,
            amountPaise = cleanPaymentPaise,
            paymentMode = claim.paymentMode,
            paidAtMillis = createdAtMs,
            note = if (claim.reference.isNotBlank()) {
                if (claim.note.isNotBlank()) "${claim.note} (Ref: ${claim.reference})" else "Ref: ${claim.reference}"
            } else claim.note.ifBlank { "Claim verified" },
            remotePaymentId = uniqueKey,
            syncId = "guest_action_$uniqueKey",
            recordedByUserId = settings.cloudUserId,
            recordedByName = tx.partyName.ifBlank { "Guest" },
            isAcknowledged = true,
            acknowledgedAtMillis = System.currentTimeMillis()
        )

        val formattedAmt = "${tx.currency.symbol}${InterestCalculator.formatPaise(cleanPaymentPaise)}"
        val auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
            id = 0L,
            transactionId = transactionId,
            remoteEventId = uniqueKey,
            eventType = AuditEventType.PAYMENT_RECORDED,
            actorUserId = settings.cloudUserId,
            actorName = settingsRepository.resolveSelfDisplayName(settings),
            summaryText = "Payment claim of $formattedAmt accepted via ${claim.paymentMode.label}${if (claim.reference.isNotBlank()) " (Ref: ${claim.reference})" else ""}",
            contentHashSnapshot = tx.contentHash,
            isAcknowledged = true,
            eventTimeMillis = System.currentTimeMillis()
        )

        // ONE Room @Transaction: inserts payment, recomputes paidPaise, updates transaction, writes audit entry + outbox mutations
        val insertedPaymentId = syncEnqueuer.applyGuestPaymentClaimAndEnqueueOutbox(
            transactionId = transactionId,
            payment = payment,
            proofAttachmentId = proofAttachment?.id,
            auditEntry = auditEntry
        )

        if (insertedPaymentId <= 0L) return false

        // Fetch fresh recomputed balances
        val freshTx = dao.getTransactionById(transactionId) ?: tx
        val totalPaidPaise = freshTx.amountPaidPaise
        val payablePaise = (freshTx.principalAmountPaise - totalPaidPaise).coerceAtLeast(0L)

        // Update Firestore: action status=ACCEPTED, link paidPaise/payableAmountPaise
        val linkId = claim.linkId.ifBlank {
            if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        }

        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = remoteActionId,
                            updates = mapOf(
                                "status" to "ACCEPTED",
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        updateLinkDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            updates = mapOf(
                                "paidPaise" to totalPaidPaise,
                                "payableAmountPaise" to payablePaise,
                                "updatedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, remoteActionId, deleteProof = true)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("ACCEPT_PAYMENT", linkId, remoteActionId, e)
                }
            }
        }

        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "ACCEPT_PAYMENT",
                linkId = linkId,
                actionId = remoteActionId,
                syncId = "$linkId/$remoteActionId",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", remoteActionId)
                    put("paidPaise", totalPaidPaise)
                    put("payableAmountPaise", payablePaise)
                },
                idempotencyKey = uniqueKey
            )
        }

        return true
    }

    suspend fun acceptConfirmation(transactionId: Long): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val settings = settingsRepository.userSettings.first()
        val isGoogle = tx.trustLevel.equals("GOOGLE_VERIFIED", ignoreCase = true)
        val ackLabel = if (isGoogle) "Acknowledged via Google" else "Acknowledged via private link"

        val updatedTx = tx.copy(
            verificationStatus = com.jyotirmoyb.udhaar.data.VerificationStatus.CONFIRMED,
            verifiedAtMillis = System.currentTimeMillis(),
            lastGuestAction = "CONFIRMED"
        )
        syncEnqueuer.updateTransactionAndEnqueueOutbox(
            transaction = updatedTx,
            auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
                transactionId = tx.id,
                eventType = AuditEventType.CONFIRMED,
                actorUserId = settings.cloudUserId,
                actorName = tx.partyName.ifBlank { "Guest" },
                summaryText = ackLabel,
                contentHashSnapshot = updatedTx.contentHash,
                isAcknowledged = true
            )
        )

        val linkId = if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        val actionId = "CONFIRM"
        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = actionId,
                            updates = mapOf(
                                "status" to "ACCEPTED",
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, actionId, deleteProof = false)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("ACCEPT_CONFIRM", linkId, actionId, e)
                }
            }
        }
        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "ACCEPT_CONFIRM",
                linkId = linkId,
                actionId = actionId,
                syncId = "$linkId/$actionId/ACCEPT_CONFIRM",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", actionId)
                },
                idempotencyKey = "accept_confirm_${tx.id}_${updatedTx.verifiedAtMillis ?: System.currentTimeMillis()}"
            )
        }
        return true
    }

    suspend fun rejectPaymentClaim(transactionId: Long, reason: String = "Not received"): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val claim = tx.getParsedPaymentClaim()
        val settings = settingsRepository.userSettings.first()
        val cleanReason = reason.trim().ifBlank { "Not received" }.take(300)

        val updatedTx = tx.copy(
            pendingPaymentClaim = "",
            lastGuestAction = "PAYMENT_REJECTED"
        )
        syncEnqueuer.updateTransactionAndEnqueueOutbox(
            transaction = updatedTx,
            auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
                transactionId = tx.id,
                eventType = AuditEventType.DISPUTED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = "Payment claim marked not received (${reason.ifBlank { "No funds received" }})",
                contentHashSnapshot = updatedTx.contentHash,
                isAcknowledged = true
            )
        )

        val linkId = claim?.linkId?.ifBlank {
            if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        } ?: if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        val actionId = claim?.actionId?.ifBlank { "CLAIM_PAYMENT" } ?: "CLAIM_PAYMENT"

        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = actionId,
                            updates = mapOf(
                                "status" to "REJECTED",
                                "rejectReason" to cleanReason,
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, actionId, deleteProof = true)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("REJECT_PAYMENT", linkId, actionId, e)
                }
            }
        }
        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "REJECT_PAYMENT",
                linkId = linkId,
                actionId = actionId,
                syncId = "$linkId/$actionId/REJECT_PAYMENT",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", actionId)
                    put("reason", cleanReason)
                },
                idempotencyKey = "reject_payment_${tx.id}_${actionId}_${System.currentTimeMillis()}"
            )
        }
        return true
    }

    suspend fun acceptDateProposal(transactionId: Long): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val proposal = tx.getParsedDateProposal() ?: return false
        val newDueDate = proposal.proposedDateMillis
        if (newDueDate <= 0L) return false

        val settings = settingsRepository.userSettings.first()

        val updatedTx = tx.copy(
            expiryDateMillis = newDueDate,
            pendingDateProposal = "",
            lastGuestAction = "DATE_ACCEPTED"
        )
        val persistedTx = syncEnqueuer.updateTransactionAndEnqueueOutbox(
            transaction = updatedTx,
            auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
                transactionId = tx.id,
                eventType = AuditEventType.EXTENSION_ACCEPTED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = "Proposed return date accepted (new due date: ${InterestCalculator.formatDate(newDueDate)})",
                contentHashSnapshot = updatedTx.contentHash,
                isAcknowledged = true
            )
        )

        context?.let { ctx ->
            ReminderScheduler.scheduleReminder(ctx, persistedTx)
        }

        val linkId = if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        val actionId = "PROPOSE_DATE"
        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateLinkDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            updates = mapOf(
                                "dueDateMs" to newDueDate,
                                "updatedAtMs" to System.currentTimeMillis()
                            )
                        )
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = actionId,
                            updates = mapOf(
                                "status" to "ACCEPTED",
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, actionId, deleteProof = false)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("ACCEPT_DATE", linkId, actionId, e)
                }
            }
        }
        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "ACCEPT_DATE",
                linkId = linkId,
                actionId = actionId,
                syncId = "$linkId/$actionId/ACCEPT_DATE",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", actionId)
                    put("dueDateMs", newDueDate)
                },
                idempotencyKey = "accept_date_${tx.id}_$newDueDate"
            )
        }
        return true
    }

    suspend fun declineDateProposal(transactionId: Long, reason: String = ""): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val settings = settingsRepository.userSettings.first()

        val updatedTx = tx.copy(
            pendingDateProposal = "",
            lastGuestAction = "DATE_DECLINED"
        )
        val cleanReason = reason.trim().take(300)
        syncEnqueuer.updateTransactionAndEnqueueOutbox(
            transaction = updatedTx,
            auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
                transactionId = tx.id,
                eventType = AuditEventType.EXTENSION_DECLINED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = if (cleanReason.isNotBlank()) {
                    "Proposed return date declined ($cleanReason)"
                } else {
                    "Proposed return date declined"
                },
                contentHashSnapshot = updatedTx.contentHash,
                isAcknowledged = true
            )
        )

        val linkId = if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        val actionId = "PROPOSE_DATE"
        val effectiveReason = cleanReason.ifBlank { "Declined" }
        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = actionId,
                            updates = mapOf(
                                "status" to "REJECTED",
                                "rejectReason" to effectiveReason,
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, actionId, deleteProof = false)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("DECLINE_DATE", linkId, actionId, e)
                }
            }
        }
        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "DECLINE_DATE",
                linkId = linkId,
                actionId = actionId,
                syncId = "$linkId/$actionId/DECLINE_DATE",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", actionId)
                    put("reason", effectiveReason)
                },
                idempotencyKey = "decline_date_${tx.id}_${System.currentTimeMillis()}"
            )
        }
        return true
    }

    suspend fun rejectDispute(transactionId: Long, reason: String = "Dispute rejected"): Boolean {
        val tx = dao.getTransactionById(transactionId) ?: return false
        val settings = settingsRepository.userSettings.first()
        val cleanReason = reason.trim().ifBlank { "Dispute rejected" }.take(300)

        val updatedTx = tx.copy(
            verificationStatus = com.jyotirmoyb.udhaar.data.VerificationStatus.LOCAL_ONLY,
            disputeReason = "",
            lastGuestAction = "DISPUTE_REJECTED"
        )
        syncEnqueuer.updateTransactionAndEnqueueOutbox(
            transaction = updatedTx,
            auditEntry = com.jyotirmoyb.udhaar.data.AuditTrailEntry(
                transactionId = tx.id,
                eventType = AuditEventType.DISPUTED,
                actorUserId = settings.cloudUserId,
                actorName = settingsRepository.resolveSelfDisplayName(settings),
                summaryText = "Dispute rejected by lender ($cleanReason)",
                contentHashSnapshot = updatedTx.contentHash,
                isAcknowledged = true
            )
        )

        val linkId = if (tx.shareToken.isNotBlank()) GuestWebCloudRepository.sha256Hex(tx.shareToken) else ""
        val actionId = "DISPUTE"
        var cloudUpdateSuccess = false
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    val completed = withTimeoutOrNull(3000L) {
                        updateActionDocOrIgnoreNotFound(
                            firestore = firestore,
                            linkId = linkId,
                            actionId = actionId,
                            updates = mapOf(
                                "status" to "REJECTED",
                                "rejectReason" to cleanReason,
                                "reviewedAtMs" to System.currentTimeMillis()
                            )
                        )
                        cleanupGuestActionDocsBestEffort(firestore, linkId, actionId, deleteProof = false)
                        true
                    }
                    cloudUpdateSuccess = completed == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logGuestActionSyncFailure("REJECT_DISPUTE", linkId, actionId, e)
                }
            }
        }
        if (!cloudUpdateSuccess && linkId.isNotBlank()) {
            enqueueGuestActionOutbox(
                op = "REJECT_DISPUTE",
                linkId = linkId,
                actionId = actionId,
                syncId = "$linkId/$actionId/REJECT_DISPUTE",
                payload = JSONObject().apply {
                    put("linkId", linkId)
                    put("actionId", actionId)
                    put("reason", cleanReason)
                },
                idempotencyKey = "reject_dispute_${tx.id}_${System.currentTimeMillis()}"
            )
        }
        return true
    }

    private suspend fun updateActionDocOrIgnoreNotFound(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        linkId: String,
        actionId: String,
        updates: Map<String, Any>
    ) {
        try {
            firestore.collection("guestLinks").document(linkId)
                .collection("actions").document(actionId)
                .update(updates)
                .await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code != FirebaseFirestoreException.Code.NOT_FOUND) throw e
        }
    }

    private suspend fun updateLinkDocOrIgnoreNotFound(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        linkId: String,
        updates: Map<String, Any>
    ) {
        try {
            firestore.collection("guestLinks").document(linkId)
                .update(updates)
                .await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code != FirebaseFirestoreException.Code.NOT_FOUND) throw e
        }
    }

    private suspend fun cleanupGuestActionDocsBestEffort(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        linkId: String,
        actionId: String,
        deleteProof: Boolean
    ) {
        if (deleteProof) {
            runCatching {
                firestore.collection("guestLinks").document(linkId)
                    .collection("actions").document(actionId)
                    .collection("proof").document("image")
                    .delete()
                    .await()
            }
        }
        runCatching {
            firestore.collection("guestLinks").document(linkId)
                .collection("actions").document(actionId)
                .delete()
                .await()
        }
    }

    private fun logGuestActionSyncFailure(
        op: String,
        linkId: String,
        actionId: String,
        e: Exception
    ) {
        if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED) {
            SafeLogger.w("GuestWebRepo", "Spark Firestore quota exhausted on $op. Queuing outbox sync.")
        } else {
            SafeLogger.w("GuestWebRepo", "Firestore update failed on $op: ${e.message}. Queuing outbox sync.")
        }
        SafeLogger.recordNonFatal("GuestWebRepo", "${op}_FAILED", e, mapOf("linkId" to linkId, "actionId" to actionId))
    }

    private suspend fun enqueueGuestActionOutbox(
        op: String,
        linkId: String,
        actionId: String,
        syncId: String,
        payload: JSONObject,
        idempotencyKey: String
    ) {
        val outbox = syncOutboxDao ?: context?.let {
            runCatching { UdhaarDatabase.getInstance(it).syncOutboxDao() }.getOrNull()
        }
        if (outbox != null) {
            outbox.enqueue(
                SyncOutboxEntity(
                    entity = "guest_action_sync",
                    syncId = syncId,
                    op = op,
                    payloadJson = payload.toString(),
                    idempotencyKey = idempotencyKey,
                    status = "PENDING"
                )
            )
            context?.let { ctx ->
                GuestActionPollingWorker.enqueueImmediate(ctx)
            }
        }
    }

    suspend fun revokeAllGuestLinks(): Int {
        val transactions = dao.getAllTransactionsSnapshot()
        val activeRecords = transactions.filter { it.webLinkStatus == "ACTIVE" }
        val remoteIds = activeRecords.map { it.remoteId }.filter { it.isNotBlank() }
        if (remoteIds.isNotEmpty()) {
            guestWebCloudRepository.revokeAllGuestWebLinks(remoteIds)
        }

        for (tx in activeRecords) {
            syncEnqueuer.updateRecordAtomic(tx.copy(webLinkStatus = "REVOKED"))
        }
        return activeRecords.size
    }

    suspend fun claimGuestActions(recordId: String, secret: String): Boolean {
        return guestWebCloudRepository.claimGuestActions(recordId, secret)
    }

    suspend fun fetchGuestLinkBySecret(
        secret: String,
        fallbackRecordId: String = ""
    ): com.jyotirmoyb.udhaar.data.cloud.GuestLinkFetchResult {
        return guestWebCloudRepository.fetchGuestLinkBySecret(secret, fallbackRecordId)
    }

    suspend fun submitGuestActionFromApp(
        linkId: String,
        actionType: String,
        reason: String = ""
    ): Result<Unit> {
        return guestWebCloudRepository.submitGuestActionFromApp(linkId, actionType, reason)
    }

    suspend fun fetchPaymentClaimProof(linkId: String): Pair<String, String>? {
        if (linkId.isBlank()) return null
        val firestore = getFirestore() ?: return null
        return try {
            withTimeoutOrNull(3000L) {
                val doc = firestore.collection("guestLinks").document(linkId)
                    .collection("actions").document("CLAIM_PAYMENT")
                    .collection("proof").document("image")
                    .get()
                    .await()
                if (doc.exists()) {
                    val b64 = doc.getString("dataB64") ?: return@withTimeoutOrNull null
                    val mime = doc.getString("mime") ?: "image/webp"
                    Pair(mime, b64)
                } else null
            }
        } catch (e: Exception) {
            SafeLogger.e("GuestWebRepo", "Failed to fetch proof: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun saveClaimProofToLedgerAndDeleteCloudDoc(
        ctx: Context,
        transactionId: Long,
        linkId: String,
        mime: String,
        dataB64: String
    ): Boolean {
        if (dataB64.isBlank()) return false
        val cleanB64 = if (dataB64.contains(",")) dataB64.substringAfter(",") else dataB64
        val bytes = try {
            Base64.decode(cleanB64, Base64.DEFAULT)
        } catch (_: Exception) {
            return false
        }
        if (bytes == null || bytes.isEmpty()) return false

        val ext = if (mime.contains("webp", ignoreCase = true)) "webp" else "jpg"
        val fileName = "proof_claim_${System.currentTimeMillis()}.$ext"
        val destFile = File(AttachmentManager.getAttachmentsDir(ctx), fileName)
        try {
            destFile.writeBytes(bytes)
        } catch (e: Exception) {
            SafeLogger.e("GuestWebRepo", "Failed to write local attachment: ${e.javaClass.simpleName}")
            return false
        }

        val sha256 = AttachmentManager.calculateSha256(bytes)
        val attachment = Attachment(
            id = 0L,
            transactionId = transactionId,
            paymentId = null,
            fileName = fileName,
            mimeType = mime,
            sizeBytes = destFile.length(),
            localPath = destFile.absolutePath,
            remoteUrl = null,
            addedAtMillis = System.currentTimeMillis(),
            addedBy = "Guest (Web Proof)",
            sha256 = sha256
        )
        dao.insertAttachment(attachment)

        // Delete cloud proof doc to free quota
        if (linkId.isNotBlank()) {
            val firestore = getFirestore()
            if (firestore != null) {
                try {
                    withTimeoutOrNull(3000L) {
                        firestore.collection("guestLinks").document(linkId)
                            .collection("actions").document("CLAIM_PAYMENT")
                            .collection("proof").document("image")
                            .delete()
                            .await()
                    }
                } catch (e: Exception) {
                    SafeLogger.w("GuestWebRepo", "Failed to delete cloud proof doc: ${e.javaClass.simpleName}")
                }
            }
        }
        return true
    }

    private suspend fun syncWebLinkSharedRecordBestEffort(
        settings: com.jyotirmoyb.udhaar.data.UserSettings,
        updatedTx: com.jyotirmoyb.udhaar.data.UdhaarTransaction,
        remoteId: String,
        lenderName: String,
        borrowerName: String,
        computedHash: String,
        nextStatus: com.jyotirmoyb.udhaar.data.VerificationStatus
    ) {
        if (!settings.cloudVerificationConsent || settings.cloudUserId.isBlank()) return
        val firestore = getFirestore() ?: return
        runCatching {
            val safeRemoteId = remoteId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val myUid = settings.cloudUserId.trim()
            val counterpartyUid = updatedTx.counterpartyUserId.trim()
            val participants = listOfNotNull(
                myUid.takeIf { it.isNotBlank() },
                counterpartyUid.takeIf { it.isNotBlank() && it != myUid }
            ).distinct()
            val encryptedNote = com.jyotirmoyb.udhaar.util.VerificationCryptoHelper.encryptE2eeField(
                plainText = updatedTx.notes,
                remoteId = remoteId,
                shareToken = updatedTx.shareToken
            ).take(2000)
            val myPhone = settings.phoneNumber.trim()
            val partyPhone = updatedTx.phoneNumber.trim()
            val lenderPhone = if (updatedTx.transactionType == TransactionType.GIVEN) myPhone else partyPhone
            val borrowerPhone = if (updatedTx.transactionType == TransactionType.GIVEN) partyPhone else myPhone
            val cloudRepo = com.jyotirmoyb.udhaar.data.cloud.VerificationCloudRepository(firestore)
            cloudRepo.upsertSharedRecordForBackup(
                com.jyotirmoyb.udhaar.data.cloud.CloudSharedRecord(
                    remoteId = safeRemoteId,
                    creatorUid = myUid,
                    counterpartyUid = counterpartyUid,
                    participantUids = participants,
                    lenderName = lenderName.ifBlank { "Lender" }.take(100),
                    borrowerName = borrowerName.ifBlank { "Borrower" }.take(100),
                    lenderPhone = lenderPhone,
                    borrowerPhone = borrowerPhone,
                    creatorRole = updatedTx.transactionType.name,
                    currency = updatedTx.currency.code,
                    principalAmount = InterestCalculator.paiseToRupees(updatedTx.principalAmountPaise).coerceAtLeast(0.01),
                    amountPaid = InterestCalculator.paiseToRupees(updatedTx.amountPaidPaise).coerceAtLeast(0.0),
                    paymentMode = updatedTx.paymentMode.name,
                    isInterestEnabled = updatedTx.isInterestEnabled,
                    interestType = updatedTx.interestType.name,
                    interestRate = updatedTx.interestRate.coerceAtLeast(0.0),
                    interestRatePeriod = updatedTx.interestRatePeriod.name,
                    compoundFrequency = updatedTx.compoundFrequency.name,
                    startDateMillis = updatedTx.startDateMillis.coerceAtLeast(1L),
                    expiryDateMillis = updatedTx.expiryDateMillis ?: -1L,
                    contentHash = computedHash,
                    verificationStatus = nextStatus.name,
                    verifiedAtMillis = updatedTx.verifiedAtMillis ?: -1L,
                    disputeReason = updatedTx.disputeReason.take(500),
                    encryptedNotes = encryptedNote,
                    attachmentRefs = emptyList(),
                    isSettled = updatedTx.isSettled
                )
            )
        }.onFailure { err ->
            SafeLogger.w("GuestWebRepo", "Best-effort shared_records sync failed for web link", err)
        }
    }
}

