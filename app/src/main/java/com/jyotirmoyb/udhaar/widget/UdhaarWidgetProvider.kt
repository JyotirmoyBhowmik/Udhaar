package com.jyotirmoyb.udhaar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.jyotirmoyb.udhaar.MainActivity
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.TransactionType
import com.jyotirmoyb.udhaar.data.UdhaarDatabase
import com.jyotirmoyb.udhaar.data.UdhaarTransaction
import com.jyotirmoyb.udhaar.data.repository.SettingsRepository
import com.jyotirmoyb.udhaar.notification.ReminderReceiver
import com.jyotirmoyb.udhaar.security.EncryptedStorageManager
import com.jyotirmoyb.udhaar.util.InterestCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class WidgetLedgerSnapshot(
    val currency: CurrencyType,
    val toReceive: Double,
    val toPay: Double,
    val overdueCount: Int
)

class UdhaarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        updateWidgetsInternal(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            onComplete = { pendingResult.finish() }
        )
    }

    companion object {
        const val EXTRA_OPEN_ADD_UDHAAR = "extra_open_add_udhaar"
        private const val REQUEST_CODE_OPEN_APP = 1001
        private const val REQUEST_CODE_QUICK_ADD = 1002

        fun computeWidgetSnapshot(
            transactions: List<UdhaarTransaction>,
            defaultCurrency: CurrencyType,
            nowMillis: Long = System.currentTimeMillis()
        ): WidgetLedgerSnapshot {
            val active = transactions.filter { !it.isSettled }
            val hasActiveInDefault = active.any { it.currency == defaultCurrency }
            val displayCurrency = if (hasActiveInDefault || active.isEmpty()) {
                defaultCurrency
            } else {
                active.first().currency
            }

            var toReceive = 0.0
            var toPay = 0.0
            var overdueCount = 0

            for (tx in active) {
                val summary = InterestCalculator.calculate(tx, nowMillis)
                if (tx.currency == displayCurrency) {
                    if (tx.transactionType == TransactionType.GIVEN) {
                        toReceive += summary.netBalanceDue.coerceAtLeast(0.0)
                    } else {
                        toPay += summary.netBalanceDue.coerceAtLeast(0.0)
                    }
                }
                val exp = tx.expiryDateMillis
                if (exp != null && exp > 0L && exp < nowMillis) {
                    overdueCount++
                }
            }

            return WidgetLedgerSnapshot(
                currency = displayCurrency,
                toReceive = toReceive,
                toPay = toPay,
                overdueCount = overdueCount
            )
        }

        fun updateAllWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, UdhaarWidgetProvider::class.java)
            val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
            if (allWidgetIds.isNotEmpty()) {
                updateWidgetsInternal(context, appWidgetManager, allWidgetIds)
            }
        }

        private fun updateWidgetsInternal(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            onComplete: (() -> Unit)? = null
        ) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    runCatching {
                        val db = UdhaarDatabase.getInstance(context)
                        val dao = db.udhaarDao()
                        val transactions = dao.getAllTransactions().first()
                        val defaultCurrency = runCatching {
                            SettingsRepository(context).userSettings.first().defaultCurrency
                        }.getOrDefault(CurrencyType.INR)

                        val snapshot = computeWidgetSnapshot(
                            transactions = transactions,
                            defaultCurrency = defaultCurrency
                        )

                        val isAmountsHidden = EncryptedStorageManager.isAmountsHidden(context)
                        val formattedReceive = InterestCalculator.formatCurrencyPrivacy(
                            snapshot.toReceive,
                            snapshot.currency,
                            isAmountsHidden
                        )
                        val formattedPay = InterestCalculator.formatCurrencyPrivacy(
                            snapshot.toPay,
                            snapshot.currency,
                            isAmountsHidden
                        )
                        val badgeLabel = if (snapshot.overdueCount > 0) {
                            context.getString(R.string.widget_overdue_fmt, snapshot.overdueCount)
                        } else {
                            context.getString(R.string.widget_all_clear)
                        }
                        val badgeBgRes = if (snapshot.overdueCount > 0) {
                            R.drawable.bg_widget_pill_overdue
                        } else {
                            R.drawable.bg_widget_pill_clear
                        }

                        val openAppIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                        val openAppPendingIntent = PendingIntent.getActivity(
                            context,
                            REQUEST_CODE_OPEN_APP,
                            openAppIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )

                        val quickAddIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            putExtra(EXTRA_OPEN_ADD_UDHAAR, true)
                        }
                        val quickAddPendingIntent = PendingIntent.getActivity(
                            context,
                            REQUEST_CODE_QUICK_ADD,
                            quickAddIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )

                        for (widgetId in appWidgetIds) {
                            val views = RemoteViews(context.packageName, R.layout.widget_udhaar_summary)
                            views.setTextViewText(R.id.widget_total_receive, formattedReceive)
                            views.setTextViewText(R.id.widget_total_pay, formattedPay)
                            views.setTextViewText(R.id.widget_overdue_badge, badgeLabel)
                            views.setInt(R.id.widget_overdue_badge, "setBackgroundResource", badgeBgRes)
                            views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent)
                            views.setOnClickPendingIntent(R.id.widget_add_button, quickAddPendingIntent)
                            appWidgetManager.updateAppWidget(widgetId, views)
                        }

                        if (snapshot.overdueCount > 0) {
                            ReminderReceiver.checkAndSendOverdueDigest(
                                context,
                                snapshot.overdueCount,
                                snapshot.toReceive
                            )
                        }
                    }
                } finally {
                    onComplete?.invoke()
                }
            }
        }
    }
}
