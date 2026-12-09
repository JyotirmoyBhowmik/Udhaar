package com.jyotirmoyb.udhaar.sync

import com.jyotirmoyb.udhaar.data.CompoundFrequency
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.InterestRatePeriod
import com.jyotirmoyb.udhaar.data.InterestType
import com.jyotirmoyb.udhaar.data.PartialPayment
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.SyncStatus
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.VerificationStatus

/**
 * CRDT-Lite Conflict Resolution Policy for Android.
 * Matches Stage S4 server and web client specifications:
 * 1. Partial payments & events are strictly append-only (set union).
 * 2. Concurrent core term changes (principalAmountPaise, expiryDateMillis) trigger explicit CONFLICT.
 * 3. Edit-beats-delete semantics: active remote edits resurrect locally deleted records.
 * 4. Non-term metadata (notes, names, interest, settlement) resolves via Last-Writer-Wins governed by Hybrid Logical Clocks.
 */
object SyncConflictPolicy {

    sealed class TransactionResolution {
        data class ApplyRemote(val merged: UdhaarTransaction) : TransactionResolution()
        data class TermConflict(val conflicted: UdhaarTransaction, val conflictDetails: String) : TransactionResolution()
        object IgnoreRemoteOlder : TransactionResolution()
    }

    fun parseDirection(remoteFields: Map<String, Any?>, fallback: TransactionType): TransactionType {
        val raw = (remoteFields["transactionType"] as? String)
            ?: (remoteFields["direction"] as? String)
            ?: return fallback
        return runCatching { TransactionType.valueOf(raw.trim().uppercase()) }.getOrDefault(fallback)
    }

    fun parseCurrency(remoteFields: Map<String, Any?>, fallback: CurrencyType): CurrencyType {
        val raw = (remoteFields["currency"] as? String)?.trim() ?: return fallback
        return if (raw.isNotBlank()) CurrencyType.fromCode(raw) else fallback
    }

    fun parsePaymentMode(remoteFields: Map<String, Any?>, fallback: PaymentMode): PaymentMode {
        val raw = (remoteFields["paymentMode"] as? String)?.trim()?.uppercase() ?: return fallback
        return when (raw) {
            "CASH" -> PaymentMode.CASH
            "ONLINE" -> PaymentMode.ONLINE
            "UPI" -> PaymentMode.UPI
            "PARTY_ACCOUNT" -> PaymentMode.PARTY_ACCOUNT
            "BANK_TRANSFER" -> PaymentMode.BANK_TRANSFER
            else -> runCatching { PaymentMode.valueOf(raw) }.getOrDefault(fallback)
        }
    }

    fun parseInterestType(remoteFields: Map<String, Any?>, fallback: InterestType): InterestType {
        val raw = (remoteFields["interestType"] as? String)?.trim()?.uppercase() ?: return fallback
        return when (raw) {
            "NONE" -> InterestType.SIMPLE
            else -> runCatching { InterestType.valueOf(raw) }.getOrDefault(fallback)
        }
    }

    fun parseInterestRatePeriod(remoteFields: Map<String, Any?>, fallback: InterestRatePeriod): InterestRatePeriod {
        val raw = (remoteFields["interestRatePeriod"] as? String)?.trim()?.uppercase() ?: return fallback
        return when (raw) {
            "PER_YEAR", "PER_ANNUM" -> InterestRatePeriod.PER_ANNUM
            "PER_MONTH" -> InterestRatePeriod.PER_MONTH
            else -> runCatching { InterestRatePeriod.valueOf(raw) }.getOrDefault(fallback)
        }
    }

    fun parseCompoundFrequency(remoteFields: Map<String, Any?>, fallback: CompoundFrequency): CompoundFrequency {
        val raw = (remoteFields["compoundFrequency"] as? String)?.trim()?.uppercase() ?: return fallback
        return runCatching { CompoundFrequency.valueOf(raw) }.getOrDefault(fallback)
    }

    fun parseVerificationStatus(remoteFields: Map<String, Any?>, fallback: VerificationStatus): VerificationStatus {
        val raw = (remoteFields["verificationStatus"] as? String)?.trim()?.uppercase() ?: return fallback
        return runCatching { VerificationStatus.valueOf(raw) }.getOrDefault(fallback)
    }

    fun parseDueDateMillis(remoteFields: Map<String, Any?>, hasExistingField: Boolean, fallback: Long?): Long? {
        val rawNum = (remoteFields["dueDateMs"] as? Number)?.toLong()
            ?: (remoteFields["expiryDateMillis"] as? Number)?.toLong()
        return when {
            rawNum != null -> if (rawNum > 0L) rawNum else null
            remoteFields.containsKey("dueDateMs") || remoteFields.containsKey("expiryDateMillis") -> null
            hasExistingField -> fallback
            else -> null
        }
    }

    fun parseSettledAtMillis(remoteFields: Map<String, Any?>, isSettled: Boolean, fallback: Long?): Long? {
        if (!isSettled) return null
        val rawNum = (remoteFields["settledAtMs"] as? Number)?.toLong()
            ?: (remoteFields["settledAtMillis"] as? Number)?.toLong()
        return when {
            rawNum != null && rawNum > 0L -> rawNum
            else -> fallback
        }
    }

    fun rebuildTransactionFromRemote(
        syncId: String,
        remoteFields: Map<String, Any?>,
        remoteServerRev: Long,
        remoteHlc: String,
        remoteDeletedAtMs: Long?,
        resolvedPartyId: Long? = null
    ): UdhaarTransaction {
        val direction = parseDirection(remoteFields, TransactionType.GIVEN)
        val currency = parseCurrency(remoteFields, CurrencyType.INR)
        val partyName = (remoteFields["partyName"] as? String)?.takeIf { it.isNotBlank() } ?: "Counterparty"
        val phoneNumber = (remoteFields["phoneNumber"] as? String) ?: ""
        val lenderName = (remoteFields["lenderName"] as? String) ?: ""
        val borrowerName = (remoteFields["borrowerName"] as? String) ?: ""
        val principalPaise = (remoteFields["principalAmountPaise"] as? Number)?.toLong() ?: 0L
        val amountPaidPaise = (remoteFields["amountPaidPaise"] as? Number)?.toLong() ?: 0L
        val paymentMode = parsePaymentMode(remoteFields, PaymentMode.CASH)
        val rawInterestType = (remoteFields["interestType"] as? String)?.trim()?.uppercase()
        val interestRate = (remoteFields["interestRate"] as? Number)?.toDouble() ?: 0.0
        val isInterestEnabled = (remoteFields["isInterestEnabled"] as? Boolean)
            ?: (rawInterestType != null && rawInterestType != "NONE" && interestRate > 0.0)
        val interestType = parseInterestType(remoteFields, InterestType.SIMPLE)
        val interestRatePeriod = parseInterestRatePeriod(remoteFields, InterestRatePeriod.PER_MONTH)
        val compoundFrequency = parseCompoundFrequency(remoteFields, CompoundFrequency.MONTHLY)
        val startDateMillis = (remoteFields["startDateMs"] as? Number)?.toLong()
            ?: (remoteFields["startDateMillis"] as? Number)?.toLong()
            ?: (remoteFields["createdAtMs"] as? Number)?.toLong()
            ?: System.currentTimeMillis()
        val expiryDateMillis = parseDueDateMillis(remoteFields, hasExistingField = false, fallback = null)
        val notes = (remoteFields["note"] as? String)
            ?: (remoteFields["notes"] as? String)
            ?: ""
        val statusStr = (remoteFields["status"] as? String)?.trim()?.uppercase()
        val isSettled = (remoteFields["isSettled"] as? Boolean) ?: (statusStr == "SETTLED")
        val settledAtMillis = parseSettledAtMillis(remoteFields, isSettled, null)
        val createdAtMillis = (remoteFields["createdAtMs"] as? Number)?.toLong() ?: startDateMillis
        val remoteId = (remoteFields["remoteId"] as? String)?.takeIf { it.isNotBlank() } ?: syncId
        val contentHash = (remoteFields["contentHash"] as? String) ?: ""
        val verificationStatus = parseVerificationStatus(remoteFields, VerificationStatus.LOCAL_ONLY)

        return UdhaarTransaction(
            partyId = resolvedPartyId,
            transactionType = direction,
            partyName = partyName,
            phoneNumber = phoneNumber,
            currency = currency,
            principalAmountPaise = principalPaise,
            amountPaidPaise = amountPaidPaise,
            paymentMode = paymentMode,
            isInterestEnabled = isInterestEnabled,
            interestType = interestType,
            interestRate = interestRate,
            interestRatePeriod = interestRatePeriod,
            compoundFrequency = compoundFrequency,
            startDateMillis = startDateMillis,
            expiryDateMillis = expiryDateMillis,
            notes = notes,
            isSettled = isSettled,
            settledAtMillis = settledAtMillis,
            createdAtMillis = createdAtMillis,
            remoteId = remoteId,
            verificationStatus = verificationStatus,
            contentHash = contentHash,
            lenderName = lenderName,
            borrowerName = borrowerName,
            syncId = syncId,
            serverRev = remoteServerRev,
            clientRev = 1L,
            hlc = remoteHlc,
            syncStatus = SyncStatus.SYNCED,
            deletedAtMs = remoteDeletedAtMs
        )
    }

    fun resolveTransactionConflict(
        local: UdhaarTransaction,
        remoteFields: Map<String, Any?>,
        remoteServerRev: Long,
        remoteHlc: String,
        remoteDeletedAtMs: Long?,
        resolvedPartyId: Long? = local.partyId
    ): TransactionResolution {
        // 1. Edit beats delete: if local is deleted and remote has active edit
        val isLocallyDeleted = local.deletedAtMs != null
        val isRemotelyDeleted = remoteDeletedAtMs != null

        val incomingPrincipal = (remoteFields["principalAmountPaise"] as? Number)?.toLong()
        val hasIncomingDueDateKey = remoteFields.containsKey("dueDateMs") || remoteFields.containsKey("expiryDateMillis")
        val incomingDueDate = parseDueDateMillis(remoteFields, hasExistingField = true, fallback = local.expiryDateMillis)

        // 2. Term Conflict Check:
        // If money terms changed concurrently without local seeing the new server revision
        val principalDiffers = incomingPrincipal != null && incomingPrincipal != local.principalAmountPaise
        val dueDateDiffers = hasIncomingDueDateKey && (incomingDueDate ?: 0L) != (local.expiryDateMillis ?: 0L)
        val termsDiffer = principalDiffers || dueDateDiffers

        val localHasUnsyncedEdits = local.syncStatus == SyncStatus.LOCAL_ONLY ||
            local.syncStatus == SyncStatus.PENDING_PUSH ||
            local.syncStatus == SyncStatus.CONFLICT

        if (termsDiffer && localHasUnsyncedEdits && remoteServerRev > local.serverRev) {
            val conflictSummary = "Term conflict: Server principal=${incomingPrincipal ?: local.principalAmountPaise}, Local principal=${local.principalAmountPaise}"
            val conflicted = local.copy(
                syncStatus = SyncStatus.CONFLICT,
                disputeReason = conflictSummary
            )
            return TransactionResolution.TermConflict(conflicted, conflictSummary)
        }

        // 3. Last-Writer-Wins (LWW) by HLC
        val isRemoteNewerOrEqual = Hlc.compare(remoteHlc, local.hlc) >= 0

        if (!isRemoteNewerOrEqual && remoteServerRev <= local.serverRev) {
            return TransactionResolution.IgnoreRemoteOlder
        }

        val statusStr = (remoteFields["status"] as? String)?.trim()?.uppercase()
        val nextIsSettled = (remoteFields["isSettled"] as? Boolean)
            ?: (if (statusStr != null) statusStr == "SETTLED" else local.isSettled)
        val nextSettledAt = parseSettledAtMillis(remoteFields, nextIsSettled, local.settledAtMillis)
        val rawInterestType = (remoteFields["interestType"] as? String)?.trim()?.uppercase()
        val nextInterestRate = (remoteFields["interestRate"] as? Number)?.toDouble() ?: local.interestRate
        val nextIsInterestEnabled = (remoteFields["isInterestEnabled"] as? Boolean)
            ?: (if (rawInterestType != null) rawInterestType != "NONE" && nextInterestRate > 0.0 else local.isInterestEnabled)

        // Build merged record with complete field preservation
        val merged = local.copy(
            partyId = resolvedPartyId ?: local.partyId,
            transactionType = parseDirection(remoteFields, local.transactionType),
            currency = parseCurrency(remoteFields, local.currency),
            principalAmountPaise = incomingPrincipal ?: local.principalAmountPaise,
            amountPaidPaise = (remoteFields["amountPaidPaise"] as? Number)?.toLong() ?: local.amountPaidPaise,
            paymentMode = parsePaymentMode(remoteFields, local.paymentMode),
            isInterestEnabled = nextIsInterestEnabled,
            interestType = parseInterestType(remoteFields, local.interestType),
            interestRate = nextInterestRate,
            interestRatePeriod = parseInterestRatePeriod(remoteFields, local.interestRatePeriod),
            compoundFrequency = parseCompoundFrequency(remoteFields, local.compoundFrequency),
            startDateMillis = (remoteFields["startDateMs"] as? Number)?.toLong()
                ?: (remoteFields["startDateMillis"] as? Number)?.toLong()
                ?: local.startDateMillis,
            expiryDateMillis = incomingDueDate,
            partyName = (remoteFields["partyName"] as? String)?.ifBlank { null } ?: local.partyName,
            phoneNumber = (remoteFields["phoneNumber"] as? String) ?: local.phoneNumber,
            lenderName = (remoteFields["lenderName"] as? String)?.ifBlank { null } ?: local.lenderName,
            borrowerName = (remoteFields["borrowerName"] as? String)?.ifBlank { null } ?: local.borrowerName,
            notes = (remoteFields["note"] as? String) ?: (remoteFields["notes"] as? String) ?: local.notes,
            isSettled = nextIsSettled,
            settledAtMillis = nextSettledAt,
            remoteId = (remoteFields["remoteId"] as? String)?.ifBlank { null } ?: local.remoteId,
            contentHash = (remoteFields["contentHash"] as? String)?.ifBlank { null } ?: local.contentHash,
            verificationStatus = parseVerificationStatus(remoteFields, local.verificationStatus),
            serverRev = remoteServerRev,
            hlc = if (isRemoteNewerOrEqual && remoteHlc.isNotBlank()) remoteHlc else local.hlc,
            syncStatus = SyncStatus.SYNCED,
            deletedAtMs = if (!isRemotelyDeleted && isLocallyDeleted) null else (remoteDeletedAtMs ?: local.deletedAtMs)
        )

        return TransactionResolution.ApplyRemote(merged)
    }

    /**
     * Compute remaining balance from original principal and append-only payments union.
     */
    fun recalculateRemainingPaise(
        principalAmountPaise: Long,
        payments: List<PartialPayment>
    ): Long {
        val totalPaid = payments.filter { it.deletedAtMs == null }.sumOf { it.amountPaise }
        return (principalAmountPaise - totalPaid).coerceAtLeast(0L)
    }
}

