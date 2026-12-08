package com.billbuddy.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.billbuddy.app.databinding.ActivityGroupDetailBinding
import com.billbuddy.app.databinding.ItemGroupExpenseBinding
import com.billbuddy.app.databinding.ItemGroupMemberBinding
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class GroupDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGroupDetailBinding
    private lateinit var viewModel: GroupDetailViewModel
    private lateinit var memberAdapter: GroupMemberAdapter
    private lateinit var expenseAdapter: GroupExpenseAdapter
    private lateinit var syncManager: SyncManager
    private lateinit var syncPrefs: SyncPrefs
    private var groupId: Long = 0
    private var currentGroup: ExpenseGroup? = null
    private var categories = listOf<Category>()
    private var allExpenses = listOf<Expense>()
    private var focusedExpense: Expense? = null

    companion object {
        private const val MENU_SHARE_GROUP = 2001
        private const val MENU_LEAVE_GROUP = 2002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGroupDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        groupId = intent.getLongExtra("group_id", 0)
        syncManager = SyncManager(this)
        syncPrefs = SyncPrefs(this)
        viewModel = ViewModelProvider(
            this,
            GroupDetailViewModelFactory(application, groupId)
        )[GroupDetailViewModel::class.java]

        setupUI()
        observeData()
        setupBackPressedCallback()
    }

    override fun onResume() {
        super.onResume()
        currentGroup?.let { updateGroupHeader(it) }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_SHARE_GROUP, Menu.NONE, "Share")
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        val grp = currentGroup
        if (grp != null && !syncPrefs.isGroupOwner(grp.groupUuid)) {
            menu.add(Menu.NONE, MENU_LEAVE_GROUP, Menu.NONE, "Leave Group")
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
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

        memberAdapter = GroupMemberAdapter(
            onItemClick = { member ->
                showMemberOptions(member)
            },
            onPaymentStatusChanged = { memberId, isSettled ->
                handleMemberPaymentStatusChange(memberId, isSettled)
            }
        )

        expenseAdapter = GroupExpenseAdapter(
            onExpenseClick = { expense ->
                viewModel.selectExpense(expense.id)
            },
            onExpenseLongClick = { expense ->
                showDeleteExpenseConfirmation(expense)
            }
        )

        binding.rvMembers.layoutManager = LinearLayoutManager(this)
        binding.rvMembers.adapter = memberAdapter

        binding.rvExpenses.layoutManager = LinearLayoutManager(this)
        binding.rvExpenses.adapter = expenseAdapter

        binding.btnAddExpense.setOnClickListener {
            val memberCount = viewModel.groupMembers.value?.size ?: 0
            if (memberCount == 0) {
                Toast.makeText(this, "Add at least one member before adding an expense", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val intent = Intent(this, AddGroupExpenseActivity::class.java)
            intent.putExtra("group_id", groupId)
            startActivity(intent)
        }

        binding.btnAddMember.setOnClickListener {
            val grp = currentGroup
            if (syncPrefs.isPaired && grp != null) {
                val choices = arrayOf(
                    "Share with BillBuddy Friend (Live Sync)",
                    "Add Name-Only Member"
                )
                MaterialAlertDialogBuilder(this)
                    .setTitle("Add Member to Group")
                    .setItems(choices) { _, which ->
                        if (which == 0) {
                            FriendsDialogHelper.showShareGroupDialog(
                                activity = this,
                                syncManager = syncManager,
                                groupUuid = grp.groupUuid,
                                groupName = grp.name,
                                currentMembers = viewModel.groupMembers.value ?: emptyList()
                            ) {}
                        } else {
                            showAddMemberDialog()
                        }
                    }
                    .show()
            } else {
                showAddMemberDialog()
            }
        }

        loadCategories()
    }

    private fun showDeleteExpenseConfirmation(expense: Expense) {
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Expense")
            .setMessage("Delete '${expense.title}' (${format.format(expense.amount)}) from this group?\n\nMember balances will be updated automatically.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = BillBuddyDatabase.getDatabase(this@GroupDetailActivity)
                    db.syncTombstoneDao().insert(
                        SyncTombstone(uuid = expense.clientUuid, entityType = "EXPENSE")
                    )
                    viewModel.deleteGroupExpense(expense)
                    if (syncPrefs.isPaired) {
                        syncManager.syncNow()
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@GroupDetailActivity, "'${expense.title}' deleted", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadCategories() {
        viewModel.categories.observe(this) { categoryList ->
            categories = categoryList ?: emptyList()
            expenseAdapter.updateCategories(categories)
        }
    }

    private fun showAddMemberDialog() {
        val currentMemberCount = viewModel.groupMembers.value?.size ?: 0

        if (currentMemberCount >= 50) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Maximum Members Reached")
                .setMessage("This group already has the maximum of 50 members.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val input = TextInputEditText(this)
        input.hint = "Member name"

        val textInputLayout = com.google.android.material.textfield.TextInputLayout(this)
        textInputLayout.hint = "Enter member name"
        textInputLayout.addView(input)

        val paddingInDp = 24
        val paddingInPx = (paddingInDp * resources.displayMetrics.density).toInt()
        textInputLayout.setPadding(paddingInPx, paddingInPx / 2, paddingInPx, 0)

        MaterialAlertDialogBuilder(this)
            .setTitle("Add New Member (${currentMemberCount}/50)")
            .setMessage("This will recalculate everyone's share in existing expenses.")
            .setView(textInputLayout)
            .setPositiveButton("Add & Recalculate") { _, _ ->
                val memberName = input.text.toString().trim()
                when {
                    memberName.isEmpty() -> {
                        Toast.makeText(this, "Please enter a member name", Toast.LENGTH_SHORT).show()
                    }
                    memberName.length > 30 -> {
                        Toast.makeText(this, "Member name is too long (max 30 characters)", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        addMemberAndRecalculate(memberName)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()

        input.requestFocus()
    }

    private fun addMemberAndRecalculate(memberName: String) {
        val currentMemberCount = viewModel.groupMembers.value?.size ?: 0

        if (currentMemberCount >= 50) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Maximum Members Reached")
                .setMessage("This group already has the maximum of 50 members. You cannot add more members.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val existingNames = viewModel.groupMembers.value?.map { it.name.lowercase().trim() } ?: emptyList()
        if (existingNames.contains(memberName.lowercase().trim())) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Member Already Exists")
                .setMessage("A member named '$memberName' already exists in this group.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val newMember = GroupMember(
            groupId = groupId,
            name = memberName
        )

        viewModel.addMemberAndRecalculateExpenses(newMember)
        Toast.makeText(this, "$memberName added! All expenses recalculated. (${currentMemberCount + 1}/50 members)", Toast.LENGTH_LONG).show()

        binding.root.postDelayed({
            updateProgressBar()
        }, 1000)
    }

    private fun handleMemberPaymentStatusChange(memberId: Long, isSettled: Boolean) {
        val memberName = memberAdapter.getMembers().find { it.id == memberId }?.name ?: "Member"
        val currentExp = focusedExpense
        val expenseTitle = currentExp?.title ?: "expense"

        if (isSettled) {
            viewModel.markMemberAsSettled(memberId)
            Toast.makeText(this, "$memberName marked as settled for $expenseTitle", Toast.LENGTH_SHORT).show()
        } else {
            viewModel.markMemberAsUnsettled(memberId)
            Toast.makeText(this, "$memberName marked as unsettled for $expenseTitle", Toast.LENGTH_SHORT).show()
        }

        if (currentExp != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                val db = BillBuddyDatabase.getDatabase(this@GroupDetailActivity)
                db.expenseDao().update(currentExp.copy(updatedAt = Date()))
                if (syncPrefs.isPaired) {
                    syncManager.syncNow()
                }
            }
        }

        binding.root.postDelayed({
            updateProgressBar()
        }, 100)
    }

    private fun updateGroupHeader(group: ExpenseGroup) {
        supportActionBar?.title = group.name
        val ownerName = syncPrefs.getGroupOwnerName(group.groupUuid)
        val isOwner = syncPrefs.isGroupOwner(group.groupUuid)
        val baseDesc = group.description ?: "No description"
        val creatorLabel = when {
            !syncPrefs.isPaired || isOwner -> "Created by You"
            !ownerName.isNullOrBlank() -> "Created by $ownerName"
            else -> "Shared Group"
        }
        binding.tvGroupDescription.text = "$baseDesc • $creatorLabel"
    }

    private fun observeData() {
        viewModel.group.observe(this) { group ->
            currentGroup = group
            group?.let {
                updateGroupHeader(it)
                invalidateOptionsMenu()
            }
        }

        viewModel.groupMembers.observe(this) { members ->
            memberAdapter.submitList(members)

            val memberCount = members.size
            binding.tvMemberCount.text = "$memberCount members"

            if (memberCount >= 50) {
                binding.btnAddMember.text = "Maximum Members (50/50)"
                binding.btnAddMember.isEnabled = false
                binding.btnAddMember.alpha = 0.5f
            } else {
                binding.btnAddMember.text = "+ Add Member (${memberCount}/50)"
                binding.btnAddMember.isEnabled = true
                binding.btnAddMember.alpha = 1.0f
            }

            updateProgressBar()
        }

        viewModel.groupExpenses.observe(this) { expenses ->
            allExpenses = expenses
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            val totalAmount = expenses.sumOf { it.amount }
            binding.tvGroupTotalExpenses.text = "Group Total: ${format.format(totalAmount)}"

            if (expenses.isEmpty()) {
                binding.rvExpenses.visibility = View.GONE
                binding.tvNoExpenses.visibility = View.VISIBLE
                binding.cardReceiptImage.visibility = View.GONE
                focusedExpense = null
                memberAdapter.setFocusedExpense(null)
            } else {
                binding.rvExpenses.visibility = View.VISIBLE
                binding.tvNoExpenses.visibility = View.GONE
                expenseAdapter.submitList(expenses)
                updateFocusedExpenseUI(viewModel.selectedExpenseId.value)
            }
            updateProgressBar()
        }

        viewModel.groupTotalPaid.observe(this) { paidAmount ->
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            binding.tvGroupTotalPaid.text = "Paid: ${format.format(paidAmount ?: 0.0)}"
        }

        viewModel.completedExpenseIds.observe(this) { completedIds ->
            expenseAdapter.updateCompletedExpenseIds(completedIds.toSet())
        }

        viewModel.selectedExpenseId.observe(this) { selectedId ->
            expenseAdapter.setSelectedExpenseId(selectedId)
            updateFocusedExpenseUI(selectedId)
        }

        viewModel.memberBalances.observe(this) { balances ->
            memberAdapter.updateBalances(balances)
            updateProgressBar()
        }

        viewModel.categories.observe(this) { categoryList ->
            categories = categoryList ?: emptyList()
            expenseAdapter.updateCategories(categories)
        }
    }

    private fun updateFocusedExpenseUI(selectedId: Long?) {
        focusedExpense = allExpenses.find { it.id == selectedId } ?: allExpenses.firstOrNull()
        memberAdapter.setFocusedExpense(focusedExpense?.title)
        displayReceiptForExpense(focusedExpense)
        updateProgressBar()
    }

    private fun displayReceiptForExpense(expense: Expense?) {
        val imagePath = expense?.receiptImagePath
        if (expense != null && !imagePath.isNullOrBlank()) {
            try {
                val file = File(imagePath)
                if (file.exists()) {
                    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(file)
                        ImageDecoder.decodeBitmap(source)
                    } else {
                        @Suppress("DEPRECATION")
                        BitmapFactory.decodeFile(file.absolutePath)
                    }

                    if (bitmap != null) {
                        binding.ivReceiptImage.setImageBitmap(bitmap)
                        binding.cardReceiptImage.visibility = View.VISIBLE
                        binding.tvReceiptLabel.text = "Receipt for: ${expense.title}"

                        binding.cardReceiptImage.setOnClickListener {
                            showFullSizeReceipt(imagePath)
                        }

                        binding.ivReceiptImage.setOnClickListener {
                            showFullSizeReceipt(imagePath)
                        }
                    } else {
                        binding.cardReceiptImage.visibility = View.GONE
                    }
                } else {
                    binding.cardReceiptImage.visibility = View.GONE
                }
            } catch (e: Exception) {
                e.printStackTrace()
                binding.cardReceiptImage.visibility = View.GONE
            }
        } else {
            binding.cardReceiptImage.visibility = View.GONE
        }
    }

    private fun showFullSizeReceipt(imagePath: String) {
        try {
            val file = File(imagePath)
            if (!file.exists()) {
                Toast.makeText(this, "Receipt image not found", Toast.LENGTH_SHORT).show()
                return
            }

            val dialogView = layoutInflater.inflate(R.layout.dialog_receipt_viewer, null)
            val imageView = dialogView.findViewById<ImageView>(R.id.ivFullReceipt)
            val closeButton = dialogView.findViewById<View>(R.id.btnCloseReceipt)

            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source)
            } else {
                @Suppress("DEPRECATION")
                BitmapFactory.decodeFile(file.absolutePath)
            }

            if (bitmap != null) {
                imageView.setImageBitmap(bitmap)

                val dialog = MaterialAlertDialogBuilder(this)
                    .setView(dialogView)
                    .create()

                closeButton.setOnClickListener {
                    dialog.dismiss()
                }

                dialog.show()
            } else {
                Toast.makeText(this, "Failed to load receipt image", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateProgressBar() {
        val members = memberAdapter.getMembers()
        val balances = memberAdapter.getBalances()
        val activeExpense = focusedExpense

        if (members.isEmpty() || activeExpense == null) {
            binding.progressBarPayments.progress = 0
            binding.tvProgressLabel.text = "No expense selected"
            binding.tvProgressPercentage.text = "0%"
            return
        }

        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        val participatingBalances = balances.filter { it.owedAmount > 0 || it.paidAmount > 0 }
        val totalMembers = if (participatingBalances.isNotEmpty()) participatingBalances.size else members.size
        val settledCount = participatingBalances.count { it.owedAmount == 0.0 && it.paidAmount > 0.0 }
        val rawPaid = participatingBalances.sumOf { it.paidAmount }
        val displayPaid = if (settledCount == totalMembers && totalMembers > 0) activeExpense.amount else rawPaid

        val progressPercentage = if (totalMembers > 0) {
            (settledCount * 100) / totalMembers
        } else {
            0
        }

        binding.progressBarPayments.progress = progressPercentage
        binding.tvProgressLabel.text =
            "${activeExpense.title}: ${format.format(displayPaid)} / ${format.format(activeExpense.amount)} ($settledCount of $totalMembers settled)"
        binding.tvProgressPercentage.text = "$progressPercentage%"

        val progressTint = when {
            progressPercentage == 100 -> android.R.color.holo_green_dark
            progressPercentage >= 50 -> android.R.color.holo_orange_dark
            else -> android.R.color.holo_red_dark
        }
        binding.progressBarPayments.progressTintList =
            ContextCompat.getColorStateList(this, progressTint)
    }

    private fun showMemberOptions(member: GroupMember) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Member Options")
            .setMessage("What would you like to do with ${member.name}?")
            .setPositiveButton("Edit Name") { _, _ ->
                showEditMemberNameDialog(member)
            }
            .setNeutralButton("Remove Member") { _, _ ->
                showRemoveMemberConfirmation(member)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditMemberNameDialog(member: GroupMember) {
        val input = TextInputEditText(this)
        input.setText(member.name)
        input.hint = "Member name"
        input.selectAll()

        val paddingInDp = 16
        val paddingInPx = (paddingInDp * resources.displayMetrics.density).toInt()
        input.setPadding(paddingInPx, paddingInPx, paddingInPx, paddingInPx)

        MaterialAlertDialogBuilder(this)
            .setTitle("Edit Member Name")
            .setMessage("Enter the new name for this member:")
            .setView(input)
            .setPositiveButton("Update") { _, _ ->
                val newName = input.text.toString().trim()
                when {
                    newName.isEmpty() -> {
                        Toast.makeText(this, "Member name cannot be empty", Toast.LENGTH_SHORT).show()
                    }
                    newName.length > 30 -> {
                        Toast.makeText(this, "Member name is too long (max 30 characters)", Toast.LENGTH_SHORT).show()
                    }
                    newName == member.name -> {
                        Toast.makeText(this, "No changes made", Toast.LENGTH_SHORT).show()
                    }
                    isDuplicateMemberName(newName, member.id) -> {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("Duplicate Member Name")
                            .setMessage("A member named '$newName' already exists in this group.\n\nPlease choose a different name.")
                            .setPositiveButton("OK") { _, _ ->
                                showEditMemberNameDialog(member)
                            }
                            .show()
                    }
                    else -> {
                        val updatedMember = member.copy(name = newName)
                        viewModel.updateMember(updatedMember)
                        Toast.makeText(this, "Member name updated to '$newName'", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()

        input.requestFocus()
    }

    private fun isDuplicateMemberName(newName: String, excludeMemberId: Long): Boolean {
        val currentMembers = viewModel.groupMembers.value ?: emptyList()
        val normalizedNewName = newName.lowercase().trim()

        return currentMembers.any { member ->
            member.id != excludeMemberId &&
                    member.name.lowercase().trim() == normalizedNewName
        }
    }

    private fun showRemoveMemberConfirmation(member: GroupMember) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Remove Member")
            .setMessage("Are you sure you want to remove ${member.name} from this group?\n\nThis will recalculate everyone's share in existing expenses.\n\nThis action cannot be undone.")
            .setIcon(android.R.drawable.ic_dialog_alert)
            .setPositiveButton("Remove & Recalculate") { _, _ ->
                removeMemberAndRecalculate(member)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun removeMemberAndRecalculate(member: GroupMember) {
        viewModel.removeMemberAndRecalculateExpenses(member)
        Toast.makeText(this, "${member.name} removed. All expenses recalculated.", Toast.LENGTH_LONG).show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            MENU_SHARE_GROUP -> {
                val grp = currentGroup ?: return true
                FriendsDialogHelper.showShareGroupDialog(
                    activity = this,
                    syncManager = syncManager,
                    groupUuid = grp.groupUuid,
                    groupName = grp.name,
                    currentMembers = viewModel.groupMembers.value ?: emptyList()
                ) {}
                true
            }
            MENU_LEAVE_GROUP -> {
                val grp = currentGroup ?: return true
                MaterialAlertDialogBuilder(this)
                    .setTitle("Leave Shared Group")
                    .setMessage("Leave '${grp.name}'? It will remain intact for the other members.")
                    .setPositiveButton("Leave") { _, _ ->
                        lifecycleScope.launch {
                            syncManager.leaveSharedGroup(grp.groupUuid)
                                .onSuccess {
                                    Toast.makeText(this@GroupDetailActivity, "Left '${grp.name}'", Toast.LENGTH_SHORT).show()
                                    finish()
                                }
                                .onFailure { err ->
                                    Toast.makeText(this@GroupDetailActivity, err.message, Toast.LENGTH_LONG).show()
                                }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}

class GroupExpenseAdapter(
    private val onExpenseClick: (Expense) -> Unit = {},
    private val onExpenseLongClick: (Expense) -> Unit = {}
) : RecyclerView.Adapter<GroupExpenseAdapter.ExpenseViewHolder>() {

    private var expenses = listOf<Expense>()
    private var categories = listOf<Category>()
    private var selectedExpenseId: Long? = null
    private var completedExpenseIds = setOf<Long>()

    fun submitList(newExpenses: List<Expense>) {
        expenses = newExpenses
        notifyDataSetChanged()
    }

    fun updateCategories(newCategories: List<Category>) {
        categories = newCategories
        notifyDataSetChanged()
    }

    fun setSelectedExpenseId(expenseId: Long?) {
        selectedExpenseId = expenseId
        notifyDataSetChanged()
    }

    fun updateCompletedExpenseIds(completedIds: Set<Long>) {
        completedExpenseIds = completedIds
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ExpenseViewHolder {
        val binding = ItemGroupExpenseBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ExpenseViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ExpenseViewHolder, position: Int) {
        holder.bind(expenses[position])
    }

    override fun getItemCount() = expenses.size

    inner class ExpenseViewHolder(
        private val binding: ItemGroupExpenseBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onExpenseClick(expenses[position])
                }
            }

            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onExpenseLongClick(expenses[position])
                    true
                } else {
                    false
                }
            }
        }

        fun bind(expense: Expense) {
            val isSelected = expense.id == selectedExpenseId
            val isCompleted = completedExpenseIds.contains(expense.id)
            val context = binding.root.context
            val density = context.resources.displayMetrics.density

            when {
                isSelected && isCompleted -> {
                    binding.cardExpense.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_completed_bg))
                    binding.cardExpense.strokeWidth = (2 * density).toInt()
                    binding.cardExpense.strokeColor = ContextCompat.getColor(context, R.color.colorPrimary)
                    binding.cardExpense.cardElevation = 0f
                    binding.tvSelectedBadge.visibility = View.VISIBLE
                }
                isSelected -> {
                    binding.cardExpense.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_surface))
                    binding.cardExpense.strokeWidth = (2 * density).toInt()
                    binding.cardExpense.strokeColor = ContextCompat.getColor(context, R.color.colorPrimary)
                    binding.cardExpense.cardElevation = 0f
                    binding.tvSelectedBadge.visibility = View.VISIBLE
                }
                isCompleted -> {
                    binding.cardExpense.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_completed_bg))
                    binding.cardExpense.strokeWidth = (1.5f * density).toInt()
                    binding.cardExpense.strokeColor = ContextCompat.getColor(context, R.color.card_completed_stroke)
                    binding.cardExpense.cardElevation = 0f
                    binding.tvSelectedBadge.visibility = View.GONE
                }
                else -> {
                    binding.cardExpense.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_surface))
                    binding.cardExpense.strokeWidth = (1f * density).toInt()
                    binding.cardExpense.strokeColor = ContextCompat.getColor(context, R.color.card_stroke)
                    binding.cardExpense.cardElevation = 0f
                    binding.tvSelectedBadge.visibility = View.GONE
                }
            }

            binding.tvExpenseTitle.text = expense.title
            if (isCompleted) {
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                binding.tvExpenseTitle.setTextColor(ContextCompat.getColor(context, R.color.card_completed_title))
                binding.tvExpenseAmount.setTextColor(ContextCompat.getColor(context, R.color.card_completed_amount))
            } else {
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                binding.tvExpenseTitle.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                binding.tvExpenseAmount.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
            }

            val category = categories.find { it.id == expense.categoryId }
            binding.tvExpenseCategory.text = category?.name ?: "Uncategorized"
            binding.tvExpenseCategory.visibility = View.VISIBLE

            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            binding.tvExpenseAmount.text = format.format(expense.amount)

            val dateFormat = SimpleDateFormat("MMM dd", Locale.US)
            binding.tvExpenseDate.text = dateFormat.format(expense.date)

            binding.ivHasReceipt.visibility =
                if (!expense.receiptImagePath.isNullOrBlank()) View.VISIBLE else View.GONE

            if (!expense.notes.isNullOrBlank()) {
                binding.tvExpenseNotes.text = "📝 ${expense.notes}"
                binding.tvExpenseNotes.visibility = View.VISIBLE
            } else {
                binding.tvExpenseNotes.visibility = View.GONE
            }
        }
    }
}

class GroupMemberAdapter(
    private val onItemClick: (GroupMember) -> Unit,
    private val onPaymentStatusChanged: (Long, Boolean) -> Unit
) : RecyclerView.Adapter<GroupMemberAdapter.MemberViewHolder>() {

    private var members = listOf<GroupMember>()
    private var balances = listOf<MemberBalance>()
    private var focusedExpenseTitle: String? = null

    fun submitList(newMembers: List<GroupMember>) {
        members = newMembers
        notifyDataSetChanged()
    }

    fun updateBalances(newBalances: List<MemberBalance>) {
        balances = newBalances
        notifyDataSetChanged()
    }

    fun setFocusedExpense(title: String?) {
        focusedExpenseTitle = title
        notifyDataSetChanged()
    }

    fun getMembers(): List<GroupMember> = members

    fun getBalances(): List<MemberBalance> = balances

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MemberViewHolder {
        val binding = ItemGroupMemberBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MemberViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MemberViewHolder, position: Int) {
        holder.bind(members[position])
    }

    override fun getItemCount() = members.size

    inner class MemberViewHolder(
        private val binding: ItemGroupMemberBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onItemClick(members[position])
                }
            }

            binding.cbSettled.setOnClickListener {
            }
        }

        fun bind(member: GroupMember) {
            val isLinked = !member.linkedSyncCode.isNullOrBlank()
            binding.tvMemberName.text = if (isLinked) "${member.name} • Synced" else member.name
            binding.tvMemberIcon.text = member.name.firstOrNull()?.uppercaseChar()?.toString() ?: "M"

            val memberBalance = balances.find { it.memberId == member.id }
            if (focusedExpenseTitle != null && memberBalance != null) {
                val owedAmount = memberBalance.owedAmount
                val paidAmount = memberBalance.paidAmount
                val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

                when {
                    owedAmount > 0 -> {
                        binding.tvMemberBalance.text = "Owes ${format.format(owedAmount)}"
                        binding.tvMemberBalance.setTextColor(
                            binding.root.context.getColor(android.R.color.holo_red_dark)
                        )
                        binding.cbSettled.visibility = View.VISIBLE

                        binding.cbSettled.setOnCheckedChangeListener(null)
                        binding.cbSettled.isChecked = false

                        binding.cbSettled.setOnCheckedChangeListener { _, isChecked ->
                            onPaymentStatusChanged(member.id, isChecked)
                        }
                    }
                    paidAmount > 0 -> {
                        binding.tvMemberBalance.text = "Settled"
                        binding.tvMemberBalance.setTextColor(
                            binding.root.context.getColor(android.R.color.holo_green_dark)
                        )
                        binding.cbSettled.visibility = View.VISIBLE

                        binding.cbSettled.setOnCheckedChangeListener(null)
                        binding.cbSettled.isChecked = true

                        binding.cbSettled.setOnCheckedChangeListener { _, isChecked ->
                            onPaymentStatusChanged(member.id, isChecked)
                        }
                    }
                    else -> {
                        binding.tvMemberBalance.text = "Not in this bill"
                        binding.tvMemberBalance.setTextColor(
                            binding.root.context.getColor(android.R.color.darker_gray)
                        )
                        binding.cbSettled.visibility = View.GONE
                        binding.cbSettled.setOnCheckedChangeListener(null)
                    }
                }
            } else {
                binding.tvMemberBalance.text = "No expense selected"
                binding.tvMemberBalance.setTextColor(
                    binding.root.context.getColor(android.R.color.darker_gray)
                )
                binding.cbSettled.visibility = View.GONE
                binding.cbSettled.setOnCheckedChangeListener(null)
            }
        }
    }
}