package com.billbuddy.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.billbuddy.app.databinding.ActivityGroupsBinding
import com.billbuddy.app.databinding.ItemGroupBinding
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

class GroupsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGroupsBinding
    private lateinit var viewModel: GroupsViewModel
    private lateinit var adapter: GroupsAdapter
    private lateinit var syncManager: SyncManager
    private lateinit var syncPrefs: SyncPrefs

    companion object {
        private const val MENU_FRIENDS = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGroupsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[GroupsViewModel::class.java]
        syncManager = SyncManager(this)
        syncPrefs = SyncPrefs(this)

        setupUI()
        observeData()
        setupBackPressedCallback()
    }

    override fun onResume() {
        super.onResume()
        viewModel.groupsWithCalculations.value?.let { groups ->
            if (groups.isNotEmpty()) {
                bindGroupsWithCreatorLabels(groups)
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val friendsItem = menu.add(Menu.NONE, MENU_FRIENDS, Menu.NONE, "Friends")
        AppCompatResources.getDrawable(this, R.drawable.ic_friends)?.mutate()?.let { icon ->
            DrawableCompat.setTint(icon, Color.WHITE)
            friendsItem.icon = icon
        }
        friendsItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    private fun setupBackPressedCallback() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        adapter = GroupsAdapter(
            onItemClick = { group ->
                val intent = Intent(this, GroupDetailActivity::class.java)
                intent.putExtra("group_id", group.id)
                startActivity(intent)
            },
            onItemLongClick = { group ->
                showGroupOptions(group)
            }
        )

        binding.rvGroups.layoutManager = LinearLayoutManager(this)
        binding.rvGroups.adapter = adapter
        binding.fabCreateGroup.setOnClickListener {
            startActivity(Intent(this, AddGroupExpenseActivity::class.java))
        }
    }

    private fun observeData() {
        viewModel.groupsWithCalculations.observe(this) { groups ->
            if (groups.isEmpty()) {
                binding.rvGroups.visibility = View.GONE
                binding.tvEmptyGroups.visibility = View.VISIBLE
            } else {
                binding.rvGroups.visibility = View.VISIBLE
                binding.tvEmptyGroups.visibility = View.GONE
                bindGroupsWithCreatorLabels(groups)
            }
        }
    }

    private fun bindGroupsWithCreatorLabels(groups: List<GroupWithDetails>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = BillBuddyDatabase.getDatabase(this@GroupsActivity)
            val creatorMap = db.groupDao().getAllGroupsSync().associate { entity ->
                val ownerName = syncPrefs.getGroupOwnerName(entity.groupUuid)
                val label = when {
                    !syncPrefs.isPaired || syncPrefs.isGroupOwner(entity.groupUuid) -> "Created by You"
                    !ownerName.isNullOrBlank() -> "Created by $ownerName"
                    else -> "Shared Group"
                }
                entity.id to label
            }
            withContext(Dispatchers.Main) {
                adapter.submitList(groups, creatorMap)
            }
        }
    }

    private fun showGroupOptions(group: GroupWithDetails) {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = BillBuddyDatabase.getDatabase(this@GroupsActivity)
            val entity = db.groupDao().getGroupById(group.id) ?: return@launch
            val members = db.groupMemberDao().getGroupMembersSync(group.id)
            val isOwner = syncPrefs.isGroupOwner(entity.groupUuid)

            withContext(Dispatchers.Main) {
                val options = arrayOf(
                    "Share Group with Friend",
                    "Edit Group",
                    if (isOwner) "Delete Group" else "Leave Shared Group"
                )

                MaterialAlertDialogBuilder(this@GroupsActivity)
                    .setTitle("Group Options")
                    .setItems(options) { _, which ->
                        when (which) {
                            0 -> FriendsDialogHelper.showShareGroupDialog(
                                activity = this@GroupsActivity,
                                syncManager = syncManager,
                                groupUuid = entity.groupUuid,
                                groupName = entity.name,
                                currentMembers = members
                            ) {}
                            1 -> showEditGroupDialog(group)
                            2 -> {
                                if (isOwner) showDeleteGroupConfirmation(group)
                                else showLeaveGroupConfirmation(entity)
                            }
                        }
                    }
                    .show()
            }
        }
    }

    private fun showLeaveGroupConfirmation(entity: ExpenseGroup) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Leave Shared Group")
            .setMessage("Leave '${entity.name}'? The group will remain intact for the other members.")
            .setPositiveButton("Leave") { _, _ ->
                lifecycleScope.launch {
                    syncManager.leaveSharedGroup(entity.groupUuid)
                        .onSuccess {
                            Toast.makeText(this@GroupsActivity, "Left '${entity.name}'", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err ->
                            Toast.makeText(this@GroupsActivity, err.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditGroupDialog(group: GroupWithDetails) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_create_group, null)
        val etGroupName = dialogView.findViewById<TextInputEditText>(R.id.etGroupName)
        val etGroupDescription = dialogView.findViewById<TextInputEditText>(R.id.etGroupDescription)

        etGroupName.setText(group.name)
        etGroupDescription.setText(group.description ?: "")

        MaterialAlertDialogBuilder(this)
            .setTitle("Edit Group")
            .setView(dialogView)
            .setPositiveButton("Update") { _, _ ->
                val name = etGroupName.text.toString().trim()
                val description = etGroupDescription.text.toString().trim()

                if (name.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = BillBuddyDatabase.getDatabase(this@GroupsActivity)
                        val existing = db.groupDao().getGroupById(group.id)
                        if (existing != null) {
                            viewModel.updateGroup(
                                existing.copy(
                                    name = name,
                                    description = description.ifBlank { null },
                                    updatedAt = Date()
                                )
                            )
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDeleteGroupConfirmation(group: GroupWithDetails) {
        val messageBuilder = StringBuilder()
        messageBuilder.append("Are you sure you want to delete '${group.name}'?")

        if (group.totalExpenses > 0 || group.memberCount > 0) {
            messageBuilder.append("\n\nThis will also delete:")
            if (group.memberCount > 0) {
                messageBuilder.append("\n• ${group.memberCount} members")
            }
            if (group.totalExpenses > 0) {
                val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
                messageBuilder.append("\n• All expenses (${format.format(group.totalExpenses)} total)")
            }
        }

        messageBuilder.append("\n\nThis action cannot be undone.")

        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Group")
            .setMessage(messageBuilder.toString())
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = BillBuddyDatabase.getDatabase(this@GroupsActivity)
                    val existing = db.groupDao().getGroupById(group.id)
                    if (existing != null) {
                        db.syncTombstoneDao().insert(
                            SyncTombstone(uuid = existing.groupUuid, entityType = "GROUP")
                        )
                        viewModel.deleteGroup(existing)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            MENU_FRIENDS -> {
                startActivity(Intent(this, FriendsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}

class GroupsAdapter(
    private val onItemClick: (GroupWithDetails) -> Unit,
    private val onItemLongClick: (GroupWithDetails) -> Unit
) : RecyclerView.Adapter<GroupsAdapter.GroupViewHolder>() {

    private var groups = listOf<GroupWithDetails>()
    private var creatorLabels = mapOf<Long, String>()

    fun submitList(newGroups: List<GroupWithDetails>, newCreatorLabels: Map<Long, String> = emptyMap()) {
        groups = newGroups
        creatorLabels = newCreatorLabels
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GroupViewHolder {
        val binding = ItemGroupBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return GroupViewHolder(binding)
    }

    override fun onBindViewHolder(holder: GroupViewHolder, position: Int) {
        holder.bind(groups[position])
    }

    override fun getItemCount() = groups.size

    inner class GroupViewHolder(
        private val binding: ItemGroupBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onItemClick(groups[position])
                }
            }

            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onItemLongClick(groups[position])
                    true
                } else {
                    false
                }
            }
        }

        fun bind(group: GroupWithDetails) {
            binding.tvGroupName.text = group.name
            binding.tvGroupDescription.text = group.description ?: "No description"

            val creatorText = creatorLabels[group.id]
            binding.tvMemberCount.text = if (!creatorText.isNullOrBlank()) {
                "$creatorText • ${group.memberCount} members"
            } else {
                "${group.memberCount} members"
            }

            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            binding.tvTotalExpenses.text = format.format(group.totalExpenses)
        }
    }
}