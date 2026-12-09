package com.jyotirmoyb.udhaar.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.InstallmentFrequency
import com.jyotirmoyb.udhaar.data.InstallmentPlan
import com.jyotirmoyb.udhaar.data.PartialPayment
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.data.PaymentMode
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.repository.SettingsRepository
import com.jyotirmoyb.udhaar.data.repository.VerificationRepository
import com.jyotirmoyb.udhaar.ui.components.isValidOnboardingName
import com.jyotirmoyb.udhaar.ui.components.isValidOnboardingPhone
import com.jyotirmoyb.udhaar.util.VerificationCryptoHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PhoneSyncAndOnboardingTest {

    private lateinit var context: Context
    private lateinit var db: UdhaarDatabase
    private lateinit var enqueuer: SyncEnqueuer
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var verificationRepo: VerificationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UdhaarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        enqueuer = SyncEnqueuer(dao = db.udhaarDao(), deviceId = "test_dev")
        settingsRepo = SettingsRepository(context = null, cloudRepository = null)
        verificationRepo = VerificationRepository(
            dao = db.udhaarDao(),
            settingsRepository = settingsRepo,
            cloudRepository = null,
            context = null,
            syncEnqueuer = enqueuer
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `onboarding validation requires non-blank name and valid 7-to-15-digit phone number`() {
        assertFalse(isValidOnboardingName(""))
        assertFalse(isValidOnboardingName("   "))
        assertTrue(isValidOnboardingName("Ramesh Kumar"))

        assertFalse(isValidOnboardingPhone(""))
        assertFalse(isValidOnboardingPhone("123456"))
        assertFalse(isValidOnboardingPhone("1234567890123456"))
        assertTrue(isValidOnboardingPhone("+91 98765 43210"))
        assertTrue(isValidOnboardingPhone("9841234567"))
    }

    @Test
    fun `completeOnboarding and applyRemoteUserProfile persist and hydrate name phone and upiId`() = runBlocking {
        settingsRepo.completeOnboarding(
            securityPin = "1234",
            upiId = "ramesh@okhdfcbank",
            payeeName = "Ramesh Kumar",
            phoneNumber = "+919876543210"
        )
        val saved = settingsRepo.userSettings.first()
        assertTrue(saved.hasCompletedOnboarding)
        assertEquals("Ramesh Kumar", saved.payeeName)
        assertEquals("+919876543210", saved.phoneNumber)
        assertEquals("ramesh@okhdfcbank", saved.upiId)

        // Fresh device settings repository hydrates from remote /users/{uid} profile
        val freshSettingsRepo = SettingsRepository(context = null, cloudRepository = null)
        freshSettingsRepo.applyRemoteUserProfile(
            displayName = "Ramesh Kumar",
            phoneNumber = "+919876543210",
            upiId = "ramesh@okhdfcbank",
            defaultCurrency = "NPR"
        )
        val hydrated = freshSettingsRepo.userSettings.first()
        assertEquals("Ramesh Kumar", hydrated.payeeName)
        assertEquals("+919876543210", hydrated.phoneNumber)
        assertEquals("ramesh@okhdfcbank", hydrated.upiId)
    }

    @Test
    fun `SyncEnqueuer includes phoneNumber fallback linkedUserId remoteId and payment metadata`() = runBlocking {
        val dao = db.udhaarDao()
        val partyId = enqueuer.savePartyAtomic(
            PartyEntity(
                name = "Sita Devi",
                phoneNumber = "+919112233445",
                linkedUserId = "uid_sita_123",
                preferredCurrency = CurrencyType.INR
            )
        )
        val savedParty = dao.getPartyById(partyId)!!
        val partyOutbox = dao.getSyncOutboxByEntityAndSyncId("person", savedParty.syncId)!!
        val partyJson = JSONObject(partyOutbox.payloadJson)
        assertEquals("+919112233445", partyJson.getString("phoneNumber"))
        assertEquals("uid_sita_123", partyJson.getString("linkedUserId"))

        // Save transaction with blank phoneNumber -> SyncEnqueuer backfills from linked PartyEntity
        val txId = enqueuer.saveRecordAtomic(
            preparedTx = UdhaarTransaction(
                partyId = partyId,
                partyName = "Sita Devi",
                phoneNumber = "",
                remoteId = "rem_tx_42",
                principalAmountPaise = 200_000L
            ),
            existingTx = null,
            auditEntry = null,
            existingPartySyncId = savedParty.syncId
        )
        val savedTx = dao.getTransactionById(txId)!!
        assertEquals("+919112233445", savedTx.phoneNumber)
        val txOutbox = dao.getSyncOutboxByEntityAndSyncId("record", savedTx.syncId)!!
        val txJson = JSONObject(txOutbox.payloadJson)
        assertEquals("+919112233445", txJson.getString("phoneNumber"))
        assertEquals("rem_tx_42", txJson.getString("remoteId"))

        // Payment payload preserves remotePaymentId and recordedByUserId
        val payJson = JSONObject(
            SyncEnqueuer.buildPaymentPayloadJson(
                payment = PartialPayment(
                    transactionId = txId,
                    amountPaise = 50_000L,
                    paymentMode = PaymentMode.UPI,
                    remotePaymentId = "rem_pay_99",
                    recordedByUserId = "uid_owner_1",
                    recordedByName = "Ramesh"
                ),
                recordSyncId = savedTx.syncId
            )
        )
        assertEquals("rem_pay_99", payJson.getString("remotePaymentId"))
        assertEquals("uid_owner_1", payJson.getString("recordedByUserId"))

        // EVERY_2_WEEKS plan payload serializes cleanly
        val planJson = JSONObject(
            SyncEnqueuer.buildPlanPayloadJson(
                plan = InstallmentPlan(
                    transactionId = txId,
                    frequency = InstallmentFrequency.EVERY_2_WEEKS,
                    installmentCount = 4,
                    startDate = System.currentTimeMillis(),
                    totalAmountDue = 200_000L
                ),
                installments = emptyList(),
                recordSyncId = savedTx.syncId
            )
        )
        assertEquals("EVERY_2_WEEKS", planJson.getString("frequency"))
    }

    @Test
    fun `verification share carries sender and contact name plus phone and receiver saves and enqueues both`() = runBlocking {
        settingsRepo.completeOnboarding(
            payeeName = "Ramesh Kumar",
            phoneNumber = "+919876543210"
        )
        val dao = db.udhaarDao()
        val partyId = enqueuer.savePartyAtomic(
            PartyEntity(name = "Sita Devi", phoneNumber = "+919988776655")
        )
        val txId = enqueuer.saveRecordAtomic(
            preparedTx = UdhaarTransaction(
                partyId = partyId,
                partyName = "Sita Devi",
                phoneNumber = "",
                transactionType = TransactionType.GIVEN,
                principalAmountPaise = 150_000L
            ),
            existingTx = null,
            auditEntry = null
        )
        val tx = dao.getTransactionById(txId)!!

        val (updatedTx, shareLink) = verificationRepo.prepareVerificationShare(tx)
        assertEquals("+919988776655", updatedTx.phoneNumber)

        val parsed = VerificationCryptoHelper.parseVerificationLink(shareLink)
        assertNotNull(parsed)
        assertEquals("Ramesh Kumar", parsed!!.lenderName)
        assertEquals("Sita Devi", parsed.borrowerName)
        assertEquals("+919876543210", parsed.creatorPhone)
        assertEquals("+919988776655", parsed.counterpartyPhone)

        // Receiver device processes the link -> creates mirrored record & party WITH sender's name & phone AND enqueues both to sync_outbox
        val dbReceiver = Room.inMemoryDatabaseBuilder(context, UdhaarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val receiverEnqueuer = SyncEnqueuer(dao = dbReceiver.udhaarDao(), deviceId = "dev_receiver")
            val receiverSettings = SettingsRepository(context = null, cloudRepository = null)
            receiverSettings.completeOnboarding(payeeName = "Sita Devi", phoneNumber = "+919988776655")
            val receiverVerificationRepo = VerificationRepository(
                dao = dbReceiver.udhaarDao(),
                settingsRepository = receiverSettings,
                syncEnqueuer = receiverEnqueuer
            )

            val mirrored = receiverVerificationRepo.processIncomingVerificationResponse(
                payload = parsed,
                confirm = true
            )
            assertEquals("Ramesh Kumar", mirrored.partyName)
            assertEquals("+919876543210", mirrored.phoneNumber)

            val receiverParty = dbReceiver.udhaarDao().getPartyByName("Ramesh Kumar")
            assertNotNull(receiverParty)
            assertEquals("+919876543210", receiverParty!!.phoneNumber)

            val receiverOutbox = dbReceiver.udhaarDao().getAllSyncOutboxSnapshot()
            assertTrue(receiverOutbox.any { it.entity == "person" && it.syncId == receiverParty.syncId })
            assertTrue(receiverOutbox.any { it.entity == "record" && it.syncId == mirrored.syncId })
        } finally {
            dbReceiver.close()
        }
    }
}
