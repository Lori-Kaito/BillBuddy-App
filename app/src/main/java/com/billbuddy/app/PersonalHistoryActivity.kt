package com.billbuddy.app

import android.app.DatePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.billbuddy.app.databinding.ActivityPersonalHistoryBinding
import com.billbuddy.app.databinding.ItemPersonalExpenseBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class PersonalHistoryActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "billbuddy_prefs"
        private const val KEY_HISTORY_SORT = "history_sort"
        private const val ALL_CATEGORIES = "All Categories"
    }

    private lateinit var binding: ActivityPersonalHistoryBinding
    private lateinit var viewModel: PersonalHistoryViewModel
    private lateinit var adapter: PersonalExpenseAdapter

    private enum class HistoryFilter {
        ALL, ACTIVE_LOANS, COMPLETED, ONE_TIME
    }

    private enum class HistorySort(val prefKey: String, val label: String) {
        DATE_DESC("DATE_DESC", "Newest First"),
        DATE_ASC("DATE_ASC", "Oldest First"),
        DUE_ASC("DUE_ASC", "Due: Soonest"),
        DUE_DESC("DUE_DESC", "Due: Latest"),
        AMOUNT_DESC("AMOUNT_DESC", "Amount: High–Low"),
        AMOUNT_ASC("AMOUNT_ASC", "Amount: Low–High"),
        CATEGORY_GROUP("CATEGORY_GROUP", "Category (A–Z)"),
        TITLE_ASC("TITLE_ASC", "Title (A–Z)");

        companion object {
            fun fromPrefKey(key: String?): HistorySort {
                return values().firstOrNull { it.prefKey == key } ?: DATE_DESC
            }
        }
    }

    private var allExpenses: List<ExpenseWithDetails> = emptyList()
    private var allCategories: List<Category> = emptyList()
    private var currentFilter = HistoryFilter.ALL
    private var currentSort = HistorySort.DATE_DESC
    private var currentCategory = ALL_CATEGORIES
    private var currentQuery = ""
    private var availableCategories: List<String> = listOf(ALL_CATEGORIES)

    private fun ExpenseWithDetails.isOneTimeLoan(): Boolean {
        return isLoan && (loanFrequency == LoanScheduler.FREQ_ONE_TIME || totalInstallments == 1)
    }

    private fun ExpenseWithDetails.isCompletedLoan(): Boolean {
        return isLoan && totalInstallments > 0 && paidInstallments >= totalInstallments
    }

    private fun ExpenseWithDetails.effectiveAmount(): Double {
        return if (isLoan && totalInstallments > 0) amount * totalInstallments else amount
    }

    private fun ExpenseWithDetails.activeDueTimestamp(): Long? {
        return if (isLoan && !isCompletedLoan()) nextDueDate?.time else null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPersonalHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[PersonalHistoryViewModel::class.java]

        setupUI()
        observeData()
        setupBackPressedCallback()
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

        adapter = PersonalExpenseAdapter(
            onItemClick = { expense ->
                showExpenseDetails(expense)
            },
            onMarkPaidClick = { expense ->
                confirmMarkInstallmentPaid(expense)
            }
        )

        binding.rvPersonalHistory.layoutManager = LinearLayoutManager(this)
        binding.rvPersonalHistory.adapter = adapter

        val verticalPad = (4 * resources.displayMetrics.density).toInt()
        (binding.chipFilterAll.parent as? ViewGroup)?.apply {
            clipChildren = false
            clipToPadding = false
            setPadding(paddingLeft, verticalPad, paddingRight, verticalPad)
            (parent as? ViewGroup)?.apply {
                clipChildren = false
                clipToPadding = false
            }
        }

        styleChipForTheme(binding.chipFilterAll)
        styleChipForTheme(binding.chipFilterActiveLoans)
        styleChipForTheme(binding.chipFilterCompleted)
        styleChipForTheme(binding.chipFilterOneTime)

        binding.chipFilterAll.setOnClickListener {
            currentFilter = HistoryFilter.ALL
            applyFilters()
        }

        binding.chipFilterActiveLoans.setOnClickListener {
            currentFilter = HistoryFilter.ACTIVE_LOANS
            applyFilters()
        }

        binding.chipFilterCompleted.setOnClickListener {
            currentFilter = HistoryFilter.COMPLETED
            applyFilters()
        }

        binding.chipFilterOneTime.setOnClickListener {
            currentFilter = HistoryFilter.ONE_TIME
            applyFilters()
        }

        setupSortDropdown()
        setupCategoryDropdown()

        binding.etSearchHistory.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString()?.trim().orEmpty()
                applyFilters()
            }
        })
    }

    private fun setupSortDropdown() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentSort = HistorySort.fromPrefKey(prefs.getString(KEY_HISTORY_SORT, HistorySort.DATE_DESC.prefKey))

        val sortLabels = HistorySort.values().map { it.label }
        val sortAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, sortLabels)
        binding.actvSortHistory.setAdapter(sortAdapter)
        binding.actvSortHistory.setText(currentSort.label, false)

        binding.actvSortHistory.setOnItemClickListener { _, _, position, _ ->
            currentSort = HistorySort.values()[position]
            prefs.edit().putString(KEY_HISTORY_SORT, currentSort.prefKey).apply()
            applyFilters()
        }
    }

    private fun setupCategoryDropdown() {
        val catAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, availableCategories)
        binding.actvFilterCategory.setAdapter(catAdapter)
        binding.actvFilterCategory.setText(currentCategory, false)

        binding.actvFilterCategory.setOnItemClickListener { _, _, position, _ ->
            currentCategory = availableCategories.getOrElse(position) { ALL_CATEGORIES }
            applyFilters()
        }
    }

    private fun updateCategoryDropdown(expenses: List<ExpenseWithDetails>) {
        val categoriesFromData = expenses
            .map { it.categoryName.ifBlank { "Others" } }
            .distinct()
            .sortedBy { it.lowercase(Locale.getDefault()) }

        val updatedList = listOf(ALL_CATEGORIES) + categoriesFromData
        if (updatedList != availableCategories) {
            availableCategories = updatedList
            val catAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, availableCategories)
            binding.actvFilterCategory.setAdapter(catAdapter)

            if (currentCategory !in availableCategories) {
                currentCategory = ALL_CATEGORIES
            }
            binding.actvFilterCategory.setText(currentCategory, false)
        } else if (binding.actvFilterCategory.text.isNullOrBlank()) {
            binding.actvFilterCategory.setText(currentCategory, false)
        }
    }

    private fun sortExpenses(items: List<ExpenseWithDetails>, sortMode: HistorySort): List<ExpenseWithDetails> {
        return when (sortMode) {
            HistorySort.DUE_ASC -> items.sortedWith { a, b ->
                val dueA = a.activeDueTimestamp()
                val dueB = b.activeDueTimestamp()
                when {
                    dueA != null && dueB != null -> {
                        val cmp = dueA.compareTo(dueB)
                        if (cmp != 0) cmp else b.date.time.compareTo(a.date.time)
                    }
                    dueA != null -> -1
                    dueB != null -> 1
                    else -> b.date.time.compareTo(a.date.time)
                }
            }
            HistorySort.DUE_DESC -> items.sortedWith { a, b ->
                val dueA = a.activeDueTimestamp()
                val dueB = b.activeDueTimestamp()
                when {
                    dueA != null && dueB != null -> {
                        val cmp = dueB.compareTo(dueA)
                        if (cmp != 0) cmp else b.date.time.compareTo(a.date.time)
                    }
                    dueA != null -> -1
                    dueB != null -> 1
                    else -> b.date.time.compareTo(a.date.time)
                }
            }
            HistorySort.DATE_ASC -> items.sortedBy { it.date.time }
            HistorySort.AMOUNT_DESC -> items.sortedWith(
                compareByDescending<ExpenseWithDetails> { it.effectiveAmount() }
                    .thenByDescending { it.date.time }
            )
            HistorySort.AMOUNT_ASC -> items.sortedWith(
                compareBy<ExpenseWithDetails> { it.effectiveAmount() }
                    .thenByDescending { it.date.time }
            )
            HistorySort.TITLE_ASC -> items.sortedBy { it.title.lowercase(Locale.getDefault()) }
            HistorySort.DATE_DESC, HistorySort.CATEGORY_GROUP -> items.sortedByDescending { it.date.time }
        }
    }

    private fun styleChipForTheme(chip: Chip) {
        val isDark = ThemeHelper.isDarkModeActive(this)
        val primaryColor = ContextCompat.getColor(this, R.color.colorPrimary)
        val uncheckedTextAndStroke = if (isDark) Color.parseColor("#93C5FD") else primaryColor

        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )

        chip.chipStrokeWidth = 1.5f * resources.displayMetrics.density
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(primaryColor, Color.TRANSPARENT))
        chip.setTextColor(ColorStateList(states, intArrayOf(Color.WHITE, uncheckedTextAndStroke)))
        chip.chipStrokeColor = ColorStateList(states, intArrayOf(primaryColor, uncheckedTextAndStroke))
    }

    private fun applyFilters() {
        val queryLower = currentQuery.lowercase(Locale.getDefault())

        val filtered = allExpenses.filter { expense ->
            val isCompleted = expense.isCompletedLoan()
            val isOneTimeItem = !expense.isLoan || expense.isOneTimeLoan()
            val catName = expense.categoryName.ifBlank { "Others" }

            val matchesFilter = when (currentFilter) {
                HistoryFilter.ALL -> true
                HistoryFilter.ACTIVE_LOANS -> expense.isLoan && !isCompleted
                HistoryFilter.COMPLETED -> isCompleted
                HistoryFilter.ONE_TIME -> isOneTimeItem
            }

            val matchesCategory = currentCategory == ALL_CATEGORIES || catName == currentCategory

            val matchesQuery = queryLower.isEmpty() ||
                    expense.title.lowercase(Locale.getDefault()).contains(queryLower) ||
                    catName.lowercase(Locale.getDefault()).contains(queryLower)

            matchesFilter && matchesCategory && matchesQuery
        }

        val displayItems = mutableListOf<HistoryListItem>()
        if (filtered.isNotEmpty()) {
            if (currentSort == HistorySort.CATEGORY_GROUP) {
                val grouped = filtered.groupBy { it.categoryName.ifBlank { "Others" } }
                val sortedCategories = grouped.keys.sortedBy { it.lowercase(Locale.getDefault()) }
                sortedCategories.forEach { catName ->
                    val groupItems = sortExpenses(grouped[catName].orEmpty(), HistorySort.DATE_DESC)
                    val subtotal = groupItems.sumOf { it.effectiveAmount() }
                    displayItems.add(HistoryListItem.CategoryHeader(catName, groupItems.size, subtotal))
                    groupItems.forEach { expense ->
                        displayItems.add(HistoryListItem.ExpenseItem(expense))
                    }
                }
            } else {
                sortExpenses(filtered, currentSort).forEach { expense ->
                    displayItems.add(HistoryListItem.ExpenseItem(expense))
                }
            }
        }

        adapter.submitList(displayItems)

        if (filtered.isEmpty()) {
            binding.rvPersonalHistory.visibility = View.GONE
            binding.tvEmptyHistory.visibility = View.VISIBLE
            binding.tvEmptyHistory.text = if (allExpenses.isEmpty()) {
                "No expenses recorded yet\nAdd your first expense to get started"
            } else {
                "No matching expenses found"
            }
        } else {
            binding.rvPersonalHistory.visibility = View.VISIBLE
            binding.tvEmptyHistory.visibility = View.GONE
        }
    }

    private fun confirmMarkInstallmentPaid(expense: ExpenseWithDetails) {
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

        if (expense.isOneTimeLoan()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Mark Loan as Paid")
                .setMessage("Mark '${expense.title}' (${format.format(expense.amount)}) as paid?")
                .setPositiveButton("Mark Paid") { _, _ ->
                    viewModel.markNextInstallmentPaid(expense)
                    Toast.makeText(this, "Marked as paid!", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val nextNumber = expense.paidInstallments + 1
        val remainingAfter = (expense.totalInstallments - nextNumber).coerceAtLeast(0)
        val unitLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) {
            if (remainingAfter == 1) "yr" else "yrs."
        } else {
            if (remainingAfter == 1) "mo" else "mos."
        }
        val remainingBalance = format.format(remainingAfter * expense.amount)

        MaterialAlertDialogBuilder(this)
            .setTitle("Record Loan Payment")
            .setMessage(
                "Mark payment #$nextNumber of ${expense.totalInstallments} (${format.format(expense.amount)}) as paid for '${expense.title}'?\n\n" +
                        if (remainingAfter > 0) "$remainingAfter $unitLabel remaining ($remainingBalance left)." else "This completes the loan!"
            )
            .setPositiveButton("Mark Paid") { _, _ ->
                viewModel.markNextInstallmentPaid(expense)
                Toast.makeText(
                    this,
                    if (remainingAfter > 0) "Payment #$nextNumber recorded ($remainingAfter $unitLabel left)" else "Loan fully paid!",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun observeData() {
        viewModel.personalExpenses.observe(this) { expenses ->
            allExpenses = expenses ?: emptyList()
            updateCategoryDropdown(allExpenses)
            applyFilters()
        }

        viewModel.categories.observe(this) { categories ->
            allCategories = categories ?: emptyList()
        }
    }

    private fun showCategoryPicker(
        currentCategoryId: Long,
        onSelected: (categoryId: Long, categoryName: String) -> Unit
    ) {
        if (allCategories.isEmpty()) {
            Toast.makeText(this, "No categories available", Toast.LENGTH_SHORT).show()
            return
        }
        val names = allCategories.map { it.name }.toTypedArray()
        val checkedIndex = allCategories.indexOfFirst { it.id == currentCategoryId }

        MaterialAlertDialogBuilder(this)
            .setTitle("Select Category")
            .setSingleChoiceItems(names, checkedIndex) { dialog, which ->
                val picked = allCategories[which]
                onSelected(picked.id, picked.name)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDatePicker(currentDate: Date, onPicked: (Date) -> Unit) {
        val cal = Calendar.getInstance().apply { time = currentDate }
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, dayOfMonth)
                // Avoid UTC+8 local midnight shifting to the previous year in SQLite unixepoch queries
                if (cal.get(Calendar.HOUR_OF_DAY) < 8) {
                    cal.set(Calendar.HOUR_OF_DAY, 12)
                    cal.set(Calendar.MINUTE, 0)
                    cal.set(Calendar.SECOND, 0)
                    cal.set(Calendar.MILLISECOND, 0)
                }
                onPicked(cal.time)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun makePickerField(text: String): TextInputEditText {
        return TextInputEditText(this).apply {
            setText(text)
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = true
            isCursorVisible = false
            isLongClickable = false
            inputType = InputType.TYPE_NULL
        }
    }

    private fun showExpenseDetails(expense: ExpenseWithDetails) {
        val dialogView = createExpenseDetailsView(expense)

        val neutralLabel = if (expense.isLoan) "Edit Loan" else "Edit"

        MaterialAlertDialogBuilder(this)
            .setTitle("Expense Details")
            .setView(dialogView)
            .setPositiveButton("Close") { dialog, _ ->
                dialog.dismiss()
            }
            .setNegativeButton("Delete") { dialog, _ ->
                dialog.dismiss()
                showDeleteConfirmation(expense)
            }
            .setNeutralButton(neutralLabel) { dialog, _ ->
                dialog.dismiss()
                if (expense.isLoan) {
                    showEditLoanDialog(expense)
                } else {
                    showEditExpenseDialog(expense)
                }
            }
            .create()
            .show()
    }

    private fun showEditExpenseDialog(expense: ExpenseWithDetails) {
        val context = this
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)

        var selectedCategoryId = expense.categoryId
        var selectedCategoryName = allCategories.firstOrNull { it.id == expense.categoryId }?.name
            ?: expense.categoryName.ifBlank { "Others" }
        var selectedDate = expense.date

        val scrollView = ScrollView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, (8 * density).toInt())
        }
        scrollView.addView(container)

        val tilTitle = TextInputLayout(context).apply {
            hint = "Expense Title"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etTitle = TextInputEditText(context).apply {
            setText(expense.title)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        tilTitle.addView(etTitle)
        container.addView(tilTitle)

        val tilAmount = TextInputLayout(context).apply {
            hint = "Amount (₱)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etAmount = TextInputEditText(context).apply {
            setText(String.format(Locale.US, "%.2f", expense.amount))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        tilAmount.addView(etAmount)
        container.addView(tilAmount)

        val tilCategory = TextInputLayout(context).apply {
            hint = "Category (Tap to change)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etCategory = makePickerField(selectedCategoryName)
        etCategory.setOnClickListener {
            showCategoryPicker(selectedCategoryId) { id, name ->
                selectedCategoryId = id
                selectedCategoryName = name
                etCategory.setText(name)
            }
        }
        tilCategory.addView(etCategory)
        container.addView(tilCategory)

        val tilDate = TextInputLayout(context).apply {
            hint = "Date (Tap to change)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etDate = makePickerField(dateFormat.format(selectedDate))
        etDate.setOnClickListener {
            showDatePicker(selectedDate) { picked ->
                selectedDate = picked
                etDate.setText(dateFormat.format(picked))
            }
        }
        tilDate.addView(etDate)
        container.addView(tilDate)

        val tilNotes = TextInputLayout(context).apply {
            hint = "Notes (Optional)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val etNotes = TextInputEditText(context).apply {
            setText(expense.notes.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
        }
        tilNotes.addView(etNotes)
        container.addView(tilNotes)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Edit Expense")
            .setView(scrollView)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.show()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            etTitle.error = null
            etAmount.error = null

            val newTitle = etTitle.text.toString().trim()
            val newAmount = etAmount.text.toString().toDoubleOrNull()
            val newNotes = etNotes.text?.toString()?.trim()

            when {
                newTitle.isEmpty() -> {
                    etTitle.error = "Title is required"
                }
                newAmount == null || newAmount <= 0.0 -> {
                    etAmount.error = "Enter a valid amount"
                }
                else -> {
                    viewModel.updatePersonalExpense(
                        expense = expense,
                        newTitle = newTitle,
                        newAmount = newAmount,
                        newCategoryId = selectedCategoryId,
                        newDate = selectedDate,
                        newNotes = newNotes
                    )
                    Toast.makeText(context, "Expense updated", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
        }
    }

    private fun showEditLoanDialog(expense: ExpenseWithDetails) {
        val context = this
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)

        var selectedCategoryId = expense.categoryId
        var selectedCategoryName = allCategories.firstOrNull { it.id == expense.categoryId }?.name
            ?: expense.categoryName.ifBlank { "Others" }
        var selectedDate = expense.date

        val scrollView = ScrollView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, (8 * density).toInt())
        }
        scrollView.addView(container)

        val tilTitle = TextInputLayout(context).apply {
            hint = "Loan / Rent Title"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etTitle = TextInputEditText(context).apply {
            setText(expense.title)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        tilTitle.addView(etTitle)
        container.addView(tilTitle)

        val tilAmount = TextInputLayout(context).apply {
            hint = when {
                expense.isOneTimeLoan() -> "Amount (₱)"
                expense.loanFrequency == LoanScheduler.FREQ_YEARLY -> "Amount Per Year (₱)"
                else -> "Amount Per Month (₱)"
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etAmount = TextInputEditText(context).apply {
            setText(String.format(Locale.US, "%.2f", expense.amount))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        tilAmount.addView(etAmount)
        container.addView(tilAmount)

        val tilCategory = TextInputLayout(context).apply {
            hint = "Category (Tap to change)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etCategory = makePickerField(selectedCategoryName)
        etCategory.setOnClickListener {
            showCategoryPicker(selectedCategoryId) { id, name ->
                selectedCategoryId = id
                selectedCategoryName = name
                etCategory.setText(name)
            }
        }
        tilCategory.addView(etCategory)
        container.addView(tilCategory)

        val tilDate = TextInputLayout(context).apply {
            hint = if (expense.isOneTimeLoan()) "Due Date (Tap to change)" else "Start Date (Tap to change)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etDate = makePickerField(dateFormat.format(selectedDate))
        tilDate.addView(etDate)
        container.addView(tilDate)

        val tvFreqLabel = TextView(context).apply {
            text = "Payment Frequency"
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        }
        container.addView(tvFreqLabel)

        val rbOneTime = RadioButton(context).apply {
            id = View.generateViewId()
            text = "One-Time"
        }
        val rbMonthly = RadioButton(context).apply {
            id = View.generateViewId()
            text = "Monthly"
        }
        val rbYearly = RadioButton(context).apply {
            id = View.generateViewId()
            text = "Yearly"
        }
        val rgFrequency = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(rbOneTime)
            addView(rbMonthly)
            addView(rbYearly)
            check(
                when {
                    expense.isOneTimeLoan() -> rbOneTime.id
                    expense.loanFrequency == LoanScheduler.FREQ_YEARLY -> rbYearly.id
                    else -> rbMonthly.id
                }
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        container.addView(rgFrequency)

        val tvPaidLabel = TextView(context).apply {
            text = "Payments Made (Paid)"
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        }
        container.addView(tvPaidLabel)

        val paidRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }

        val btnMinusPaid = MaterialButton(context).apply {
            text = "-"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                (48 * density).toInt(),
                (48 * density).toInt()
            )
        }

        val etPaidCount = TextInputEditText(context).apply {
            setText(expense.paidInstallments.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
                marginEnd = (8 * density).toInt()
            }
        }

        val btnPlusPaid = MaterialButton(context).apply {
            text = "+"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                (48 * density).toInt(),
                (48 * density).toInt()
            )
        }

        paidRow.addView(btnMinusPaid)
        paidRow.addView(etPaidCount)
        paidRow.addView(btnPlusPaid)
        container.addView(paidRow)

        val tilTotal = TextInputLayout(context).apply {
            hint = "Total Payments (Months / Years)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etTotalCount = TextInputEditText(context).apply {
            setText((if (expense.totalInstallments > 0) expense.totalInstallments else 1).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        tilTotal.addView(etTotalCount)
        container.addView(tilTotal)

        val tilNotes = TextInputLayout(context).apply {
            hint = "Notes (Optional)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }
        val etNotes = TextInputEditText(context).apply {
            setText(expense.notes.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
        }
        tilNotes.addView(etNotes)
        container.addView(tilNotes)

        val tvPreview = TextView(context).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.colorPrimary))
            setTypeface(null, Typeface.BOLD)
        }
        container.addView(tvPreview)

        fun refreshPreview() {
            val freq = when (rgFrequency.checkedRadioButtonId) {
                rbOneTime.id -> LoanScheduler.FREQ_ONE_TIME
                rbYearly.id -> LoanScheduler.FREQ_YEARLY
                else -> LoanScheduler.FREQ_MONTHLY
            }
            val amt = etAmount.text.toString().toDoubleOrNull() ?: 0.0
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

            if (freq == LoanScheduler.FREQ_ONE_TIME) {
                tilAmount.hint = "Amount (₱)"
                tilDate.hint = "Due Date (Tap to change)"
                tvPaidLabel.text = "Status (0 = Unpaid, 1 = Paid)"
                tilTotal.visibility = View.GONE
                val paidVal = (etPaidCount.text.toString().toIntOrNull() ?: 0).coerceIn(0, 1)
                if (etPaidCount.text.toString().toIntOrNull() != paidVal) {
                    etPaidCount.setText(paidVal.toString())
                }
                val dueDate = LoanScheduler.calculateNextDueDate(selectedDate, freq, paidVal, 1) ?: selectedDate
                tvPreview.text = if (paidVal >= 1) {
                    "✓ Paid • One-Time Loan: ${format.format(amt)}"
                } else {
                    "Unpaid • One-Time Loan: ${format.format(amt)}\nDue: ${dateFormat.format(dueDate)}"
                }
                return
            }

            tilTotal.visibility = View.VISIBLE
            tilDate.hint = "Start Date (Tap to change)"
            tvPaidLabel.text = "Payments Made (Paid)"
            tilAmount.hint = if (freq == LoanScheduler.FREQ_YEARLY) {
                "Amount Per Year (₱)"
            } else {
                "Amount Per Month (₱)"
            }

            val total = (etTotalCount.text.toString().toIntOrNull() ?: 0).coerceAtLeast(0)
            val paid = (etPaidCount.text.toString().toIntOrNull() ?: 0).coerceAtLeast(0)

            if (total <= 0) {
                tvPreview.text = "Enter at least 1 total payment"
                return
            }

            val clampedPaid = paid.coerceAtMost(total)
            val remaining = total - clampedPaid
            val unitLabel = if (freq == LoanScheduler.FREQ_YEARLY) {
                if (remaining == 1) "yr" else "yrs."
            } else {
                if (remaining == 1) "mo" else "mos."
            }
            val totalUnitLabel = if (freq == LoanScheduler.FREQ_YEARLY) {
                if (total == 1) "yr" else "yrs."
            } else {
                if (total == 1) "mo" else "mos."
            }
            val nextDue = LoanScheduler.calculateNextDueDate(selectedDate, freq, clampedPaid, total)

            if (nextDue != null) {
                tvPreview.text =
                    "Total Loan: ${format.format(total * amt)} ($total $totalUnitLabel)\n" +
                            "Remaining: $remaining $unitLabel left (${format.format(remaining * amt)})\n" +
                            "Next due: ${dateFormat.format(nextDue)}"
            } else {
                tvPreview.text = "Completed • Total Loan: ${format.format(total * amt)} ($total $totalUnitLabel paid)"
            }
        }

        etDate.setOnClickListener {
            showDatePicker(selectedDate) { picked ->
                selectedDate = picked
                etDate.setText(dateFormat.format(picked))
                refreshPreview()
            }
        }

        btnMinusPaid.setOnClickListener {
            val current = etPaidCount.text.toString().toIntOrNull() ?: 0
            if (current > 0) {
                etPaidCount.setText((current - 1).toString())
            }
        }

        btnPlusPaid.setOnClickListener {
            val current = etPaidCount.text.toString().toIntOrNull() ?: 0
            val maxTotal = if (rgFrequency.checkedRadioButtonId == rbOneTime.id) {
                1
            } else {
                etTotalCount.text.toString().toIntOrNull() ?: Int.MAX_VALUE
            }
            if (current < maxTotal) {
                etPaidCount.setText((current + 1).toString())
            }
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshPreview()
            }
        }
        etPaidCount.addTextChangedListener(watcher)
        etTotalCount.addTextChangedListener(watcher)
        etAmount.addTextChangedListener(watcher)
        rgFrequency.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        refreshPreview()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Edit Loan")
            .setView(scrollView)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.show()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            etTitle.error = null
            etAmount.error = null
            etTotalCount.error = null
            etPaidCount.error = null

            val newTitle = etTitle.text.toString().trim()
            val newAmount = etAmount.text.toString().toDoubleOrNull()
            val newNotes = etNotes.text?.toString()?.trim()
            val newFreq = when (rgFrequency.checkedRadioButtonId) {
                rbOneTime.id -> LoanScheduler.FREQ_ONE_TIME
                rbYearly.id -> LoanScheduler.FREQ_YEARLY
                else -> LoanScheduler.FREQ_MONTHLY
            }
            val newTotal = if (newFreq == LoanScheduler.FREQ_ONE_TIME) {
                1
            } else {
                etTotalCount.text.toString().toIntOrNull() ?: 0
            }
            val newPaid = if (newFreq == LoanScheduler.FREQ_ONE_TIME) {
                (etPaidCount.text.toString().toIntOrNull() ?: 0).coerceIn(0, 1)
            } else {
                etPaidCount.text.toString().toIntOrNull() ?: -1
            }

            when {
                newTitle.isEmpty() -> {
                    etTitle.error = "Title is required"
                }
                newAmount == null || newAmount <= 0.0 -> {
                    etAmount.error = "Enter a valid amount"
                }
                newTotal <= 0 -> {
                    etTotalCount.error = "Total must be at least 1"
                }
                newPaid < 0 || newPaid > newTotal -> {
                    etPaidCount.error = "Must be between 0 and $newTotal"
                }
                else -> {
                    viewModel.updateLoanDetails(
                        expense = expense,
                        newTitle = newTitle,
                        newAmount = newAmount,
                        newFrequency = newFreq,
                        newTotalInstallments = newTotal,
                        newPaidInstallments = newPaid,
                        newCategoryId = selectedCategoryId,
                        newDate = selectedDate,
                        newNotes = newNotes
                    )
                    Toast.makeText(context, "Loan updated", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
        }
    }

    private fun createExpenseDetailsView(expense: ExpenseWithDetails): View {
        val context = this
        val layout = LinearLayout(context)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(24, 16, 24, 16)

        val titleLabel = TextView(context)
        titleLabel.text = "Title"
        titleLabel.textSize = 14f
        titleLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        layout.addView(titleLabel)

        val titleValue = TextView(context)
        titleValue.text = expense.title
        titleValue.textSize = 18f
        titleValue.setTypeface(null, Typeface.BOLD)
        titleValue.setPadding(0, 8, 0, 16)
        layout.addView(titleValue)

        val oneTimeLoan = expense.isOneTimeLoan()

        val amountLabel = TextView(context)
        amountLabel.text = when {
            oneTimeLoan -> "Amount"
            expense.isLoan && expense.loanFrequency == LoanScheduler.FREQ_YEARLY -> "Amount Per Year"
            expense.isLoan -> "Amount Per Month"
            else -> "Amount"
        }
        amountLabel.textSize = 14f
        amountLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        layout.addView(amountLabel)

        val amountValue = TextView(context)
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        val freqSuffix = if (expense.isLoan && !oneTimeLoan && expense.totalInstallments > 0) {
            if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) "/yr" else "/mo"
        } else {
            ""
        }
        amountValue.text = "${format.format(expense.amount)}$freqSuffix"
        amountValue.textSize = 20f
        amountValue.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
        amountValue.setTypeface(null, Typeface.BOLD)
        amountValue.setPadding(0, 8, 0, 16)
        layout.addView(amountValue)

        if (oneTimeLoan) {
            val isCompleted = expense.paidInstallments >= expense.totalInstallments
            val dateFormat = SimpleDateFormat("MMMM dd, yyyy", Locale.US)

            val loanLabel = TextView(context)
            loanLabel.text = "Loan Status (One-Time)"
            loanLabel.textSize = 14f
            loanLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
            layout.addView(loanLabel)

            val loanValue = TextView(context)
            loanValue.text = if (isCompleted) {
                "Status: ✓ Paid"
            } else {
                "Status: Unpaid\nDue Date: ${dateFormat.format(expense.nextDueDate ?: expense.date)}"
            }
            loanValue.textSize = 15f
            loanValue.setPadding(0, 8, 0, 16)
            layout.addView(loanValue)
        } else if (expense.isLoan && expense.totalInstallments > 0) {
            val remaining = (expense.totalInstallments - expense.paidInstallments).coerceAtLeast(0)
            val freqLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) "Yearly / Annual" else "Monthly"
            val unitLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) {
                if (remaining == 1) "yr" else "yrs."
            } else {
                if (remaining == 1) "mo" else "mos."
            }
            val totalLoanAmount = format.format(expense.totalInstallments * expense.amount)
            val remainingBalance = format.format(remaining * expense.amount)
            val dateFormat = SimpleDateFormat("MMMM dd, yyyy", Locale.US)

            val loanLabel = TextView(context)
            loanLabel.text = "Loan Schedule ($freqLabel)"
            loanLabel.textSize = 14f
            loanLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
            layout.addView(loanLabel)

            val loanValue = TextView(context)
            val dueText = expense.nextDueDate?.let { "\nNext Due Date: ${dateFormat.format(it)}" } ?: "\nStatus: Completed"
            loanValue.text =
                "Total Loan: $totalLoanAmount (${expense.paidInstallments}/${expense.totalInstallments} paid)\n" +
                        "Remaining: $remaining $unitLabel left ($remainingBalance)" +
                        dueText
            loanValue.textSize = 15f
            loanValue.setPadding(0, 8, 0, 16)
            layout.addView(loanValue)
        }

        val categoryLabel = TextView(context)
        categoryLabel.text = "Category"
        categoryLabel.textSize = 14f
        categoryLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        layout.addView(categoryLabel)

        val categoryValue = TextView(context)
        categoryValue.text = expense.categoryName
        categoryValue.textSize = 16f
        categoryValue.setPadding(0, 8, 0, 16)
        layout.addView(categoryValue)

        val dateLabel = TextView(context)
        dateLabel.text = when {
            oneTimeLoan -> "Date Logged"
            expense.isLoan -> "Start Date"
            else -> "Date"
        }
        dateLabel.textSize = 14f
        dateLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
        layout.addView(dateLabel)

        val dateValue = TextView(context)
        val dateFormat = SimpleDateFormat("MMMM dd, yyyy", Locale.US)
        dateValue.text = dateFormat.format(expense.date)
        dateValue.textSize = 16f
        dateValue.setPadding(0, 8, 0, 16)
        layout.addView(dateValue)

        if (!expense.notes.isNullOrBlank()) {
            val notesLabel = TextView(context)
            notesLabel.text = "Notes"
            notesLabel.textSize = 14f
            notesLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
            layout.addView(notesLabel)

            val notesValue = TextView(context)
            notesValue.text = expense.notes
            notesValue.textSize = 16f
            notesValue.setPadding(0, 8, 0, 16)
            layout.addView(notesValue)
        }

        if (!expense.receiptImagePath.isNullOrBlank()) {
            try {
                val file = File(expense.receiptImagePath)
                if (file.exists()) {
                    val receiptLabel = TextView(context)
                    receiptLabel.text = "Receipt"
                    receiptLabel.textSize = 14f
                    receiptLabel.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
                    layout.addView(receiptLabel)

                    val receiptClickHint = TextView(context)
                    receiptClickHint.text = "Tap to view full size"
                    receiptClickHint.textSize = 12f
                    receiptClickHint.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
                    receiptClickHint.setPadding(0, 4, 0, 8)
                    layout.addView(receiptClickHint)

                    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(file)
                        ImageDecoder.decodeBitmap(source)
                    } else {
                        @Suppress("DEPRECATION")
                        BitmapFactory.decodeFile(file.absolutePath)
                    }

                    if (bitmap != null) {
                        val receiptImage = ImageView(context)
                        receiptImage.setImageBitmap(bitmap)
                        receiptImage.scaleType = ImageView.ScaleType.CENTER_CROP
                        receiptImage.adjustViewBounds = true

                        val layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            400
                        )
                        layoutParams.setMargins(0, 0, 0, 16)
                        receiptImage.layoutParams = layoutParams

                        receiptImage.isClickable = true
                        receiptImage.isFocusable = true

                        receiptImage.setOnClickListener {
                            showFullSizeReceipt(expense.receiptImagePath)
                        }

                        layout.addView(receiptImage)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        return layout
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

    private fun showDeleteConfirmation(expense: ExpenseWithDetails) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Expense")
            .setMessage("Are you sure you want to delete '${expense.title}'?")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = BillBuddyDatabase.getDatabase(this@PersonalHistoryActivity)
                    val realExpense = db.expenseDao().getExpenseById(expense.id)
                    if (realExpense != null) {
                        db.syncTombstoneDao().insert(
                            SyncTombstone(uuid = realExpense.clientUuid, entityType = "EXPENSE")
                        )
                        viewModel.deleteExpense(realExpense)
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@PersonalHistoryActivity, "Expense deleted", Toast.LENGTH_SHORT).show()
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
            else -> super.onOptionsItemSelected(item)
        }
    }
}

sealed class HistoryListItem {
    data class CategoryHeader(
        val categoryName: String,
        val itemCount: Int,
        val subtotal: Double
    ) : HistoryListItem()

    data class ExpenseItem(
        val expense: ExpenseWithDetails
    ) : HistoryListItem()
}

class PersonalExpenseAdapter(
    private val onItemClick: (ExpenseWithDetails) -> Unit,
    private val onMarkPaidClick: (ExpenseWithDetails) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_EXPENSE = 1
    }

    private var items = listOf<HistoryListItem>()

    fun submitList(newItems: List<HistoryListItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is HistoryListItem.CategoryHeader -> VIEW_TYPE_HEADER
            is HistoryListItem.ExpenseItem -> VIEW_TYPE_EXPENSE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return if (viewType == VIEW_TYPE_HEADER) {
            val context = parent.context
            val density = context.resources.displayMetrics.density

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                )
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val tvCategoryName = TextView(context).apply {
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = (8 * density).toInt()
                }
            }

            val tvCategorySummary = TextView(context).apply {
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val divider = View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.card_stroke))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (1 * density).toInt().coerceAtLeast(1)
                ).apply {
                    topMargin = (6 * density).toInt()
                }
            }

            row.addView(tvCategoryName)
            row.addView(tvCategorySummary)
            wrapper.addView(row)
            wrapper.addView(divider)

            CategoryHeaderViewHolder(wrapper, tvCategoryName, tvCategorySummary)
        } else {
            val binding = ItemPersonalExpenseBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            ExpenseViewHolder(binding)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is HistoryListItem.CategoryHeader -> {
                (holder as CategoryHeaderViewHolder).bind(item, isFirst = position == 0)
            }
            is HistoryListItem.ExpenseItem -> {
                (holder as ExpenseViewHolder).bind(item.expense)
            }
        }
    }

    override fun getItemCount() = items.size

    inner class CategoryHeaderViewHolder(
        private val root: LinearLayout,
        private val tvCategoryName: TextView,
        private val tvCategorySummary: TextView
    ) : RecyclerView.ViewHolder(root) {

        fun bind(header: HistoryListItem.CategoryHeader, isFirst: Boolean) {
            val context = root.context
            val density = context.resources.displayMetrics.density
            val topPad = ((if (isFirst) 6 else 16) * density).toInt()
            root.setPadding(
                (8 * density).toInt(),
                topPad,
                (8 * density).toInt(),
                (6 * density).toInt()
            )

            tvCategoryName.text = header.categoryName
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            val itemWord = if (header.itemCount == 1) "item" else "items"
            val summaryText = "${header.itemCount} $itemWord • ${format.format(header.subtotal)}"
            val spannable = SpannableString(summaryText)
            val amountStart = summaryText.indexOf("• ") + 2
            if (amountStart in 2 until summaryText.length) {
                val amountColor = ContextCompat.getColor(context, R.color.amount_text_color)
                spannable.setSpan(
                    ForegroundColorSpan(amountColor),
                    amountStart,
                    summaryText.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    StyleSpan(Typeface.BOLD),
                    amountStart,
                    summaryText.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            tvCategorySummary.text = spannable
        }
    }

    inner class ExpenseViewHolder(
        private val binding: ItemPersonalExpenseBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    val item = items.getOrNull(position) as? HistoryListItem.ExpenseItem
                    if (item != null) {
                        onItemClick(item.expense)
                    }
                }
            }
        }

        private fun ExpenseWithDetails.isOneTimeLoan(): Boolean {
            return isLoan && (loanFrequency == LoanScheduler.FREQ_ONE_TIME || totalInstallments == 1)
        }

        fun bind(expense: ExpenseWithDetails) {
            val context = binding.root.context
            val density = context.resources.displayMetrics.density
            binding.tvExpenseTitle.text = expense.title

            val oneTimeLoan = expense.isOneTimeLoan()
            val hasLoanSchedule = expense.isLoan && expense.totalInstallments > 0
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            val freqSuffix = if (hasLoanSchedule && !oneTimeLoan) {
                if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) "/yr" else "/mo"
            } else {
                ""
            }
            binding.tvExpenseAmount.text = "${format.format(expense.amount)}$freqSuffix"

            binding.tvExpenseCategory.text = expense.categoryName

            val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)
            binding.tvExpenseDate.text = dateFormat.format(expense.date)

            if (!expense.receiptImagePath.isNullOrBlank()) {
                binding.ivReceiptIndicator.visibility = View.VISIBLE
                binding.ivReceiptIndicator.setImageResource(R.drawable.ic_receipt)
            } else {
                binding.ivReceiptIndicator.visibility = View.GONE
            }

            val isCompletedLoan = hasLoanSchedule && expense.paidInstallments >= expense.totalInstallments

            if (isCompletedLoan) {
                binding.root.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_completed_bg))
                binding.root.strokeWidth = (1.5f * density).toInt()
                binding.root.strokeColor = ContextCompat.getColor(context, R.color.card_completed_stroke)
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                binding.tvExpenseTitle.setTextColor(ContextCompat.getColor(context, R.color.card_completed_title))
                binding.tvExpenseAmount.setTextColor(ContextCompat.getColor(context, R.color.card_completed_amount))
            } else {
                binding.root.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_surface))
                binding.root.strokeWidth = (1f * density).toInt()
                binding.root.strokeColor = ContextCompat.getColor(context, R.color.card_stroke)
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                binding.tvExpenseTitle.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                binding.tvExpenseAmount.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
            }

            if (oneTimeLoan) {
                binding.llLoanTracker.visibility = View.VISIBLE
                binding.progressLoan.visibility = View.GONE
                binding.tvLoanTotal.visibility = View.GONE
                binding.tvLoanRemaining.visibility = View.GONE

                if (isCompletedLoan) {
                    binding.tvLoanStatus.text = "One-Time Loan • Settled"
                    binding.tvLoanNextDue.text = "✓ Paid"
                    binding.tvLoanNextDue.setTextColor(ContextCompat.getColor(context, R.color.card_completed_amount))
                    binding.btnMarkLoanPaid.visibility = View.GONE
                } else {
                    binding.tvLoanStatus.text = "One-Time Loan • Unpaid"
                    val dueText = expense.nextDueDate?.let { "Due: ${dateFormat.format(it)}" } ?: "Unpaid"
                    binding.tvLoanNextDue.text = dueText
                    binding.tvLoanNextDue.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
                    binding.btnMarkLoanPaid.visibility = View.VISIBLE
                    binding.btnMarkLoanPaid.text = "Mark as Paid"
                    binding.btnMarkLoanPaid.setOnClickListener {
                        onMarkPaidClick(expense)
                    }
                }
            } else if (hasLoanSchedule) {
                binding.llLoanTracker.visibility = View.VISIBLE
                binding.progressLoan.visibility = View.VISIBLE
                binding.tvLoanTotal.visibility = View.VISIBLE
                binding.tvLoanRemaining.visibility = View.VISIBLE

                val remaining = (expense.totalInstallments - expense.paidInstallments).coerceAtLeast(0)
                val freqLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) "Yearly" else "Monthly"
                val unitLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) {
                    if (remaining == 1) "yr" else "yrs."
                } else {
                    if (remaining == 1) "mo" else "mos."
                }
                val totalLoanAmount = expense.totalInstallments * expense.amount
                val remainingLoanAmount = remaining * expense.amount
                val progress = ((expense.paidInstallments * 100) / expense.totalInstallments).coerceIn(0, 100)

                binding.progressLoan.progress = progress
                binding.tvLoanStatus.text =
                    "$freqLabel • ${expense.paidInstallments}/${expense.totalInstallments} paid ($remaining $unitLabel left)"
                binding.tvLoanTotal.text = "Total Loan: ${format.format(totalLoanAmount)}"
                binding.tvLoanRemaining.text = "Remaining: ${format.format(remainingLoanAmount)}"

                if (remaining == 0) {
                    binding.tvLoanNextDue.text = "✓ Completed"
                    binding.tvLoanNextDue.setTextColor(ContextCompat.getColor(context, R.color.card_completed_amount))
                    binding.tvLoanRemaining.setTextColor(ContextCompat.getColor(context, R.color.card_completed_amount))
                    binding.btnMarkLoanPaid.visibility = View.GONE
                } else {
                    val dueText = expense.nextDueDate?.let { "Due: ${dateFormat.format(it)}" } ?: "Active"
                    binding.tvLoanNextDue.text = dueText
                    binding.tvLoanNextDue.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
                    binding.tvLoanRemaining.setTextColor(ContextCompat.getColor(context, R.color.amount_text_color))
                    binding.btnMarkLoanPaid.visibility = View.VISIBLE
                    binding.btnMarkLoanPaid.text = "Mark 1 Payment Paid"
                    binding.btnMarkLoanPaid.setOnClickListener {
                        onMarkPaidClick(expense)
                    }
                }
            } else {
                binding.llLoanTracker.visibility = View.GONE
            }
        }
    }
}
