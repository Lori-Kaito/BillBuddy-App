package com.billbuddy.app

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch

object FriendsDialogHelper {

    fun showFriendsDialog(
        activity: AppCompatActivity,
        syncManager: SyncManager,
        onUpdated: (() -> Unit)? = null
    ) {
        val prefs = SyncPrefs(activity)
        if (!prefs.isPaired) {
            Toast.makeText(activity, "Sign in to BillBuddy Cloud first to add friends", Toast.LENGTH_SHORT).show()
            return
        }

        val density = activity.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, pad)
        }

        val tilSearch = TextInputLayout(activity).apply {
            hint = "Friend's Email, Username, or Sync Code"
        }
        val etSearch = TextInputEditText(activity)
        tilSearch.addView(etSearch)
        root.addView(tilSearch)

        val btnSend = MaterialButton(activity).apply {
            text = "Send Friend Request"
        }
        root.addView(btnSend)

        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        val tvLoading = TextView(activity).apply {
            text = "Loading friends..."
        }
        listContainer.addView(tvLoading)

        val scroll = ScrollView(activity).apply {
            addView(listContainer)
        }
        root.addView(scroll)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Friends & Requests")
            .setView(root)
            .setNegativeButton("Close", null)
            .create()

        fun reloadFriends() {
            activity.lifecycleScope.launch {
                val res = syncManager.fetchFriends()
                listContainer.removeAllViews()
                res.onSuccess { data ->
                    if (data.incomingRequests.isNotEmpty()) {
                        listContainer.addView(sectionHeader(activity, "Incoming Requests"))
                        for (req in data.incomingRequests) {
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
                            }
                            val tvInfo = TextView(activity).apply {
                                text = "${req.displayName}\n${req.loginIdentifier ?: req.syncCode}"
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            val btnAccept = MaterialButton(activity).apply {
                                text = "Accept"
                                setOnClickListener {
                                    isEnabled = false
                                    activity.lifecycleScope.launch {
                                        syncManager.acceptFriendRequest(req.friendshipId).onSuccess {
                                            Toast.makeText(activity, "Accepted ${req.displayName}!", Toast.LENGTH_SHORT).show()
                                            reloadFriends()
                                            onUpdated?.invoke()
                                        }
                                    }
                                }
                            }
                            row.addView(tvInfo)
                            row.addView(btnAccept)
                            listContainer.addView(row)
                        }
                    }

                    listContainer.addView(sectionHeader(activity, "My Friends (${data.friends.size})"))
                    if (data.friends.isEmpty()) {
                        listContainer.addView(TextView(activity).apply {
                            text = "No friends added yet."
                            setPadding(0, (4 * density).toInt(), 0, (8 * density).toInt())
                        })
                    } else {
                        for (f in data.friends) {
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
                            }
                            val tvInfo = TextView(activity).apply {
                                text = "${f.displayName}\n${f.loginIdentifier ?: f.syncCode}"
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            val btnRemove = MaterialButton(activity).apply {
                                text = "Remove"
                                setBackgroundColor(ContextCompat.getColor(activity, android.R.color.holo_red_dark))
                                setOnClickListener {
                                    isEnabled = false
                                    activity.lifecycleScope.launch {
                                        syncManager.removeFriend(f.friendshipId).onSuccess {
                                            Toast.makeText(activity, "Removed ${f.displayName}", Toast.LENGTH_SHORT).show()
                                            reloadFriends()
                                            onUpdated?.invoke()
                                        }
                                    }
                                }
                            }
                            row.addView(tvInfo)
                            row.addView(btnRemove)
                            listContainer.addView(row)
                        }
                    }

                    if (data.outgoingRequests.isNotEmpty()) {
                        listContainer.addView(sectionHeader(activity, "Sent Requests"))
                        for (out in data.outgoingRequests) {
                            listContainer.addView(TextView(activity).apply {
                                text = "• ${out.displayName} (${out.loginIdentifier ?: out.syncCode}) — Pending"
                                setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
                            })
                        }
                    }
                }.onFailure { err ->
                    listContainer.addView(TextView(activity).apply {
                        text = err.message ?: "Failed to load friends"
                    })
                }
            }
        }

        btnSend.setOnClickListener {
            val idText = etSearch.text?.toString()?.trim().orEmpty()
            if (idText.isEmpty()) {
                Toast.makeText(activity, "Enter an email, username, or Sync Code", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            btnSend.isEnabled = false
            btnSend.text = "Sending..."
            activity.lifecycleScope.launch {
                val res = syncManager.sendFriendRequest(idText)
                btnSend.isEnabled = true
                btnSend.text = "Send Friend Request"
                res.onSuccess { resp ->
                    etSearch.setText("")
                    val msg = if (resp.status == "ACCEPTED") {
                        "You and ${resp.displayName} are now friends!"
                    } else {
                        "Friend request sent to ${resp.displayName}"
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    reloadFriends()
                    onUpdated?.invoke()
                }.onFailure { err ->
                    Toast.makeText(activity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        dialog.show()
        reloadFriends()
    }

    fun showShareGroupDialog(
        activity: AppCompatActivity,
        syncManager: SyncManager,
        groupUuid: String,
        groupName: String,
        currentMembers: List<GroupMember>,
        onShared: () -> Unit
    ) {
        val prefs = SyncPrefs(activity)
        if (!prefs.isPaired) {
            Toast.makeText(activity, "Sign in to BillBuddy Cloud first to share groups", Toast.LENGTH_SHORT).show()
            return
        }

        activity.lifecycleScope.launch {
            val friendsRes = syncManager.fetchFriends()
            friendsRes.onFailure { err ->
                Toast.makeText(activity, err.message, Toast.LENGTH_LONG).show()
            }.onSuccess { data ->
                val alreadyLinkedCodes = currentMembers.mapNotNull { it.linkedSyncCode }.toSet()
                val availableFriends = data.friends.filter { it.syncCode !in alreadyLinkedCodes }

                if (availableFriends.isEmpty()) {
                    val msg = if (data.friends.isEmpty()) {
                        "Add a friend first before sharing this group."
                    } else {
                        "All of your friends are already in this group!"
                    }
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("Share \"$groupName\"")
                        .setMessage(msg)
                        .setPositiveButton("Manage Friends") { _, _ ->
                            showFriendsDialog(activity, syncManager)
                        }
                        .setNegativeButton("Close", null)
                        .show()
                    return@onSuccess
                }

                val density = activity.resources.displayMetrics.density
                val pad = (16 * density).toInt()
                val container = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, (12 * density).toInt(), pad, 0)
                }

                container.addView(TextView(activity).apply {
                    text = "Select Friend:"
                    setTypeface(null, Typeface.BOLD)
                })
                val friendLabels = availableFriends.map {
                    "${it.displayName} (${it.loginIdentifier ?: it.syncCode})"
                }
                val spinnerFriend = Spinner(activity).apply {
                    adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, friendLabels)
                }
                container.addView(spinnerFriend)

                container.addView(TextView(activity).apply {
                    text = "Assign to Group Member:"
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, (12 * density).toInt(), 0, 0)
                })
                val unlinkedMembers = currentMembers.filter { it.linkedSyncCode.isNullOrBlank() }
                val slotLabels = listOf("+ Add as new member") + unlinkedMembers.map {
                    "Link to existing: ${it.name}"
                }
                val spinnerSlot = Spinner(activity).apply {
                    adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, slotLabels)
                }
                container.addView(spinnerSlot)

                MaterialAlertDialogBuilder(activity)
                    .setTitle("Share \"$groupName\"")
                    .setView(container)
                    .setPositiveButton("Share & Sync") { _, _ ->
                        val selectedFriend = availableFriends[spinnerFriend.selectedItemPosition]
                        val slotIdx = spinnerSlot.selectedItemPosition
                        val existingMemberUuid = if (slotIdx > 0) unlinkedMembers[slotIdx - 1].memberUuid else null

                        activity.lifecycleScope.launch {
                            syncManager.shareGroupWithFriend(
                                groupUuid = groupUuid,
                                friendSyncCode = selectedFriend.syncCode,
                                existingMemberUuid = existingMemberUuid
                            ).onSuccess { friendName ->
                                syncManager.syncNow()
                                Toast.makeText(activity, "Shared with $friendName!", Toast.LENGTH_SHORT).show()
                                onShared()
                            }.onFailure { err ->
                                Toast.makeText(activity, err.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun sectionHeader(activity: AppCompatActivity, title: String): View {
        val density = activity.resources.displayMetrics.density
        return TextView(activity).apply {
            text = title
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (10 * density).toInt(), 0, (4 * density).toInt())
        }
    }
}