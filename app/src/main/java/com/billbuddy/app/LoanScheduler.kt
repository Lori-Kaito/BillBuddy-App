package com.billbuddy.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

object LoanScheduler {

    const val CHANNEL_ID = "billbuddy_loan_reminders"
    private const val CHANNEL_NAME = "Loan & Installment Reminders"
    private const val EXTRA_EXPENSE_ID = "extra_loan_expense_id"
    private const val EXTRA_IS_EARLY = "extra_loan_is_early"
    private const val EXTRA_DAYS_BEFORE = "extra_loan_days_before"

    private const val PREFS_NAME = "billbuddy_loan_reminder_prefs"
    private const val KEY_EARLY_DAYS = "early_reminder_days"
    private const val KEY_DUE_DAY_ENABLED = "due_day_reminder_enabled"

    private const val EARLY_REQUEST_CODE_OFFSET = 500_000
    private const val EARLY_NOTIFICATION_ID_OFFSET = 500_000

    const val FREQ_ONE_TIME = "ONE_TIME"
    const val FREQ_MONTHLY = "MONTHLY"
    const val FREQ_YEARLY = "YEARLY"

    fun getEarlyReminderDays(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_EARLY_DAYS, 3)
    }

    fun setEarlyReminderDays(context: Context, days: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_EARLY_DAYS, days.coerceAtLeast(0))
            .apply()
    }

    fun isDueDayReminderEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DUE_DAY_ENABLED, true)
    }

    fun setDueDayReminderEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DUE_DAY_ENABLED, enabled)
            .apply()
    }

    fun formatEarlyReminderLabel(days: Int): String {
        return when (days) {
            0 -> "Off (No early alert)"
            1 -> "1 day before"
            7 -> "1 week before"
            else -> "$days days before"
        }
    }

    /**
     * Computes the next due date anchored to the original start date so shorter months
     * (e.g., Feb 28) never permanently shift future 30th/31st due dates.
     */
    fun calculateNextDueDate(
        startDate: Date,
        frequency: String?,
        paidInstallments: Int,
        totalInstallments: Int
    ): Date? {
        if (totalInstallments <= 0 || paidInstallments >= totalInstallments) return null

        val cal = Calendar.getInstance().apply {
            time = startDate
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (frequency == FREQ_ONE_TIME) {
            return cal.time
        }

        val offset = paidInstallments.coerceAtLeast(0)
        if (frequency == FREQ_YEARLY) {
            cal.add(Calendar.YEAR, offset)
        } else {
            cal.add(Calendar.MONTH, offset)
        }
        return cal.time
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Reminds you before and on the day loan payments are due"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun scheduleLoanReminder(context: Context, expense: Expense) {
        cancelLoanReminder(context, expense.id)

        if (!expense.isLoan || expense.id == 0L) return

        val dueDate = expense.nextDueDate
        if (dueDate == null || expense.paidInstallments >= expense.totalInstallments) {
            return
        }

        createNotificationChannel(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()

        // 1. Schedule the early heads-up notification if enabled and still in the future
        val earlyDays = getEarlyReminderDays(context)
        if (earlyDays > 0) {
            val earlyCal = Calendar.getInstance().apply {
                time = dueDate
                add(Calendar.DAY_OF_YEAR, -earlyDays)
            }
            val earlyTriggerAt = earlyCal.timeInMillis
            if (earlyTriggerAt > now) {
                val earlyIntent = buildPendingIntent(
                    context = context,
                    expenseId = expense.id,
                    isEarly = true,
                    daysBefore = earlyDays
                )
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    earlyTriggerAt,
                    earlyIntent
                )
            }
        }

        // 2. Schedule the payment-day notification if enabled
        if (isDueDayReminderEnabled(context)) {
            val dueTriggerAt = if (dueDate.time <= now) {
                now + 10_000L
            } else {
                dueDate.time
            }
            val dueIntent = buildPendingIntent(
                context = context,
                expenseId = expense.id,
                isEarly = false,
                daysBefore = 0
            )
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                dueTriggerAt,
                dueIntent
            )
        }
    }

    suspend fun rescheduleAllActiveLoans(context: Context) {
        withContext(Dispatchers.IO) {
            val db = BillBuddyDatabase.getDatabase(context)
            val activeLoans = db.expenseDao().getActiveLoansSync()
            activeLoans.forEach { loan ->
                scheduleLoanReminder(context, loan)
            }
        }
    }

    fun cancelLoanReminder(context: Context, expenseId: Long) {
        if (expenseId == 0L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildPendingIntent(context, expenseId, isEarly = true, daysBefore = 0))
        alarmManager.cancel(buildPendingIntent(context, expenseId, isEarly = false, daysBefore = 0))
    }

    private fun buildPendingIntent(
        context: Context,
        expenseId: Long,
        isEarly: Boolean,
        daysBefore: Int
    ): PendingIntent {
        val intent = Intent(context, LoanReminderReceiver::class.java).apply {
            putExtra(EXTRA_EXPENSE_ID, expenseId)
            putExtra(EXTRA_IS_EARLY, isEarly)
            putExtra(EXTRA_DAYS_BEFORE, daysBefore)
        }
        val requestCode = if (isEarly) {
            expenseId.toInt() + EARLY_REQUEST_CODE_OFFSET
        } else {
            expenseId.toInt()
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showLoanNotification(
        context: Context,
        expense: Expense,
        isEarly: Boolean = false,
        daysBefore: Int = 0
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        createNotificationChannel(context)

        val isOneTime = expense.loanFrequency == FREQ_ONE_TIME || expense.totalInstallments == 1
        val remaining = (expense.totalInstallments - expense.paidInstallments).coerceAtLeast(0)
        val unitLabel = if (expense.loanFrequency == FREQ_YEARLY) "year(s)" else "month(s)"
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

        val notificationId = if (isEarly) {
            expense.id.toInt() + EARLY_NOTIFICATION_ID_OFFSET
        } else {
            expense.id.toInt()
        }

        val tapIntent = Intent(context, PersonalHistoryActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId + 100_000,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title: String
        val body: String
        if (isEarly) {
            val whenLabel = if (daysBefore == 1) "Tomorrow" else "In $daysBefore Days"
            val dueDateStr = expense.nextDueDate?.let {
                SimpleDateFormat("MMM dd, yyyy", Locale.US).format(it)
            } ?: "upcoming due date"
            title = "Upcoming Loan ($whenLabel): ${expense.title}"
            body = if (isOneTime) {
                "${format.format(expense.amount)} due on $dueDateStr • One-time loan"
            } else {
                "${format.format(expense.amount)} due on $dueDateStr • $remaining $unitLabel left (${expense.paidInstallments}/${expense.totalInstallments} paid)"
            }
        } else {
            title = "Loan Payment Due Today: ${expense.title}"
            body = if (isOneTime) {
                "${format.format(expense.amount)} due today • One-time loan"
            } else {
                "${format.format(expense.amount)} due today • $remaining $unitLabel remaining (${expense.paidInstallments}/${expense.totalInstallments} paid)"
            }
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}

class LoanReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expenseId = intent.getLongExtra("extra_loan_expense_id", 0L)
        if (expenseId == 0L) return
        val isEarly = intent.getBooleanExtra("extra_loan_is_early", false)
        val daysBefore = intent.getIntExtra("extra_loan_days_before", 0)

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = BillBuddyDatabase.getDatabase(context)
                val expense = db.expenseDao().getExpenseById(expenseId)
                if (expense != null && expense.isLoan && expense.paidInstallments < expense.totalInstallments) {
                    LoanScheduler.showLoanNotification(
                        context = context,
                        expense = expense,
                        isEarly = isEarly,
                        daysBefore = daysBefore
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class LoanBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                LoanScheduler.rescheduleAllActiveLoans(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}