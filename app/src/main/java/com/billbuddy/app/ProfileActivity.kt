package com.billbuddy.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.billbuddy.app.databinding.ActivityProfileBinding
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private lateinit var syncPrefs: SyncPrefs
    private lateinit var syncManager: SyncManager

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
                    refreshProfileUI()
                    Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refreshProfileUI() {
        val isDark = ThemeHelper.isDarkModeActive(this)
        binding.btnToggleThemeProfile.text = if (isDark) "Switch to Light Mode" else "Switch to Dark Mode"

        if (!syncPrefs.isPaired) {
            binding.cardSignedOut.visibility = View.VISIBLE
            binding.layoutSignedInContent.visibility = View.GONE
            binding.btnOpenFriendsFromProfile.visibility = View.GONE
            binding.btnProfileSignOut.visibility = View.GONE
            return
        }

        binding.cardSignedOut.visibility = View.GONE
        binding.layoutSignedInContent.visibility = View.VISIBLE
        binding.btnOpenFriendsFromProfile.visibility = View.VISIBLE
        binding.btnProfileSignOut.visibility = View.VISIBLE

        val name = syncPrefs.displayName.ifBlank { "BillBuddy User" }
        val handle = syncPrefs.loginIdentifier.ifBlank { "No email or username linked yet" }

        binding.tvAvatarInitial.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "B"
        binding.tvProfileHeaderName.text = name
        binding.tvProfileHeaderHandle.text = handle
        binding.etProfileDisplayName.setText(name)
        binding.etProfileLoginId.setText(syncPrefs.loginIdentifier)
        binding.tvProfileSyncCode.text = syncPrefs.syncCode

        binding.tvProfileLastSynced.text = if (syncPrefs.lastSyncedAt > 0L) {
            val fmt = SimpleDateFormat("MMM dd, yyyy • h:mm a", Locale.US)
            "Last synced: ${fmt.format(Date(syncPrefs.lastSyncedAt))}"
        } else {
            "Last synced: Not synced yet"
        }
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
        val rbSyncCode = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Create Custom Sync Code"
        }
        val rgMode = RadioGroup(this).apply {
            addView(rbSignIn)
            addView(rbRegister)
            addView(rbSyncCode)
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
            when (checkedId) {
                rbSignIn.id -> {
                    tilDisplayName.visibility = View.GONE
                    tilId.hint = "Email, Username, or Sync Code"
                }
                rbRegister.id -> {
                    tilDisplayName.visibility = View.VISIBLE
                    tilId.hint = "Email or Username"
                }
                rbSyncCode.id -> {
                    tilDisplayName.visibility = View.VISIBLE
                    tilId.hint = "Custom Sync Code"
                }
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("BillBuddy Cloud Account")
            .setView(container)
            .setPositiveButton("Continue") { _, _ ->
                val identifier = etId.text?.toString()?.trim().orEmpty()
                val pin = etPin.text?.toString()?.trim().orEmpty()
                val displayName = etDisplayName.text?.toString()?.trim().orEmpty()
                val mode = when (rgMode.checkedRadioButtonId) {
                    rbRegister.id -> "register"
                    rbSyncCode.id -> "sync_code"
                    else -> "login"
                }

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