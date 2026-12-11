package com.billbuddy.app

import android.Manifest
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.billbuddy.app.databinding.ActivityAddGroupExpenseBinding
import com.billbuddy.app.network.FriendItem
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

class AddGroupExpenseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAddGroupExpenseBinding
    private lateinit var viewModel: AddGroupExpenseViewModel
    private lateinit var syncManager: SyncManager
    private lateinit var syncPrefs: SyncPrefs

    private var currentPhotoPath: String? = null
    private var selectedDate: Calendar = Calendar.getInstance()
    private var selectedCategoryId: Long = 0
    private var capturedBitmap: Bitmap? = null
    private var availableCategories: List<Category> = emptyList()

    private var allGroupMembers = listOf<GroupMember>()
    private var pendingGroupFriendShares = listOf<FriendItem>()

    // Group state: supports both adding to an existing group and creating a new one
    private var createdGroupId: Long = 0
    private var isGroupCreated = false
    private var isAddingToExistingGroup = false

    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            openCamera()
        } else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            currentPhotoPath?.let { path ->
                displayImage(path)
                binding.btnScanText.isEnabled = true
            }
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { selectedUri ->
            copyUriToLocalReceiptFile(selectedUri)?.let { savedPath ->
                displayImage(savedPath)
                binding.btnScanText.isEnabled = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAddGroupExpenseBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[AddGroupExpenseViewModel::class.java]
        syncManager = SyncManager(this)
        syncPrefs = SyncPrefs(this)

        val existingGroupId = intent.getLongExtra("group_id", 0L)

        setupUI()
        observeData()
        setupBackPressedCallback()

        if (existingGroupId > 0L) {
            // Opened from inside an existing group: skip group creation dialogs
            createdGroupId = existingGroupId
            isGroupCreated = true
            isAddingToExistingGroup = true
            binding.loadingLayout.visibility = View.GONE
            binding.scrollView.visibility = View.VISIBLE
            viewModel.loadGroupMembers(existingGroupId)
        } else {
            // Opened from MainActivity or GroupsActivity: create a new group first
            showMemberCountDialog()
        }
    }

    private fun setupBackPressedCallback() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isGroupCreated && !isAddingToExistingGroup) {
                    MaterialAlertDialogBuilder(this@AddGroupExpenseActivity)
                        .setTitle("Cancel Group Expense?")
                        .setMessage("The group has already been created. Are you sure you want to cancel?")
                        .setPositiveButton("Yes, Cancel") { _, _ -> finish() }
                        .setNegativeButton("Continue", null)
                        .show()
                } else {
                    finish()
                }
            }
        })
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.scrollView.visibility = View.GONE
        binding.loadingLayout.visibility = View.VISIBLE

        updateDateDisplay()
        setupAmountWatcher()

        binding.llCameraPrompt.setOnClickListener {
            checkCameraPermission()
        }

        binding.ivReceiptPreview.setOnClickListener {
            showReplaceReceiptDialog()
        }

        binding.btnUploadReceipt.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        binding.btnScanText.setOnClickListener {
            scanTextFromImage()
        }

        binding.btnScanText.isEnabled = false

        binding.etDate.setOnClickListener {
            showDatePicker()
        }

        binding.btnSaveExpense.setOnClickListener {
            saveGroupExpense()
        }
    }

    private fun showReplaceReceiptDialog() {
        val options = arrayOf("Retake Photo (Camera)", "Upload Different Image")
        MaterialAlertDialogBuilder(this)
            .setTitle("Replace Receipt Photo")
            .setItems(options) { _, which ->
                if (which == 0) {
                    checkCameraPermission()
                } else {
                    pickImageLauncher.launch("image/*")
                }
            }
            .show()
    }

    private fun copyUriToLocalReceiptFile(uri: Uri): String? {
        return try {
            val destinationFile = createImageFile()
            contentResolver.openInputStream(uri)?.use { input ->
                destinationFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            destinationFile.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            Toast.makeText(this, "Error loading selected image", Toast.LENGTH_SHORT).show()
            null
        }
    }

    private fun setupAmountWatcher() {
        binding.etAmount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateShareDisplay()
            }
        })
    }

    private fun observeData() {
        viewModel.categories.observe(this) { categories ->
            setupCategoryDropdown(categories)
        }

        viewModel.groupCreated.observe(this) { groupId ->
            if (groupId > 0) {
                createdGroupId = groupId
                isGroupCreated = true
                binding.loadingLayout.visibility = View.GONE
                binding.scrollView.visibility = View.VISIBLE

                linkPendingFriendsToCreatedGroup(groupId)
                viewModel.loadGroupMembers(groupId)
            }
        }

        viewModel.groupMembers.observe(this) { members ->
            if (isGroupCreated) {
                allGroupMembers = members
                setupShareDisplay(members)
            }
        }
    }

    private fun linkPendingFriendsToCreatedGroup(groupId: Long) {
        val friendsToShare = pendingGroupFriendShares.distinctBy { it.syncCode }
        if (friendsToShare.isEmpty() || !syncPrefs.isPaired) return
        pendingGroupFriendShares = emptyList()

        lifecycleScope.launch(Dispatchers.IO) {
            val db = BillBuddyDatabase.getDatabase(this@AddGroupExpenseActivity)
            val group = db.groupDao().getGroupById(groupId) ?: return@launch
            val members = db.groupMemberDao().getGroupMembersSync(groupId)
            val usedMemberUuids = mutableSetOf<String>()

            for (friend in friendsToShare) {
                val matchedMember = members.firstOrNull { member ->
                    member.memberUuid !in usedMemberUuids &&
                            member.linkedSyncCode.isNullOrBlank() &&
                            member.name.equals(friend.displayName.trim(), ignoreCase = true)
                }
                matchedMember?.let { usedMemberUuids.add(it.memberUuid) }

                syncManager.shareGroupWithFriend(
                    groupUuid = group.groupUuid,
                    friendSyncCode = friend.syncCode,
                    existingMemberUuid = matchedMember?.memberUuid
                )
            }
            syncManager.syncNow()
            withContext(Dispatchers.Main) {
                viewModel.loadGroupMembers(groupId)
            }
        }
    }

    private fun showMemberCountDialog() {
        val input = TextInputEditText(this)
        input.hint = "Number of members (2-50)"
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        input.setText("2")

        val textInputLayout = com.google.android.material.textfield.TextInputLayout(this)
        textInputLayout.hint = "Number of members"
        textInputLayout.addView(input)

        val paddingInDp = 24
        val paddingInPx = (paddingInDp * resources.displayMetrics.density).toInt()
        textInputLayout.setPadding(paddingInPx, paddingInPx / 2, paddingInPx, 0)

        MaterialAlertDialogBuilder(this)
            .setTitle("How many members?")
            .setMessage("Please enter the number of members to add to the group.")
            .setView(textInputLayout)
            .setPositiveButton("Next") { _, _ ->
                val memberCountText = input.text.toString().trim()
                val memberCount = memberCountText.toIntOrNull()

                when {
                    memberCount == null -> {
                        Toast.makeText(this, "Please enter a valid number", Toast.LENGTH_SHORT).show()
                        showMemberCountDialog()
                    }
                    memberCount < 2 -> {
                        Toast.makeText(this, "Group must have at least 2 members", Toast.LENGTH_SHORT).show()
                        showMemberCountDialog()
                    }
                    memberCount > 50 -> {
                        Toast.makeText(this, "Maximum 50 members allowed", Toast.LENGTH_SHORT).show()
                        showMemberCountDialog()
                    }
                    else -> {
                        showCreateGroupDialog(memberCount)
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                finish()
            }
            .setCancelable(false)
            .show()

        input.requestFocus()
        input.selectAll()
    }

    private fun showCreateGroupDialog(memberCount: Int) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_create_group_with_members, null)
        val etGroupName = dialogView.findViewById<TextInputEditText>(R.id.etGroupName)
        val etGroupDescription = dialogView.findViewById<TextInputEditText>(R.id.etGroupDescription)
        val btnPickFriend = dialogView.findViewById<MaterialButton>(R.id.btnPickFriend)
        val membersContainer = dialogView.findViewById<android.widget.LinearLayout>(R.id.llMembersContainer)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCancel)
        val btnCreateGroup = dialogView.findViewById<MaterialButton>(R.id.btnDialogCreateGroup)

        val memberInputs = mutableListOf<TextInputEditText>()
        val selectedFriendsBySlot = mutableMapOf<Int, FriendItem>()
        var cachedFriends = listOf<FriendItem>()
        var isProgrammaticEdit = false

        fun updateFriendPickerButton() {
            if (cachedFriends.isEmpty()) {
                btnPickFriend.visibility = View.GONE
                return
            }
            val selectedCodes = selectedFriendsBySlot.values.map { it.syncCode }.toSet()
            val remainingFriends = cachedFriends.count { it.syncCode !in selectedCodes }
            val openSlots = memberInputs.indices.count { idx ->
                idx !in selectedFriendsBySlot && memberInputs[idx].text?.toString()?.trim().isNullOrEmpty()
            }
            btnPickFriend.visibility = View.VISIBLE
            btnPickFriend.isEnabled = remainingFriends > 0 && openSlots > 0
            btnPickFriend.text = when {
                remainingFriends == 0 -> "All Friends Added"
                openSlots == 0 -> "All Member Slots Filled"
                else -> "+ Pick Friend ($remainingFriends available)"
            }
        }

        fun highlightLiveDuplicates() {
            val counts = mutableMapOf<String, Int>()
            memberInputs.forEach { input ->
                val key = input.text?.toString()?.trim()?.lowercase().orEmpty()
                if (key.isNotEmpty()) {
                    counts[key] = (counts[key] ?: 0) + 1
                }
            }
            memberInputs.forEach { input ->
                val key = input.text?.toString()?.trim()?.lowercase().orEmpty()
                if (key.isNotEmpty() && (counts[key] ?: 0) > 1) {
                    input.error = "Duplicate member name"
                } else if (input.error == "Duplicate member name") {
                    input.error = null
                }
            }
        }

        membersContainer.removeAllViews()
        repeat(memberCount) { index ->
            val memberInput = TextInputEditText(this)
            memberInput.hint = "Member ${index + 1} Name"

            val layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            layoutParams.bottomMargin = 24
            memberInput.layoutParams = layoutParams

            memberInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!isProgrammaticEdit) {
                        val linkedFriend = selectedFriendsBySlot[index]
                        val currentText = s?.toString()?.trim().orEmpty()
                        if (linkedFriend != null && !currentText.equals(linkedFriend.displayName.trim(), ignoreCase = true)) {
                            selectedFriendsBySlot.remove(index)
                            memberInput.hint = "Member ${index + 1} Name"
                        }
                        updateFriendPickerButton()
                    }
                    highlightLiveDuplicates()
                }
            })

            memberInputs.add(memberInput)
            membersContainer.addView(memberInput)
        }

        if (syncPrefs.isPaired) {
            lifecycleScope.launch {
                syncManager.fetchFriends().onSuccess { data ->
                    cachedFriends = data.friends.distinctBy { it.syncCode }
                    updateFriendPickerButton()
                }
            }
        }

        btnPickFriend.setOnClickListener {
            val selectedCodes = selectedFriendsBySlot.values.map { it.syncCode }.toSet()
            val existingNamesLower = memberInputs
                .mapNotNull { it.text?.toString()?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                .toSet()

            // Exclude friends already picked by syncCode or already typed by displayName
            val availableFriends = cachedFriends.filter { friend ->
                friend.syncCode !in selectedCodes &&
                        friend.displayName.trim().lowercase() !in existingNamesLower
            }

            if (availableFriends.isEmpty()) {
                Toast.makeText(this, "No remaining unadded friends to pick", Toast.LENGTH_SHORT).show()
                updateFriendPickerButton()
                return@setOnClickListener
            }

            val emptySlotIndices = memberInputs.indices.filter { idx ->
                idx !in selectedFriendsBySlot && memberInputs[idx].text?.toString()?.trim().isNullOrEmpty()
            }
            if (emptySlotIndices.isEmpty()) {
                Toast.makeText(this, "Clear a member field first to pick a friend", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val labels = availableFriends.map {
                "${it.displayName} (${it.loginIdentifier ?: it.syncCode})"
            }.toTypedArray()
            val checkedItems = BooleanArray(availableFriends.size)

            MaterialAlertDialogBuilder(this)
                .setTitle("Select Friends (up to ${emptySlotIndices.size})")
                .setMultiChoiceItems(labels, checkedItems) { dialog, which, isChecked ->
                    if (isChecked) {
                        val selectedCount = checkedItems.count { it }
                        if (selectedCount > emptySlotIndices.size) {
                            checkedItems[which] = false
                            (dialog as? androidx.appcompat.app.AlertDialog)
                                ?.listView
                                ?.setItemChecked(which, false)
                            Toast.makeText(
                                this,
                                "Only ${emptySlotIndices.size} empty member slot(s) left",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .setPositiveButton("Add Selected") { _, _ ->
                    val chosenFriends = availableFriends.filterIndexed { idx, _ -> checkedItems[idx] }
                    isProgrammaticEdit = true
                    try {
                        chosenFriends.forEachIndexed { i, friend ->
                            val slotIdx = emptySlotIndices.getOrNull(i) ?: return@forEachIndexed
                            selectedFriendsBySlot[slotIdx] = friend
                            val input = memberInputs[slotIdx]
                            input.setText(friend.displayName.trim())
                            input.hint = "Member ${slotIdx + 1} (Friend • Synced)"
                            input.error = null
                        }
                    } finally {
                        isProgrammaticEdit = false
                    }
                    highlightLiveDuplicates()
                    updateFriendPickerButton()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        val alertDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Create Group for Expense")
            .setMessage("Enter group details and member names.")
            .setView(dialogView)
            .setCancelable(false)
            .create()

        alertDialog.show()

        alertDialog.window?.let { window ->
            val displayMetrics = resources.displayMetrics
            val maxHeight = (displayMetrics.heightPixels * 0.85).toInt()
            window.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(maxHeight, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }

        btnCancel.setOnClickListener {
            alertDialog.dismiss()
            finish()
        }

        btnCreateGroup.setOnClickListener {
            val groupName = etGroupName.text.toString().trim()
            val description = etGroupDescription.text.toString().trim()
            val blankMemberPositions = mutableListOf<Int>()

            val members = mutableListOf<String>()
            for (i in memberInputs.indices) {
                val name = memberInputs[i].text.toString().trim()
                if (name.isNotEmpty()) {
                    members.add(name)
                } else {
                    blankMemberPositions.add(i + 1)
                }
            }

            if (groupName.isEmpty()) {
                Toast.makeText(this@AddGroupExpenseActivity, "Please enter a group name", Toast.LENGTH_SHORT).show()
                etGroupName.requestFocus()
                return@setOnClickListener
            }

            if (blankMemberPositions.isNotEmpty()) {
                val positionText = when (blankMemberPositions.size) {
                    1 -> "Member ${blankMemberPositions[0]}"
                    2 -> "Members ${blankMemberPositions[0]} and ${blankMemberPositions[1]}"
                    else -> {
                        val lastPosition = blankMemberPositions.last()
                        val otherPositions = blankMemberPositions.dropLast(1).joinToString(", ")
                        "Members $otherPositions, and $lastPosition"
                    }
                }

                MaterialAlertDialogBuilder(this@AddGroupExpenseActivity)
                    .setTitle("Missing Member Names")
                    .setMessage("$positionText ${if (blankMemberPositions.size == 1) "is" else "are"} blank. Please enter ${if (blankMemberPositions.size == 1) "a name" else "names"} for all members.")
                    .setPositiveButton("OK") { _, _ ->
                        val firstBlankIndex = blankMemberPositions[0] - 1
                        if (firstBlankIndex < memberInputs.size) {
                            val inputField = memberInputs[firstBlankIndex]
                            inputField.requestFocus()
                            inputField.error = "Please enter a name"
                        }
                    }
                    .show()
                return@setOnClickListener
            }

            if (members.size < 2) {
                Toast.makeText(this@AddGroupExpenseActivity, "Please enter at least 2 member names", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Guard against duplicate friend Sync Codes
            val seenFriendCodes = mutableSetOf<String>()
            for ((slotIdx, friend) in selectedFriendsBySlot) {
                if (!seenFriendCodes.add(friend.syncCode)) {
                    Toast.makeText(
                        this@AddGroupExpenseActivity,
                        "${friend.displayName} is already added to this group",
                        Toast.LENGTH_SHORT
                    ).show()
                    memberInputs.getOrNull(slotIdx)?.requestFocus()
                    return@setOnClickListener
                }
            }

            val duplicateValidation = validateMemberNames(members)
            if (!duplicateValidation.isValid) {
                showDuplicateNameError(duplicateValidation.duplicateName, duplicateValidation.positions, membersContainer)
                return@setOnClickListener
            }

            pendingGroupFriendShares = selectedFriendsBySlot.values.toList()
            viewModel.createGroupWithMembers(
                groupName = groupName,
                description = description.ifBlank { null },
                memberNames = members
            )
            alertDialog.dismiss()
        }
    }

    private fun validateMemberNames(memberNames: List<String>): ValidationResult {
        val nameCount = mutableMapOf<String, MutableList<Int>>()

        memberNames.forEachIndexed { index, name ->
            val normalizedName = name.lowercase().trim()
            if (normalizedName.isNotEmpty()) {
                if (!nameCount.containsKey(normalizedName)) {
                    nameCount[normalizedName] = mutableListOf()
                }
                nameCount[normalizedName]!!.add(index + 1)
            }
        }

        nameCount.forEach { (name, positions) ->
            if (positions.size > 1) {
                return ValidationResult(false, name, positions)
            }
        }

        return ValidationResult(true)
    }

    private fun showDuplicateNameError(duplicateName: String, positions: List<Int>, membersContainer: android.widget.LinearLayout) {
        val positionText = positions.joinToString(", ")

        MaterialAlertDialogBuilder(this)
            .setTitle("Duplicate Member Names")
            .setMessage("The name '$duplicateName' appears multiple times (Members: $positionText).\n\nPlease ensure all member names are unique.")
            .setPositiveButton("OK") { _, _ ->
                highlightDuplicateField(positions.first() - 1, membersContainer)
            }
            .show()
    }

    private fun highlightDuplicateField(position: Int, membersContainer: android.widget.LinearLayout) {
        try {
            if (position < membersContainer.childCount) {
                val inputField = membersContainer.getChildAt(position) as TextInputEditText
                inputField.requestFocus()
                inputField.selectAll()
                inputField.error = "Duplicate name - please use a unique name"
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    data class ValidationResult(
        val isValid: Boolean,
        val duplicateName: String = "",
        val positions: List<Int> = emptyList()
    )

    private fun setupCategoryDropdown(categories: List<Category>) {
        availableCategories = categories
        val categoryNames = categories.map { it.name }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, categoryNames)
        binding.actvCategory.setAdapter(adapter)

        binding.actvCategory.setOnItemClickListener { _, _, position, _ ->
            selectedCategoryId = categories[position].id
        }

        if (categories.isNotEmpty() && selectedCategoryId == 0L) {
            binding.actvCategory.setText(categories[0].name, false)
            selectedCategoryId = categories[0].id
        }
    }

    private fun setupShareDisplay(members: List<GroupMember>) {
        binding.llMemberSelection.removeAllViews()

        if (members.isEmpty()) {
            val emptyText = android.widget.TextView(this)
            emptyText.text = "No members found in this group."
            binding.llMemberSelection.addView(emptyText)
            return
        }

        createShareInfoProgrammatically(members)
        updateShareDisplay()
    }

    private fun createShareInfoProgrammatically(members: List<GroupMember>) {
        val cardView = com.google.android.material.card.MaterialCardView(this)
        cardView.radius = 24f
        cardView.setCardBackgroundColor(ContextCompat.getColor(this, android.R.color.white))
        cardView.cardElevation = 4f

        val cardParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        )
        cardParams.setMargins(0, 16, 0, 16)
        cardView.layoutParams = cardParams

        val containerLayout = android.widget.LinearLayout(this)
        containerLayout.orientation = android.widget.LinearLayout.VERTICAL
        containerLayout.setPadding(48, 32, 48, 32)

        val titleText = android.widget.TextView(this)
        titleText.text = "Expense will be shared equally among:"
        titleText.textSize = 16f
        titleText.setTypeface(null, android.graphics.Typeface.BOLD)
        titleText.setTextColor(ContextCompat.getColor(this, android.R.color.black))
        containerLayout.addView(titleText)

        val spacer = View(this)
        val spacerParams = android.widget.LinearLayout.LayoutParams(0, 24)
        spacer.layoutParams = spacerParams
        containerLayout.addView(spacer)

        members.forEach { member ->
            val memberLayout = android.widget.LinearLayout(this)
            memberLayout.orientation = android.widget.LinearLayout.HORIZONTAL
            memberLayout.gravity = android.view.Gravity.CENTER_VERTICAL

            val memberParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            memberParams.setMargins(0, 8, 0, 8)
            memberLayout.layoutParams = memberParams

            val checkIcon = android.widget.TextView(this)
            checkIcon.text = "✓"
            checkIcon.textSize = 16f
            checkIcon.setTextColor(ContextCompat.getColor(this, android.R.color.holo_green_dark))
            checkIcon.setTypeface(null, android.graphics.Typeface.BOLD)

            val iconParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            iconParams.setMargins(0, 0, 24, 0)
            checkIcon.layoutParams = iconParams
            memberLayout.addView(checkIcon)

            val memberText = android.widget.TextView(this)
            memberText.text = member.name
            memberText.textSize = 14f
            memberText.setTextColor(ContextCompat.getColor(this, android.R.color.black))
            memberLayout.addView(memberText)

            containerLayout.addView(memberLayout)
        }

        val shareText = android.widget.TextView(this)
        shareText.id = android.R.id.text1
        shareText.textSize = 14f
        shareText.setTextColor(ContextCompat.getColor(this, android.R.color.darker_gray))
        shareText.setTypeface(null, android.graphics.Typeface.ITALIC)

        val shareParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        )
        shareParams.setMargins(0, 24, 0, 0)
        shareText.layoutParams = shareParams
        containerLayout.addView(shareText)

        cardView.addView(containerLayout)
        binding.llMemberSelection.addView(cardView)
    }

    private fun updateShareDisplay() {
        val shareText = binding.llMemberSelection.findViewById<android.widget.TextView>(android.R.id.text1)
        val currentAmount = binding.etAmount.text.toString().toDoubleOrNull() ?: 0.0
        val memberCount = allGroupMembers.size

        if (memberCount > 0 && currentAmount > 0) {
            val sharePerPerson = currentAmount / memberCount
            shareText?.text = "Each person will pay: ₱${"%.2f".format(sharePerPerson)} ($memberCount people sharing)"
        } else if (memberCount > 0) {
            shareText?.text = "$memberCount people will share this expense equally"
        } else {
            shareText?.text = "Loading group members..."
        }
    }

    private fun checkCameraPermission() {
        when {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED -> {
                openCamera()
            }
            else -> {
                requestPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun openCamera() {
        val photoFile = try {
            createImageFile()
        } catch (ex: IOException) {
            Toast.makeText(this, "Error creating image file", Toast.LENGTH_SHORT).show()
            null
        }

        photoFile?.also {
            val photoURI: Uri = FileProvider.getUriForFile(
                this,
                "com.billbuddy.app.fileprovider",
                it
            )
            takePictureLauncher.launch(photoURI)
        }
    }

    @Throws(IOException::class)
    private fun createImageFile(): File {
        val timeStamp: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val storageDir: File? = getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        return File.createTempFile(
            "RECEIPT_${timeStamp}_",
            ".jpg",
            storageDir
        ).apply {
            currentPhotoPath = absolutePath
        }
    }

    private fun displayImage(imagePath: String) {
        try {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, Uri.fromFile(File(imagePath)))
                ImageDecoder.decodeBitmap(source)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(contentResolver, Uri.fromFile(File(imagePath)))
            }

            capturedBitmap = bitmap
            binding.ivReceiptPreview.setImageBitmap(bitmap)
            binding.ivReceiptPreview.visibility = View.VISIBLE
            binding.llCameraPrompt.visibility = View.GONE
        } catch (e: IOException) {
            e.printStackTrace()
            Toast.makeText(this, "Error loading image", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scanTextFromImage() {
        val image = try {
            currentPhotoPath?.let { path ->
                InputImage.fromFilePath(this, Uri.fromFile(File(path)))
            } ?: capturedBitmap?.let { InputImage.fromBitmap(it, 0) }
        } catch (e: IOException) {
            capturedBitmap?.let { InputImage.fromBitmap(it, 0) }
        }

        if (image == null) {
            Toast.makeText(this, "Please capture or upload an image first", Toast.LENGTH_SHORT).show()
            return
        }

        textRecognizer.process(image)
            .addOnSuccessListener { visionText ->
                processExtractedVisionText(visionText)
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Text recognition failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun processExtractedVisionText(visionText: Text) {
        if (visionText.text.isBlank()) {
            Toast.makeText(this, "No text found in image", Toast.LENGTH_SHORT).show()
            return
        }

        val parsed = ReceiptParser.parse(visionText, availableCategories)

        try {
            binding.tvScannedText.text = parsed.reconstructedText
        } catch (_: Exception) {
        }

        val detectedItems = mutableListOf<String>()

        if (!parsed.title.isNullOrBlank() && binding.etExpenseTitle.text.isNullOrBlank()) {
            binding.etExpenseTitle.setText(parsed.title)
            detectedItems.add("Title: ${parsed.title}")
        }

        parsed.totalAmount?.let { amount ->
            binding.etAmount.setText(String.format(Locale.US, "%.2f", amount))
            updateShareDisplay()
            detectedItems.add("Total: ₱${String.format(Locale.US, "%.2f", amount)}")
        }

        parsed.date?.let { receiptDate ->
            selectedDate.time = receiptDate
            updateDateDisplay()
            val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(receiptDate)
            detectedItems.add("Date: $dateStr")
        }

        parsed.suggestedCategory?.let { category ->
            binding.actvCategory.setText(category.name, false)
            selectedCategoryId = category.id
            detectedItems.add("Category: ${category.name}")
        }

        if (detectedItems.isNotEmpty()) {
            Toast.makeText(this, "Detected — ${detectedItems.joinToString(" | ")}", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Could not auto-detect details. Please enter manually.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDatePicker() {
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                selectedDate.set(year, month, dayOfMonth)
                updateDateDisplay()
            },
            selectedDate.get(Calendar.YEAR),
            selectedDate.get(Calendar.MONTH),
            selectedDate.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun updateDateDisplay() {
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)
        binding.etDate.setText(dateFormat.format(selectedDate.time))
    }

    private fun saveGroupExpense() {
        val title = binding.etExpenseTitle.text.toString().trim()
        val amountStr = binding.etAmount.text.toString().trim()
        val notes = binding.etNotes.text.toString().trim()

        if (title.isEmpty()) {
            binding.etExpenseTitle.error = "Title is required"
            binding.etExpenseTitle.requestFocus()
            return
        }

        if (amountStr.isEmpty()) {
            binding.etAmount.error = "Amount is required"
            binding.etAmount.requestFocus()
            return
        }

        val amount = amountStr.toDoubleOrNull()
        if (amount == null || amount <= 0) {
            binding.etAmount.error = "Please enter a valid amount"
            binding.etAmount.requestFocus()
            return
        }

        if (allGroupMembers.isEmpty()) {
            Toast.makeText(this, "No group members found. Please try again.", Toast.LENGTH_SHORT).show()
            return
        }

        if (selectedCategoryId == 0L) {
            Toast.makeText(this, "Please select a category", Toast.LENGTH_SHORT).show()
            return
        }

        val allMemberIds = allGroupMembers.map { it.id }

        viewModel.addGroupExpense(
            groupId = createdGroupId,
            title = title,
            amount = amount,
            categoryId = selectedCategoryId,
            date = selectedDate.time,
            notes = notes.ifBlank { null },
            receiptPath = currentPhotoPath,
            splitAmong = allMemberIds
        )

        Toast.makeText(this, "Group expense saved successfully!", Toast.LENGTH_SHORT).show()

        if (isAddingToExistingGroup) {
            finish()
        } else {
            val intent = Intent(this, GroupDetailActivity::class.java)
            intent.putExtra("group_id", createdGroupId)
            startActivity(intent)
            finish()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                if (isGroupCreated && !isAddingToExistingGroup) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Cancel Group Expense?")
                        .setMessage("The group has already been created. Are you sure you want to cancel?")
                        .setPositiveButton("Yes, Cancel") { _, _ -> finish() }
                        .setNegativeButton("Continue", null)
                        .show()
                } else {
                    finish()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        textRecognizer.close()
    }
}