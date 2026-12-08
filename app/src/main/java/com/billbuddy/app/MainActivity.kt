package com.billbuddy.app

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.billbuddy.app.databinding.ActivityMainBinding
import com.billbuddy.app.network.SyncManager
import com.billbuddy.app.network.SyncPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var viewModel: MainViewModel
    private lateinit var syncPrefs: SyncPrefs
    private lateinit var syncManager: SyncManager

    private var syncAnimator: android.animation.ObjectAnimator? = null
    private var slowSyncJob: kotlinx.coroutines.Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[MainViewModel::class.java]
        syncPrefs = SyncPrefs(this)
        syncManager = SyncManager(this)

        setupUI()
        observeData()
        updateSyncCardUI()
    }

    override fun onResume() {
        super.onResume()
        updateSyncCardUI()
        if (syncPrefs.isPaired) {
            triggerSync(silent = true)
        }
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)

        binding.cardCloudSync.setOnClickListener {
            if (syncPrefs.isPaired) {
                showPairedOptionsDialog()
            } else {
                showPairDialog()
            }
        }

        binding.cardAddPersonalExpense.setOnClickListener {
            startActivity(Intent(this, AddPersonalExpenseActivity::class.java))
        }

        binding.cardViewPersonalHistory.setOnClickListener {
            startActivity(Intent(this, PersonalHistoryActivity::class.java))
        }

        binding.cardManageGroups.setOnClickListener {
            startActivity(Intent(this, GroupsActivity::class.java))
        }

        binding.cardAddGroupExpense.setOnClickListener {
            startActivity(Intent(this, AddGroupExpenseActivity::class.java))
        }

        binding.cardSpendingSummary.setOnClickListener {
            startActivity(Intent(this, SpendingSummaryActivity::class.java))
        }

        binding.cardCategories.setOnClickListener {
            startActivity(Intent(this, CategoriesActivity::class.java))
        }
    }

    private fun updateSyncCardUI() {
        if (syncPrefs.isPaired) {
            val nameLabel = syncPrefs.displayName.ifBlank { syncPrefs.syncCode }
            val idLabel = syncPrefs.loginIdentifier.ifBlank { syncPrefs.syncCode }
            binding.tvSyncTitle.text = "$nameLabel ($idLabel)"
            binding.tvSyncActionBadge.text = "Sync Now"
            binding.tvSyncStatus.text = if (syncPrefs.lastSyncedAt > 0L) {
                val fmt = SimpleDateFormat("MMM dd, h:mm a", Locale.US)
                "Last synced: ${fmt.format(Date(syncPrefs.lastSyncedAt))}"
            } else {
                "Ready to sync with BillBuddy Cloud"
            }
        } else {
            binding.tvSyncTitle.text = "BillBuddy Cloud Sync"
            binding.tvSyncStatus.text = "Sign in with Email, Username, or Sync Code"
            binding.tvSyncActionBadge.text = "Sign In"
        }
    }

    private fun showPairedOptionsDialog() {
        val idLabel = syncPrefs.loginIdentifier.ifBlank { syncPrefs.syncCode }
        val options = arrayOf(
            "Sync Now",
            "Friends & Friend Requests",
            "Account Profile & Link Email",
            "Sign Out / Disconnect"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("${syncPrefs.displayName.ifBlank { "Account" }} ($idLabel)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> triggerSync(silent = false)
                    1 -> FriendsDialogHelper.showFriendsDialog(this, syncManager) {
                        triggerSync(silent = true)
                    }
                    2 -> showProfileSettingsDialog()
                    3 -> {
                        syncPrefs.clear()
                        updateSyncCardUI()
                        Toast.makeText(this, "Signed out from cloud sync", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showProfileSettingsDialog() {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * density).toInt(), pad, 0)
        }

        val tilName = TextInputLayout(this).apply { hint = "Display Name" }
        val etName = TextInputEditText(this).apply { setText(syncPrefs.displayName) }
        tilName.addView(etName)
        container.addView(tilName)

        val tilLogin = TextInputLayout(this).apply { hint = "Email or Username (for easy sign-in & friends)" }
        val etLogin = TextInputEditText(this).apply { setText(syncPrefs.loginIdentifier) }
        tilLogin.addView(etLogin)
        container.addView(tilLogin)

        val tilCode = TextInputLayout(this).apply { hint = "Sync Code (Read-only)" }
        val etCode = TextInputEditText(this).apply {
            setText(syncPrefs.syncCode)
            isEnabled = false
        }
        tilCode.addView(etCode)
        container.addView(tilCode)

        MaterialAlertDialogBuilder(this)
            .setTitle("Account & Sync Profile")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val newName = etName.text?.toString()?.trim().orEmpty()
                val newLogin = etLogin.text?.toString()?.trim().orEmpty()
                if (newName.isEmpty()) {
                    Toast.makeText(this, "Display name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    syncManager.updateProfile(newName, newLogin)
                        .onSuccess {
                            updateSyncCardUI()
                            Toast.makeText(this@MainActivity, "Profile updated!", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err ->
                            Toast.makeText(this@MainActivity, err.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPairDialog() {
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
            hint = "Your Display Name (e.g., RK)"
            visibility = View.GONE
        }
        val etDisplayName = TextInputEditText(this)
        tilDisplayName.addView(etDisplayName)
        container.addView(tilDisplayName)

        val tilId = TextInputLayout(this).apply {
            hint = "Email, Username, or Sync Code"
        }
        val etId = TextInputEditText(this)
        tilId.addView(etId)
        container.addView(tilId)

        val tilPin = TextInputLayout(this).apply {
            hint = "4-Digit PIN"
        }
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
                    tilId.hint = "Custom Sync Code (e.g., DELMUNDO-2026)"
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
                    Toast.makeText(this, "Enter a valid Email/Username/Code and 4-digit PIN", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                startSyncVisuals()
                lifecycleScope.launch {
                    val result = syncManager.pairAccount(identifier, pin, mode, displayName)
                    result.onSuccess {
                        stopSyncVisuals(success = true)
                        triggerSync(silent = false)
                    }.onFailure { err ->
                        stopSyncVisuals(success = false)
                        Toast.makeText(this@MainActivity, err.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun triggerSync(silent: Boolean) {
        startSyncVisuals()
        lifecycleScope.launch {
            val result = syncManager.syncNow()
            result.onSuccess { count ->
                stopSyncVisuals(success = true)
                if (!silent) {
                    Toast.makeText(this@MainActivity, "Synced $count expenses with cloud!", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                stopSyncVisuals(success = false)
                if (!silent) {
                    Toast.makeText(this@MainActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun observeData() {
        viewModel.personalTotal.observe(this) { total ->
            binding.tvPersonalTotal.text = formatCurrency(total ?: 0.0)
        }

        viewModel.groupBalance.observe(this) { spending ->
            binding.tvGroupBalance.text = formatCurrency(spending ?: 0.0)
        }
    }

    private fun formatCurrency(amount: Double): String {
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        return format.format(amount)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        val item = menu.findItem(R.id.action_toggle_theme)
        val isDark = ThemeHelper.isDarkModeActive(this)
        item.setIcon(if (isDark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode)
        item.title = if (isDark) "Switch to Light Mode" else "Switch to Dark Mode"
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_toggle_theme -> {
                ThemeHelper.toggleTheme(this)
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun startSyncVisuals() {
        binding.cardCloudSync.isEnabled = false
        binding.tvSyncActionBadge.text = "Syncing..."
        binding.tvSyncStatus.text = "Syncing with cloud..."

        syncAnimator?.cancel()
        syncAnimator = android.animation.ObjectAnimator.ofFloat(
            binding.ivSyncIcon,
            View.ROTATION,
            0f,
            360f
        ).apply {
            duration = 900L
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            start()
        }

        slowSyncJob?.cancel()
        slowSyncJob = lifecycleScope.launch {
            kotlinx.coroutines.delay(2500L)
            if (!binding.cardCloudSync.isEnabled) {
                binding.tvSyncStatus.text = "Waking up server & syncing..."
            }
        }
    }

    private fun stopSyncVisuals(success: Boolean) {
        slowSyncJob?.cancel()
        syncAnimator?.cancel()
        binding.ivSyncIcon.rotation = 0f
        binding.cardCloudSync.isEnabled = true
        updateSyncCardUI()

        if (success && syncPrefs.isPaired) {
            binding.tvSyncActionBadge.text = "✓ Synced"
            binding.root.postDelayed({
                if (syncPrefs.isPaired && binding.cardCloudSync.isEnabled) {
                    binding.tvSyncActionBadge.text = "Sync Now"
                }
            }, 2000L)
        }
    }
}