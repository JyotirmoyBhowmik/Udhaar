package com.jyotirmoyb.udhaar.data.repository

import com.jyotirmoyb.udhaar.data.AuditEventType
import com.jyotirmoyb.udhaar.data.AuditTrailEntry
import com.jyotirmoyb.udhaar.data.Installment
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.InstallmentPlanStatus
import com.jyotirmoyb.udhaar.data.InstallmentStatus
import com.jyotirmoyb.udhaar.data.UdhaarDao
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.VerificationStatus
import com.jyotirmoyb.udhaar.data.cloud.VerificationCloudRepository
import com.jyotirmoyb.udhaar.sync.SyncEnqueuer
import com.jyotirmoyb.udhaar.util.AllocationResult
import com.jyotirmoyb.udhaar.util.AuditTrailHelper
import com.jyotirmoyb.udhaar.util.InstallmentCalculator
import com.jyotirmoyb.udhaar.util.InstallmentDraft
import com.jyotirmoyb.udhaar.util.InterestCalculator
import com.jyotirmoyb.udhaar.util.SafeLogger
import com.jyotirmoyb.udhaar.util.VerificationCryptoHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
open class InstallmentRepository @Inject constructor(
    private val dao: UdhaarDao,
    private val settingsRepository: SettingsRepository,
    private val cloudRepository: VerificationCloudRepository? = null,
    private val syncEnqueuer: SyncEnqueuer = SyncEnqueuer(dao)
) {
    val allInstallmentPlans: Flow<List<InstallmentPlan>> = dao.getAllInstallmentPlans()
    val allInstallments: Flow<List<Installment>> = dao.getAllInstallments()

    fun getInstallmentPlanForTransaction(transactionId: Long): Flow<InstallmentPlan?> =
        dao.getInstallmentPlanForTransaction(transactionId)

    suspend fun getInstallmentPlanSnapshot(transactionId: Long): InstallmentPlan? =
        dao.getInstallmentPlanForTransactionSnapshot(transactionId)

    fun getInstallmentsForPlan(planId: Long): Flow<List<Installment>> =
        dao.getInstallmentsForPlan(planId)

    suspend fun getInstallmentsSnapshot(planId: Long): List<Installment> =
        dao.getInstallmentsForPlanSnapshot(planId)

    suspend fun createOrUpdatePlan(
        tx: UdhaarTransaction,
        plan: InstallmentPlan,
        draftInstallments: List<InstallmentDraft>,
        myProfileName: String = ""
    ): Long {
        val settings = settingsRepository.userSettings.first()
        val effectiveProfileName = myProfileName.trim()
            .takeUnless { VerificationCryptoHelper.isPlaceholderSelfName(it) }
            ?: settingsRepository.resolveSelfDisplayName(settings)
        val freshTx = (if (tx.id > 0L) dao.getTransactionById(tx.id) else null) ?: tx
        val existingPlan = dao.getInstallmentPlanForTransactionSnapshot(freshTx.id)

        val remoteId = plan.remotePlanId.ifBlank {
            existingPlan?.remotePlanId?.ifBlank { null }
                ?: "plan_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        }
        val planToInsert = plan.copy(
            id = 0L,
            transactionId = freshTx.id,
            remotePlanId = remoteId,
            syncId = plan.syncId.ifBlank { existingPlan?.syncId.orEmpty().ifBlank { remoteId } },
            status = InstallmentPlanStatus.ACTIVE
        )

        val baseInstallments = draftInstallments.sortedBy { it.sequence }.map { draft ->
            Installment(
                id = 0L,
                planId = 0L,
                sequence = draft.sequence,
                dueDate = draft.dueDateMillis,
                amountDue = draft.amountDuePaise,
                amountPaid = 0L,
                status = InstallmentCalculator.computeInstallmentStatus(
                    Installment(planId = 0L, sequence = draft.sequence, dueDate = draft.dueDateMillis, amountDue = draft.amountDuePaise)
                )
            )
        }

        val existingPaidPaise = freshTx.amountPaidPaise
        val allocationOnSave = if (existingPaidPaise > 0L) {
            InstallmentCalculator.allocatePayment(
                installments = baseInstallments,
                paymentAmountPaise = existingPaidPaise
            )
        } else {
            AllocationResult(baseInstallments, 0L, false)
        }
        val installmentsToInsert = allocationOnSave.updatedInstallments

        val computedHash = VerificationCryptoHelper.computeTransactionContentHash(
            tx = freshTx,
            myProfileName = effectiveProfileName,
            plan = planToInsert,
            installments = installmentsToInsert
        )

        val nextStatus = if (freshTx.verificationStatus == VerificationStatus.CONFIRMED ||
            freshTx.verificationStatus == VerificationStatus.DISPUTED) {
            VerificationStatus.EDITED_AFTER_CONFIRM
        } else {
            freshTx.verificationStatus
        }

        val updatedTx = freshTx.copy(
            contentHash = computedHash,
            verificationStatus = nextStatus,
            needsMyConfirmation = false
        )

        val actor = effectiveProfileName
        val totalFormatted = "${freshTx.currency.symbol}${InterestCalculator.formatPaise(plan.totalAmountDue)}"
        val auditEntry = AuditTrailEntry(
            transactionId = freshTx.id,
            eventType = AuditEventType.EDITED,
            actorName = actor,
            summaryText = "$actor set up installment plan of ${plan.installmentCount} installments ($totalFormatted total)",
            contentHashSnapshot = computedHash
        )

        return syncEnqueuer.saveInstallmentPlanAtomic(
            existingPlan = existingPlan,
            planToInsert = planToInsert,
            installmentsToInsert = installmentsToInsert,
            markCompleted = allocationOnSave.isPlanFullySettled,
            updatedTx = updatedTx,
            auditEntry = auditEntry
        )
    }

    suspend fun applyPaymentToInstallments(
        txId: Long,
        paymentAmountPaise: Long,
        paymentId: Long? = null,
        paidAtMillis: Long = System.currentTimeMillis()
    ): AllocationResult {
        val plan = dao.getInstallmentPlanForTransactionSnapshot(txId)
            ?: return AllocationResult(emptyList(), paymentAmountPaise, false)
        val installments = dao.getInstallmentsForPlanSnapshot(plan.id)

        val result = InstallmentCalculator.allocatePayment(
            installments = installments,
            paymentAmountPaise = paymentAmountPaise,
            paymentId = paymentId,
            paidAtMillis = paidAtMillis
        )

        val targetStatus = if (result.isPlanFullySettled) InstallmentPlanStatus.COMPLETED else plan.status
        val updatedPlan = plan.copy(status = targetStatus)
        syncEnqueuer.updateInstallmentPlanAtomic(
            plan = updatedPlan,
            installments = result.updatedInstallments
        )

        return result
    }

    suspend fun moveInstallmentPayment(
        planId: Long,
        fromSequence: Int,
        toSequence: Int
    ): List<Installment> {
        val plan = dao.getInstallmentPlanById(planId)
        val installments = dao.getInstallmentsForPlanSnapshot(planId)
        val updated = InstallmentCalculator.movePaymentBetweenInstallments(
            installments = installments,
            fromSequence = fromSequence,
            toSequence = toSequence
        )
        if (plan != null) {
            syncEnqueuer.updateInstallmentPlanAtomic(
                plan = plan,
                installments = updated
            )
        } else {
            dao.updateInstallments(updated)
        }
        return updated
    }

    suspend fun recalculateInstallmentsForTotalPaid(
        txId: Long,
        totalPaidPaise: Long
    ): AllocationResult {
        val plan = dao.getInstallmentPlanForTransactionSnapshot(txId)
            ?: return AllocationResult(emptyList(), totalPaidPaise, false)
        val installments = dao.getInstallmentsForPlanSnapshot(plan.id)
        val result = InstallmentCalculator.reallocateTotalPaid(
            installments = installments,
            totalPaidPaise = totalPaidPaise
        )
        val targetStatus = if (result.isPlanFullySettled) InstallmentPlanStatus.COMPLETED else InstallmentPlanStatus.ACTIVE
        val updatedPlan = plan.copy(status = targetStatus)
        syncEnqueuer.updateInstallmentPlanAtomic(
            plan = updatedPlan,
            installments = result.updatedInstallments
        )
        return result
    }

    suspend fun proposeNewSchedule(
        planId: Long,
        txId: Long,
        proposals: List<InstallmentDraft>,
        proposerName: String
    ) {
        val plan = dao.getInstallmentPlanById(planId) ?: return
        val installments = dao.getInstallmentsForPlanSnapshot(planId)
        val jsonArray = JSONArray()
        proposals.sortedBy { it.sequence }.forEach { draft ->
            val obj = JSONObject().apply {
                put("sequence", draft.sequence)
                put("dueDateMillis", draft.dueDateMillis)
                put("amountDuePaise", draft.amountDuePaise)
            }
            jsonArray.put(obj)
        }

        val updatedPlan = plan.copy(
            proposedScheduleJson = jsonArray.toString(),
            scheduleProposalStatus = "PENDING"
        )

        val effectiveActor = proposerName.trim()
            .takeUnless { VerificationCryptoHelper.isPlaceholderSelfName(it) }
            ?: settingsRepository.resolveSelfDisplayName(settingsRepository.userSettings.first())

        val auditEntry = AuditTrailEntry(
            transactionId = txId,
            eventType = AuditEventType.EXTENSION_REQUESTED,
            actorName = effectiveActor,
            summaryText = "$effectiveActor proposed a revised installment schedule",
            contentHashSnapshot = ""
        )

        syncEnqueuer.updateInstallmentPlanAtomic(
            plan = updatedPlan,
            installments = installments,
            auditEntry = auditEntry
        )
    }

    suspend fun acceptProposedSchedule(
        planId: Long,
        tx: UdhaarTransaction,
        actorName: String
    ) {
        val plan = dao.getInstallmentPlanById(planId) ?: return
        val jsonStr = plan.proposedScheduleJson
        if (jsonStr.isBlank()) return

        val arr = runCatching { JSONArray(jsonStr) }.getOrNull() ?: return
        val newDrafts = mutableListOf<InstallmentDraft>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            newDrafts.add(
                InstallmentDraft(
                    sequence = obj.getInt("sequence"),
                    dueDateMillis = obj.getLong("dueDateMillis"),
                    amountDuePaise = obj.getLong("amountDuePaise")
                )
            )
        }

        val newInstallments = newDrafts.map { draft ->
            Installment(
                id = 0L,
                planId = planId,
                sequence = draft.sequence,
                dueDate = draft.dueDateMillis,
                amountDue = draft.amountDuePaise,
                amountPaid = 0L,
                status = InstallmentCalculator.computeInstallmentStatus(
                    Installment(planId = planId, sequence = draft.sequence, dueDate = draft.dueDateMillis, amountDue = draft.amountDuePaise)
                )
            )
        }

        val updatedPlan = plan.copy(
            installmentCount = newDrafts.size,
            totalAmountDue = newDrafts.sumOf { it.amountDuePaise },
            proposedScheduleJson = "",
            scheduleProposalStatus = "ACCEPTED"
        )

        val effectiveActor = actorName.trim()
            .takeUnless { VerificationCryptoHelper.isPlaceholderSelfName(it) }
            ?: settingsRepository.resolveSelfDisplayName(settingsRepository.userSettings.first())

        val freshTx = (if (tx.id > 0L) dao.getTransactionById(tx.id) else null) ?: tx
        val newHash = VerificationCryptoHelper.computeTransactionContentHash(
            tx = freshTx,
            myProfileName = effectiveActor,
            plan = updatedPlan,
            installments = newInstallments
        )

        val updatedTx = freshTx.copy(
            contentHash = newHash,
            verificationStatus = VerificationStatus.CONFIRMED
        )

        val auditEntry = AuditTrailEntry(
            transactionId = freshTx.id,
            eventType = AuditEventType.EXTENSION_ACCEPTED,
            actorName = effectiveActor,
            summaryText = "$effectiveActor accepted revised installment schedule",
            contentHashSnapshot = newHash
        )

        syncEnqueuer.updateInstallmentPlanAtomic(
            plan = updatedPlan,
            installments = newInstallments,
            replaceInstallmentsForPlanId = planId,
            updatedTx = updatedTx,
            auditEntry = auditEntry
        )
    }

    suspend fun declineProposedSchedule(
        planId: Long,
        txId: Long,
        actorName: String
    ) {
        val plan = dao.getInstallmentPlanById(planId) ?: return
        val installments = dao.getInstallmentsForPlanSnapshot(planId)
        val updatedPlan = plan.copy(
            proposedScheduleJson = "",
            scheduleProposalStatus = "DECLINED"
        )
        val effectiveActor = actorName.trim()
            .takeUnless { VerificationCryptoHelper.isPlaceholderSelfName(it) }
            ?: settingsRepository.resolveSelfDisplayName(settingsRepository.userSettings.first())
        val auditEntry = AuditTrailEntry(
            transactionId = txId,
            eventType = AuditEventType.EXTENSION_DECLINED,
            actorName = effectiveActor,
            summaryText = "$effectiveActor declined revised installment schedule",
            contentHashSnapshot = ""
        )
        syncEnqueuer.updateInstallmentPlanAtomic(
            plan = updatedPlan,
            installments = installments,
            auditEntry = auditEntry
        )
    }
}
