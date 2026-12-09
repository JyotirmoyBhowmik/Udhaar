package com.jyotirmoyb.udhaar.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.jyotirmoyb.udhaar.ui.theme.AppFontScale
import com.jyotirmoyb.udhaar.ui.theme.AppThemeMode
import java.math.BigDecimal
import java.math.RoundingMode

enum class TransactionType(val label: String, val badgeLabel: String) {
    GIVEN("Given (Lent)", "GIVEN • TO RECEIVE"),
    TAKEN("Taken (Borrowed)", "TAKEN • TO PAY")
}

enum class CurrencyType(val code: String, val symbol: String, val displayName: String, val defaultCountryCode: String) {
    INR("INR", "₹", "INR (₹)", "+91"),
    NPR("NPR", "रू", "NPR (रू)", "+977");

    companion object {
        fun fromCode(code: String): CurrencyType {
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: INR
        }
    }
}

enum class PaymentMode(val label: String, val shortBadge: String) {
    CASH("Cash", "Cash"),
    ONLINE("Online", "Online"),
    UPI("UPI", "UPI"),
    PARTY_ACCOUNT("Party Account", "Party Acc"),
    BANK_TRANSFER("Bank Transfer", "Bank")
}

enum class InterestType(val label: String) {
    SIMPLE("Simple Interest"),
    COMPOUND("Compound Interest")
}

enum class InterestRatePeriod(val label: String, val shortSuffix: String) {
    PER_MONTH("% per month", "% / mo"),
    PER_ANNUM("% per annum", "% / yr")
}

enum class CompoundFrequency(val label: String, val periodsPerYear: Int) {
    MONTHLY("Monthly", 12),
    QUARTERLY("Quarterly", 4),
    YEARLY("Yearly", 1)
}

enum class VerificationStatus(val label: String, val shortBadge: String) {
    LOCAL_ONLY("Local Only", "LOCAL"),
    PENDING("Pending Verification", "PENDING"),
    CONFIRMED("Verified by Both", "VERIFIED ✓"),
    DISPUTED("Disputed", "DISPUTED !"),
    EDITED_AFTER_CONFIRM("Edited • Re-confirm", "RE-CONFIRM")
}

enum class SyncStatus(val label: String, val shortBadge: String) {
    LOCAL_ONLY("Local Only", "LOCAL"),
    PENDING_PUSH("Pending Sync", "PENDING"),
    SYNCED("Synced", "SYNCED ✓"),
    CONFLICT("Conflict", "CONFLICT !")
}

enum class AuditEventType(val label: String) {
    CREATED("Record Created"),
    SHARED("Shared for Verification"),
    VIEWED("Viewed by Counterparty"),
    CONFIRMED("Confirmed by Counterparty"),
    DISPUTED("Disputed by Counterparty"),
    EDITED("Terms Edited"),
    PAYMENT_RECORDED("Partial Payment Recorded"),
    PAYMENT_ACKNOWLEDGED("Payment Acknowledged"),
    EXTENSION_REQUESTED("Due Date Extension Requested"),
    EXTENSION_ACCEPTED("Due Date Extension Accepted"),
    EXTENSION_DECLINED("Due Date Extension Declined"),
    SETTLED("Marked Settled")
}

enum class ChatThreadScope(val label: String) {
    TRANSACTION("Transaction Thread"),
    PARTY("General Party Thread"),
    PARTY_GENERAL("General Party Thread")
}

enum class ChatMessageType(val label: String) {
    TEXT("Text Message"),
    QUICK_REPLY("Quick Reply"),
    PAYMENT_PROOF("Payment Proof"),
    SYSTEM_AUDIT("Audit Trail Event"),
    EXTENSION_REQUEST("Extension Request")
}

enum class MessageDeliveryStatus(val label: String, val tickSymbol: String) {
    SENT("Sent", "✓"),
    DELIVERED("Delivered", "✓✓"),
    READ("Read", "✓✓ Read")
}

enum class ExtensionRequestStatus(val label: String, val shortBadge: String) {
    NONE("None", ""),
    PENDING("Pending Response", "PENDING"),
    ACCEPTED("Extension Accepted", "ACCEPTED ✓"),
    DECLINED("Extension Declined", "DECLINED ✕")
}

enum class LedgerFilter(val label: String) {
    ALL("All"),
    GIVEN("Owed"),
    TAKEN("Borrowed"),
    OVERDUE("Overdue"),
    SETTLED("Settled"),
    NEEDS_CONFIRMATION("Needs Confirmation"),
    INR("INR (₹)"),
    NPR("NPR (रू)")
}

enum class TransactionSortOption(val label: String) {
    DUE_DATE_ASC("Due date"),
    AMOUNT_DESC("Amount"),
    PARTY_NAME("Name"),
    RECENT_FIRST("Newest")
}

enum class DateRangeFilter(val label: String) {
    ALL_TIME("All Time"),
    THIS_MONTH("This Month"),
    LAST_30_DAYS("Last 30 Days"),
    LAST_90_DAYS("Last 90 Days")
}

internal fun rupeesDoubleToPaiseExact(rupees: Double): Long {
    if (!rupees.isFinite()) return 0L
    return BigDecimal.valueOf(rupees)
        .multiply(BigDecimal(100))
        .setScale(0, RoundingMode.HALF_UP)
        .toLong()
}

internal fun paiseLongToRupeesDouble(paise: Long): Double {
    return BigDecimal.valueOf(paise)
        .divide(BigDecimal(100), 2, RoundingMode.HALF_UP)
        .toDouble()
}

@Entity(
    tableName = "parties",
    indices = [
        Index(value = ["syncId"])
    ]
)
data class PartyEntity(
    @PrimaryKey(autoGenerate = true)
    val partyId: Long = 0L,
    val name: String,
    val phoneNumber: String = "",
    val alternatePhoneNumber: String = "",
    val upiId: String = "",
    val email: String = "",
    val tagOrNotes: String = "",
    val notes: String = "",
    val photoUri: String = "",
    val linkedUserId: String = "",
    val isFavorite: Boolean = false,
    val preferredCurrency: CurrencyType = CurrencyType.INR,
    val language: String = "",
    val quietHoursOverride: Boolean = false,
    val lastInteractionMillis: Long = System.currentTimeMillis(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val syncId: String = "",
    val serverRev: Long = 0L,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val deletedAtMs: Long? = null
)

/**
 * Core ledger record entity.
 * `principalAmountPaise` and `amountPaidPaise` (Long paise/paisa) are the sole source of truth.
 */
@Entity(
    tableName = "udhaar_transactions",
    indices = [
        Index(value = ["syncId"])
    ]
)
data class UdhaarTransaction(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val partyId: Long? = null,
    val transactionType: TransactionType = TransactionType.GIVEN,
    val partyName: String,
    val phoneNumber: String = "",
    val currency: CurrencyType = CurrencyType.INR,
    val principalAmountPaise: Long = 0L,
    val amountPaidPaise: Long = 0L,
    val paymentMode: PaymentMode = PaymentMode.CASH,
    val isInterestEnabled: Boolean = false,
    val interestType: InterestType = InterestType.SIMPLE,
    val interestRate: Double = 0.0,
    val interestRatePeriod: InterestRatePeriod = InterestRatePeriod.PER_MONTH,
    val compoundFrequency: CompoundFrequency = CompoundFrequency.MONTHLY,
    val startDateMillis: Long = System.currentTimeMillis(),
    val expiryDateMillis: Long? = null,
    val reminderDateMillis: Long? = null,
    val remindersDisabled: Boolean = false,
    val snoozedUntilMillis: Long? = null,
    val lastReminderSentMillis: Long? = null,
    val lastReminderLevel: Int = 0,
    val notes: String = "",
    val isSettled: Boolean = false,
    val settledAtMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    // --- Phase 3: Two-Party Verification Fields ---
    val remoteId: String = "",
    val verificationStatus: VerificationStatus = VerificationStatus.LOCAL_ONLY,
    val verifiedAtMillis: Long? = null,
    val counterpartyUserId: String = "",
    val contentHash: String = "",
    val needsMyConfirmation: Boolean = false,
    val shareToken: String = "",
    val disputeReason: String = "",
    val lenderName: String = "",
    val borrowerName: String = "",
    // --- Stage W3: Guest Web Flow & Verification Fields ---
    val webLinkStatus: String = "",
    val lastGuestAction: String = "",
    val trustLevel: String = "",
    val pendingPaymentClaim: String = "",
    val pendingDateProposal: String = "",
    // --- Stage S5: Platform v2 Sync Fields ---
    val syncId: String = "",
    val serverRev: Long = 0L,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val deletedAtMs: Long? = null
) {
    @get:androidx.room.Ignore
    val principalAmount: Double
        get() = paiseLongToRupeesDouble(principalAmountPaise)

    @get:androidx.room.Ignore
    val amountPaid: Double
        get() = paiseLongToRupeesDouble(amountPaidPaise)
}

fun UdhaarTransaction(
    id: Long = 0L,
    partyId: Long? = null,
    transactionType: TransactionType = TransactionType.GIVEN,
    partyName: String,
    phoneNumber: String = "",
    currency: CurrencyType = CurrencyType.INR,
    principalAmount: Double,
    amountPaid: Double = 0.0,
    paymentMode: PaymentMode = PaymentMode.CASH,
    isInterestEnabled: Boolean = false,
    interestType: InterestType = InterestType.SIMPLE,
    interestRate: Double = 0.0,
    interestRatePeriod: InterestRatePeriod = InterestRatePeriod.PER_MONTH,
    compoundFrequency: CompoundFrequency = CompoundFrequency.MONTHLY,
    startDateMillis: Long = System.currentTimeMillis(),
    expiryDateMillis: Long? = null,
    reminderDateMillis: Long? = null,
    remindersDisabled: Boolean = false,
    snoozedUntilMillis: Long? = null,
    lastReminderSentMillis: Long? = null,
    lastReminderLevel: Int = 0,
    notes: String = "",
    isSettled: Boolean = false,
    settledAtMillis: Long? = null,
    createdAtMillis: Long = System.currentTimeMillis(),
    remoteId: String = "",
    verificationStatus: VerificationStatus = VerificationStatus.LOCAL_ONLY,
    verifiedAtMillis: Long? = null,
    counterpartyUserId: String = "",
    contentHash: String = "",
    needsMyConfirmation: Boolean = false,
    shareToken: String = "",
    disputeReason: String = "",
    lenderName: String = "",
    borrowerName: String = "",
    webLinkStatus: String = "",
    lastGuestAction: String = "",
    trustLevel: String = "",
    pendingPaymentClaim: String = "",
    pendingDateProposal: String = "",
    principalAmountPaise: Long = rupeesDoubleToPaiseExact(principalAmount),
    amountPaidPaise: Long = rupeesDoubleToPaiseExact(amountPaid),
    syncId: String = "",
    serverRev: Long = 0L,
    clientRev: Long = 1L,
    hlc: String = "",
    syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    deletedAtMs: Long? = null
): UdhaarTransaction = UdhaarTransaction(
    id = id,
    partyId = partyId,
    transactionType = transactionType,
    partyName = partyName,
    phoneNumber = phoneNumber,
    currency = currency,
    principalAmountPaise = principalAmountPaise,
    amountPaidPaise = amountPaidPaise,
    paymentMode = paymentMode,
    isInterestEnabled = isInterestEnabled,
    interestType = interestType,
    interestRate = interestRate,
    interestRatePeriod = interestRatePeriod,
    compoundFrequency = compoundFrequency,
    startDateMillis = startDateMillis,
    expiryDateMillis = expiryDateMillis,
    reminderDateMillis = reminderDateMillis,
    remindersDisabled = remindersDisabled,
    snoozedUntilMillis = snoozedUntilMillis,
    lastReminderSentMillis = lastReminderSentMillis,
    lastReminderLevel = lastReminderLevel,
    notes = notes,
    isSettled = isSettled,
    settledAtMillis = settledAtMillis,
    createdAtMillis = createdAtMillis,
    remoteId = remoteId,
    verificationStatus = verificationStatus,
    verifiedAtMillis = verifiedAtMillis,
    counterpartyUserId = counterpartyUserId,
    contentHash = contentHash,
    needsMyConfirmation = needsMyConfirmation,
    shareToken = shareToken,
    disputeReason = disputeReason,
    lenderName = lenderName,
    borrowerName = borrowerName,
    webLinkStatus = webLinkStatus,
    lastGuestAction = lastGuestAction,
    trustLevel = trustLevel,
    pendingPaymentClaim = pendingPaymentClaim,
    pendingDateProposal = pendingDateProposal,
    syncId = syncId,
    serverRev = serverRev,
    clientRev = clientRev,
    hlc = hlc,
    syncStatus = syncStatus,
    deletedAtMs = deletedAtMs
)

/**
 * Partial repayment entity.
 * `amountPaise` (Long paise/paisa) is the sole source of truth.
 */
@Entity(
    tableName = "partial_payments",
    foreignKeys = [
        ForeignKey(
            entity = UdhaarTransaction::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["transactionId"]),
        Index(value = ["syncId"])
    ]
)
data class PartialPayment(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val transactionId: Long,
    val amountPaise: Long = 0L,
    val paymentMode: PaymentMode = PaymentMode.CASH,
    val paidAtMillis: Long = System.currentTimeMillis(),
    val note: String = "",
    // --- Phase 3: Two-Party Partial Payment Acknowledgement ---
    val remotePaymentId: String = "",
    val recordedByUserId: String = "",
    val recordedByName: String = "",
    val isAcknowledged: Boolean = false,
    val acknowledgedAtMillis: Long? = null,
    val needsMyAcknowledgement: Boolean = false,
    // --- Stage S5: Platform v2 Sync Fields ---
    val syncId: String = "",
    val serverRev: Long = 0L,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val deletedAtMs: Long? = null
) {
    @get:androidx.room.Ignore
    val amount: Double
        get() = paiseLongToRupeesDouble(amountPaise)
}

fun PartialPayment(
    id: Long = 0L,
    transactionId: Long,
    amount: Double,
    paymentMode: PaymentMode = PaymentMode.CASH,
    paidAtMillis: Long = System.currentTimeMillis(),
    note: String = "",
    remotePaymentId: String = "",
    recordedByUserId: String = "",
    recordedByName: String = "",
    isAcknowledged: Boolean = false,
    acknowledgedAtMillis: Long? = null,
    needsMyAcknowledgement: Boolean = false,
    amountPaise: Long = rupeesDoubleToPaiseExact(amount),
    syncId: String = "",
    serverRev: Long = 0L,
    clientRev: Long = 1L,
    hlc: String = "",
    syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    deletedAtMs: Long? = null
): PartialPayment = PartialPayment(
    id = id,
    transactionId = transactionId,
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
    syncId = syncId,
    serverRev = serverRev,
    clientRev = clientRev,
    hlc = hlc,
    syncStatus = syncStatus,
    deletedAtMs = deletedAtMs
)

@Entity(
    tableName = "audit_trail_entries",
    foreignKeys = [
        ForeignKey(
            entity = UdhaarTransaction::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["transactionId"])]
)
data class AuditTrailEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val transactionId: Long,
    val remoteEventId: String = "",
    val eventType: AuditEventType = AuditEventType.CREATED,
    val actorUserId: String = "",
    val actorName: String = "You",
    val summaryText: String = "",
    val contentHashSnapshot: String = "",
    val isAcknowledged: Boolean = false,
    val eventTimeMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_thread_metadata")
data class ChatThreadMetadata(
    @PrimaryKey
    val threadKey: String,
    val remoteThreadId: String = "",
    val threadScope: ChatThreadScope = ChatThreadScope.TRANSACTION,
    val transactionId: Long? = null,
    val partyId: Long? = null,
    val partyName: String = "",
    val isMuted: Boolean = false,
    val isBlocked: Boolean = false,
    val blockedByUid: String = "",
    val isReported: Boolean = false,
    val reportReason: String = "",
    val counterpartyTyping: Boolean = false,
    val typingUpdatedAtMillis: Long = 0L,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "user_chat_safety",
    indices = [
        Index(value = ["counterpartyUid"]),
        Index(value = ["partyId"])
    ]
)
data class UserChatSafetyEntity(
    @PrimaryKey
    val userKey: String,
    val counterpartyUid: String = "",
    val partyId: Long? = null,
    val partyName: String = "",
    val isMuted: Boolean = false,
    val isBlocked: Boolean = false,
    val isReported: Boolean = false,
    val reportReason: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis()
)

val ChatThreadMetadata.scope: ChatThreadScope get() = threadScope
val ChatThreadMetadata.remoteId: String get() = remoteThreadId
val ChatThreadMetadata.isCounterpartyTyping: Boolean get() = counterpartyTyping

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["threadKey"]),
        Index(value = ["transactionId"]),
        Index(value = ["partyId"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val remoteMessageId: String = "",
    val threadKey: String,
    val threadScope: ChatThreadScope = ChatThreadScope.TRANSACTION,
    val transactionId: Long? = null,
    val partyId: Long? = null,
    val partyName: String = "",
    val senderUserId: String = "",
    val senderName: String = "You",
    val isFromMe: Boolean = true,
    val messageType: ChatMessageType = ChatMessageType.TEXT,
    val bodyText: String = "",
    val attachmentUri: String = "",
    val attachmentMimeType: String = "",
    val attachmentName: String = "",
    val deliveryStatus: MessageDeliveryStatus = MessageDeliveryStatus.SENT,
    val isUnreadForMe: Boolean = false,
    val proposedDueDateMillis: Long? = null,
    val extensionStatus: ExtensionRequestStatus = ExtensionRequestStatus.NONE,
    val sentAtMillis: Long = System.currentTimeMillis(),
    val deliveredAtMillis: Long? = null,
    val readAtMillis: Long? = null
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = UdhaarTransaction::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PartialPayment::class,
            parentColumns = ["id"],
            childColumns = ["paymentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["transactionId"]),
        Index(value = ["paymentId"])
    ]
)
data class Attachment(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val transactionId: Long,
    val paymentId: Long? = null,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localPath: String,
    val remoteUrl: String? = null,
    val addedAtMillis: Long = System.currentTimeMillis(),
    val addedBy: String = "You",
    val sha256: String = ""
)

val ChatMessageEntity.scope: ChatThreadScope get() = threadScope
val ChatMessageEntity.remoteId: String get() = remoteMessageId
val ChatMessageEntity.isOutgoing: Boolean get() = isFromMe
val ChatMessageEntity.textContent: String get() = bodyText

enum class AutoBackupFrequency(val label: String) {
    OFF("Off"),
    DAILY("Daily"),
    WEEKLY("Weekly");

    companion object {
        val DISABLED = OFF
    }
}

enum class CloudBackupState {
    IDLE,
    BACKING_UP,
    BACKED_UP,
    FAILED
}

enum class ReminderChannel(val label: String) {
    WHATSAPP("WhatsApp"),
    SMS("SMS"),
    IN_APP_CHAT("Udhaar Chat"),
    CLIPBOARD("Clipboard"),
    NOTIFICATION("Notification")
}

@Entity(
    tableName = "reminder_events",
    foreignKeys = [
        ForeignKey(
            entity = UdhaarTransaction::class,
            parentColumns = ["id"],
            childColumns = ["recordId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["recordId"])]
)
data class ReminderEvent(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val recordId: Long,
    val level: Int,
    val sentTimeMillis: Long = System.currentTimeMillis(),
    val channel: ReminderChannel = ReminderChannel.NOTIFICATION
)

// =========================================================================
// Installment Plans & Installments (Room v9)
// =========================================================================

enum class InstallmentFrequency(val label: String) {
    WEEKLY("Weekly"),
    EVERY_2_WEEKS("Every 2 weeks"),
    MONTHLY("Monthly"),
    CUSTOM("Custom")
}

enum class InstallmentInterestMode(val label: String) {
    NONE("None"),
    FLAT("Flat Interest")
}

enum class InstallmentPlanStatus(val label: String) {
    ACTIVE("Active"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled")
}

enum class InstallmentStatus(val label: String) {
    PENDING("Pending"),
    PARTIAL("Partial"),
    PAID("Paid"),
    LATE("Late")
}

@Entity(
    tableName = "installment_plans",
    foreignKeys = [
        ForeignKey(
            entity = UdhaarTransaction::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["transactionId"]),
        Index(value = ["syncId"])
    ]
)
data class InstallmentPlan(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val transactionId: Long,
    val installmentCount: Int,
    val frequency: InstallmentFrequency = InstallmentFrequency.MONTHLY,
    val startDate: Long,
    val interestMode: InstallmentInterestMode = InstallmentInterestMode.NONE,
    val flatInterestRate: Double = 0.0,
    val totalAmountDue: Long, // in smallest currency unit (paise)
    val createdAt: Long = System.currentTimeMillis(),
    val status: InstallmentPlanStatus = InstallmentPlanStatus.ACTIVE,
    val remotePlanId: String = "",
    val proposedScheduleJson: String = "",
    val scheduleProposalStatus: String = "NONE", // NONE, PENDING, ACCEPTED, DECLINED
    val syncId: String = "",
    val serverRev: Long = 0L,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val deletedAtMs: Long? = null
)

@Entity(
    tableName = "installments",
    foreignKeys = [
        ForeignKey(
            entity = InstallmentPlan::class,
            parentColumns = ["id"],
            childColumns = ["planId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PartialPayment::class,
            parentColumns = ["id"],
            childColumns = ["paymentId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["planId"]),
        Index(value = ["paymentId"]),
        Index(value = ["syncId"])
    ]
)
data class Installment(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val planId: Long,
    val sequence: Int,
    val dueDate: Long,
    val amountDue: Long, // in smallest currency unit (paise)
    val amountPaid: Long = 0L, // in smallest currency unit (paise)
    val status: InstallmentStatus = InstallmentStatus.PENDING,
    val paidAtMillis: Long? = null,
    val paymentId: Long? = null,
    val syncId: String = "",
    val serverRev: Long = 0L,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val deletedAtMs: Long? = null
)

@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["status", "nextRetryAtMs"]),
        Index(value = ["syncId"])
    ]
)
data class SyncOutboxEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val entity: String, // "record", "payment", "person", "plan"
    val syncId: String,
    val op: String, // "CREATE", "UPDATE", "DELETE"
    val payloadJson: String,
    val clientRev: Long = 1L,
    val hlc: String = "",
    val idempotencyKey: String,
    val status: String = "PENDING", // PENDING, FAILED
    val attempts: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class UserSettings(
    val upiId: String = "",
    val payeeName: String = "",
    val phoneNumber: String = "",
    val profilePhotoUri: String = "",
    val defaultCurrency: CurrencyType = CurrencyType.INR,
    val inrEnabled: Boolean = true,
    val nprEnabled: Boolean = false, // Disabled by default per user specification
    val themeMode: AppThemeMode = AppThemeMode.EMERALD_FINANCE,
    val fontScale: AppFontScale = AppFontScale.STANDARD,
    val biometricLockEnabled: Boolean = false,
    val screenSecurityEnabled: Boolean = false,
    val hasPinConfigured: Boolean = false,
    val cloudVerificationConsent: Boolean = false,
    val cloudUserId: String = "",
    val cloudUserEmail: String = "",
    val cloudLastBackupTimeMillis: Long = 0L,
    val cloudBackupState: CloudBackupState = CloudBackupState.IDLE,
    val cloudBackupError: String = "",
    val driveUserEmail: String = "",
    val driveLastBackupTimeMillis: Long = 0L,
    val driveLastBackupSizeBytes: Long = 0L,
    val driveAutoBackupFrequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    val driveAutoBackupWifiOnly: Boolean = true,
    val driveAutoBackupPassphraseSaved: Boolean = false,
    val driveLastErrorCode: com.jyotirmoyb.udhaar.backup.DriveBackupErrorCode = com.jyotirmoyb.udhaar.backup.DriveBackupErrorCode.NONE,
    val driveLastErrorMessage: String = "",
    val driveLastAttemptTimeMillis: Long = 0L,
    val driveConsecutiveFailures: Int = 0,
    val driveNeedsReconnect: Boolean = false,
    val hasCompletedOnboarding: Boolean = false,
    // --- Upgraded Reminder Policies & Quiet Hours ---
    val quietHoursEnabled: Boolean = true,
    val quietHoursStartHour: Int = 21,
    val quietHoursEndHour: Int = 8,
    val reminderLevel1DaysBefore: Int = 3,
    val reminderLevel2MaxOverdueDays: Int = 7,
    val reminderLevel3MaxOverdueDays: Int = 30,
    // --- Stage W3: Web Link Defaults ---
    val defaultWebLinkExpiryDays: Int = 30,
    val defaultWebTrustLevel: String = "PRIVATE_LINK",
    val defaultWebShowUpi: Boolean = true,
    // --- v20: Opt-in Crashlytics & Screen Analytics (Off by default, Zero PII) & Backup Recovery Key ---
    val analyticsCrashConsent: Boolean = false,
    val backupRecoveryKeyId: String = "",
    val groupRecordsByPerson: Boolean = false
) {
    val driveAccountEmail: String get() = driveUserEmail
    val driveLastBackupMillis: Long get() = driveLastBackupTimeMillis

    val enabledCurrencies: List<CurrencyType>
        get() = buildList {
            if (inrEnabled) add(CurrencyType.INR)
            if (nprEnabled) add(CurrencyType.NPR)
            if (isEmpty()) add(CurrencyType.INR)
        }
}

data class GuestPaymentClaimData(
    val amountPaise: Long = 0L,
    val dateMillis: Long = 0L,
    val paymentMode: PaymentMode = PaymentMode.UPI,
    val reference: String = "",
    val proofUrl: String = "",
    val note: String = "",
    val hasProof: Boolean = false,
    val linkId: String = "",
    val actionId: String = ""
) {
    val amountDouble: Double
        get() = paiseLongToRupeesDouble(amountPaise)
}

data class GuestDateProposalData(
    val proposedDateMillis: Long = 0L,
    val message: String = ""
)

fun UdhaarTransaction.getParsedPaymentClaim(): GuestPaymentClaimData? {
    if (pendingPaymentClaim.isBlank()) return null
    return runCatching {
        val json = org.json.JSONObject(pendingPaymentClaim)
        val explicitPaise = json.optLong("amountPaise", 0L)
        val resolvedPaise = if (explicitPaise > 0L) {
            explicitPaise
        } else {
            val legacyDouble = json.optDouble("amount", json.optDouble("amountDouble", 0.0))
            rupeesDoubleToPaiseExact(legacyDouble)
        }
        GuestPaymentClaimData(
            amountPaise = resolvedPaise,
            dateMillis = json.optLong("dateMillis", System.currentTimeMillis()),
            paymentMode = runCatching { PaymentMode.valueOf(json.optString("paymentMode", "UPI")) }.getOrDefault(PaymentMode.UPI),
            reference = json.optString("reference", ""),
            proofUrl = json.optString("proofUrl", ""),
            note = json.optString("note", ""),
            hasProof = json.optBoolean("hasProof", false),
            linkId = json.optString("linkId", ""),
            actionId = json.optString("actionId", "")
        )
    }.getOrNull()
}

fun UdhaarTransaction.getParsedDateProposal(): GuestDateProposalData? {
    if (pendingDateProposal.isBlank()) return null
    return runCatching {
        val json = org.json.JSONObject(pendingDateProposal)
        GuestDateProposalData(
            proposedDateMillis = json.optLong("proposedDateMillis", 0L),
            message = json.optString("message", "")
        )
    }.getOrNull()
}
