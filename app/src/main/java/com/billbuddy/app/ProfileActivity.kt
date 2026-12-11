package com.billbuddy.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.billbuddy.app.databinding.ActivityProfileBinding
import com.billbuddy.app.network.AppNotificationHelper
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private lateinit var syncPrefs: SyncPrefs
    private lateinit var syncManager: SyncManager

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                handleAvatarSelected(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        syncPrefs = SyncPrefs(this)
        syncManager = SyncManager(this)

        setSupportActionBar(binding.toolbar)
        BottomNavHelper.setup(this, binding.bottomNav, R.id.nav_profile)

        setupListeners()
        refreshProfileUI()
    }

    override fun onResume() {
        super.onResume()
        BottomNavHelper.setup(this, binding.bottomNav, R.id.nav_profile)
        refreshProfileUI()
    }

    private fun setupListeners() {
        binding.btnOpenSignIn.setOnClickListener {
            showSignInDialog()
        }

        binding.btnUploadAvatar.setOnClickListener {
            pickAvatarLauncher.launch("image/*")
        }

        binding.btnRemoveAvatar.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Remove Profile Picture")
                .setMessage("Are you sure you want to remove your profile picture?")
                .setPositiveButton("Remove") { _, _ ->
                    binding.btnRemoveAvatar.isEnabled = false
                    lifecycleScope.launch {
                        val res = syncManager.deleteAvatar()
                        binding.btnRemoveAvatar.isEnabled = true
                        res.onSuccess {
                            refreshProfileUI()
                            Toast.makeText(this@ProfileActivity, "Profile picture removed", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnSaveProfile.setOnClickListener {
            val newName = binding.etProfileDisplayName.text?.toString()?.trim().orEmpty()
            val newLogin = binding.etProfileLoginId.text?.toString()?.trim().orEmpty()
            if (newName.isEmpty()) {
                Toast.makeText(this, "Display name cannot be empty", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.btnSaveProfile.isEnabled = false
            binding.btnSaveProfile.text = "Saving..."
            lifecycleScope.launch {
                val res = syncManager.updateProfile(newName, newLogin)
                binding.btnSaveProfile.isEnabled = true
                binding.btnSaveProfile.text = "Save Profile"
                res.onSuccess {
                    refreshProfileUI()
                    Toast.makeText(this@ProfileActivity, "Profile updated!", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnCopySyncCode.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("BillBuddy Sync Code", syncPrefs.syncCode))
            Toast.makeText(this, "Sync Code copied: ${syncPrefs.syncCode}", Toast.LENGTH_SHORT).show()
        }

        binding.btnProfileSyncNow.setOnClickListener {
            binding.btnProfileSyncNow.isEnabled = false
            binding.btnProfileSyncNow.text = "Syncing..."
            lifecycleScope.launch {
                val res = syncManager.syncNow()
                binding.btnProfileSyncNow.isEnabled = true
                binding.btnProfileSyncNow.text = "Sync Now"
                res.onSuccess { count ->
                    refreshProfileUI()
                    Toast.makeText(this@ProfileActivity, "Synced $count items!", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnUpdateSyncCode.setOnClickListener {
            val newCode = binding.etNewSyncCode.text?.toString()?.trim()?.uppercase().orEmpty()
            if (newCode.length < 4) {
                Toast.makeText(this, "Sync Code must be at least 4 characters", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.btnUpdateSyncCode.isEnabled = false
            binding.btnUpdateSyncCode.text = "Updating..."
            lifecycleScope.launch {
                val res = syncManager.updateSyncCode(newCode)
                binding.btnUpdateSyncCode.isEnabled = true
                binding.btnUpdateSyncCode.text = "Update Sync Code"
                res.onSuccess { updated ->
                    binding.etNewSyncCode.setText("")
                    refreshProfileUI()
                    Toast.makeText(
                        this@ProfileActivity,
                        "Sync Code updated to ${updated.syncCode}",
                        Toast.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnChangePin.setOnClickListener {
            val currentPin = binding.etCurrentPin.text?.toString()?.trim().orEmpty()
            val newPin = binding.etNewPin.text?.toString()?.trim().orEmpty()
            if (currentPin.length < 4 || newPin.length < 4) {
                Toast.makeText(this, "Enter valid 4-digit PINs", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.btnChangePin.isEnabled = false
            binding.btnChangePin.text = "Updating..."
            lifecycleScope.launch {
                val res = syncManager.changePin(currentPin, newPin)
                binding.btnChangePin.isEnabled = true
                binding.btnChangePin.text = "Change PIN"
                res.onSuccess {
                    binding.etCurrentPin.setText("")
                    binding.etNewPin.setText("")
                    Toast.makeText(this@ProfileActivity, "PIN updated successfully!", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.switchLoanDueDayReminder.setOnCheckedChangeListener { buttonView, isChecked ->
            if (!buttonView.isPressed) return@setOnCheckedChangeListener
            LoanScheduler.setDueDayReminderEnabled(this, isChecked)
            lifecycleScope.launch {
                LoanScheduler.rescheduleAllActiveLoans(this@ProfileActivity)
                Toast.makeText(
                    this@ProfileActivity,
                    if (isChecked) "Payment-day loan reminders enabled" else "Payment-day loan reminders disabled",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnEarlyReminderDays.setOnClickListener {
            showEarlyReminderDialog()
        }

        binding.btnOpenFriendsFromProfile.setOnClickListener {
            startActivity(Intent(this, FriendsActivity::class.java))
            finish()
        }

        binding.btnToggleThemeProfile.setOnClickListener {
            ThemeHelper.toggleTheme(this)
        }

        binding.btnProfileSignOut.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Sign Out")
                .setMessage("Disconnect this device from cloud sync? Your local data remains on this phone.")
                .setPositiveButton("Sign Out") { _, _ ->
                    syncPrefs.clear()
                    AppNotificationHelper.resetBaseline(this)
                    refreshProfileUI()
                    Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnDeleteAccount.setOnClickListener {
            showDeleteAccountDialog()
        }
    }

    private fun showEarlyReminderDialog() {
        val dayOptions = intArrayOf(0, 1, 2, 3, 5, 7)
        val labels = dayOptions.map { LoanScheduler.formatEarlyReminderLabel(it) }.toTypedArray()
        val currentDays = LoanScheduler.getEarlyReminderDays(this)
        val selectedIdx = dayOptions.indexOf(currentDays).let { if (it >= 0) it else 3 }

        MaterialAlertDialogBuilder(this)
            .setTitle("Early Loan Reminder")
            .setSingleChoiceItems(labels, selectedIdx) { dialog, which ->
                val chosenDays = dayOptions[which]
                LoanScheduler.setEarlyReminderDays(this, chosenDays)
                updateLoanReminderUI()
                dialog.dismiss()

                lifecycleScope.launch {
                    LoanScheduler.rescheduleAllActiveLoans(this@ProfileActivity)
                    Toast.makeText(
                        this@ProfileActivity,
                        "Early reminder set to: ${LoanScheduler.formatEarlyReminderLabel(chosenDays)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateLoanReminderUI() {
        binding.switchLoanDueDayReminder.isChecked = LoanScheduler.isDueDayReminderEnabled(this)
        val earlyDays = LoanScheduler.getEarlyReminderDays(this)
        binding.btnEarlyReminderDays.text =
            "Early Reminder: ${LoanScheduler.formatEarlyReminderLabel(earlyDays)}"
    }

    private fun handleAvatarSelected(uri: Uri) {
        binding.btnUploadAvatar.isEnabled = false
        binding.btnUploadAvatar.text = "Uploading..."

        lifecycleScope.launch {
            val compressed = withContext(Dispatchers.IO) { compressAvatarFromUri(uri) }
            if (compressed == null) {
                binding.btnUploadAvatar.isEnabled = true
                binding.btnUploadAvatar.text = "Upload Photo"
                Toast.makeText(this@ProfileActivity, "Could not read selected image", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val res = syncManager.uploadAvatar(compressed)
            binding.btnUploadAvatar.isEnabled = true
            binding.btnUploadAvatar.text = "Upload Photo"
            res.onSuccess {
                refreshProfileUI()
                Toast.makeText(this@ProfileActivity, "Profile picture updated!", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun compressAvatarFromUri(uri: Uri, maxSize: Int = 256): ByteArray? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxSize * 2 || bounds.outHeight / sampleSize > maxSize * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val scale = min(1f, maxSize.toFloat() / max(decoded.width, decoded.height))
            val targetW = max(1, (decoded.width * scale).roundToInt())
            val targetH = max(1, (decoded.height * scale).roundToInt())
            val scaled = if (targetW != decoded.width || targetH != decoded.height) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            scaled.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshProfileUI() {
        val isDark = ThemeHelper.isDarkModeActive(this)
        binding.btnToggleThemeProfile.text = if (isDark) "Switch to Light Mode" else "Switch to Dark Mode"
        updateLoanReminderUI()

        if (!syncPrefs.isPaired) {
            binding.cardSignedOut.visibility = View.VISIBLE
            binding.layoutSignedInContent.visibility = View.GONE
            binding.btnOpenFriendsFromProfile.visibility = View.GONE
            binding.btnProfileSignOut.visibility = View.GONE
            binding.cardDangerZone.visibility = View.GONE
            return
        }

        binding.cardSignedOut.visibility = View.GONE
        binding.layoutSignedInContent.visibility = View.VISIBLE
        binding.btnOpenFriendsFromProfile.visibility = View.VISIBLE
        binding.btnProfileSignOut.visibility = View.VISIBLE
        binding.cardDangerZone.visibility = View.VISIBLE

        val name = syncPrefs.displayName.ifBlank { "BillBuddy User" }
        val handle = syncPrefs.loginIdentifier.ifBlank { "No email or username linked yet" }

        binding.tvAvatarInitial.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "B"
        binding.tvProfileHeaderName.text = name
        binding.tvProfileHeaderHandle.text = handle
        binding.etProfileDisplayName.setText(name)
        binding.etProfileLoginId.setText(syncPrefs.loginIdentifier)
        binding.tvProfileSyncCode.text = syncPrefs.syncCode

        if (syncPrefs.hasAvatar && syncPrefs.syncCode.isNotBlank()) {
            binding.btnRemoveAvatar.visibility = View.VISIBLE
            binding.ivProfileAvatar.visibility = View.VISIBLE
            Glide.with(this)
                .load(syncPrefs.getAvatarUrl(syncPrefs.syncCode))
                .listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Drawable>,
                        isFirstResource: Boolean
                    ): Boolean {
                        binding.ivProfileAvatar.visibility = View.GONE
                        binding.tvAvatarInitial.visibility = View.VISIBLE
                        return false
                    }

                    override fun onResourceReady(
                        resource: Drawable,
                        model: Any,
                        target: Target<Drawable>?,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        binding.tvAvatarInitial.visibility = View.GONE
                        binding.ivProfileAvatar.visibility = View.VISIBLE
                        return false
                    }
                })
                .into(binding.ivProfileAvatar)
        } else {
            binding.btnRemoveAvatar.visibility = View.GONE
            binding.ivProfileAvatar.visibility = View.GONE
            binding.tvAvatarInitial.visibility = View.VISIBLE
        }

        binding.tvProfileLastSynced.text = if (syncPrefs.lastSyncedAt > 0L) {
            val fmt = SimpleDateFormat("MMM dd, yyyy • h:mm a", Locale.US)
            "Last synced: ${fmt.format(Date(syncPrefs.lastSyncedAt))}"
        } else {
            "Last synced: Not synced yet"
        }
    }

    private fun showDeleteAccountDialog() {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        val tilPin = TextInputLayout(this).apply { hint = "Confirm Current 4-Digit PIN" }
        val etPin = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        tilPin.addView(etPin)
        container.addView(tilPin)

        MaterialAlertDialogBuilder(this)
            .setTitle("Delete BillBuddy Account?")
            .setMessage("This action cannot be undone. Enter your current 4-digit PIN to permanently delete your cloud account.")
            .setView(container)
            .setPositiveButton("Delete Permanently") { _, _ ->
                val pin = etPin.text?.toString()?.trim().orEmpty()
                if (pin.length < 4) {
                    Toast.makeText(this, "Enter your 4-digit PIN", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                binding.btnDeleteAccount.isEnabled = false
                binding.btnDeleteAccount.text = "Deleting..."
                lifecycleScope.launch {
                    val res = syncManager.deleteAccount(pin)
                    binding.btnDeleteAccount.isEnabled = true
                    binding.btnDeleteAccount.text = "Delete Account"
                    res.onSuccess {
                        refreshProfileUI()
                        Toast.makeText(this@ProfileActivity, "Account permanently deleted", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSignInDialog() {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }

        val rbSignIn = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Sign In (Email, Username, or Sync Code)"
        }
        val rbRegister = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Create Account (Email or Username)"
        }
        val rgMode = RadioGroup(this).apply {
            addView(rbSignIn)
            addView(rbRegister)
            check(rbSignIn.id)
        }
        container.addView(rgMode)

        val tilDisplayName = TextInputLayout(this).apply {
            hint = "Your Display Name"
            visibility = View.GONE
        }
        val etDisplayName = TextInputEditText(this)
        tilDisplayName.addView(etDisplayName)
        container.addView(tilDisplayName)

        val tilId = TextInputLayout(this).apply { hint = "Email, Username, or Sync Code" }
        val etId = TextInputEditText(this)
        tilId.addView(etId)
        container.addView(tilId)

        val tilPin = TextInputLayout(this).apply { hint = "4-Digit PIN" }
        val etPin = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        tilPin.addView(etPin)
        container.addView(tilPin)

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == rbRegister.id) {
                tilDisplayName.visibility = View.VISIBLE
                tilId.hint = "Email or Username"
            } else {
                tilDisplayName.visibility = View.GONE
                tilId.hint = "Email, Username, or Sync Code"
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("BillBuddy Cloud Account")
            .setView(container)
            .setPositiveButton("Continue") { _, _ ->
                val identifier = etId.text?.toString()?.trim().orEmpty()
                val pin = etPin.text?.toString()?.trim().orEmpty()
                val displayName = etDisplayName.text?.toString()?.trim().orEmpty()
                val mode = if (rgMode.checkedRadioButtonId == rbRegister.id) "register" else "login"

                if (identifier.length < 3 || pin.length < 4) {
                    Toast.makeText(this, "Enter valid credentials and 4-digit PIN", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                lifecycleScope.launch {
                    syncManager.pairAccount(identifier, pin, mode, displayName)
                        .onSuccess {
                            syncManager.syncNow()
                            refreshProfileUI()
                            Toast.makeText(this@ProfileActivity, "Signed in!", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err ->
                            Toast.makeText(this@ProfileActivity, err.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}