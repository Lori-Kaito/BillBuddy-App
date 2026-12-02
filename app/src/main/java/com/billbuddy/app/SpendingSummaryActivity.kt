package com.billbuddy.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.billbuddy.app.databinding.ActivitySpendingSummaryBinding
import com.billbuddy.app.databinding.ItemCategorySummaryBinding
import com.billbuddy.app.databinding.ItemExpenseSummaryBinding
import com.google.android.material.chip.Chip
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class SpendingSummaryActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySpendingSummaryBinding
    private lateinit var viewModel: SpendingSummaryViewModel
    private lateinit var expensesAdapter: ExpenseSummaryAdapter
    private lateinit var categoryBreakdownAdapter: CategoryBreakdownAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySpendingSummaryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[SpendingSummaryViewModel::class.java]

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

        categoryBreakdownAdapter = CategoryBreakdownAdapter()
        binding.rvCategoryBreakdown.layoutManager = LinearLayoutManager(this)
        binding.rvCategoryBreakdown.adapter = categoryBreakdownAdapter

        expensesAdapter = ExpenseSummaryAdapter()
        binding.rvPurchases.layoutManager = LinearLayoutManager(this)
        binding.rvPurchases.adapter = expensesAdapter

        styleChipForTheme(binding.chipWeek)
        styleChipForTheme(binding.chipMonth)
        styleChipForTheme(binding.chipYear)

        binding.chipWeek.setOnClickListener {
            selectPeriod(SpendingSummaryViewModel.Period.WEEK)
        }

        binding.chipMonth.setOnClickListener {
            selectPeriod(SpendingSummaryViewModel.Period.MONTH)
        }

        binding.chipYear.setOnClickListener {
            selectPeriod(SpendingSummaryViewModel.Period.YEAR)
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

        chip.chipStrokeWidth = 2f
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(primaryColor, Color.TRANSPARENT))
        chip.setTextColor(ColorStateList(states, intArrayOf(Color.WHITE, uncheckedTextAndStroke)))
        chip.chipStrokeColor = ColorStateList(states, intArrayOf(primaryColor, uncheckedTextAndStroke))
    }

    private fun selectPeriod(period: SpendingSummaryViewModel.Period) {
        viewModel.selectPeriod(period)
        updatePeriodSelection(period)
    }

    private fun selectYear(year: String) {
        viewModel.selectYear(year)
        updateYearSelection(year)
    }

    private fun observeData() {
        viewModel.availableYears.observe(this) { years ->
            setupYearChips(years)
            viewModel.selectedYear.value?.let { updateYearSelection(it) }
        }

        viewModel.selectedYear.observe(this) { year ->
            updateYearSelection(year)
        }

        viewModel.selectedPeriod.observe(this) { period ->
            updatePeriodSelection(period)
        }

        viewModel.totalExpense.observe(this) { total ->
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            binding.tvTotalAmount.text = format.format(total ?: 0.0)
        }

        viewModel.categoryBreakdown.observe(this) { breakdown ->
            categoryBreakdownAdapter.submitList(breakdown)
            if (breakdown.isEmpty()) {
                binding.cardCategoryBreakdown.visibility = View.GONE
                binding.tvTopCategory.text = "—"
            } else {
                binding.cardCategoryBreakdown.visibility = View.VISIBLE
                val top = breakdown.first()
                binding.tvTopCategory.text = "${top.categoryName} (${top.percentage}%)"
            }
        }

        viewModel.personalExpenses.observe(this) { expenses ->
            expensesAdapter.submitList(expenses)
            val count = expenses.size
            binding.tvPurchaseCount.text = if (count == 1) "1 item" else "$count items"

            if (expenses.isEmpty()) {
                binding.rvPurchases.visibility = View.GONE
                binding.tvEmptyPurchases.visibility = View.VISIBLE
            } else {
                binding.rvPurchases.visibility = View.VISIBLE
                binding.tvEmptyPurchases.visibility = View.GONE
            }
        }
    }

    private fun setupYearChips(years: List<String>) {
        binding.chipGroupYears.removeAllViews()

        years.forEach { year ->
            val chip = Chip(this)
            chip.text = year
            chip.isCheckable = true
            styleChipForTheme(chip)

            chip.setOnClickListener {
                selectYear(year)
            }
            binding.chipGroupYears.addView(chip)
        }
    }

    private fun updateYearSelection(selectedYear: String) {
        for (i in 0 until binding.chipGroupYears.childCount) {
            val chip = binding.chipGroupYears.getChildAt(i) as Chip
            chip.isChecked = chip.text == selectedYear
        }
    }

    private fun updatePeriodSelection(period: SpendingSummaryViewModel.Period) {
        binding.chipWeek.isChecked = period == SpendingSummaryViewModel.Period.WEEK
        binding.chipMonth.isChecked = period == SpendingSummaryViewModel.Period.MONTH
        binding.chipYear.isChecked = period == SpendingSummaryViewModel.Period.YEAR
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

class CategoryBreakdownAdapter : RecyclerView.Adapter<CategoryBreakdownAdapter.BreakdownViewHolder>() {

    private var items = listOf<CategoryBreakdownItem>()

    fun submitList(newItems: List<CategoryBreakdownItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BreakdownViewHolder {
        val binding = ItemCategorySummaryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return BreakdownViewHolder(binding)
    }

    override fun onBindViewHolder(holder: BreakdownViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount() = items.size

    inner class BreakdownViewHolder(
        private val binding: ItemCategorySummaryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CategoryBreakdownItem) {
            val context = binding.root.context
            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

            binding.tvCategoryName.text = "${item.categoryName} (${item.percentage}%)"
            binding.tvCategoryAmount.text = format.format(item.totalAmount)
            binding.progressCategory.progress = item.percentage

            val color = getCategoryColor(context, item.categoryName)
            binding.vCategoryColor.setBackgroundColor(color)
            binding.progressCategory.progressTintList = ColorStateList.valueOf(color)
        }

        private fun getCategoryColor(context: android.content.Context, categoryName: String): Int {
            return when (categoryName.lowercase().trim()) {
                "food & dining", "food", "dining" -> ContextCompat.getColor(context, android.R.color.holo_red_dark)
                "groceries", "grocery" -> ContextCompat.getColor(context, android.R.color.holo_green_dark)
                "transportation", "transport" -> ContextCompat.getColor(context, android.R.color.holo_blue_dark)
                "entertainment" -> ContextCompat.getColor(context, android.R.color.holo_purple)
                "healthcare", "health" -> ContextCompat.getColor(context, android.R.color.holo_red_light)
                "shopping" -> ContextCompat.getColor(context, android.R.color.holo_orange_dark)
                "utilities", "utility" -> Color.parseColor("#0D9488")
                else -> ContextCompat.getColor(context, R.color.colorPrimary)
            }
        }
    }
}

class ExpenseSummaryAdapter : RecyclerView.Adapter<ExpenseSummaryAdapter.ExpenseViewHolder>() {

    private var expenses = listOf<ExpenseWithDetails>()

    fun submitList(newExpenses: List<ExpenseWithDetails>) {
        expenses = newExpenses
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ExpenseViewHolder {
        val binding = ItemExpenseSummaryBinding.inflate(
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
        private val binding: ItemExpenseSummaryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(expense: ExpenseWithDetails) {
            val context = binding.root.context
            val isDark = ThemeHelper.isDarkModeActive(context)
            val density = context.resources.displayMetrics.density

            binding.tvExpenseTitle.text = expense.title

            val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            binding.tvExpenseAmount.text = format.format(expense.amount)

            binding.tvExpenseCategory.text = expense.categoryName

            val dateFormat = SimpleDateFormat("MMM dd", Locale.US)
            binding.tvExpenseDate.text = dateFormat.format(expense.date)

            binding.ivReceiptIcon.visibility =
                if (!expense.receiptImagePath.isNullOrBlank()) View.VISIBLE else View.GONE

            val isCompletedLoan = expense.isLoan &&
                    expense.totalInstallments > 0 &&
                    expense.paidInstallments >= expense.totalInstallments

            if (isCompletedLoan) {
                binding.root.setCardBackgroundColor(
                    if (isDark) Color.parseColor("#14291E") else Color.parseColor("#F0FDF4")
                )
                binding.root.strokeWidth = (1.5f * density).toInt()
                binding.root.strokeColor = Color.parseColor("#4CAF50")
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                binding.tvExpenseTitle.setTextColor(
                    if (isDark) Color.parseColor("#86EFAC") else Color.parseColor("#1B5E20")
                )
                binding.tvExpenseAmount.setTextColor(
                    if (isDark) Color.parseColor("#4ADE80") else Color.parseColor("#2E7D32")
                )
            } else {
                binding.root.strokeWidth = 0
                binding.tvExpenseTitle.paintFlags =
                    binding.tvExpenseTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                binding.tvExpenseTitle.setTextColor(
                    if (isDark) Color.parseColor("#F1F5F9") else Color.parseColor("#1E293B")
                )
                binding.tvExpenseAmount.setTextColor(ContextCompat.getColor(context, R.color.colorPrimary))
            }

            if (expense.isLoan && expense.totalInstallments > 0) {
                binding.tvLoanBadge.visibility = View.VISIBLE
                val freqLabel = if (expense.loanFrequency == LoanScheduler.FREQ_YEARLY) "Yearly" else "Monthly"
                if (isCompletedLoan) {
                    binding.tvLoanBadge.text = "✓ $freqLabel Loan Completed (${expense.paidInstallments}/${expense.totalInstallments})"
                    binding.tvLoanBadge.setTextColor(
                        if (isDark) Color.parseColor("#4ADE80") else Color.parseColor("#2E7D32")
                    )
                } else {
                    binding.tvLoanBadge.text = "$freqLabel Loan • ${expense.paidInstallments}/${expense.totalInstallments} paid"
                    binding.tvLoanBadge.setTextColor(ContextCompat.getColor(context, R.color.colorPrimary))
                }
            } else {
                binding.tvLoanBadge.visibility = View.GONE
            }
        }
    }
}