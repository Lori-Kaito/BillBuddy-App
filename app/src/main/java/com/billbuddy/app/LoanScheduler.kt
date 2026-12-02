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
import java.text.NumberFormat
import java.util.*

object LoanScheduler {

    const val CHANNEL_ID = "billbuddy_loan_reminders"
    private const val CHANNEL_NAME = "Loan & Installment Reminders"
    private const val EXTRA_EXPENSE_ID = "extra_loan_expense_id"

    const val FREQ_MONTHLY = "MONTHLY"
    const val FREQ_YEARLY = "YEARLY"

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
                description = "Reminds you when monthly or yearly loan payments are due"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun scheduleLoanReminder(context: Context, expense: Expense) {
        if (!expense.isLoan || expense.id == 0L) return

        val dueDate = expense.nextDueDate
        if (dueDate == null || expense.paidInstallments >= expense.totalInstallments) {
            cancelLoanReminder(context, expense.id)
            return
        }

        createNotificationChannel(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildPendingIntent(context, expense.id)

        val now = System.currentTimeMillis()
        val triggerAt = if (dueDate.time <= now) {
            // If due date is today or earlier, trigger shortly so the user gets an immediate reminder
            now + 10_000L
        } else {
            dueDate.time
        }

        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAt,
            pendingIntent
        )
    }

    fun cancelLoanReminder(context: Context, expenseId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildPendingIntent(context, expenseId))
    }

    private fun buildPendingIntent(context: Context, expenseId: Long): PendingIntent {
        val intent = Intent(context, LoanReminderReceiver::class.java).apply {
            putExtra(EXTRA_EXPENSE_ID, expenseId)
        }
        return PendingIntent.getBroadcast(
            context,
            expenseId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showLoanNotification(context: Context, expense: Expense) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        createNotificationChannel(context)

        val remaining = (expense.totalInstallments - expense.paidInstallments).coerceAtLeast(0)
        val unitLabel = if (expense.loanFrequency == FREQ_YEARLY) "year(s)" else "month(s)"
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

        val tapIntent = Intent(context, PersonalHistoryActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            expense.id.toInt() + 100_000,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle("Loan Payment Due: ${expense.title}")
            .setContentText("${format.format(expense.amount)} due • $remaining $unitLabel remaining (${expense.paidInstallments}/${expense.totalInstallments} paid)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(expense.id.toInt(), notification)
    }
}

class LoanReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expenseId = intent.getLongExtra("extra_loan_expense_id", 0L)
        if (expenseId == 0L) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = BillBuddyDatabase.getDatabase(context)
                val expense = db.expenseDao().getExpenseById(expenseId)
                if (expense != null && expense.isLoan && expense.paidInstallments < expense.totalInstallments) {
                    LoanScheduler.showLoanNotification(context, expense)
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
                val db = BillBuddyDatabase.getDatabase(context)
                val activeLoans = db.expenseDao().getActiveLoansSync()
                activeLoans.forEach { loan ->
                    LoanScheduler.scheduleLoanReminder(context, loan)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}