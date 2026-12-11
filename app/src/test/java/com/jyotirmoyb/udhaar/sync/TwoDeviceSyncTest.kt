package com.jyotirmoyb.udhaar.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyotirmoyb.udhaar.data.CompoundFrequency
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.InstallmentFrequency
import com.jyotirmoyb.udhaar.data.InterestRatePeriod
import com.jyotirmoyb.udhaar.data.InterestType
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.SyncStatus
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.repository.InstallmentRepository
import com.jyotirmoyb.udhaar.data.repository.LedgerRepository
import com.jyotirmoyb.udhaar.data.repository.PartyRepository
import com.jyotirmoyb.udhaar.data.repository.PaymentRepository
import com.jyotirmoyb.udhaar.security.TokenStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TwoDeviceSyncTest {

    private lateinit var dbA: UdhaarDatabase
    private lateinit var dbB: UdhaarDatabase

    private lateinit var tokenStoreA: FakeTokenStore
    private lateinit var tokenStoreB: FakeTokenStore

    private lateinit var enqueuerA: SyncEnqueuer
    private lateinit var enqueuerB: SyncEnqueuer

    private lateinit var ledgerA: LedgerRepository
    private lateinit var ledgerB: LedgerRepository
    private lateinit var paymentA: PaymentRepository
    private lateinit var paymentB: PaymentRepository
    private lateinit var partyA: PartyRepository
    private lateinit var partyB: PartyRepository
    private lateinit var installmentA: InstallmentRepository
    private lateinit var installmentB: InstallmentRepository

    private lateinit var hub: InMemorySyncHub
    private lateinit var repoA: SyncRepository
    private lateinit var repoB: SyncRepository

    class FakeTokenStore(
        val devId: String,
        private var syncEnabled: Boolean = true,
        private var signedIn: Boolean = true
    ) : TokenStore {
        private var lastSyncTs: Long = 0L
        private var lastCursor: Long = 0L
        private var emailVerifiedClaim: Boolean = true
        private var lastErrorCode: String? = null
        private var lastErrorMsg: String? = null
        private var lastErrorFix: String? = null
        private var lastErrorTs: Long = 0L

        override fun getAuthToken(): String? = if (signedIn) "token_$devId" else null
        override fun getUserId(): String? = if (signedIn) "user_shared_account" else null
        override fun getPhoneNumber(): String? = "+919876543210"
        override fun getEmail(): String? = "user@example.com"
        override fun getDeviceId(): String = devId
        override fun isCloudSyncEnabled(): Boolean = syncEnabled
        override fun setCloudSyncEnabled(enabled: Boolean) { syncEnabled = enabled }
        override fun saveSession(authToken: String, userId: String, phoneNumber: String?, email: String?) {
            signedIn = true
        }
        override fun updateEmail(email: String) {}
        override fun clearSession() {
            signedIn = false
            syncEnabled = false
        }
        override fun isSignedIn(): Boolean = signedIn
        override fun getLastSyncTimestamp(): Long = lastSyncTs
        override fun setLastSyncTimestamp(timestamp: Long) { lastSyncTs = timestamp }
        override fun getLastSyncCursor(): Long = lastCursor
        override fun setLastSyncCursor(cursor: Long) { lastCursor = cursor }
        override fun isEmailVerifiedClaim(): Boolean = emailVerifiedClaim
        override fun setEmailVerifiedClaim(verified: Boolean) { emailVerifiedClaim = verified }
        override fun getLastSyncErrorCode(): String? = lastErrorCode
        override fun getLastSyncErrorMessage(): String? = lastErrorMsg
        override fun getLastSyncErrorFix(): String? = lastErrorFix
        override fun getLastSyncErrorTimestamp(): Long = lastErrorTs
        override fun setLastSyncError(code: String?, message: String?, fix: String?, timestamp: Long) {
            lastErrorCode = code
            lastErrorMsg = message
            lastErrorFix = fix
            lastErrorTs = timestamp
        }
        override fun clearLastSyncError() {
            lastErrorCode = null
            lastErrorMsg = null
            lastErrorFix = null
            lastErrorTs = 0L
        }
    }

    /**
     * Simulated cloud backend / emulator hub supporting:
     * - Monotonic revisions (`rev == 1` on create, `rev == current + 1` on update)
     * - Conflict detection when concurrent updates collide on the same serverRev
     * - Unknown field injection on pull to verify forward compatibility
     * - Forced typed `SyncError` injection for retry/backoff tests
     */
    class InMemorySyncHub : SyncCloudTransport {
        data class StoredDoc(
            val entity: String,
            val syncId: String,
            val op: String,
            val fields: Map<String, Any?>,
            val serverRev: Long,
            val hlc: String,
            val deviceId: String,
            val updatedAtMs: Long,
            val seq: Long
        )

        val docsByKey = linkedMapOf<String, StoredDoc>()
        val deltas = mutableListOf<SyncDeltaEntryDto>()
        var pushCallCount = 0
        var pullCallCount = 0
        var nextErrorToThrow: SyncError? = null
        var injectUnknownFieldsOnPull: Boolean = true
        private var globalSeq = 0L

        override suspend fun pushMutations(request: SyncPushRequest): SyncPushResponse {
            pushCallCount++
            nextErrorToThrow?.let { err ->
                throw SyncTransportException(err)
            }

            val results = request.changes.map { mutation ->
                val key = "${mutation.entity}:${mutation.syncId}"
                val existing = docsByKey[key]
                val currentRev = existing?.serverRev ?: 0L

                // Append-only payment events are idempotent by syncId
                if (mutation.entity == "payment") {
                    if (existing != null) {
                        return@map SyncPushResultDto(
                            syncId = mutation.syncId,
                            status = "ACCEPTED",
                            serverRev = existing.serverRev
                        )
                    }
                    globalSeq++
                    val doc = StoredDoc(
                        entity = mutation.entity,
                        syncId = mutation.syncId,
                        op = mutation.op,
                        fields = mutation.fields,
                        serverRev = 1L,
                        hlc = mutation.hlc,
                        deviceId = request.deviceId,
                        updatedAtMs = System.currentTimeMillis() + globalSeq,
                        seq = globalSeq
                    )
                    docsByKey[key] = doc
                    deltas.add(toDeltaDto(doc))
                    return@map SyncPushResultDto(
                        syncId = mutation.syncId,
                        status = "ACCEPTED",
                        serverRev = 1L
                    )
                }

                // Conflict check when another device already advanced serverRev to >= clientRev
                if (existing != null && existing.deviceId != request.deviceId && mutation.clientRev <= currentRev) {
                    return@map SyncPushResultDto(
                        syncId = mutation.syncId,
                        status = "CONFLICT",
                        serverRev = currentRev,
                        conflictDetails = existing.fields,
                        reason = "Client rev ${mutation.clientRev} collided with server rev $currentRev from ${existing.deviceId}"
                    )
                }

                globalSeq++
                val nextRev = currentRev + 1L
                val mergedFields = (existing?.fields.orEmpty() + mutation.fields).toMutableMap()
                if (mutation.op == "DELETE") {
                    mergedFields["isDeleted"] = true
                    mergedFields["deletedAtMs"] = (mergedFields["deletedAtMs"] as? Number)?.toLong()
                        ?: (System.currentTimeMillis() + globalSeq)
                }
                val doc = StoredDoc(
                    entity = mutation.entity,
                    syncId = mutation.syncId,
                    op = mutation.op,
                    fields = mergedFields,
                    serverRev = nextRev,
                    hlc = mutation.hlc,
                    deviceId = request.deviceId,
                    updatedAtMs = System.currentTimeMillis() + globalSeq,
                    seq = globalSeq
                )
                docsByKey[key] = doc
                deltas.add(toDeltaDto(doc))

                SyncPushResultDto(
                    syncId = mutation.syncId,
                    status = "ACCEPTED",
                    serverRev = nextRev
                )
            }
            return SyncPushResponse(results = results)
        }

        private fun toDeltaDto(doc: StoredDoc): SyncDeltaEntryDto {
            val fieldsWithUnknown = if (injectUnknownFieldsOnPull) {
                doc.fields + mapOf(
                    "futureServerFieldV99" to "ignored_safely",
                    "unknownNumericMetric" to 987654321L
                )
            } else {
                doc.fields
            }
            return SyncDeltaEntryDto(
                seq = doc.seq,
                entity = doc.entity,
                syncId = doc.syncId,
                op = doc.op,
                fields = fieldsWithUnknown,
                serverRev = doc.serverRev,
                hlc = doc.hlc,
                deviceId = doc.deviceId,
                timestampMs = doc.updatedAtMs
            )
        }

        override suspend fun pullDeltas(cursor: Long, limit: Int): SyncPullResponse {
            pullCallCount++
            nextErrorToThrow?.let { err ->
                throw SyncTransportException(err)
            }
            val sub = deltas.filter { it.seq > cursor }.take(limit)
            val nextCursor = sub.lastOrNull()?.seq ?: cursor
            return SyncPullResponse(
                changes = sub,
                nextCursor = nextCursor,
                hasMore = deltas.any { it.seq > nextCursor }
            )
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dbA = Room.inMemoryDatabaseBuilder(context, UdhaarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dbB = Room.inMemoryDatabaseBuilder(context, UdhaarDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        tokenStoreA = FakeTokenStore("device_A", syncEnabled = true)
        tokenStoreB = FakeTokenStore("device_B", syncEnabled = true)

        enqueuerA = SyncEnqueuer(dao = dbA.udhaarDao(), deviceId = "device_A")
        enqueuerB = SyncEnqueuer(dao = dbB.udhaarDao(), deviceId = "device_B")

        val settingsRepo = com.jyotirmoyb.udhaar.data.repository.SettingsRepository(context)

        installmentA = InstallmentRepository(dao = dbA.udhaarDao(), settingsRepository = settingsRepo, syncEnqueuer = enqueuerA)
        installmentB = InstallmentRepository(dao = dbB.udhaarDao(), settingsRepository = settingsRepo, syncEnqueuer = enqueuerB)
        ledgerA = LedgerRepository(dao = dbA.udhaarDao(), settingsRepository = settingsRepo, syncEnqueuer = enqueuerA)
        ledgerB = LedgerRepository(dao = dbB.udhaarDao(), settingsRepository = settingsRepo, syncEnqueuer = enqueuerB)
        paymentA = PaymentRepository(dao = dbA.udhaarDao(), settingsRepository = settingsRepo, installmentRepository = installmentA, syncEnqueuer = enqueuerA)
        paymentB = PaymentRepository(dao = dbB.udhaarDao(), settingsRepository = settingsRepo, installmentRepository = installmentB, syncEnqueuer = enqueuerB)
        partyA = PartyRepository(dao = dbA.udhaarDao(), syncEnqueuer = enqueuerA)
        partyB = PartyRepository(dao = dbB.udhaarDao(), syncEnqueuer = enqueuerB)

        hub = InMemorySyncHub()

        repoA = SyncRepository(
            dao = dbA.udhaarDao(),
            outboxDao = dbA.syncOutboxDao(),
            transport = hub,
            tokenStore = tokenStoreA,
            syncEnqueuer = enqueuerA
        )

        repoB = SyncRepository(
            dao = dbB.udhaarDao(),
            outboxDao = dbB.syncOutboxDao(),
            transport = hub,
            tokenStore = tokenStoreB,
            syncEnqueuer = enqueuerB
        )
    }

    @After
    fun tearDown() {
        dbA.close()
        dbB.close()
    }

    // =========================================================================
    // 1. Unit test: Every normal write path enqueues in sync_outbox atomically
    // =========================================================================
    @Test
    fun `every normal write path enqueues a mutation in sync_outbox in the same Room transaction`() = runBlocking {
        val dao = dbA.udhaarDao()

        // A. Party create, favorite toggle, and delete
        val partyId = partyA.saveParty(
            PartyEntity(
                name = "Ramesh Trader",
                phoneNumber = "+919811122233",
                notes = "Wholesale supplier",
                language = "hi"
            )
        )
        val savedParty = dao.getPartyById(partyId)!!
        assertTrue(savedParty.syncId.isNotBlank())
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "person" && it.syncId == savedParty.syncId && it.op == "CREATE" })

        partyA.togglePartyFavorite(partyId, true)
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "person" && it.syncId == savedParty.syncId })

        // B. Record create, edit, partial payment, payment acknowledge, payment delete, installment plan, settle, and record delete
        val txId = ledgerA.saveTransaction(
            UdhaarTransaction(
                partyId = partyId,
                partyName = "Ramesh Trader",
                phoneNumber = "+919811122233",
                transactionType = TransactionType.TAKEN,
                currency = CurrencyType.NPR,
                principalAmountPaise = 250_000L,
                paymentMode = PaymentMode.ONLINE,
                isInterestEnabled = true,
                interestType = InterestType.COMPOUND,
                interestRate = 18.0,
                interestRatePeriod = InterestRatePeriod.PER_ANNUM,
                compoundFrequency = CompoundFrequency.QUARTERLY,
                notes = "Initial stock credit"
            )
        )
        val savedTx = dao.getTransactionById(txId)!!
        assertTrue(savedTx.syncId.isNotBlank())
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "record" && it.syncId == savedTx.syncId && it.op == "CREATE" })

        // Record edit
        ledgerA.updateTransaction(savedTx.copy(notes = "Edited stock credit"))
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "record" && it.syncId == savedTx.syncId })

        // Partial payment record, acknowledge, delete
        val latestTxForPay = dao.getTransactionById(txId)!!
        paymentA.recordPartialPaymentPaise(
            transaction = latestTxForPay,
            paymentAmountPaise = 50_000L,
            paymentMode = PaymentMode.PARTY_ACCOUNT,
            note = "First part payment",
            totalAccruedAmountPaise = latestTxForPay.principalAmountPaise
        )
        val payments = dao.getPartialPaymentsForTransactionSnapshot(txId)
        assertEquals(1, payments.size)
        val pay = payments.first()
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "payment" && it.syncId == pay.syncId && it.op == "CREATE" })

        val txAfterPay = dao.getTransactionById(txId)!!
        paymentA.acknowledgePartialPayment(
            transaction = txAfterPay,
            payment = pay,
            actorName = "Ramesh Trader"
        )
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "payment" && it.syncId.startsWith("${pay.syncId}_ack_") })

        val ackedPay = dao.getPartialPaymentsForTransactionSnapshot(txId).first()
        paymentA.deletePartialPaymentPaise(
            transaction = dao.getTransactionById(txId)!!,
            payment = ackedPay,
            totalAccruedAmountPaise = txAfterPay.principalAmountPaise
        )
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "payment" && it.syncId.startsWith("${pay.syncId}_del_") })

        // Installment plan & installments
        val txForPlan = dao.getTransactionById(txId)!!
        val drafts = com.jyotirmoyb.udhaar.util.InstallmentCalculator.generateEqualSplit(
            totalPaise = 250_000L,
            count = 4,
            startDateMillis = 1730000000000L,
            frequency = InstallmentFrequency.MONTHLY
        )
        val planId = installmentA.createOrUpdatePlan(
            tx = txForPlan,
            plan = com.jyotirmoyb.udhaar.data.InstallmentPlan(
                transactionId = txId,
                installmentCount = 4,
                frequency = InstallmentFrequency.MONTHLY,
                startDate = 1730000000000L,
                totalAmountDue = 250_000L
            ),
            draftInstallments = drafts
        )
        val plan = dao.getInstallmentPlanById(planId)!!
        assertTrue(dao.getAllSyncOutboxSnapshot().any { it.entity == "plan" && it.syncId == plan.syncId })

        // Settle & unsettle
        val beforeSettle = dao.getTransactionById(txId)!!
        ledgerA.toggleFullSettlement(beforeSettle, beforeSettle.principalAmount)
        val settledTx = dao.getTransactionById(txId)!!
        assertTrue(settledTx.isSettled)

        // Delete record (tombstone)
        ledgerA.deleteTransaction(settledTx)
        assertNull(dao.getTransactionById(txId))
        val recordOutbox = dao.getSyncOutboxByEntityAndSyncId("record", savedTx.syncId)
        assertNotNull(recordOutbox)
        assertEquals("DELETE", recordOutbox?.op)

        // Delete party (tombstone)
        partyA.deletePartyById(partyId)
        assertNull(dao.getPartyById(partyId))
        val partyOutbox = dao.getSyncOutboxByEntityAndSyncId("person", savedParty.syncId)
        assertNotNull(partyOutbox)
        assertEquals("DELETE", partyOutbox?.op)
    }

    // =========================================================================
    // 2. Initial backfill test: existing LOCAL_ONLY rows previewed, enqueued & marked SYNCED
    // =========================================================================
    @Test
    fun `when sync is turned on existing LOCAL_ONLY rows are previewed enqueued and marked SYNCED`() = runBlocking {
        val dao = dbA.udhaarDao()
        // Simulate legacy LOCAL_ONLY rows inserted directly into Room prior to outbox enqueuing
        val legacyPartyId = dao.insertParty(
            PartyEntity(
                name = "Legacy Party",
                phoneNumber = "+919999888877",
                syncId = "",
                syncStatus = SyncStatus.LOCAL_ONLY
            )
        )
        val legacyTxId = dao.insertTransaction(
            UdhaarTransaction(
                partyId = legacyPartyId,
                partyName = "Legacy Party",
                transactionType = TransactionType.TAKEN,
                currency = CurrencyType.NPR,
                principalAmountPaise = 120_000L,
                syncId = "",
                syncStatus = SyncStatus.LOCAL_ONLY
            )
        )
        assertEquals(0, dao.getAllSyncOutboxSnapshot().size)

        // Preview count must detect both LOCAL_ONLY rows
        val previewCount = enqueuerA.countLocalOnlyBackfillCandidates()
        assertEquals(2, previewCount)

        // Turning on sync / running sync backfills all LOCAL_ONLY rows and pushes them
        val ok = repoA.sync()
        assertTrue(ok)
        assertNull(repoA.lastSyncError.value)
        assertEquals(0, enqueuerA.countLocalOnlyBackfillCandidates())

        val syncedParty = dao.getPartyById(legacyPartyId)!!
        val syncedTx = dao.getTransactionById(legacyTxId)!!
        assertEquals(SyncStatus.SYNCED, syncedParty.syncStatus)
        assertEquals(SyncStatus.SYNCED, syncedTx.syncStatus)
        assertEquals(1L, syncedParty.serverRev)
        assertEquals(1L, syncedTx.serverRev)
    }

    // =========================================================================
    // 3. Fake-transport tests: typed SyncError, retry & backoff, never turning exceptions into CONFLICT
    // =========================================================================
    @Test
    fun `transport errors produce typed SyncError values keep mutation in outbox with backoff and do not mark record as CONFLICT`() = runBlocking {
        val txId = ledgerA.saveTransaction(
            UdhaarTransaction(
                partyName = "Retry Test Customer",
                principalAmountPaise = 90_000L
            )
        )
        val txSyncId = dbA.udhaarDao().getTransactionById(txId)!!.syncId

        val errorsToVerify = listOf(
            SyncError.Unauthenticated,
            SyncError.EmailNotVerified,
            SyncError.PermissionDenied,
            SyncError.ResourceExhausted,
            SyncError.Network,
            SyncError.Unknown("Unexpected server hiccup")
        )

        for ((index, expectedError) in errorsToVerify.withIndex()) {
            hub.nextErrorToThrow = expectedError
            // Reset nextRetryAtMs so drainOutbox picks it up immediately in this test loop
            val existingOutbox = dbA.udhaarDao().getSyncOutboxByEntityAndSyncId("record", txSyncId)!!
            dbA.udhaarDao().updateSyncOutbox(existingOutbox.copy(nextRetryAtMs = 0L))

            val ok = repoA.sync()
            assertFalse(ok)
            assertNotNull(repoA.lastSyncError.value)
            assertEquals(expectedError.code, repoA.lastSyncError.value?.code)
            assertEquals(expectedError.code, tokenStoreA.getLastSyncErrorCode())
            assertEquals(expectedError.userMessage, tokenStoreA.getLastSyncErrorMessage())
            assertEquals(expectedError.fixSuggestion, tokenStoreA.getLastSyncErrorFix())

            // Record must NOT be turned into CONFLICT on transport/auth/rules errors
            val localTx = dbA.udhaarDao().getTransactionById(txId)!!
            assertFalse("Record must not be marked CONFLICT on ${expectedError.code}", localTx.syncStatus == SyncStatus.CONFLICT)

            // Outbox entry must remain in outbox with incremented attempts and future backoff
            val afterOutbox = dbA.udhaarDao().getSyncOutboxByEntityAndSyncId("record", txSyncId)
            assertNotNull(afterOutbox)
            assertEquals(index + 1, afterOutbox?.attempts)
            assertEquals("FAILED", afterOutbox?.status)
            assertTrue((afterOutbox?.nextRetryAtMs ?: 0L) > 0L)
        }

        // Now clear the error and allow retry -> mutation succeeds and is marked SYNCED
        hub.nextErrorToThrow = null
        val readyOutbox = dbA.udhaarDao().getSyncOutboxByEntityAndSyncId("record", txSyncId)!!
        dbA.udhaarDao().updateSyncOutbox(readyOutbox.copy(nextRetryAtMs = 0L))

        val recoveryOk = repoA.sync()
        assertTrue(recoveryOk)
        assertNull(repoA.lastSyncError.value)
        assertNull(tokenStoreA.getLastSyncErrorCode())
        assertNull(dbA.udhaarDao().getSyncOutboxByEntityAndSyncId("record", txSyncId))
        assertEquals(SyncStatus.SYNCED, dbA.udhaarDao().getTransactionById(txId)?.syncStatus)
    }

    // =========================================================================
    // 4. Two-device end-to-end test: create on A -> full fidelity on B, edit, settle, delete, offline->online
    // =========================================================================
    @Test
    fun `two devices sync full v2 payloads including direction currency interest payments installment plans people edits and tombstones`() = runBlocking {
        // 1. Device A creates a person, a TAKEN record in NPR with compound interest, a partial payment, and an installment plan
        val partyIdA = partyA.saveParty(
            PartyEntity(
                name = "Sita Devi",
                phoneNumber = "+9779812345678",
                notes = "Kathmandu textile buyer",
                isFavorite = true,
                language = "hi"
            )
        )
        val partyOnA = dbA.udhaarDao().getPartyById(partyIdA)!!

        val startMs = 1730000000000L
        val dueMs = 1735000000000L
        val txIdA = ledgerA.saveTransaction(
            UdhaarTransaction(
                partyId = partyIdA,
                partyName = "Sita Devi",
                phoneNumber = "+9779812345678",
                lenderName = "Sita Devi",
                borrowerName = "Jyotirmoy",
                transactionType = TransactionType.TAKEN,
                currency = CurrencyType.NPR,
                principalAmountPaise = 400_000L,
                amountPaidPaise = 0L,
                paymentMode = PaymentMode.ONLINE,
                isInterestEnabled = true,
                interestType = InterestType.COMPOUND,
                interestRate = 15.5,
                interestRatePeriod = InterestRatePeriod.PER_ANNUM,
                compoundFrequency = CompoundFrequency.QUARTERLY,
                startDateMillis = startMs,
                expiryDateMillis = dueMs,
                notes = "Pashmina shipment invoice #42"
            )
        )
        val txOnA = dbA.udhaarDao().getTransactionById(txIdA)!!

        // Record partial payment with PARTY_ACCOUNT mode
        paymentA.recordPartialPaymentPaise(
            transaction = txOnA,
            paymentAmountPaise = 100_000L,
            paymentMode = PaymentMode.PARTY_ACCOUNT,
            note = "First bank transfer",
            totalAccruedAmountPaise = txOnA.principalAmountPaise
        )
        val savedPaymentOnA = dbA.udhaarDao().getPartialPaymentsForTransactionSnapshot(txIdA).first()

        // Create 4-installment plan on Device A
        val txAfterPayA = dbA.udhaarDao().getTransactionById(txIdA)!!
        val draftsA = com.jyotirmoyb.udhaar.util.InstallmentCalculator.generateEqualSplit(
            totalPaise = 400_000L,
            count = 4,
            startDateMillis = startMs,
            frequency = InstallmentFrequency.MONTHLY
        )
        val planIdA = installmentA.createOrUpdatePlan(
            tx = txAfterPayA,
            plan = com.jyotirmoyb.udhaar.data.InstallmentPlan(
                transactionId = txIdA,
                installmentCount = 4,
                frequency = InstallmentFrequency.MONTHLY,
                startDate = startMs,
                totalAmountDue = 400_000L
            ),
            draftInstallments = draftsA
        )
        assertTrue(planIdA > 0L)

        // Sync Device A -> pushes person, record, payment, and plan
        assertTrue(repoA.sync())
        assertNull(repoA.lastSyncError.value)

        // Sync Device B -> pulls person, record, payment, and plan (with unknown fields ignored)
        assertTrue(repoB.sync())
        assertNull(repoB.lastSyncError.value)

        // Verify Person on Device B
        val partyOnB = dbB.udhaarDao().getPartyBySyncId(partyOnA.syncId)
        assertNotNull("Person must exist on Device B", partyOnB)
        assertEquals("Sita Devi", partyOnB?.name)
        assertEquals(partyOnA.phoneNumber, partyOnB?.phoneNumber)
        assertEquals("Kathmandu textile buyer", partyOnB?.notes)
        assertEquals(true, partyOnB?.isFavorite)
        assertEquals("hi", partyOnB?.language)

        // Verify Record on Device B (direction, currency, interest, dates, notes, party linkage)
        val txOnB = dbB.udhaarDao().getTransactionBySyncId(txOnA.syncId)
        assertNotNull("Record must exist on Device B", txOnB)
        assertEquals(TransactionType.TAKEN, txOnB?.transactionType)
        assertEquals(CurrencyType.NPR, txOnB?.currency)
        assertEquals(400_000L, txOnB?.principalAmountPaise)
        assertEquals(100_000L, txOnB?.amountPaidPaise)
        assertEquals(PaymentMode.ONLINE, txOnB?.paymentMode)
        assertEquals(true, txOnB?.isInterestEnabled)
        assertEquals(InterestType.COMPOUND, txOnB?.interestType)
        assertEquals(15.5, txOnB?.interestRate ?: 0.0, 0.001)
        assertEquals(InterestRatePeriod.PER_ANNUM, txOnB?.interestRatePeriod)
        assertEquals(CompoundFrequency.QUARTERLY, txOnB?.compoundFrequency)
        assertEquals(startMs, txOnB?.startDateMillis)
        assertEquals(dueMs, txOnB?.expiryDateMillis)
        assertEquals("Pashmina shipment invoice #42", txOnB?.notes)
        assertEquals("Sita Devi", txOnB?.lenderName)
        assertEquals("Jyotirmoy", txOnB?.borrowerName)
        assertEquals(partyOnB?.partyId, txOnB?.partyId)

        // Verify Partial Payment on Device B
        val paymentsOnB = dbB.udhaarDao().getPartialPaymentsForTransactionSnapshot(txOnB!!.id)
        assertEquals(1, paymentsOnB.size)
        assertEquals(100_000L, paymentsOnB[0].amountPaise)
        assertEquals(PaymentMode.PARTY_ACCOUNT, paymentsOnB[0].paymentMode)
        assertEquals(savedPaymentOnA.paidAtMillis, paymentsOnB[0].paidAtMillis)
        assertEquals("First bank transfer", paymentsOnB[0].note)

        // Verify Installment Plan & Installments on Device B
        val planOnB = dbB.udhaarDao().getInstallmentPlanForTransactionSnapshot(txOnB.id)
        assertNotNull("Installment plan must exist on Device B", planOnB)
        assertEquals(InstallmentFrequency.MONTHLY, planOnB?.frequency)
        assertEquals(4, planOnB?.installmentCount)
        val installmentsOnB = dbB.udhaarDao().getInstallmentsForPlanSnapshot(planOnB!!.id)
        assertEquals(4, installmentsOnB.size)
        assertEquals(100_000L, installmentsOnB[0].amountPaid)

        // 2. Edit and Settle on Device A -> verify on Device B
        val latestOnA = dbA.udhaarDao().getTransactionBySyncId(txOnA.syncId)!!
        ledgerA.updateTransaction(latestOnA.copy(notes = "Invoice #42 amended"))
        val afterEditA = dbA.udhaarDao().getTransactionBySyncId(txOnA.syncId)!!
        ledgerA.toggleFullSettlement(afterEditA, afterEditA.principalAmount)

        repoA.sync()
        repoB.sync()

        val settledOnB = dbB.udhaarDao().getTransactionBySyncId(txOnA.syncId)!!
        assertEquals("Invoice #42 amended", settledOnB.notes)
        assertTrue("Record must be settled on Device B", settledOnB.isSettled)

        // 3. Delete record on Device A (tombstone) -> verify deleted on Device B
        val beforeDeleteA = dbA.udhaarDao().getTransactionBySyncId(txOnA.syncId)!!
        ledgerA.deleteTransaction(beforeDeleteA)
        repoA.sync()
        repoB.sync()

        assertNull("Deleted record must be removed on Device B via tombstone", dbB.udhaarDao().getTransactionBySyncId(txOnA.syncId))
    }

    // =========================================================================
    // 5. Offline then online on both devices + concurrent conflict detection
    // =========================================================================
    @Test
    fun `offline writes on both devices converge when online and concurrent term edits surface SyncStatus CONFLICT`() = runBlocking {
        // Offline writes on both A and B while disconnected
        val txIdA = ledgerA.saveTransaction(
            UdhaarTransaction(
                partyName = "Customer Alpha",
                principalAmountPaise = 100_000L
            )
        )
        val txIdB = ledgerB.saveTransaction(
            UdhaarTransaction(
                partyName = "Customer Beta",
                principalAmountPaise = 200_000L
            )
        )
        val syncIdA = dbA.udhaarDao().getTransactionById(txIdA)!!.syncId
        val syncIdB = dbB.udhaarDao().getTransactionById(txIdB)!!.syncId

        // Come online and sync both devices
        repoA.sync()
        repoB.sync()
        repoA.sync()

        assertNotNull(dbA.udhaarDao().getTransactionBySyncId(syncIdB))
        assertNotNull(dbB.udhaarDao().getTransactionBySyncId(syncIdA))

        // Concurrent conflicting term edits on syncIdA while offline
        val txA = dbA.udhaarDao().getTransactionBySyncId(syncIdA)!!
        ledgerA.updateTransaction(txA.copy(principalAmountPaise = 150_000L, notes = "Device A edit"))

        val txB = dbB.udhaarDao().getTransactionBySyncId(syncIdA)!!
        ledgerB.updateTransaction(txB.copy(principalAmountPaise = 180_000L, notes = "Device B edit"))

        // Device A syncs first -> succeeds (serverRev becomes 2)
        assertTrue(repoA.sync())

        // Device B syncs second with colliding clientRev = 2 against serverRev = 2 from device_A -> CONFLICT
        val bOk = repoB.sync()
        assertFalse(bOk)
        assertEquals("CONFLICT", repoB.lastSyncError.value?.code)
        assertEquals(SyncStatus.CONFLICT, dbB.udhaarDao().getTransactionBySyncId(syncIdA)?.syncStatus)
    }

    @Test
    fun `stale NETWORK error is cleared when subsequent sync succeeds with empty outbox`() = runBlocking {
        // Simulate a transient network failure persisted in tokenStore with zero queued items
        tokenStoreA.setLastSyncError(
            code = SyncError.Network.code,
            message = SyncError.Network.userMessage,
            fix = SyncError.Network.fixSuggestion
        )
        val freshRepo = SyncRepository(
            dao = dbA.udhaarDao(),
            outboxDao = dbA.syncOutboxDao(),
            transport = hub,
            tokenStore = tokenStoreA,
            syncEnqueuer = enqueuerA
        )
        assertEquals("NETWORK", freshRepo.lastSyncError.value?.code)

        // With internet restored and 0 pending outbox items, sync() must succeed and clear the stale error
        val ok = freshRepo.sync()
        assertTrue(ok)
        assertNull(freshRepo.lastSyncError.value)
        assertNull(tokenStoreA.getLastSyncErrorCode())
        assertTrue(tokenStoreA.getLastSyncTimestamp() > 0L)
    }
}
