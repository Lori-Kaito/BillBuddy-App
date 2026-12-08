package com.billbuddy.app.network

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.billbuddy.app.FriendsActivity
import com.billbuddy.app.GroupsActivity
import com.billbuddy.app.R

object AppNotificationHelper {

    private const val CHANNEL_ID = "billbuddy_social_updates"
    private const val CHANNEL_NAME = "Friends & Shared Groups"
    private const val PREFS_NAME = "bb_notification_state"

    private const val KEY_INITIALIZED = "baseline_initialized"
    private const val KEY_SEEN_INCOMING_REQ = "seen_incoming_req"
    private const val KEY_SEEN_FRIENDS = "seen_friends"
    private const val KEY_SEEN_GROUPS = "seen_groups"
    private const val KEY_SEEN_GROUP_EXPENSES = "seen_group_expenses"
    private const val KEY_SEEN_PAID_SPLITS = "seen_paid_splits"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts for friend requests, shared groups, and group expenses"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    /** Clears stored notification history on sign-out so the next login starts fresh. */
    fun resetBaseline(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    /**
     * Compares newly synced items against previously seen IDs and fires notifications
     * only for newly arrived items after the initial login sync.
     */
    fun processSyncUpdates(
        context: Context,
        incomingRequests: List<Pair<String, String>>, // (friendshipId, displayName)
        friends: List<Pair<String, String>>,          // (syncCode, displayName)
        sharedGroups: List<Pair<String, String>>,     // (groupUuid, "groupName|ownerName")
        groupExpenses: List<Pair<String, String>>,    // (expenseUuid, "title|groupName|formattedAmount")
        paidSplits: List<Pair<String, String>>        // (splitId, "memberName|groupName|formattedAmount")
    ) {
        ensureChannel(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isInitialized = prefs.getBoolean(KEY_INITIALIZED, false)

        val currentReqIds = incomingRequests.map { it.first }.toSet()
        val currentFriendIds = friends.map { it.first }.toSet()
        val currentGroupIds = sharedGroups.map { it.first }.toSet()
        val currentExpenseIds = groupExpenses.map { it.first }.toSet()
        val currentPaidSplitIds = paidSplits.map { it.first }.toSet()

        if (!isInitialized) {
            prefs.edit()
                .putBoolean(KEY_INITIALIZED, true)
                .putStringSet(KEY_SEEN_INCOMING_REQ, currentReqIds)
                .putStringSet(KEY_SEEN_FRIENDS, currentFriendIds)
                .putStringSet(KEY_SEEN_GROUPS, currentGroupIds)
                .putStringSet(KEY_SEEN_GROUP_EXPENSES, currentExpenseIds)
                .putStringSet(KEY_SEEN_PAID_SPLITS, currentPaidSplitIds)
                .apply()
            return
        }

        val seenReq = prefs.getStringSet(KEY_SEEN_INCOMING_REQ, emptySet()).orEmpty()
        val seenFriends = prefs.getStringSet(KEY_SEEN_FRIENDS, emptySet()).orEmpty()
        val seenGroups = prefs.getStringSet(KEY_SEEN_GROUPS, emptySet()).orEmpty()
        val seenExpenses = prefs.getStringSet(KEY_SEEN_GROUP_EXPENSES, emptySet()).orEmpty()
        val seenSplits = prefs.getStringSet(KEY_SEEN_PAID_SPLITS, emptySet()).orEmpty()

        // 1. New incoming friend requests
        incomingRequests.filter { it.first !in seenReq }.forEach { (id, name) ->
            sendNotification(
                context = context,
                notificationId = ("req_$id").hashCode(),
                title = "New Friend Request",
                message = "$name sent you a friend request.",
                targetActivity = FriendsActivity::class.java
            )
        }

        // 2. Accepted friend requests
        friends.filter { it.first !in seenFriends }.forEach { (code, name) ->
            sendNotification(
                context = context,
                notificationId = ("friend_$code").hashCode(),
                title = "Friend Added",
                message = "You and $name are now friends on BillBuddy!",
                targetActivity = FriendsActivity::class.java
            )
        }

        // 3. Groups shared with you
        sharedGroups.filter { it.first !in seenGroups }.forEach { (uuid, info) ->
            val parts = info.split("|")
            val groupName = parts.getOrElse(0) { "A group" }
            val ownerName = parts.getOrElse(1) { "A friend" }
            sendNotification(
                context = context,
                notificationId = ("grp_$uuid").hashCode(),
                title = "New Shared Group",
                message = "$ownerName shared \"$groupName\" with you.",
                targetActivity = GroupsActivity::class.java
            )
        }

        // 4. New group expenses
        groupExpenses.filter { it.first !in seenExpenses }.forEach { (uuid, info) ->
            val parts = info.split("|")
            val expTitle = parts.getOrElse(0) { "Expense" }
            val groupName = parts.getOrElse(1) { "Group" }
            val amount = parts.getOrElse(2) { "" }
            sendNotification(
                context = context,
                notificationId = ("gexp_$uuid").hashCode(),
                title = "New Expense in $groupName",
                message = "$expTitle ($amount) was added.",
                targetActivity = GroupsActivity::class.java
            )
        }

        // 5. Group splits marked paid
        paidSplits.filter { it.first !in seenSplits }.forEach { (splitId, info) ->
            val parts = info.split("|")
            val memberName = parts.getOrElse(0) { "A member" }
            val groupName = parts.getOrElse(1) { "Group" }
            val amount = parts.getOrElse(2) { "" }
            sendNotification(
                context = context,
                notificationId = ("split_$splitId").hashCode(),
                title = "Split Marked Paid",
                message = "$memberName paid their $amount share in $groupName.",
                targetActivity = GroupsActivity::class.java
            )
        }

        // Save updated state
        prefs.edit()
            .putStringSet(KEY_SEEN_INCOMING_REQ, seenReq + currentReqIds)
            .putStringSet(KEY_SEEN_FRIENDS, seenFriends + currentFriendIds)
            .putStringSet(KEY_SEEN_GROUPS, seenGroups + currentGroupIds)
            .putStringSet(KEY_SEEN_GROUP_EXPENSES, seenExpenses + currentExpenseIds)
            .putStringSet(KEY_SEEN_PAID_SPLITS, seenSplits + currentPaidSplitIds)
            .apply()
    }

    private fun sendNotification(
        context: Context,
        notificationId: Int,
        title: String,
        message: String,
        targetActivity: Class<*>
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val intent = Intent(context, targetActivity).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}