package com.jyotirmoyb.udhaar.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.cloud.CloudUserProfile
import com.jyotirmoyb.udhaar.data.cloud.VerificationCloudRepository
import com.jyotirmoyb.udhaar.data.repository.SettingsRepository
import com.jyotirmoyb.udhaar.di.FirebaseModule
import com.jyotirmoyb.udhaar.security.EncryptedTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates automatic cloud sync triggers (Requirements #5, #6, #7):
 * 1. Debounced immediate sync after local writes enqueue into `sync_outbox`.
 * 2. Immediate sync on app start and when returning to the foreground (`onAppForegrounded`),
 *    ensuring Firebase Auth user verification claim is current.
 * 3. Immediate sync when network connectivity returns after a disconnect.
 * 4. Real-time Firestore snapshot listeners on `/users/{uid}/people`, `/users/{uid}/records`,
 *    `/users/{uid}/plans`, and `/users/{uid}/events` ordered by `updatedAtMs` while the app is open.
 */
object SyncTriggerManager {

    private const val LOCAL_WRITE_DEBOUNCE_MS = 750L
    private const val NETWORK_RECOVERY_DEBOUNCE_MS = 1500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var debounceJob: Job? = null
    private var networkSyncJob: Job? = null
    private val syncMutex = Mutex()
    private val syncInFlight = AtomicBoolean(false)
    private val networkWasLost = AtomicBoolean(false)
    private val listenersLock = Any()
    private val activeListeners = mutableListOf<ListenerRegistration>()
    private var listeningUid: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        SyncTriggerRegistry.setLocalWriteListener {
            onLocalWriteEnqueued(ctx)
        }
    }

    private fun onLocalWriteEnqueued(context: Context) {
        val tokenStore = EncryptedTokenStore(context)
        if (!tokenStore.isCloudSyncEnabled() || tokenStore.getUserId().isNullOrBlank()) {
            return
        }
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(LOCAL_WRITE_DEBOUNCE_MS)
            val ok = runInProcessSyncIfReady(context)
            if (!ok) {
                SyncWorker.enqueueImmediate(context)
            }
        }
    }

    suspend fun backfillAndTriggerImmediateSync(context: Context): Pair<Int, Boolean> {
        val ctx = context.applicationContext
        init(ctx)
        val db = UdhaarDatabase.getInstance(ctx)
        val tokenStore = EncryptedTokenStore(ctx)
        val enqueuer = SyncEnqueuer(dao = db.udhaarDao(), deviceId = tokenStore.getDeviceId())
        val backfilled = enqueuer.enqueueAllLocalOnlyRows()
        val ok = runInProcessSyncIfReady(ctx)
        if (!ok) {
            SyncWorker.enqueueImmediate(ctx)
        }
        return backfilled to ok
    }

    fun triggerImmediateSync(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        scope.launch {
            val ok = runInProcessSyncIfReady(ctx)
            if (!ok) {
                SyncWorker.enqueueImmediate(ctx)
            }
        }
    }

    enum class ManualRefreshOutcome {
        SYNCED,
        QUEUED,
        LOCAL_ONLY
    }

    suspend fun runManualPullToRefreshSync(context: Context): ManualRefreshOutcome {
        val ctx = context.applicationContext
        init(ctx)
        val tokenStore = EncryptedTokenStore(ctx)
        if (!tokenStore.isCloudSyncEnabled() || tokenStore.getUserId().isNullOrBlank()) {
            return ManualRefreshOutcome.LOCAL_ONLY
        }
        val ok = runInProcessSyncIfReady(ctx)
        if (!ok) {
            SyncWorker.enqueueImmediate(ctx)
            return ManualRefreshOutcome.QUEUED
        }
        return ManualRefreshOutcome.SYNCED
    }

    fun syncUserProfileNow(context: Context) {
        val ctx = context.applicationContext
        scope.launch {
            syncUserProfileBlocking(ctx)
        }
    }

    suspend fun syncUserProfileBlocking(context: Context): Boolean {
        val ctx = context.applicationContext
        val tokenStore = EncryptedTokenStore(ctx)
        val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull() ?: return false
        if (auth.currentUser == null || auth.currentUser?.isAnonymous == true) return false
        val firestore = FirebaseModule.getFirestore(ctx) ?: return false
        val transport = FirestoreSyncTransport(
            firestoreOverride = firestore,
            authOverride = auth,
            tokenStore = tokenStore
        )
        return syncUserProfileInternal(ctx, tokenStore, transport)
    }

    private suspend fun syncUserProfileInternal(
        context: Context,
        tokenStore: EncryptedTokenStore,
        transport: FirestoreSyncTransport
    ): Boolean {
        return runCatching {
            val settingsRepo = SettingsRepository(context)
            // 1. Pull remote profile first to hydrate any missing fields on a fresh/second device
            val remote = transport.pullUserProfile()
            if (remote != null) {
                settingsRepo.applyRemoteUserProfile(
                    displayName = remote.displayName,
                    phoneNumber = remote.phoneNumber,
                    upiId = remote.upiId,
                    defaultCurrency = remote.defaultCurrency
                )
                if (remote.phoneNumber.isNotBlank() && tokenStore.getPhoneNumber().isNullOrBlank()) {
                    val uid = remote.uid.ifBlank { tokenStore.getUserId().orEmpty() }
                    if (uid.isNotBlank()) {
                        tokenStore.saveSession(
                            authToken = tokenStore.getAuthToken() ?: "firebase_$uid",
                            userId = uid,
                            phoneNumber = remote.phoneNumber,
                            email = remote.email.ifBlank { tokenStore.getEmail().orEmpty() }.ifBlank { null }
                        )
                    }
                }
            }

            // 2. Push the merged local profile (name, phone number, UPI ID, currency) to /users/{uid} and /user_profiles/{uid}
            val merged = settingsRepo.userSettings.first()
            val uid = tokenStore.getUserId().orEmpty()
                .ifBlank { runCatching { FirebaseAuth.getInstance().currentUser?.uid.orEmpty() }.getOrDefault("") }
            val effectiveEmail = merged.cloudUserEmail.ifBlank { tokenStore.getEmail().orEmpty() }
            val effectivePhone = merged.phoneNumber.ifBlank { tokenStore.getPhoneNumber().orEmpty() }
            val effectiveName = settingsRepo.resolveSelfDisplayName(merged)

            transport.pushUserProfile(
                CloudUserSyncProfile(
                    uid = uid,
                    displayName = effectiveName,
                    email = effectiveEmail,
                    phoneNumber = effectivePhone,
                    upiId = merged.upiId,
                    defaultCurrency = merged.defaultCurrency.code,
                    cloudSyncEnabled = tokenStore.isCloudSyncEnabled(),
                    deviceId = tokenStore.getDeviceId()
                )
            )

            if (uid.isNotBlank()) {
                val fcmToken = settingsRepo.resolveCurrentFcmToken()
                VerificationCloudRepository(context).upsertUserProfile(
                    CloudUserProfile(
                        userId = uid,
                        displayName = effectiveName.ifBlank { "Udhaar User" },
                        phoneNumber = effectivePhone,
                        upiId = merged.upiId,
                        photoUri = merged.profilePhotoUri,
                        fcmToken = fcmToken
                    )
                )
            }
            true
        }.getOrDefault(false)
    }

    fun onAppForegrounded(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        registerNetworkCallback(ctx)
        scope.launch {
            val tokenStore = EncryptedTokenStore(ctx)
            val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()

            if (auth?.currentUser != null) {
                try {
                    val uid = FirestoreSyncTransport.reloadAndVerifyAuthUser(auth, tokenStore)
                    if (tokenStore.isCloudSyncEnabled()) {
                        attachSnapshotListeners(ctx, uid)
                        val ok = runInProcessSyncIfReady(ctx)
                        if (!ok) {
                            SyncWorker.enqueueImmediate(ctx)
                        }
                    } else {
                        detachSnapshotListeners()
                    }
                } catch (e: SyncTransportException) {
                    if (tokenStore.isCloudSyncEnabled()) {
                        // Only persist non-network auth/verification errors here; transient network
                        // blips on foreground are retried cleanly by WorkManager once online.
                        if (e.syncError !is SyncError.Network) {
                            tokenStore.setLastSyncError(
                                code = e.syncError.code,
                                message = e.syncError.userMessage,
                                fix = e.syncError.fixSuggestion
                            )
                        } else {
                            SyncWorker.enqueueImmediate(ctx)
                        }
                    }
                    if (e.syncError is SyncError.Unauthenticated || e.syncError is SyncError.EmailNotVerified) {
                        detachSnapshotListeners()
                    }
                }
            } else {
                detachSnapshotListeners()
            }
        }
    }

    fun onAppBackgrounded() {
        detachSnapshotListeners()
        unregisterNetworkCallback()
    }

    /**
     * Runs a serialized sync cycle guarded by [syncMutex] so WorkManager's [SyncWorker]
     * and foreground triggers never write concurrently to the same Firestore documents.
     */
    suspend fun runSerializedWorkerSync(
        context: Context,
        syncRepository: SyncRepository
    ): Boolean = syncMutex.withLock {
        runCatching { syncUserProfileBlocking(context) }
        syncRepository.sync()
    }

    private suspend fun runInProcessSyncIfReady(context: Context): Boolean {
        val tokenStore = EncryptedTokenStore(context)
        if (!tokenStore.isCloudSyncEnabled() || tokenStore.getUserId().isNullOrBlank()) {
            return false
        }
        if (!syncInFlight.compareAndSet(false, true)) {
            // Another sync is already running; let it finish rather than failing or racing.
            return true
        }
        return try {
            syncMutex.withLock {
                val db = UdhaarDatabase.getInstance(context)
                val transport = FirestoreSyncTransport(
                    firestoreOverride = FirebaseModule.getFirestore(context),
                    tokenStore = tokenStore
                )
                syncUserProfileInternal(context, tokenStore, transport)
                val enqueuer = SyncEnqueuer(dao = db.udhaarDao(), deviceId = tokenStore.getDeviceId())
                val repo = SyncRepository(
                    dao = db.udhaarDao(),
                    outboxDao = db.syncOutboxDao(),
                    transport = transport,
                    tokenStore = tokenStore,
                    syncEnqueuer = enqueuer
                )
                repo.sync()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val err = FirestoreSyncTransport.mapThrowableToSyncError(t)
            tokenStore.setLastSyncError(err.code, err.userMessage, err.fixSuggestion)
            false
        } finally {
            syncInFlight.set(false)
        }
    }

    private fun attachSnapshotListeners(context: Context, uid: String) {
        synchronized(listenersLock) {
            if (listeningUid == uid && activeListeners.isNotEmpty()) {
                return
            }
            detachSnapshotListenersLocked()
            val firestore = FirebaseModule.getFirestore(context) ?: return

            val userDoc = firestore.collection("users").document(uid)
            val collections = listOf(
                "people" to "person",
                "records" to "record",
                "plans" to "plan",
                "events" to "payment"
            )

            for ((collectionName, defaultEntity) in collections) {
                val registration = userDoc
                    .collection(collectionName)
                    .orderBy("updatedAtMs", Query.Direction.ASCENDING)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            val mapped = FirestoreSyncTransport.mapThrowableToSyncError(error)
                            com.jyotirmoyb.udhaar.util.SafeLogger.w(
                                "SyncTriggerManager",
                                "Snapshot listener error on $collectionName (${mapped.code}): ${error.message}"
                            )
                            if (mapped is SyncError.PermissionDenied || mapped is SyncError.ResourceExhausted) {
                                runCatching {
                                    EncryptedTokenStore(context).setLastSyncError(
                                        mapped.code,
                                        mapped.userMessage,
                                        mapped.fixSuggestion
                                    )
                                }
                            }
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        if (snapshot.metadata.hasPendingWrites()) return@addSnapshotListener
                        val fromServer = !snapshot.metadata.isFromCache
                        val changedDocs = snapshot.documentChanges
                            .filter {
                                it.type == DocumentChange.Type.ADDED ||
                                    it.type == DocumentChange.Type.MODIFIED ||
                                    it.type == DocumentChange.Type.REMOVED
                            }
                            .mapNotNull { change ->
                                val entry = FirestoreSyncTransport.documentToDeltaEntry(
                                    entity = defaultEntity,
                                    doc = change.document,
                                    fallbackCursor = System.currentTimeMillis()
                                )
                                if (change.type == DocumentChange.Type.REMOVED && entry != null) {
                                    entry.copy(op = "DELETE")
                                } else {
                                    entry
                                }
                            }
                        if (changedDocs.isNotEmpty() || fromServer) {
                            scope.launch {
                                applyLiveSnapshotDeltas(context, changedDocs, fromServer)
                            }
                        }
                    }
                activeListeners.add(registration)
            }
            listeningUid = uid
        }
    }

    private suspend fun applyLiveSnapshotDeltas(
        context: Context,
        entries: List<SyncDeltaEntryDto>,
        fromServer: Boolean = false
    ) {
        val tokenStore = EncryptedTokenStore(context)
        if (!tokenStore.isCloudSyncEnabled() || tokenStore.getUserId().isNullOrBlank()) return
        val db = UdhaarDatabase.getInstance(context)
        if (entries.isNotEmpty()) {
            val repo = SyncRepository(
                dao = db.udhaarDao(),
                outboxDao = db.syncOutboxDao(),
                transport = FirestoreSyncTransport(
                    firestoreOverride = FirebaseModule.getFirestore(context),
                    tokenStore = tokenStore
                ),
                tokenStore = tokenStore,
                syncEnqueuer = SyncEnqueuer(dao = db.udhaarDao(), deviceId = tokenStore.getDeviceId())
            )
            runCatching {
                repo.applyRemoteDeltas(entries)
                tokenStore.setLastSyncTimestamp(System.currentTimeMillis())
            }
        }
        // If we just received a live server snapshot while a stale NETWORK error was stored
        // and outbox is empty, clear the stale NETWORK error immediately.
        if (fromServer && tokenStore.getLastSyncErrorCode().equals("NETWORK", ignoreCase = true)) {
            val pending = runCatching {
                db.syncOutboxDao().getAllSnapshot()
                    .count { it.entity != "guest_action_sync" && (it.status == "PENDING" || it.status == "FAILED") }
            }.getOrDefault(0)
            if (pending == 0) {
                tokenStore.clearLastSyncError()
            }
        }
    }

    private fun detachSnapshotListeners() {
        synchronized(listenersLock) {
            detachSnapshotListenersLocked()
        }
    }

    private fun detachSnapshotListenersLocked() {
        activeListeners.forEach { reg ->
            runCatching { reg.remove() }
        }
        activeListeners.clear()
        listeningUid = null
    }

    private fun registerNetworkCallback(context: Context) {
        if (networkCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkWasLost.set(false)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                networkWasLost.set(true)
            }

            override fun onAvailable(network: Network) {
                // Ignore the immediate initial callback Android fires on registration while already online;
                // only trigger recovery sync after an actual disconnect or when an error/outbox is pending.
                val recovered = networkWasLost.compareAndSet(true, false)
                val tokenStore = EncryptedTokenStore(context)
                if (!tokenStore.isCloudSyncEnabled() || tokenStore.getUserId().isNullOrBlank()) return
                val hasPendingError = !tokenStore.getLastSyncErrorCode().isNullOrBlank()
                if (!recovered && !hasPendingError) return

                networkSyncJob?.cancel()
                networkSyncJob = scope.launch {
                    delay(NETWORK_RECOVERY_DEBOUNCE_MS)
                    runInProcessSyncIfReady(context)
                }
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        val ctx = appContext ?: return
        val callback = networkCallback ?: return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.unregisterNetworkCallback(callback)
        }
        networkCallback = null
    }
}
