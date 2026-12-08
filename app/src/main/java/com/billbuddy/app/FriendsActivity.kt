package com.billbuddy.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.billbuddy.app.databinding.ActivityFriendsBinding
import com.billbuddy.app.databinding.ItemFriendBinding
import com.billbuddy.app.network.FriendItem
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FriendsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFriendsBinding
    private lateinit var syncPrefs: SyncPrefs
    private lateinit var syncManager: SyncManager
    private lateinit var adapter: FriendsListAdapter

    companion object {
        private const val MENU_REFRESH_FRIENDS = 3001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFriendsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        syncPrefs = SyncPrefs(this)
        syncManager = SyncManager(this)

        setSupportActionBar(binding.toolbar)
        BottomNavHelper.setup(this, binding.bottomNav, R.id.nav_friends)

        adapter = FriendsListAdapter(
            syncPrefs = syncPrefs,
            onAcceptClick = { item -> acceptRequest(item) },
            onRemoveClick = { item, label -> confirmRemove(item, label) },
            onFriendClick = { item, sharedGroupNames -> showSharedGroupsDialog(item, sharedGroupNames) }
        )

        binding.rvFriends.layoutManager = LinearLayoutManager(this)
        binding.rvFriends.adapter = adapter

        binding.btnSendFriendRequest.setOnClickListener {
            sendRequest()
        }

        loadFriends()
    }

    override fun onResume() {
        super.onResume()
        BottomNavHelper.setup(this, binding.bottomNav, R.id.nav_friends)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val refreshItem = menu.add(Menu.NONE, MENU_REFRESH_FRIENDS, Menu.NONE, "Refresh")
        AppCompatResources.getDrawable(this, android.R.drawable.ic_popup_sync)?.mutate()?.let { icon ->
            DrawableCompat.setTint(icon, Color.WHITE)
            refreshItem.icon = icon
        }
        refreshItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    private fun sendRequest() {
        if (!syncPrefs.isPaired) {
            Toast.makeText(this, "Sign in to BillBuddy Cloud in Profile first", Toast.LENGTH_SHORT).show()
            return
        }

        val identifier = binding.etFriendIdentifier.text?.toString()?.trim().orEmpty()
        if (identifier.isEmpty()) {
            Toast.makeText(this, "Enter an email, username, or Sync Code", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnSendFriendRequest.isEnabled = false
        binding.btnSendFriendRequest.text = "Sending..."

        lifecycleScope.launch {
            val res = syncManager.sendFriendRequest(identifier)
            binding.btnSendFriendRequest.isEnabled = true
            binding.btnSendFriendRequest.text = "Send Friend Request"

            res.onSuccess { resp ->
                binding.etFriendIdentifier.setText("")
                val msg = if (resp.status == "ACCEPTED") {
                    "You and ${resp.displayName} are now friends!"
                } else {
                    "Friend request sent to ${resp.displayName}"
                }
                Toast.makeText(this@FriendsActivity, msg, Toast.LENGTH_SHORT).show()
                loadFriends()
            }.onFailure { err ->
                Toast.makeText(this@FriendsActivity, err.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadFriends() {
        if (!syncPrefs.isPaired) {
            binding.rvFriends.visibility = View.GONE
            binding.tvFriendsStatus.visibility = View.VISIBLE
            binding.tvFriendsStatus.text = "Sign in to BillBuddy Cloud in your Profile to add friends."
            return
        }

        binding.tvFriendsStatus.visibility = View.VISIBLE
        binding.tvFriendsStatus.text = "Loading friends..."

        lifecycleScope.launch {
            val res = syncManager.fetchFriends()
            res.onSuccess { data ->
                syncPrefs.bumpAvatarVersion()
                val sharedBySyncCode = withContext(Dispatchers.IO) {
                    val db = BillBuddyDatabase.getDatabase(this@FriendsActivity)
                    val map = mutableMapOf<String, MutableList<String>>()
                    for (grp in db.groupDao().getAllGroupsSync()) {
                        for (m in db.groupMemberDao().getGroupMembersSync(grp.id)) {
                            val code = m.linkedSyncCode ?: continue
                            map.getOrPut(code) { mutableListOf() }.add(grp.name)
                        }
                    }
                    map
                }

                val rows = mutableListOf<FriendRow>()
                if (data.incomingRequests.isNotEmpty()) {
                    rows.add(FriendRow.Header("Incoming Requests (${data.incomingRequests.size})"))
                    data.incomingRequests.forEach { rows.add(FriendRow.Incoming(it)) }
                }

                rows.add(FriendRow.Header("My Friends (${data.friends.size})"))
                if (data.friends.isEmpty()) {
                    rows.add(FriendRow.EmptyHint("No friends added yet. Send a request above!"))
                } else {
                    data.friends.forEach { f ->
                        rows.add(FriendRow.Accepted(f, sharedBySyncCode[f.syncCode] ?: emptyList()))
                    }
                }

                if (data.outgoingRequests.isNotEmpty()) {
                    rows.add(FriendRow.Header("Sent Requests (${data.outgoingRequests.size})"))
                    data.outgoingRequests.forEach { rows.add(FriendRow.Outgoing(it)) }
                }

                binding.tvFriendsStatus.visibility = View.GONE
                binding.rvFriends.visibility = View.VISIBLE
                adapter.submitRows(rows)
            }.onFailure { err ->
                binding.rvFriends.visibility = View.GONE
                binding.tvFriendsStatus.visibility = View.VISIBLE
                binding.tvFriendsStatus.text = err.message ?: "Failed to load friends"
            }
        }
    }

    private fun acceptRequest(item: FriendItem) {
        lifecycleScope.launch {
            syncManager.acceptFriendRequest(item.friendshipId)
                .onSuccess {
                    Toast.makeText(this@FriendsActivity, "Accepted ${item.displayName}!", Toast.LENGTH_SHORT).show()
                    loadFriends()
                }
                .onFailure { err ->
                    Toast.makeText(this@FriendsActivity, err.message, Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun confirmRemove(item: FriendItem, actionLabel: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("$actionLabel (${item.displayName})")
            .setMessage("Are you sure you want to remove ${item.displayName}?")
            .setPositiveButton(actionLabel) { _, _ ->
                lifecycleScope.launch {
                    syncManager.removeFriend(item.friendshipId)
                        .onSuccess {
                            Toast.makeText(this@FriendsActivity, "Updated", Toast.LENGTH_SHORT).show()
                            loadFriends()
                        }
                        .onFailure { err ->
                            Toast.makeText(this@FriendsActivity, err.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSharedGroupsDialog(item: FriendItem, sharedGroupNames: List<String>) {
        val handle = item.loginIdentifier ?: item.syncCode
        val message = if (sharedGroupNames.isEmpty()) {
            "Handle: $handle\n\nNo shared groups yet. Open any group and tap Share to split bills together."
        } else {
            "Handle: $handle\n\nShared Groups:\n• " + sharedGroupNames.joinToString("\n• ")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(item.displayName)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            MENU_REFRESH_FRIENDS -> {
                loadFriends()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}

sealed class FriendRow {
    data class Header(val title: String) : FriendRow()
    data class EmptyHint(val message: String) : FriendRow()
    data class Incoming(val item: FriendItem) : FriendRow()
    data class Accepted(val item: FriendItem, val sharedGroups: List<String>) : FriendRow()
    data class Outgoing(val item: FriendItem) : FriendRow()
}

class FriendsListAdapter(
    private val syncPrefs: SyncPrefs,
    private val onAcceptClick: (FriendItem) -> Unit,
    private val onRemoveClick: (FriendItem, String) -> Unit,
    private val onFriendClick: (FriendItem, List<String>) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows = listOf<FriendRow>()

    fun submitRows(newRows: List<FriendRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is FriendRow.Header -> 0
        is FriendRow.EmptyHint -> 1
        else -> 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = parent.context.resources.displayMetrics.density
        return when (viewType) {
            0 -> {
                val tv = TextView(parent.context).apply {
                    setTypeface(null, Typeface.BOLD)
                    textSize = 15f
                    setPadding(0, (10 * density).toInt(), 0, (8 * density).toInt())
                }
                SimpleTextVH(tv)
            }
            1 -> {
                val tv = TextView(parent.context).apply {
                    textSize = 13f
                    setPadding(0, (4 * density).toInt(), 0, (12 * density).toInt())
                }
                SimpleTextVH(tv)
            }
            else -> {
                val binding = ItemFriendBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                FriendCardVH(binding)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is FriendRow.Header -> (holder as SimpleTextVH).textView.text = row.title
            is FriendRow.EmptyHint -> (holder as SimpleTextVH).textView.text = row.message
            is FriendRow.Incoming -> (holder as FriendCardVH).bindIncoming(row.item)
            is FriendRow.Accepted -> (holder as FriendCardVH).bindAccepted(row.item, row.sharedGroups)
            is FriendRow.Outgoing -> (holder as FriendCardVH).bindOutgoing(row.item)
        }
    }

    override fun getItemCount() = rows.size

    class SimpleTextVH(val textView: TextView) : RecyclerView.ViewHolder(textView)

    inner class FriendCardVH(private val binding: ItemFriendBinding) : RecyclerView.ViewHolder(binding.root) {

        private fun bindAvatar(item: FriendItem) {
            binding.tvFriendAvatar.text = item.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "F"
            if (item.hasAvatar && item.syncCode.isNotBlank()) {
                binding.ivFriendAvatar.visibility = View.VISIBLE
                Glide.with(binding.root.context)
                    .load(syncPrefs.getAvatarUrl(item.syncCode))
                    .listener(object : RequestListener<Drawable> {
                        override fun onLoadFailed(
                            e: GlideException?,
                            model: Any?,
                            target: Target<Drawable>,
                            isFirstResource: Boolean
                        ): Boolean {
                            binding.ivFriendAvatar.visibility = View.GONE
                            binding.tvFriendAvatar.visibility = View.VISIBLE
                            return false
                        }

                        override fun onResourceReady(
                            resource: Drawable,
                            model: Any,
                            target: Target<Drawable>?,
                            dataSource: DataSource,
                            isFirstResource: Boolean
                        ): Boolean {
                            binding.tvFriendAvatar.visibility = View.GONE
                            binding.ivFriendAvatar.visibility = View.VISIBLE
                            return false
                        }
                    })
                    .into(binding.ivFriendAvatar)
            } else {
                binding.ivFriendAvatar.visibility = View.GONE
                binding.tvFriendAvatar.visibility = View.VISIBLE
            }
        }

        fun bindIncoming(item: FriendItem) {
            bindAvatar(item)
            binding.tvFriendName.text = item.displayName
            binding.tvFriendSubtext.text = item.loginIdentifier ?: item.syncCode
            binding.btnPrimaryAction.visibility = View.VISIBLE
            binding.btnPrimaryAction.text = "Accept"
            binding.btnPrimaryAction.setOnClickListener { onAcceptClick(item) }
            binding.btnSecondaryAction.text = "Decline"
            binding.btnSecondaryAction.setOnClickListener { onRemoveClick(item, "Decline") }
            binding.root.setOnClickListener(null)
        }

        fun bindAccepted(item: FriendItem, sharedGroups: List<String>) {
            bindAvatar(item)
            binding.tvFriendName.text = item.displayName
            val handle = item.loginIdentifier ?: item.syncCode
            val sharedNote = if (sharedGroups.isEmpty()) "No shared groups" else "${sharedGroups.size} shared group(s)"
            binding.tvFriendSubtext.text = "$handle • $sharedNote"
            binding.btnPrimaryAction.visibility = View.GONE
            binding.btnSecondaryAction.text = "Remove"
            binding.btnSecondaryAction.setOnClickListener { onRemoveClick(item, "Remove") }
            binding.root.setOnClickListener { onFriendClick(item, sharedGroups) }
        }

        fun bindOutgoing(item: FriendItem) {
            bindAvatar(item)
            binding.tvFriendName.text = item.displayName
            binding.tvFriendSubtext.text = "${item.loginIdentifier ?: item.syncCode} • Pending"
            binding.btnPrimaryAction.visibility = View.GONE
            binding.btnSecondaryAction.text = "Cancel"
            binding.btnSecondaryAction.setOnClickListener { onRemoveClick(item, "Cancel Request") }
            binding.root.setOnClickListener(null)
        }
    }
}